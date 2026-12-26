package com.mijiadirect.coui.xposed.systemui

import android.app.Activity
import android.app.ActivityOptions
import android.app.Application
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.ContentProviderClient
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.database.ContentObserver
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.os.SystemClock
import android.os.UserHandle
import android.provider.Settings
import android.service.quicksettings.TileService
import com.mijiadirect.coui.engine.safety.SafetyLockManager
import com.mijiadirect.coui.ipc.ProviderContract
import com.mijiadirect.coui.xposed.HostProviderBridge
import com.mijiadirect.coui.xposed.ReflectCache
import com.mijiadirect.coui.xposed.XposedHookHelper
import java.lang.ref.WeakReference
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

object SystemUiHook {
    @Volatile
    var isQsInEditMode: Boolean = false

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var hostClassLoader: ClassLoader? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private val proxyExecutor = Executors.newCachedThreadPool { r ->
        Thread(r, "MijiaSysUiProxy").apply { isDaemon = true }
    }
    private val tileControllers = CopyOnWriteArrayList<WeakReference<Any>>()

    @Volatile
    private var smartHomeProviderHold: ContentProviderClient? = null

    @Volatile
    private var smartHomeServiceConn: ServiceConnection? = null

    @Volatile
    private var lastSafetyCollapseMs = 0L

    @Volatile
    private var lastLongClickIntentMs = 0L

    private val SECURE_TILE_KEYS = listOf(
        "sysui_qs_tiles",
        "qs_auto_added_tiles",
        "sysui_qqs_tiles",
        "oplus_qs_tiles",
        "oplus_customize_qs_tiles",
        "qs_tiles",
    )
    private val SYSTEM_TILE_KEYS = listOf("sysui_qs_tiles", "oplus_qs_tiles")

    fun install(app: Application, cl: ClassLoader) {
        appContext = app.applicationContext
        hostClassLoader = cl

        // 1. Register non-UI privileged infrastructure UNCONDITIONALLY (before fuse check)
        registerPrivilegedBridgeReceiver(app)
        registerProviderObserver(app)
        SystemUiHomeAutoReceiver.register(app)

        // 2. 60-second sliding-window crash fuse check
        val fuseBundle = HostProviderBridge.callFromSysUiWithTileWake(app, ProviderContract.METHOD_SYSUI_CHECK_FUSE, null, null)
        if (fuseBundle?.getBoolean("tripped", false) == true) {
            HostProviderBridge.logToModule(app, "SysUiHook", "60s crash fuse TRIPPED — skipping all SystemUI UI hooks!")
            return
        }

        // 3. Install SystemUI UI hooks
        SystemUiQsCardHook.install(app, cl, fuseBundle)
        SystemUiDeviceSpaceHook.install(app, cl)
        installTileHostAndLongPressHooks(cl)

        // Initial unbound tile sweep
        mainHandler.postDelayed({ sweepUnboundTiles(app) }, 950L)
        HostProviderBridge.logToModule(app, "SysUiHook", "All SystemUI hooks installed cleanly (libxposed API 102)")
    }

    private fun registerProviderObserver(app: Application) {
        runCatching {
            app.contentResolver.registerContentObserver(
                Uri.parse(ProviderContract.PROVIDER_URI_STR),
                true,
                object : ContentObserver(mainHandler) {
                    override fun onChange(selfChange: Boolean) {
                        SystemUiDeviceSpaceHook.scheduleSnapshotSync(app, syncCloud = false)
                        SystemUiQsCardHook.triggerRefresh()
                    }
                },
            )
        }
    }

