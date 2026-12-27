package com.mijiadirect.coui.xposed.systemui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.LruCache
import android.view.View
import android.widget.ImageView
import com.mijiadirect.coui.ipc.ProviderContract
import com.mijiadirect.coui.xposed.HostProviderBridge
import com.mijiadirect.coui.xposed.ReflectCache
import com.mijiadirect.coui.xposed.XposedHookHelper
import org.json.JSONArray
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

object SystemUiDeviceSpaceHook {
    data class SnapshotDev(
        val did: String,
        val name: String,
        val model: String,
        val online: Boolean,
        val roomName: String,
        val iconUrl: String,
        val category: String,
        val powerOn: Boolean,
        val hasPower: Boolean,
        val sensorOnly: Boolean,
        val isCamera: Boolean,
        val sensorSummary: String,
    )

    private val installed = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val worker = Executors.newCachedThreadPool { r ->
        Thread(r, "MijiaSysUiSpace").apply { isDaemon = true }
    }

    @Volatile
    private var sysUiContext: Context? = null

    @Volatile
    private var enabled = false

    @Volatile
    private var prepend = true

    @Volatile
    private var customOrder: List<String> = emptyList()

    @Volatile
    private var devices: List<SnapshotDev> = emptyList()

    @Volatile
    private var lastLifecycleCheckMs = 0L

    @Volatile
    private var lastCloudSyncMs = 0L

