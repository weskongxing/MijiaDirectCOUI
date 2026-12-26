package com.mijiadirect.coui.xposed

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import android.os.Parcel
import android.os.SystemClock
import android.provider.Settings
import android.service.quicksettings.TileService
import com.mijiadirect.coui.ipc.ProviderContract
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

object HostProviderBridge {
    private val providerUri: Uri = Uri.parse(ProviderContract.PROVIDER_URI_STR)
    private val voiceMatchCache = ConcurrentHashMap<String, Pair<Long, Boolean>>()

    @Volatile
    private var lastTileWakeMs = 0L

    private val wakeLock = Any()
    private var lastWake = -5000L
    private val voiceDevice = Regex("米家|智能家居|灯|开关|插座|空调|加湿|风扇|窗帘|网关|传感器|温度|湿度|室温|几度|净化器|扫地|热水器|取暖器|场景|晾衣架|电视|音箱|浴霸|排气扇|地暖|电热毯|暖气|新风|门锁|摄像|除湿|投影仪|全屋|客厅|宿舍|卧室|书房|厨房")
    private val explicitOperations = setOf(
        ProviderContract.METHOD_GET_DEVICESPACE_TUNER, ProviderContract.METHOD_TOGGLE_DEVICE,
        ProviderContract.METHOD_SET_DEVICESPACE_PROP, ProviderContract.METHOD_CALL_DEVICESPACE_ACTION,
        ProviderContract.METHOD_TOGGLE_POLARITY_INVERT,
    )