    private fun registerPrivilegedBridgeReceiver(app: Application) {
        val filter = IntentFilter().apply {
            addAction(ProviderContract.ACTION_SYSUI_PROVIDER_PROXY)
            addAction(ProviderContract.ACTION_REFRESH_DEVICE_SPACE)
            addAction(ProviderContract.ACTION_HOLD_SMARTHOME_SESSION)
            addAction(ProviderContract.ACTION_ADD_QS_TILE)
            addAction(ProviderContract.ACTION_REMOVE_QS_TILE)
            addAction(ProviderContract.ACTION_WAKE_SMARTHOME)
            addAction(ProviderContract.ACTION_LAUNCH_SAFETY_CONFIRM)
            addAction(ProviderContract.ACTION_COLLAPSE_AND_LAUNCH_OVERLAY)
            addAction(ProviderContract.ACTION_OPEN_DEVICE_SPACE)
        }
        runCatching {
            app.registerReceiver(object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    val action = intent?.action ?: return
                    if (!HostProviderBridge.isTrustedBroadcastSender(app, this)) return
                    when (action) {
                        ProviderContract.ACTION_SYSUI_PROVIDER_PROXY -> handleProviderProxy(app, intent)
                        ProviderContract.ACTION_REFRESH_DEVICE_SPACE -> {
                            SystemUiDeviceSpaceHook.scheduleSnapshotSync(app, syncCloud = false)
                            SystemUiQsCardHook.triggerRefresh()
                        }
                        ProviderContract.ACTION_HOLD_SMARTHOME_SESSION -> {
                            handleHoldSmartHomeSession(app, intent.getBooleanExtra("hold", true))
                        }
                        ProviderContract.ACTION_ADD_QS_TILE -> {
                            val cls = intent.getStringExtra("class_name").orEmpty()
                            if (cls.isNotBlank()) addCustomQsTile(app, cls)
                        }
                        ProviderContract.ACTION_REMOVE_QS_TILE -> {
                            val cls = intent.getStringExtra("class_name").orEmpty()
                            if (cls.isNotBlank()) removeCustomQsTile(app, cls) else sweepUnboundTiles(app)
                        }
                        ProviderContract.ACTION_WAKE_SMARTHOME -> wakeSmartHome(app)
                        ProviderContract.ACTION_LAUNCH_SAFETY_CONFIRM -> {
                            val did = intent.getStringExtra(SafetyLockManager.EXTRA_SAFETY_CONFIRM_DID).orEmpty()
                            val hasTarget = intent.getBooleanExtra(SafetyLockManager.EXTRA_SAFETY_CONFIRM_HAS_TARGET, false)
                            val targetOn = intent.getBooleanExtra(SafetyLockManager.EXTRA_SAFETY_CONFIRM_TARGET_ON, false)
                            resultCode = Activity.RESULT_OK
                            val now = SystemClock.elapsedRealtime()
                            if (did.isNotBlank() && now - lastSafetyCollapseMs >= 950L) {
                                lastSafetyCollapseMs = now
                                mainHandler.postDelayed({
                                    collapseControlCenterAndLaunchOverlay(
                                        app,
                                        did,
                                        safetyConfirm = true,
                                        hasTarget = hasTarget,
                                        targetOn = targetOn,
                                    )
                                }, 135L)
                            }
                        }
                        ProviderContract.ACTION_COLLAPSE_AND_LAUNCH_OVERLAY -> {
                            val token = intent.getStringExtra("token")
                            val targetDid = intent.getStringExtra("target_did")
                            val safetyDid = intent.getStringExtra(SafetyLockManager.EXTRA_SAFETY_CONFIRM_DID)
                            val hasTarget = intent.getBooleanExtra(SafetyLockManager.EXTRA_SAFETY_CONFIRM_HAS_TARGET, false)
                            val targetOn = intent.getBooleanExtra(SafetyLockManager.EXTRA_SAFETY_CONFIRM_TARGET_ON, false)
                            resultCode = Activity.RESULT_OK
                            proxyExecutor.execute {
                                val ok = HostProviderBridge.callFromSysUiWithTileWake(
                                    app,
                                    ProviderContract.METHOD_CONSUME_OPEN_OVERLAY_TOKEN,
                                    token,
                                    null,
                                )?.getBoolean("ok", false) == true
                                if (ok) {
                                    mainHandler.post {
                                        collapseControlCenterAndLaunchOverlay(
                                            app,
                                            safetyDid?.ifBlank { null } ?: targetDid,
                                            safetyConfirm = !safetyDid.isNullOrBlank(),
                                            hasTarget = hasTarget,
                                            targetOn = targetOn,
                                        )
                                    }
                                }
                            }
                        }
                        ProviderContract.ACTION_OPEN_DEVICE_SPACE -> {
                            val token = intent.getStringExtra("token")
                            resultCode = Activity.RESULT_OK
                            proxyExecutor.execute {
                                val ok = HostProviderBridge.callFromSysUiWithTileWake(
                                    app,
                                    ProviderContract.METHOD_CONSUME_OPEN_DEVICESPACE_TOKEN,
                                    token,
                                    null,
                                )?.getBoolean("ok", false) == true
                                if (ok) {
                                    mainHandler.post { openDeviceSpaceFromSysUi(app) }
                                }
                            }
                        }
                    }
                }
            }, filter, Context.RECEIVER_EXPORTED)
        }
    }

    private fun handleProviderProxy(app: Application, intent: Intent) {
        val method = intent.getStringExtra("method") ?: return
        if (method !in ProviderContract.ALLOWED_SYSUI_PROXY_METHODS) return
        val arg = intent.getStringExtra("arg")
        val callExtras = intent.getBundleExtra("call_extras")
        val cb = intent.getBundleExtra("cb_wrap")?.getBinder("cb")
        proxyExecutor.execute {
            val res = HostProviderBridge.callFromSysUiWithTileWake(app, method, arg, callExtras)
            if (cb != null && cb.isBinderAlive) {
                val data = Parcel.obtain()
                try {
                    data.writeBundle(res ?: Bundle())
                    cb.transact(1, data, null, IBinder.FLAG_ONEWAY)
                } catch (_: Throwable) {
                } finally {
                    data.recycle()
                }
            }
        }
    }

    private fun handleHoldSmartHomeSession(app: Application, hold: Boolean) {
        if (!hold) {
            releaseSmartHomeHold(app)
            return
        }
        runCatching {
            if (smartHomeProviderHold == null) {
                smartHomeProviderHold = app.contentResolver.acquireUnstableContentProviderClient(
                    Uri.parse("content://com.xiaomi.smarthome.control_state"),
                )
            }
            if (smartHomeServiceConn == null) {
                val conn = object : ServiceConnection {
                    override fun onServiceConnected(name: ComponentName?, service: IBinder?) = Unit
                    override fun onServiceDisconnected(name: ComponentName?) = Unit
                }
                val svcIntent = Intent().setClassName("com.xiaomi.smarthome", "com.xiaomi.smarthome.auth.AuthService")
                if (app.bindService(svcIntent, conn, Context.BIND_AUTO_CREATE or Context.BIND_IMPORTANT)) {
                    smartHomeServiceConn = conn
                }
            }
            // Auto-release after 48s lease
            mainHandler.postDelayed({ releaseSmartHomeHold(app) }, 48_000L)
        }
    }

    private fun releaseSmartHomeHold(app: Application) {
        runCatching { smartHomeProviderHold?.close() }
        smartHomeProviderHold = null
        smartHomeServiceConn?.let { runCatching { app.unbindService(it) } }
        smartHomeServiceConn = null
    }

    private fun wakeSmartHome(app: Application) {
        runCatching {
            app.contentResolver.acquireUnstableContentProviderClient(
                Uri.parse("content://com.xiaomi.smarthome.control_state"),
            )?.close()
        }
    }

    private fun installTileHostAndLongPressHooks(cl: ClassLoader) {
        for (clsName in listOf(
            "com.android.systemui.qs.QSTileHost",
            "com.oplus.systemui.qs.OplusQSTileHost",
            "com.android.systemui.qs.pipeline.domain.interactor.CurrentTilesInteractorImpl",
            "com.android.systemui.qs.pipeline.data.repository.TileSpecRepositoryImpl",
            "com.oplus.systemui.qs.pipeline.domain.interactor.OplusCurrentTilesInteractorImpl",
        )) {
            val cls = ReflectCache.findClassOrNull(clsName, cl) ?: continue
            XposedHookHelper.hookAllConstructors(cls) { chain ->
                val res = chain.proceed()
                chain.thisObject?.let { trackTileController(it) }
                res
            }
        }

        // Long-press redirect on CustomTile / OplusCustomTile
        for (clsName in listOf(
            "com.android.systemui.qs.external.CustomTile",
            "com.oplus.systemui.qs.external.OplusCustomTile",
            "com.oplus.systemui.qs.tiles.OplusCustomTile",
        )) {
            val cls = ReflectCache.findClassOrNull(clsName, cl) ?: continue
            ReflectCache.findMethod(cls, "getLongClickIntent")?.let { m ->
                XposedHookHelper.hookAfter(m) { chain, res ->
                    val cn = extractCustomTileComponent(chain.thisObject)
                    if (cn != null && cn.packageName == ProviderContract.MODULE_PACKAGE) {
                        lastLongClickIntentMs = SystemClock.elapsedRealtime()
                        return@hookAfter buildTileLongPressIntent(cn)
                    }
                    res
                }
            }
            XposedHookHelper.hookAllMethods(cls, "handleLongClick") { chain ->
                val res = chain.proceed()
                val cn = extractCustomTileComponent(chain.thisObject)
                if (cn != null && cn.packageName == ProviderContract.MODULE_PACKAGE &&
                    !isQsInEditMode && SystemClock.elapsedRealtime() - lastLongClickIntentMs > 350L
                ) {
                    appContext?.let { ctx ->
                        collapseControlCenter(ctx)
                        startActivityAsCurrentUser(ctx, buildTileLongPressIntent(cn))
                    }
                }
                res
            }
        }
    }

    private fun buildTileLongPressIntent(cn: ComponentName): Intent =
        Intent(TileService.ACTION_QS_TILE_PREFERENCES).apply {
            setClassName(ProviderContract.MODULE_PACKAGE, "${ProviderContract.MODULE_PACKAGE}.ui.overlay.OverlayPanelActivity")
            putExtra(Intent.EXTRA_COMPONENT_NAME, cn)
            putExtra("mijia_from_qs_long_click", true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        }

    private fun extractCustomTileComponent(tileObj: Any?): ComponentName? {
        if (tileObj == null) return null
        (ReflectCache.invokeQuiet(tileObj, "getComponent") as? ComponentName)?.let { return it }
        (ReflectCache.getFieldQuiet(tileObj, "mComponent") as? ComponentName)?.let { return it }
        val spec = (ReflectCache.invokeQuiet(tileObj, "getTileSpec") as? String)
            ?: (ReflectCache.getFieldQuiet(tileObj, "mTileSpec") as? String)
            ?: return null
        if (spec.startsWith("custom(") && spec.endsWith(")")) {
            return ComponentName.unflattenFromString(spec.removePrefix("custom(").removeSuffix(")"))
        }
        return null
    }

    private fun trackTileController(ctrl: Any) {
        tileControllers.removeIf { it.get() == null || it.get() === ctrl }
        tileControllers.add(WeakReference(ctrl))
    }

    private fun addCustomQsTile(app: Application, className: String) {
        val cn = ComponentName(ProviderContract.MODULE_PACKAGE, className)
        val token = "custom(${cn.flattenToShortString()})"
        for (key in listOf("sysui_qs_tiles", "oplus_qs_tiles", "oplus_customize_qs_tiles")) {
            runCatching {
                val cur = Settings.Secure.getString(app.contentResolver, key).orEmpty()
                val items = cur.split(',').map { it.trim() }.filter { it.isNotBlank() }.toMutableList()
                if (token !in items && "custom(${cn.flattenToString()})" !in items) {
                    items.add(token)
                    Settings.Secure.putString(app.contentResolver, key, items.joinToString(","))
                }
            }
        }
        tileControllers.forEach { ref ->
            val ctrl = ref.get() ?: return@forEach
            ReflectCache.invokeQuiet(ctrl, "addTile", cn)
            ReflectCache.invokeQuiet(ctrl, "addTile", cn, false)
            ReflectCache.invokeQuiet(ctrl, "addTile", token)
        }
        runCatching { TileService.requestListeningState(app, cn) }
    }

    private fun removeCustomQsTile(app: Application, className: String) {
        if (className.endsWith("MijiaPanelTileService")) return
        val cn = ComponentName(ProviderContract.MODULE_PACKAGE, className)
        val tokensToStrip = setOf("custom(${cn.flattenToShortString()})", "custom(${cn.flattenToString()})")
        for (key in SECURE_TILE_KEYS) {
            runCatching {
                val cur = Settings.Secure.getString(app.contentResolver, key) ?: return@runCatching
                val filtered = cur.split(',').map { it.trim() }.filter { it.isNotBlank() && it !in tokensToStrip }
                if (filtered.joinToString(",") != cur) {
                    Settings.Secure.putString(app.contentResolver, key, filtered.joinToString(","))
                }
            }
        }
        for (key in SYSTEM_TILE_KEYS) {
            runCatching {
                val cur = Settings.System.getString(app.contentResolver, key) ?: return@runCatching
                val filtered = cur.split(',').map { it.trim() }.filter { it.isNotBlank() && it !in tokensToStrip }
                if (filtered.joinToString(",") != cur) {
                    Settings.System.putString(app.contentResolver, key, filtered.joinToString(","))
                }
            }
        }
        tileControllers.forEach { ref ->
            val ctrl = ref.get() ?: return@forEach
            for (t in tokensToStrip) {
                ReflectCache.invokeQuiet(ctrl, "removeTileByUser", t)
                ReflectCache.invokeQuiet(ctrl, "removeTile", t)
            }
        }
    }

    private fun sweepUnboundTiles(app: Application) {
        proxyExecutor.execute {
            val res = HostProviderBridge.callFromSysUiWithTileWake(app, ProviderContract.METHOD_GET_UNBOUND_TILE_CLASSES, null, null)
            val classes = res?.getStringArrayList("classes") ?: return@execute
            classes.forEach { removeCustomQsTile(app, it) }
        }
    }

    fun collapseControlCenter(ctx: Context) {
        val cl = hostClassLoader ?: ctx.classLoader
        runCatching {
            val km = ctx.getSystemService(KeyguardManager::class.java)
            if (km?.isKeyguardLocked == true) {
                val pluginUtils = ReflectCache.findClassOrNull("com.oplus.deviceplugin.sdk.utils.PluginUtils", cl)
                if (pluginUtils != null) {
                    ReflectCache.invokeStaticQuiet(pluginUtils, "unlockSecurityOrCollapsePanels", ctx)
                } else {
                    ReflectCache.findClassOrNull("android.view.OplusWindowManager", cl)?.let { owm ->
                        val inst = ReflectCache.instantiateWithDefaults(owm)
                        ReflectCache.invokeQuiet(inst, "requestKeyguard", "unlockOrShowSecurity")
                    }
                }
            }
        }
        runCatching {
            val sbm = ctx.getSystemService("statusbar")
            ReflectCache.invokeQuiet(sbm, "collapsePanels")
        }
    }

    fun collapseControlCenterAndLaunchOverlay(
        ctx: Context,
        targetDid: String?,
        safetyConfirm: Boolean = false,
        hasTarget: Boolean = false,
        targetOn: Boolean = false,
    ) {
        collapseControlCenter(ctx)
        val launchIntent = Intent().apply {
            setClassName(ProviderContract.MODULE_PACKAGE, "${ProviderContract.MODULE_PACKAGE}.ui.overlay.OverlayPanelActivity")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NO_ANIMATION)
            putExtra("launched_from_qs", true)
            if (!targetDid.isNullOrBlank()) putExtra("target_did", targetDid)
            if (safetyConfirm && !targetDid.isNullOrBlank()) {
                putExtra(SafetyLockManager.EXTRA_SAFETY_CONFIRM_DID, targetDid)
                putExtra(SafetyLockManager.EXTRA_SAFETY_CONFIRM_HAS_TARGET, hasTarget)
                putExtra(SafetyLockManager.EXTRA_SAFETY_CONFIRM_TARGET_ON, targetOn)
            }
        }
        val km = ctx.getSystemService(KeyguardManager::class.java)
        val delay = if (km?.isKeyguardLocked == true) 260L else 175L
        mainHandler.postDelayed({ startActivityAsCurrentUser(ctx, launchIntent) }, delay)
    }

    private fun openDeviceSpaceFromSysUi(ctx: Context) {
        collapseControlCenter(ctx)
        val intents = listOf(
            Intent("com.oplus.mydevices.ACTION_DEVICE_CARD_HOME_ACTIVITY").setPackage("com.heytap.mydevices"),
            Intent().setClassName("com.heytap.mydevices", "com.oplus.mydevices.deviceui.devicecard.DeviceCardHomeActivity"),
            Intent("com.oplus.linker.mix.entrance"),
        )
        mainHandler.postDelayed({
            for (i in intents) {
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (startActivityAsCurrentUser(ctx, i)) return@postDelayed
            }
        }, 180L)
    }

    fun startActivityAsCurrentUser(ctx: Context, intent: Intent): Boolean {
        val opts = ActivityOptions.makeCustomAnimation(ctx, 0, 0).toBundle()
        val ok = runCatching {
            val currentUser = ReflectCache.getStaticFieldQuiet(UserHandle::class.java, "CURRENT") as? UserHandle
            if (currentUser != null) {
                val m = Context::class.java.getMethod("startActivityAsUser", Intent::class.java, Bundle::class.java, UserHandle::class.java)
                m.invoke(ctx, intent, opts, currentUser)
                true
            } else {
                false
            }
        }.getOrDefault(false)
        if (ok) return true
        return runCatching {
            ctx.startActivity(intent, opts)
            true
        }.getOrDefault(false)
    }
}
