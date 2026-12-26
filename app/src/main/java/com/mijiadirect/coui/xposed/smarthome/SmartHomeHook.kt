package com.mijiadirect.coui.xposed.smarthome

import android.app.Activity
import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Binder
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Parcel
import android.os.Process
import android.os.SystemClock
import android.view.Surface
import com.mijiadirect.coui.ipc.ProviderContract
import com.mijiadirect.coui.xposed.HostProviderBridge
import com.mijiadirect.coui.xposed.ReflectCache
import com.mijiadirect.coui.xposed.XposedHookHelper
import java.io.ByteArrayOutputStream
import java.io.File
import java.lang.reflect.Modifier
import java.lang.reflect.Proxy
import java.util.concurrent.ConcurrentHashMap

object SmartHomeHook {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val activeStreamDids = ConcurrentHashMap.newKeySet<String>()
    private val intentionalStopDids = ConcurrentHashMap.newKeySet<String>()

    @Volatile
    private var subProcLeaseUntilMs = 0L

    @Volatile
    private var silentAudioTrack: AudioTrack? = null

    @Volatile
    private var wifiLock: WifiManager.WifiLock? = null

    fun install(app: Application, cl: ClassLoader) {
        val processName = runCatching { Application.getProcessName() }.getOrDefault(app.packageName)
        HostProviderBridge.logToModule(app, "SmartHomeHook", "Installing in $processName")

        // 1. Unconditional anti-auto-stop hooks (both main and :camera subprocesses)
        installAntiAutoStopHooks(cl)

        if (processName != app.packageName) {
            // Subprocess (:camera etc.) keep-alive binder
            installSubProcessKeepAlive(app, processName)
            return
        }

        // 2. Main process: Camera & SmartHome Cloud API Binder Bridge
        registerMainBridgeBinder(app, cl)

        // 3. Fullscreen device/camera launcher rewrite
        installFullscreenLaunchHooks(app, cl)

        // Do not intercept Mi Home network request constructors.

        // 5. Optional Official MiHome MIUI Control Center unlock
        val favBundle = HostProviderBridge.callProvider(app, ProviderContract.METHOD_GET_FAVORITE_DEVICES)
        if (favBundle?.getBoolean("unlockOfficialMijia", false) == true) {
            installOfficialMijiaUnlockHooks(app, cl)
        }
    }

    private fun processNameIsCamera() = Application.getProcessName().contains(":camera")

    private fun installAntiAutoStopHooks(cl: ClassLoader) {
        val stopMethods = setOf(
            "stopPlay", "pausePlay", "releaseClient", "stopStream",
            "stopAllPlay", "pauseAllPlay", "onBackground", "onAppBackground", "onEnterBackground",
        )
        for (clsName in listOf(
            "com.xiaomi.smarthome.camera.remote.RemoteCameraApiObject",
            "com.xiaomi.smarthome.camera.remote.RemoteCameraService",
        )) {
            val cls = ReflectCache.findClassOrNull(clsName, cl) ?: continue
            XposedHookHelper.hookMatchingMethods(cls, { it.name in stopMethods }) { chain ->
                val didArg = chain.args.firstOrNull { it is String } as? String
                val intentional = didArg != null && didArg in intentionalStopDids
                val protected = activeStreamDids.isNotEmpty() || (processNameIsCamera() && SystemClock.elapsedRealtime() < subProcLeaseUntilMs)
                if (!intentional && protected && (didArg == null || didArg in activeStreamDids || processNameIsCamera())) {
                    val ret = (chain.executable as? java.lang.reflect.Method)?.returnType
                    return@hookMatchingMethods when (ret) {
                        Boolean::class.javaPrimitiveType, Boolean::class.javaObjectType -> true
                        Int::class.javaPrimitiveType, Int::class.javaObjectType -> 0
                        else -> null
                    }
                }
                chain.proceed()
            }
        }
    }