    // Retry only connection acquisition. A control operation must never be replayed after a lost reply.
    private fun interactiveCall(ctx: Context, method: String, arg: String?, extras: Bundle?, wake: Boolean): Bundle? {
        fun acquire() = runCatching { ctx.contentResolver.acquireUnstableContentProviderClient(providerUri) }.getOrNull()
        var client = acquire()
        if (client == null && wake) {
            synchronized(wakeLock) {
                val now = SystemClock.elapsedRealtime()
                if (now - lastWake >= 2500L) {
                    lastWake = now
                    runCatching {
                        ctx.startActivity(Intent().setClassName(ProviderContract.MODULE_PACKAGE,
                            ProviderContract.MODULE_PACKAGE + ".ui.WakeActivity")
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or
                                Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS))
                    }
                }
            }
            val main = android.os.Looper.myLooper() == android.os.Looper.getMainLooper()
            for (ms in if (main) longArrayOf(45, 90, 140) else longArrayOf(50, 100, 180, 300, 450)) {
                SystemClock.sleep(ms)
                client = acquire()
                if (client != null) break
            }
        }
        return client?.use { connection ->
            runCatching { connection.call(method, arg, extras) }.getOrNull()
        }
    }

    fun callProvider(
        context: Context,
        method: String,
        arg: String? = null,
        extras: Bundle? = null,
    ): Bundle? {
        // Fast-path 2.5s cache for voice matchOnly queries
        val isVoiceMatchOnly = method == ProviderContract.METHOD_MIJIA_VOICE && extras?.getBoolean("matchOnly", false) == true
        val normKey = if (isVoiceMatchOnly) (extras?.getString("query") ?: arg).orEmpty().trim().lowercase(Locale.ROOT) else ""
        if (isVoiceMatchOnly && normKey.isNotBlank()) {
            voiceMatchCache[normKey]?.let { (ts, matched) ->
                if (SystemClock.elapsedRealtime() - ts <= 2_500L) {
                    return Bundle().apply { putBoolean("matched", matched); putBoolean("ok", matched) }
                }
            }
        }

        val voice = method == ProviderContract.METHOD_MIJIA_VOICE
        val userTriggered = method in explicitOperations && extras?.getBoolean("poll") != true
        if (voice || userTriggered) {
            val result = interactiveCall(context, method, arg, extras,
                userTriggered || !isVoiceMatchOnly || voiceDevice.containsMatchIn(normKey))
            if (result != null && isVoiceMatchOnly && normKey.isNotBlank()) {
                if (voiceMatchCache.size > 128) voiceMatchCache.clear()
                voiceMatchCache[normKey] = SystemClock.elapsedRealtime() to result.getBoolean("matched", false)
            }
            if (result != null || !isVoiceMatchOnly) return result
        }
        // 1. Direct ContentResolver.call
        val direct = runCatching {
            context.contentResolver.call(providerUri, method, arg, extras)
        }.getOrNull()
        if (direct != null) {
            if (isVoiceMatchOnly && normKey.isNotBlank()) {
                if (voiceMatchCache.size > 128) voiceMatchCache.clear()
                voiceMatchCache[normKey] = SystemClock.elapsedRealtime() to direct.getBoolean("matched", false)
            }
            return direct
        }

        // 2. If inside SystemUI, wake module via active QS tiles and retry
        val pkg = context.packageName
        if (pkg == "com.android.systemui") {
            return callFromSysUiWithTileWake(context, method, arg, extras)
        }
        if (pkg == ProviderContract.MODULE_PACKAGE) return null

        // 3. Proxy through SystemUI privileged receiver
        if (method !in ProviderContract.ALLOWED_SYSUI_PROXY_METHODS) return null
        val fireAndForget = method == ProviderContract.METHOD_LOG ||
            method == ProviderContract.METHOD_REGISTER_CAMERA_BRIDGE ||
            method == ProviderContract.METHOD_REGISTER_CAMERA_SUB_BINDER
        if (fireAndForget) {
            sendSysUiProxyBroadcast(context, method, arg, extras, null)
            return Bundle().apply { putBoolean("ok", true) }
        }

        val latch = CountDownLatch(1)
        var resultBundle: Bundle? = null
        val cbBinder = object : Binder() {
            override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
                if (code == 1) {
                    runCatching {
                        data.readBundle(HostProviderBridge::class.java.classLoader)?.let { resultBundle = it }
                    }
                    latch.countDown()
                    return true
                }
                return super.onTransact(code, data, reply, flags)
            }
        }
        sendSysUiProxyBroadcast(context, method, arg, extras, cbBinder)
        val timeoutMs = if (method == ProviderContract.METHOD_MIJIA_VOICE && !isVoiceMatchOnly) 8_500L else 2_500L
        runCatching { latch.await(timeoutMs, TimeUnit.MILLISECONDS) }
        if (resultBundle != null && isVoiceMatchOnly && normKey.isNotBlank()) {
            voiceMatchCache[normKey] = SystemClock.elapsedRealtime() to resultBundle!!.getBoolean("matched", false)
        }
        return resultBundle
    }

    private fun sendSysUiProxyBroadcast(
        context: Context,
        method: String,
        arg: String?,
        extras: Bundle?,
        cb: IBinder?,
    ) {
        val intent = Intent(ProviderContract.ACTION_SYSUI_PROVIDER_PROXY).apply {
            setPackage("com.android.systemui")
            putExtra("method", method)
            if (arg != null) putExtra("arg", arg)
            if (extras != null) putExtra("call_extras", extras)
            if (cb != null) {
                putExtra("cb_wrap", Bundle().apply { putBinder("cb", cb) })
            }
            addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
        }
        runCatching { context.sendBroadcast(intent) }
    }

    fun callFromSysUiWithTileWake(
        context: Context,
        method: String,
        arg: String?,
        extras: Bundle?,
    ): Bundle? {
        runCatching { context.contentResolver.call(providerUri, method, arg, extras) }.getOrNull()?.let { return it }
        if (method == ProviderContract.METHOD_LOG) return null
        wakeModuleViaActiveQsTiles(context)
        for (delay in longArrayOf(110L, 190L, 280L)) {
            runCatching { Thread.sleep(delay) }
            runCatching { context.contentResolver.call(providerUri, method, arg, extras) }.getOrNull()?.let { return it }
        }
        return null
    }

    private fun wakeModuleViaActiveQsTiles(context: Context) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastTileWakeMs < 1_500L) return
        lastTileWakeMs = now
        val candidates = linkedSetOf(
            ComponentName(ProviderContract.MODULE_PACKAGE, "${ProviderContract.MODULE_PACKAGE}.tile.MijiaPanelTileService"),
        )
        runCatching {
            val csv = Settings.Secure.getString(context.contentResolver, "sysui_qs_tiles").orEmpty()
            csv.split(',').forEach { token ->
                val t = token.trim()
                if (t.startsWith("custom(${ProviderContract.MODULE_PACKAGE}/") && t.endsWith(")")) {
                    val inner = t.removePrefix("custom(").removeSuffix(")")
                    ComponentName.unflattenFromString(inner)?.let { candidates.add(it) }
                }
            }
        }
        candidates.take(4).forEach { cn ->
            runCatching { TileService.requestListeningState(context, cn) }
        }
    }

    fun isTrustedBroadcastSender(context: Context, receiver: android.content.BroadcastReceiver): Boolean {
        return runCatching {
            val pkg = runCatching {
                val m = android.content.BroadcastReceiver::class.java.getMethod("getSentFromPackage")
                m.invoke(receiver) as? String
            }.getOrNull()
            if (pkg != null && pkg in ProviderContract.TRUSTED_PACKAGES) return@runCatching true
            val uid = runCatching {
                val m = android.content.BroadcastReceiver::class.java.getMethod("getSentFromUid")
                (m.invoke(receiver) as? Int) ?: -1
            }.getOrDefault(-1)
            if (uid == 0 || uid == 1000) return@runCatching true
            if (uid > 0) {
                val pkgs = context.packageManager.getPackagesForUid(uid)
                if (pkgs?.any { it in ProviderContract.TRUSTED_PACKAGES } == true) return@runCatching true
            }
            // Fallback on builds where getSentFromUid returns -1 for explicit package broadcasts
            uid == -1 && pkg == null
        }.getOrDefault(false)
    }

    fun logToModule(context: Context, tag: String, msg: String) {
        XposedHookHelper.logInfo(tag, msg)
        val bundle = Bundle().apply {
            putString("tag", tag)
            putString("msg", msg.take(1500))
        }
        runCatching {
            context.contentResolver.call(providerUri, ProviderContract.METHOD_LOG, tag, bundle)
        }
    }
}