    private val panelListeners = Collections.synchronizedMap(WeakHashMap<Any, Any>())
    private val panelListenerMethods = Collections.synchronizedMap(WeakHashMap<Any, Method>())
    private val iconCache = object : LruCache<String, Bitmap>(2 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun install(context: Context, cl: ClassLoader) {
        sysUiContext = context.applicationContext
        if (!installed.compareAndSet(false, true)) return

        val panelInfoCls = ReflectCache.findClassOrNull("com.oplus.deviceplugin.sdk.entity.PanelInfo", cl)
        val panelDeviceCls = ReflectCache.findClassOrNull("com.oplus.deviceplugin.sdk.entity.PanelDevice", cl)
        if (panelInfoCls == null || panelDeviceCls == null) {
            XposedHookHelper.logInfo("SysUiSpace", "DevicePlugin SDK classes not present in SystemUI")
            return
        }

        // Load cold-start cache immediately
        loadLocalHostCache(context)
        scheduleSnapshotSync(context, syncCloud = false)

        // 1. Presenter getter returning PanelInfo
        ReflectCache.findClassOrNull("com.oplus.deviceplugin.sdk.presenter.l", cl)?.let { presCls ->
            XposedHookHelper.hookMatchingMethods(presCls, { m ->
                !Modifier.isStatic(m.modifiers) && m.parameterCount == 0 && panelInfoCls.isAssignableFrom(m.returnType)
            }) { chain ->
                val raw = chain.proceed()
                mergePanelInfo(cl, raw)
            }
        }

        // 2. Panel listeners & IPanelLifeCycle across com.oplus.deviceplugin.sdk.ui.panel.[a-z]
        val lifecycleCls = ReflectCache.findClassOrNull("com.oplus.deviceplugin.sdk.ui.panel.IPanelLifeCycle", cl)
        val spanCls = ReflectCache.findClassOrNull("com.android.systemui.plugins.qs.SpanSizeInPlugin", cl)
        for (c in 'a'..'z') {
            val panelCls = ReflectCache.findClassOrNull("com.oplus.deviceplugin.sdk.ui.panel.$c", cl) ?: continue
            // void (PanelInfo)
            XposedHookHelper.hookMatchingMethods(panelCls, { m ->
                !Modifier.isStatic(m.modifiers) && m.returnType == Void.TYPE && m.parameterCount == 1 && m.parameterTypes[0] == panelInfoCls
            }) { chain ->
                val rawInfo = chain.args[0]
                val target = chain.thisObject
                if (target != null && rawInfo != null) {
                    panelListeners[target] = rawInfo
                    (chain.executable as? Method)?.let { panelListenerMethods[target] = it }
                }
                val merged = mergePanelInfo(cl, rawInfo)
                val newArgs = chain.args.toTypedArray()
                newArgs[0] = merged
                chain.proceed(newArgs)
            }
            if (lifecycleCls != null && lifecycleCls.isAssignableFrom(panelCls)) {
                // onResume / onCtrCenterShow
                for (name in listOf("onResume", "onCtrCenterShow")) {
                    ReflectCache.findMethod(panelCls, name)?.let { m ->
                        XposedHookHelper.hookAfter(m) { _, res ->
                            val now = SystemClock.elapsedRealtime()
                            if (now - lastLifecycleCheckMs >= 2_000L) {
                                lastLifecycleCheckMs = now
                                val ctx = sysUiContext
                                if (ctx != null) {
                                    mainHandler.postDelayed({
                                        val doCloud = enabled && SystemClock.elapsedRealtime() - lastCloudSyncMs > 15_000L
                                        if (doCloud) lastCloudSyncMs = SystemClock.elapsedRealtime()
                                        scheduleSnapshotSync(ctx, syncCloud = doCloud)
                                    }, 260L)
                                }
                            }
                            res
                        }
                    }
                }
                // 4-arg span capping (args[1] == List, args[3] == SpanSizeInPlugin)
                if (spanCls != null) {
                    XposedHookHelper.hookMatchingMethods(panelCls, { m ->
                        !Modifier.isStatic(m.modifiers) && m.parameterCount == 4 &&
                            m.parameterTypes[1] == List::class.java &&
                            m.parameterTypes[3] == spanCls
                    }) { chain ->
                        val list = chain.args[1] as? List<*>
                        val span = chain.args[3]
                        if (list != null && span != null && list.any { extractPanelDeviceId(it).startsWith(ProviderContract.VIRTUAL_ID_PREFIX) }) {
                            val colSpan = (ReflectCache.invokeQuiet(span, "getColumnSpan") as? Int)
                                ?: (ReflectCache.getFieldQuiet(span, "columnSpan") as? Int) ?: 4
                            val rowSpan = (ReflectCache.invokeQuiet(span, "getRowSpan") as? Int)
                                ?: (ReflectCache.getFieldQuiet(span, "rowSpan") as? Int) ?: 2
                            val cap = if (colSpan == 2) 1 else (rowSpan.coerceIn(1, 4) * 4 - 1).coerceIn(1, 15)
                            if (list.size > cap) {
                                val newArgs = chain.args.toTypedArray()
                                newArgs[1] = list.take(cap)
                                return@hookMatchingMethods chain.proceed(newArgs)
                            }
                        }
                        chain.proceed()
                    }
                }
            }
        }

        // 3. Card views: SquareDeviceCardView, RectangleDeviceCardView, ui.view.d
        for (viewClsName in listOf(
            "com.oplus.deviceplugin.sdk.ui.view.separatecardview.SquareDeviceCardView",
            "com.oplus.deviceplugin.sdk.ui.view.separatecardview.RectangleDeviceCardView",
            "com.oplus.deviceplugin.sdk.ui.view.d",
        )) {
            val viewCls = ReflectCache.findClassOrNull(viewClsName, cl) ?: continue
            XposedHookHelper.hookMatchingMethods(viewCls, { m ->
                !Modifier.isStatic(m.modifiers) && m.returnType == Void.TYPE && m.parameterCount == 1 && m.parameterTypes[0] == panelDeviceCls
            }) { chain ->
                val res = chain.proceed()
                val view = chain.thisObject as? View
                val devObj = chain.args[0]
                if (view != null && devObj != null) {
                    val id = extractPanelDeviceId(devObj)
                    if (id.startsWith(ProviderContract.VIRTUAL_ID_PREFIX)) {
                        val did = id.removePrefix(ProviderContract.VIRTUAL_ID_PREFIX)
                        val snap = devices.firstOrNull { it.did == did }
                        view.contentDescription = "${snap?.name ?: "米家设备"}，${when { snap?.online != true -> "离线"; !snap.hasPower -> "在线"; snap.powerOn -> "已开启"; else -> "已关闭" }}"
                        view.setOnClickListener {
                            if (SystemUiHook.isQsInEditMode) return@setOnClickListener
                            val ctx = sysUiContext ?: view.context
                            if (snap == null || !snap.online || !snap.hasPower || snap.isCamera || snap.sensorOnly) {
                                SystemUiHook.collapseControlCenterAndLaunchOverlay(ctx, did)
                            } else {
                                toggleDeviceFromSysUi(ctx, did)
                            }
                        }
                        view.setOnLongClickListener {
                            if (SystemUiHook.isQsInEditMode) return@setOnLongClickListener false
                            val ctx = sysUiContext ?: view.context
                            SystemUiHook.collapseControlCenterAndLaunchOverlay(ctx, did)
                            true
                        }
                    }
                }
                res
            }
        }

        // 4. Custom Mijia device icons on ViewExtKt.bindDeviceIcon*
        ReflectCache.findClassOrNull("com.oplus.deviceplugin.sdk.utils.ViewExtKt", cl)?.let { extCls ->
            XposedHookHelper.hookMatchingMethods(extCls, { m ->
                Modifier.isStatic(m.modifiers) && m.name.startsWith("bindDeviceIcon") &&
                    m.parameterCount >= 2 && m.parameterTypes[1] == panelDeviceCls
            }) { chain ->
                val res = chain.proceed()
                val container = chain.args[0] as? View
                val devObj = chain.args[1]
                val id = extractPanelDeviceId(devObj)
                if (container != null && id.startsWith(ProviderContract.VIRTUAL_ID_PREFIX)) {
                    val did = id.removePrefix(ProviderContract.VIRTUAL_ID_PREFIX)
                    val snap = devices.firstOrNull { it.did == did }
                    if (snap != null && snap.iconUrl.isNotBlank()) {
                        applyCustomIcon(container, snap.iconUrl)
                    }
                }
                res
            }
        }

        XposedHookHelper.logInfo("SysUiSpace", "Installed SystemUI DeviceSpace hooks successfully")
    }

    // A single preference change can arrive as both a broadcast and a content notification.
    private var cloudRequested = false
    private val syncSnapshot = Runnable {
        val context = sysUiContext ?: return@Runnable
        val syncCloud = cloudRequested
        cloudRequested = false
        worker.execute {
            val bundle = HostProviderBridge.callFromSysUiWithTileWake(
                context,
                ProviderContract.METHOD_GET_DEVICESPACE_SNAPSHOT,
                null,
                Bundle().apply { putBoolean("sync", syncCloud) },
            ) ?: return@execute
            if (!bundle.getBoolean("ok", false)) return@execute
            enabled = bundle.getBoolean("sysUiSpaceEnabled", true)
            prepend = bundle.getBoolean("prepend", true)
            customOrder = parseStringArray(bundle.getString("customOrderJson"))
            devices = parseDevicesArray(bundle.getString("devicesJson"))
            saveLocalHostCache(context, bundle)
            mainHandler.post { dispatchPanelRefresh() }
        }
    }

    fun scheduleSnapshotSync(context: Context, syncCloud: Boolean) {
        mainHandler.post {
            if (sysUiContext == null) sysUiContext = context.applicationContext
            cloudRequested = cloudRequested || syncCloud
            if (!mainHandler.hasCallbacks(syncSnapshot)) mainHandler.postDelayed(syncSnapshot, 120L)
        }
    }

    private fun toggleDeviceFromSysUi(ctx: Context, did: String) {
        worker.execute {
            val resp = HostProviderBridge.callFromSysUiWithTileWake(
                ctx,
                ProviderContract.METHOD_TOGGLE_DEVICE,
                did,
                Bundle().apply { putString("did", did) },
            )
            if (resp?.getBoolean("ok", false) == true) {
                val newOn = resp.getBoolean("newOn", false)
                devices = devices.map { if (it.did == did) it.copy(powerOn = newOn) else it }
                mainHandler.post { dispatchPanelRefresh() }
            }
        }
    }

    private fun dispatchPanelRefresh() {
        val entries = synchronized(panelListeners) { panelListeners.entries.map { it.key to it.value } }
        for ((listener, rawInfo) in entries) {
            val method = panelListenerMethods[listener] ?: continue
            runCatching { method.invoke(listener, rawInfo) }
        }
    }

    private fun mergePanelInfo(cl: ClassLoader, rawPanelInfo: Any?): Any? {
        if (rawPanelInfo == null || !enabled || devices.isEmpty()) return rawPanelInfo
        val panelState = ReflectCache.getFieldQuiet(rawPanelInfo, "panelState")
            ?: ReflectCache.invokeQuiet(rawPanelInfo, "getPanelState")
        if (panelState?.toString()?.equals("PRIVACY", true) == true) return rawPanelInfo

        val existingList = (ReflectCache.getFieldQuiet(rawPanelInfo, "deviceList") as? List<*>)
            ?: (ReflectCache.invokeQuiet(rawPanelInfo, "getDeviceList") as? List<*>)
            ?: emptyList<Any>()
        val nativeDevices = existingList.filterNotNull().filter { !extractPanelDeviceId(it).startsWith(ProviderContract.VIRTUAL_ID_PREFIX) }
        val virtualDevices = devices.mapNotNull { buildPanelDevice(cl, it) }
        if (virtualDevices.isEmpty()) return rawPanelInfo

        val combined = orderDualLists(nativeDevices, virtualDevices, customOrder, prepend)
            .sortedBy { obj ->
                val state = (ReflectCache.invokeQuiet(obj, "getDeviceState") as? Int)
                    ?: (ReflectCache.getFieldQuiet(obj, "deviceState") as? Int) ?: 1
                if (state == 3) 1 else 0 // online first
            }

        ReflectCache.setFieldQuiet(rawPanelInfo, "deviceList", combined)
        val stateCls = ReflectCache.findClassOrNull("com.oplus.deviceplugin.sdk.entity.PanelState", cl)
        ReflectCache.findEnumConstant(stateCls, if (combined.isNotEmpty()) "DEVICE_LIST" else "ADD_DEVICE")?.let {
            ReflectCache.setFieldQuiet(rawPanelInfo, "panelState", it)
        }
        return rawPanelInfo
    }

    /**
     * Supports BOTH ColorOS 16 (13-arg) and ColorOS 17 (21-arg) PanelDevice constructors automatically.
     */
    private fun buildPanelDevice(cl: ClassLoader, d: SnapshotDev): Any? {
        val devCls = ReflectCache.findClassOrNull("com.oplus.deviceplugin.sdk.entity.PanelDevice", cl) ?: return null
        val inst = ReflectCache.instantiateWithDefaults(devCls) ?: return null

        val mainStatus = when {
            !d.online -> "设备离线"
            d.sensorOnly -> d.sensorSummary.ifBlank { "在线监测" }
            !d.hasPower -> "在线就绪"
            d.isCamera -> if (d.powerOn) "监控中" else "已休眠"
            d.sensorSummary.isNotBlank() -> d.sensorSummary
            d.powerOn -> "已开启"
            else -> "已关闭"
        }
        val subStatus = "米家 · ${d.roomName.ifBlank { "直连" }}"
        val deviceState = when {
            !d.online -> 3
            !d.hasPower || d.sensorOnly || d.powerOn -> 1
            else -> 2
        }

        ReflectCache.setFieldQuiet(inst, "id", ProviderContract.VIRTUAL_ID_PREFIX + d.did)
        ReflectCache.setFieldQuiet(inst, "deviceId", ProviderContract.VIRTUAL_ID_PREFIX + d.did)
        ReflectCache.setFieldQuiet(inst, "name", d.name)
        ReflectCache.setFieldQuiet(inst, "deviceName", d.name)
        ReflectCache.setFieldQuiet(inst, "modelId", d.model)
        ReflectCache.setFieldQuiet(inst, "deviceState", deviceState)

        // DeviceStatus(mainStatus, subStatus, errorCode)
        ReflectCache.findClassOrNull("com.oplus.deviceplugin.sdk.entity.DeviceStatus", cl)?.let { stCls ->
            val stObj = ReflectCache.instantiateWithDefaults(stCls)
            if (stObj != null) {
                ReflectCache.setFieldQuiet(stObj, "mainText", mainStatus)
                ReflectCache.setFieldQuiet(stObj, "subText", subStatus)
                ReflectCache.setFieldQuiet(stObj, "mainTitle", mainStatus)
                ReflectCache.setFieldQuiet(stObj, "subTitle", subStatus)
                if (!d.online) ReflectCache.setFieldQuiet(stObj, "errorCode", 2)
                ReflectCache.setFieldQuiet(inst, "deviceStatus", stObj)
                ReflectCache.setFieldQuiet(inst, "status", stObj)
            }
        }
        ReflectCache.findClassOrNull("com.oplus.deviceplugin.sdk.entity.DeviceItemType", cl)?.let { cls ->
            ReflectCache.findEnumConstant(cls, "SINGLE")?.let { ReflectCache.setFieldQuiet(inst, "itemType", it) }
        }
        ReflectCache.findClassOrNull("com.oplus.deviceplugin.sdk.entity.ConnectState", cl)?.let { cls ->
            ReflectCache.findEnumConstant(cls, if (d.online) "ON_LINE" else "OFF_LINE")?.let {
                ReflectCache.setFieldQuiet(inst, "connectState", it)
            }
        }
        ReflectCache.findClassOrNull("com.oplus.deviceplugin.sdk.entity.SynergyCoordinationState", cl)?.let { cls ->
            ReflectCache.findEnumConstant(cls, "DEFAULT")?.let {
                ReflectCache.setFieldQuiet(inst, "synergyState", it)
            }
        }
        return inst
    }

    private fun extractPanelDeviceId(obj: Any?): String {
        if (obj == null) return ""
        return (ReflectCache.invokeQuiet(obj, "getId") as? String)
            ?: (ReflectCache.getFieldQuiet(obj, "id") as? String)
            ?: (ReflectCache.getFieldQuiet(obj, "deviceId") as? String)
            ?: ""
    }

    private fun orderDualLists(
        nativeList: List<Any>,
        virtualList: List<Any>,
        order: List<String>,
        prependVirtual: Boolean,
    ): List<Any> {
        val defaultMerged = if (prependVirtual) virtualList + nativeList else nativeList + virtualList
        if (order.isEmpty()) return defaultMerged
        val indexMap = order.withIndex().associate { it.value to it.index }
        return defaultMerged.sortedBy { obj -> indexMap[extractPanelDeviceId(obj)] ?: Int.MAX_VALUE }
    }

    private fun applyCustomIcon(container: View, iconUrl: String) {
        val cached = iconCache.get(iconUrl)
        if (cached != null) {
            findFirstImageView(container)?.setImageDrawable(BitmapDrawable(container.resources, cached))
            return
        }
        val ctx = sysUiContext ?: return
        worker.execute {
            val resp = HostProviderBridge.callFromSysUiWithTileWake(
                ctx,
                ProviderContract.METHOD_GET_DEVICE_ICON,
                iconUrl,
                Bundle().apply { putString("url", iconUrl) },
            )
            val png = resp?.getByteArray("png") ?: return@execute
            val bmp = BitmapFactory.decodeByteArray(png, 0, png.size) ?: return@execute
            iconCache.put(iconUrl, bmp)
            mainHandler.post {
                findFirstImageView(container)?.setImageDrawable(BitmapDrawable(container.resources, bmp))
            }
        }
    }

    private fun findFirstImageView(view: View): ImageView? {
        if (view is ImageView) return view
        if (view is android.view.ViewGroup) {
            for (i in 0 until view.childCount) {
                findFirstImageView(view.getChildAt(i))?.let { return it }
            }
        }
        return null
    }

    private fun saveLocalHostCache(ctx: Context, b: Bundle) {
        runCatching {
            ctx.getSharedPreferences("mijia_direct_host_snapshot_v1", Context.MODE_PRIVATE).edit()
                .putBoolean("has_cache", true)
                .putBoolean("sysUiSpaceEnabled", b.getBoolean("sysUiSpaceEnabled", true))
                .putBoolean("prepend", b.getBoolean("prepend", true))
                .putString("customOrderJson", b.getString("customOrderJson", "[]"))
                .putString("devicesJson", b.getString("devicesJson", "[]"))
                .apply()
        }
    }

    private fun loadLocalHostCache(ctx: Context) {
        runCatching {
            val p = ctx.getSharedPreferences("mijia_direct_host_snapshot_v1", Context.MODE_PRIVATE)
            if (!p.getBoolean("has_cache", false)) return
            enabled = p.getBoolean("sysUiSpaceEnabled", true)
            prepend = p.getBoolean("prepend", true)
            customOrder = parseStringArray(p.getString("customOrderJson", "[]"))
            devices = parseDevicesArray(p.getString("devicesJson", "[]"))
        }
    }

    private fun parseStringArray(raw: String?): List<String> = runCatching {
        val arr = JSONArray(raw ?: "[]")
        List(arr.length()) { arr.optString(it) }.filter { it.isNotBlank() }
    }.getOrDefault(emptyList())

    private fun parseDevicesArray(raw: String?): List<SnapshotDev> = runCatching {
        val arr = JSONArray(raw ?: "[]")
        List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            SnapshotDev(
                did = o.optString("did"),
                name = o.optString("name"),
                model = o.optString("model"),
                online = o.optBoolean("online", false),
                roomName = o.optString("roomName"),
                iconUrl = o.optString("icon"),
                category = o.optString("category"),
                powerOn = o.optBoolean("powerOn", false),
                hasPower = o.optBoolean("hasPowerSwitch", false),
                sensorOnly = o.optBoolean("sensorOnly", false),
                isCamera = o.optBoolean("isCamera", false),
                sensorSummary = o.optString("sensorSummary"),
            )
        }
    }.getOrDefault(emptyList())
}