    private fun installSubProcessKeepAlive(app: Application, processName: String) {
        val subBinder = object : Binder() {
            override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
                when (code) {
                    1 -> {
                        subProcLeaseUntilMs = SystemClock.elapsedRealtime() + 12_000L
                        if (processName.contains("camera")) startSilentAudioKeepAlive()
                        return true
                    }
                    2 -> {
                        subProcLeaseUntilMs = 0L
                        stopSilentAudioKeepAlive()
                        return true
                    }
                }
                return super.onTransact(code, data, reply, flags)
            }
        }
        val sendReg = {
            HostProviderBridge.callProvider(
                app,
                ProviderContract.METHOD_REGISTER_CAMERA_SUB_BINDER,
                processName,
                Bundle().apply { putBinder("sub_binder", subBinder) },
            )
        }
        sendReg()
        val filter = IntentFilter().apply {
            addAction(ProviderContract.ACTION_PING_CAMERA_BRIDGE)
            addAction(ProviderContract.ACTION_HANS_LEASE_TICK)
        }
        runCatching {
            app.registerReceiver(object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    if (intent?.action == ProviderContract.ACTION_HANS_LEASE_TICK) {
                        subProcLeaseUntilMs = SystemClock.elapsedRealtime() + 12_000L
                    } else {
                        sendReg()
                    }
                }
            }, filter, Context.RECEIVER_EXPORTED)
        }
    }

    private fun registerMainBridgeBinder(app: Application, cl: ClassLoader) {
        val bridgeBinder = object : Binder() {
            override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
                return when (code) {
                    ProviderContract.BRIDGE_CMD_PING, ProviderContract.BRIDGE_CMD_FAST_SYNC_PING -> {
                        subProcLeaseUntilMs = SystemClock.elapsedRealtime() + 12_000L
                        reply?.writeNoException()
                        reply?.writeInt(Process.myPid())
                        true
                    }
                    ProviderContract.BRIDGE_CMD_GET_SNAPSHOT -> {
                        val did = data.readString().orEmpty()
                        val bytes = loadCachedCameraCoverJpeg(app, did)
                        reply?.writeNoException()
                        reply?.writeByteArray(bytes)
                        true
                    }
                    ProviderContract.BRIDGE_CMD_START_STREAM -> {
                        val did = data.readString().orEmpty()
                        val model = data.readString().orEmpty()
                        val name = data.readString().orEmpty()
                        val quality = data.readInt()
                        val mute = data.readInt() == 1
                        val surface = runCatching { Surface.CREATOR.createFromParcel(data) }.getOrNull()
                        val ok = startRemoteCameraStream(app, cl, did, model, name, quality, mute, surface)
                        if (!ok) {
                            surface?.release()
                            activeStreamDids.remove(did)
                            if (activeStreamDids.isEmpty()) {
                                subProcLeaseUntilMs = 0L
                                releaseWifiLock()
                            }
                        }
                        reply?.writeNoException()
                        reply?.writeInt(if (ok) 1 else 0)
                        true
                    }
                    ProviderContract.BRIDGE_CMD_UPDATE_SURFACE -> {
                        val did = data.readString().orEmpty()
                        val surface = runCatching { Surface.CREATOR.createFromParcel(data) }.getOrNull()
                        val ok = invokeCameraApi(cl, "updateSurface", did, surface)
                        reply?.writeNoException()
                        reply?.writeInt(if (ok) 1 else 0)
                        true
                    }
                    ProviderContract.BRIDGE_CMD_SET_MUTE -> {
                        val did = data.readString().orEmpty()
                        val mute = data.readInt() == 1
                        val ok = invokeCameraApi(cl, "setMute", did, mute)
                        reply?.writeNoException()
                        reply?.writeInt(if (ok) 1 else 0)
                        true
                    }
                    ProviderContract.BRIDGE_CMD_PTZ -> {
                        val did = data.readString().orEmpty()
                        val dir = data.readInt()
                        val ok = invokeCameraApi(cl, "sendPTZCommand", did, dir)
                        reply?.writeNoException()
                        reply?.writeInt(if (ok) 1 else 0)
                        true
                    }
                    ProviderContract.BRIDGE_CMD_STOP_STREAM -> {
                        val did = data.readString().orEmpty()
                        intentionalStopDids.add(did)
                        activeStreamDids.remove(did)
                        invokeCameraApi(cl, "stopPlay", did)
                        if (activeStreamDids.isEmpty()) {
                            releaseWifiLock()
                            stopSilentAudioKeepAlive()
                        }
                        mainHandler.postDelayed({ intentionalStopDids.remove(did) }, 1500L)
                        reply?.writeNoException()
                        reply?.writeInt(1)
                        true
                    }
                    ProviderContract.BRIDGE_CMD_PREPARE_FULLSCREEN -> {
                        subProcLeaseUntilMs = SystemClock.elapsedRealtime() + 12_000L
                        reply?.writeNoException()
                        reply?.writeInt(1)
                        true
                    }
                    ProviderContract.BRIDGE_CMD_SMART_HOME_API -> {
                        val path = data.readString().orEmpty()
                        val body = data.readString().orEmpty()
                        val model = if (data.dataAvail() > 0) data.readString().orEmpty() else ""
                        val resp = proxySmartHomeCloudApi(app, cl, model, path, body)
                        reply?.writeNoException()
                        reply?.writeString(resp)
                        true
                    }
                    ProviderContract.BRIDGE_CMD_GET_LEARNED_SCENE_ENDPOINTS -> {
                        reply?.writeNoException()
                        // Compatibility with older module processes. No intercepted endpoints.
                        reply?.writeString("")
                        reply?.writeString("")
                        true
                    }
                    else -> super.onTransact(code, data, reply, flags)
                }
            }
        }

        val publish = {
            HostProviderBridge.callProvider(
                app,
                ProviderContract.METHOD_REGISTER_CAMERA_BRIDGE,
                null,
                Bundle().apply { putBinder("bridge_binder", bridgeBinder) },
            )
        }
        publish()
        runCatching {
            app.registerReceiver(object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    publish()
                }
            }, IntentFilter(ProviderContract.ACTION_PING_CAMERA_BRIDGE), Context.RECEIVER_EXPORTED)
        }
    }

    private fun loadCachedCameraCoverJpeg(app: Application, did: String): ByteArray? {
        if (did.isBlank()) return null
        val candidates = listOf(
            File(app.cacheDir, "camera_cover_cache/cover_$did.0"),
            File(app.filesDir, "plugin/install/rn/std-plugin/data/$did/files/snapshot_setting.jpg"),
            File(app.filesDir, "plugin/install/rn/std-plugin/data/$did/files/aaa.jpg"),
        )
        val file = candidates.firstOrNull { it.exists() && it.length() > 64 } ?: return null
        val bmp = BitmapFactory.decodeFile(file.absolutePath) ?: return null
        val scaled = if (maxOf(bmp.width, bmp.height) > 960) {
            val s = 960f / maxOf(bmp.width, bmp.height)
            Bitmap.createScaledBitmap(bmp, (bmp.width * s).toInt().coerceAtLeast(1), (bmp.height * s).toInt().coerceAtLeast(1), true)
        } else {
            bmp
        }
        val bytes = ByteArrayOutputStream().use { baos ->
            scaled.compress(Bitmap.CompressFormat.JPEG, 82, baos)
            baos.toByteArray()
        }
        if (scaled !== bmp) bmp.recycle()
        return bytes
    }

    private fun startRemoteCameraStream(
        app: Application,
        cl: ClassLoader,
        did: String,
        model: String,
        name: String,
        quality: Int,
        mute: Boolean,
        surface: Surface?,
    ): Boolean {
        if (surface == null) return false
        activeStreamDids.add(did)
        subProcLeaseUntilMs = SystemClock.elapsedRealtime() + 20_000L
        acquireWifiLock(app)
        val apiCls = ReflectCache.findClassOrNull("com.xiaomi.smarthome.camera.remote.RemoteCameraApiObject", cl) ?: return false
        val api = ReflectCache.resolveSingleton(apiCls) ?: return false
        return runCatching {
            // Try common startPlay signatures across MiHome versions
            val m = apiCls.declaredMethods.firstOrNull { it.name == "startPlay" && it.parameterTypes.any { pt -> pt == Surface::class.java } }
                ?: return@runCatching false
            m.isAccessible = true
            val args = m.parameterTypes.map { pt ->
                when {
                    pt == String::class.java -> did
                    pt == Surface::class.java -> surface
                    pt == Boolean::class.javaPrimitiveType || pt == Boolean::class.javaObjectType -> mute
                    pt == Int::class.javaPrimitiveType || pt == Int::class.javaObjectType -> quality
                    else -> null
                }
            }.toTypedArray()
            m.invoke(api, *args) != false
        }.getOrDefault(false)
    }

    private fun invokeCameraApi(cl: ClassLoader, methodName: String, vararg args: Any?): Boolean {
        val apiCls = ReflectCache.findClassOrNull("com.xiaomi.smarthome.camera.remote.RemoteCameraApiObject", cl) ?: return false
        val api = ReflectCache.resolveSingleton(apiCls) ?: return false
        return ReflectCache.invokeQuiet(api, methodName, *args) != null ||
            apiCls.declaredMethods.any { it.name == methodName }
    }

    private fun proxySmartHomeCloudApi(app: Application, cl: ClassLoader, model: String, path: String, body: String): String? {
        return runCatching {
            val hostApiCls = ReflectCache.findClassOrNull("com.xiaomi.smarthome.device.api.XmPluginHostApi", cl) ?: return@runCatching null
            val inst = ReflectCache.resolveSingleton(hostApiCls) ?: return@runCatching null
            val latch = java.util.concurrent.CountDownLatch(1)
            var responseStr: String? = null
            var failMsg: String? = null
            val cbCls = ReflectCache.findClassOrNull("com.xiaomi.smarthome.device.api.Callback", cl) ?: return@runCatching null
            val parserCls = ReflectCache.findClassOrNull("com.xiaomi.smarthome.device.api.Parser", cl) ?: return@runCatching null
            val parser = Proxy.newProxyInstance(cl, arrayOf(parserCls)) { _, _, args -> args?.firstOrNull()?.toString() }
            val callback = Proxy.newProxyInstance(cl, arrayOf(cbCls)) { _, m, args ->
                when (m.name) {
                    "onSuccess" -> responseStr = args?.firstOrNull()?.toString()
                    "onFailure" -> failMsg = "err=${args?.getOrNull(0)} msg=${args?.getOrNull(1)}"
                }
                latch.countDown()
                null
            }
            val call5 = hostApiCls.methods.firstOrNull {
                it.name == "callSmartHomeApi" && it.parameterCount == 5 &&
                    it.parameterTypes[0] == String::class.java && it.parameterTypes[1] == String::class.java &&
                    it.parameterTypes[2] == String::class.java
            }
            val call7 = if (call5 == null) {
                hostApiCls.methods.firstOrNull {
                    it.name == "callSmartHomeApi" && it.parameterCount == 7 &&
                        it.parameterTypes[0] == String::class.java && it.parameterTypes[1] == String::class.java &&
                        it.parameterTypes[2] == String::class.java && it.parameterTypes[3] == String::class.java &&
                        it.parameterTypes[4] == String::class.java
                }
            } else {
                null
            }
            when {
                call5 != null -> call5.invoke(inst, model, path, body, callback, parser)
                call7 != null -> call7.invoke(inst, model, "", path, "POST", body, callback, parser)
                else -> {
                    val sigs = hostApiCls.methods.filter { it.name.contains("SmartHomeApi", true) }
                        .joinToString("; ") { "${it.name}(${it.parameterTypes.joinToString(",") { t -> t.simpleName }})" }
                    HostProviderBridge.logToModule(app, "SmartHomeApi", "No callSmartHomeApi matched; found: $sigs")
                    return@runCatching null
                }
            }
            latch.await(8, java.util.concurrent.TimeUnit.SECONDS)
            val raw = responseStr?.trim()
            if (raw.isNullOrBlank()) {
                HostProviderBridge.logToModule(app, "SmartHomeApi", "path=$path model=$model -> empty ($failMsg)")
                return@runCatching null
            }
            // XmPluginHostApi Parser receives inner result JSON directly (often a JSONArray "[...]")
            val normalized = when {
                raw.startsWith("[") -> """{"code":0,"result":$raw}"""
                raw.startsWith("{") -> {
                    val obj = runCatching { org.json.JSONObject(raw) }.getOrNull()
                    if (obj != null && obj.has("code")) raw else """{"code":0,"result":$raw}"""
                }
                else -> raw
            }
            HostProviderBridge.logToModule(app, "SmartHomeApi", "path=$path -> ok len=${normalized.length}")
            normalized
        }.onFailure {
            HostProviderBridge.logToModule(app, "SmartHomeApi", "path=$path ex=${it.message}")
        }.getOrNull()
    }

    private fun installFullscreenLaunchHooks(app: Application, cl: ClassLoader) {
        ReflectCache.findClassOrNull("com.xiaomi.smarthome.device.utils.DeviceLauncher2", cl)?.let { launcherCls ->
            ReflectCache.findMethod(launcherCls, "onCreate", Bundle::class.java)?.let { m ->
                XposedHookHelper.hookBefore(m) { chain ->
                    val act = chain.thisObject as? Activity
                    val intent = act?.intent
                    if (intent != null && intent.getBooleanExtra("mijia_direct_guard_blank", false)) {
                        val did = intent.getStringExtra("did").orEmpty()
                        val uid = resolveCoreAccountId(cl).ifBlank { intent.getStringExtra("user_id").orEmpty() }
                        if (did.isNotBlank() && uid.isNotBlank()) {
                            intent.data = Uri.parse("mihome://device?uid=$uid&did=$did")
                            intent.putExtra("user_id", uid)
                            intent.putExtra("device_id", did)
                        }
                        mainHandler.postDelayed({
                            if (!act.isFinishing && !act.isDestroyed) runCatching { act.finish() }
                        }, 5500L)
                    }
                    XposedHookHelper.BeforeAction.Proceed
                }
            }
        }
    }

    private fun resolveCoreAccountId(cl: ClassLoader): String {
        val coreCls = ReflectCache.findClassOrNull("com.xiaomi.smarthome.frame.core.CoreApi", cl) ?: return ""
        val inst = ReflectCache.resolveSingleton(coreCls) ?: return ""
        return (ReflectCache.invokeQuiet(inst, "getMiId") as? String)
            ?: (ReflectCache.invokeQuiet(inst, "getUserId") as? String)
            ?: ""
    }

    private fun installOfficialMijiaUnlockHooks(app: Application, cl: ClassLoader) {
        HostProviderBridge.logToModule(app, "SmartHomeHook", "Installing OfficialMijiaUnlockHooks")
        // 1. Spoof isMIUI / isMiuiSystem / supportMiuiControlCenter -> true
        val miuiMethods = setOf("isMIUI", "isMiuiSystem", "supportMiuiControlCenter")
        for (clsName in listOf(
            "com.xiaomi.smarthome.library.common.util.SystemUtils",
            "com.xiaomi.smarthome.frame.core.CoreApi",
            "com.xiaomi.smarthome.miio.MiioManager",
        )) {
            val cls = ReflectCache.findClassOrNull(clsName, cl) ?: continue
            XposedHookHelper.hookMatchingMethods(cls, { m ->
                m.parameterCount == 0 &&
                    (m.returnType == Boolean::class.javaPrimitiveType || m.returnType == Boolean::class.javaObjectType) &&
                    miuiMethods.any { it.equals(m.name, ignoreCase = true) }
            }) { true }
        }

        // 2. Bypass caller validation static boolean (Context) -> true
        for (clsName in listOf(
            "com.xiaomi.smarthome.control.utils.OooO00o",
            "com.xiaomi.flow.control.utils.OooO00o",
            "com.xiaomi.smarthome.control.utils.MijiaControlUtil",
            "com.xiaomi.flow.control.utils.MijiaControlUtil",
            "com.xiaomi.smarthome.control.OooO0O0",
            "com.xiaomi.flow.control.OooO0O0",
            "com.xiaomi.smarthome.control.CallerValidator",
            "com.xiaomi.flow.control.CallerValidator",
        )) {
            val cls = ReflectCache.findClassOrNull(clsName, cl) ?: continue
            XposedHookHelper.hookMatchingMethods(cls, { m ->
                Modifier.isStatic(m.modifiers) &&
                    m.parameterCount == 1 &&
                    Context::class.java.isAssignableFrom(m.parameterTypes[0]) &&
                    (m.returnType == Boolean::class.javaPrimitiveType || m.returnType == Boolean::class.javaObjectType)
            }) { true }
        }

        // 3. Force ControlUtils.initService & IsolateControlApiImpl.initMiControlsProviderService args[1] = true
        val initTargets = listOf(
            "com.xiaomi.smarthome.controls.ControlUtils" to "initService",
            "com.xiaomi.flow.controls.ControlUtils" to "initService",
            "com.xiaomi.smarthome.controls.IsolateControlApiImpl" to "initMiControlsProviderService",
            "com.xiaomi.flow.controls.IsolateControlApiImpl" to "initMiControlsProviderService",
        )
        for ((clsName, methodName) in initTargets) {
            val cls = ReflectCache.findClassOrNull(clsName, cl) ?: continue
            ReflectCache.findMethod(cls, methodName, Context::class.java, Boolean::class.javaPrimitiveType!!)?.let { m ->
                XposedHookHelper.hookBefore(m) { chain ->
                    val newArgs = chain.args.toTypedArray()
                    newArgs[1] = true
                    XposedHookHelper.BeforeAction.ProceedWithArgs(newArgs)
                }
                if (methodName == "initService") {
                    runCatching { m.invoke(null, app, true) }
                }
            }
        }

        // 4. MiHome 11.9.xxx obfuscated flags
        ReflectCache.findClassOrNull("_m_j.q66", cl)?.let { q66 ->
            ReflectCache.setStaticFieldQuiet(q66, "OooOO0O", true)
            ReflectCache.setStaticFieldQuiet(q66, "OooOOO0", true)
        }
        ReflectCache.findClassOrNull("_m_j.lgf", cl)?.let { lgf ->
            for (name in listOf("OooOOOo", "OooOOo", "OooOOo0")) {
                ReflectCache.findMethod(lgf, name)?.let { m ->
                    XposedHookHelper.hook(m) { true }
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun acquireWifiLock(app: Application) {
        runCatching {
            if (wifiLock == null) {
                val wm = app.getSystemService(WifiManager::class.java)
                wifiLock = wm?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "MijiaDirect:CameraStream")
                wifiLock?.setReferenceCounted(false)
            }
            if (wifiLock?.isHeld == false) wifiLock?.acquire()
        }
    }

    private fun releaseWifiLock() {
        runCatching { if (wifiLock?.isHeld == true) wifiLock?.release() }
    }

    private fun startSilentAudioKeepAlive() {
        if (silentAudioTrack != null) return
        runCatching {
            val minBuf = AudioTrack.getMinBufferSize(8000, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
                .coerceAtLeast(1024)
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(8000)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .build(),
                )
                .setBufferSizeInBytes(minBuf)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            track.write(ByteArray(minBuf), 0, minBuf)
            track.setVolume(0f)
            track.setLoopPoints(0, minBuf / 2, -1)
            track.play()
            silentAudioTrack = track
        }
    }

    private fun stopSilentAudioKeepAlive() {
        runCatching {
            silentAudioTrack?.stop()
            silentAudioTrack?.release()
        }
        silentAudioTrack = null
    }
}
