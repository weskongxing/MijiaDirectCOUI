package com.mijiadirect.coui.xposed.mydevices

import android.app.Activity
import android.app.Dialog
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.database.ContentObserver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.Editable
import android.text.TextWatcher
import android.util.LruCache
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.Window
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.mijiadirect.coui.ipc.ProviderContract
import com.mijiadirect.coui.xposed.HostProviderBridge
import com.mijiadirect.coui.xposed.ReflectCache
import com.mijiadirect.coui.xposed.XposedHookHelper
import org.json.JSONArray
import org.json.JSONObject
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.Collections
import java.util.Locale
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import com.mijiadirect.coui.core.idleWorkers
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.hypot
import kotlin.math.roundToInt

object MyDevicesHook {
    private const val PREFIX = ProviderContract.VIRTUAL_ID_PREFIX
    private val DEVICE_COUNT_REGEX = Regex("^\\s*(\\d+)([\\s\\u00A0]*(?:个|台|款)[\\s\\u00A0]*设备|[\\s\\u00A0]*设备|[\\s\\u00A0]+devices?)\\s*$", RegexOption.IGNORE_CASE)

    private val installed = AtomicBoolean(false)
    private val observerRegistered = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val worker = Executors.newCachedThreadPool { r ->
        Thread(r, "MijiaMyDevWorker").apply { isDaemon = true }
    }

    private val propertyWrites = com.mijiadirect.coui.core.spec.PanelWrites(worker)

    private data class HostDev(
        val did: String,
        val name: String,
        val model: String,
        val urn: String,
        val online: Boolean,
        val roomName: String,
        val iconUrl: String,
        val category: String,
        val powerOn: Boolean,
        val hasPowerSwitch: Boolean,
        val sensorOnly: Boolean,
        val isCamera: Boolean,
        val sensorSummary: String,
    )

    @Volatile
    private var myDevicesEnabled = true

    @Volatile
    private var prepend = true

    @Volatile
    private var customOrder: List<String> = emptyList()

    @Volatile
    private var hostDevices: List<HostDev> = emptyList()

    @Volatile
    private var activeHomeActivityRef: WeakReference<Activity>? = null

    @Volatile
    private var homeRebindingInternal = false

    @Volatile
    private var lastHomeDragMoveMs = 0L

    @Volatile
    private var displayedTotalCount = -1

    private val savedOriginalCards = Collections.synchronizedMap(WeakHashMap<Activity, List<Any>>())
    private val savedListUpdaterMethod = Collections.synchronizedMap(WeakHashMap<Activity, Method>())
    private val savedOriginalEmpty = Collections.synchronizedMap(WeakHashMap<Activity, Boolean>())
    private val savedOriginalNoNet = Collections.synchronizedMap(WeakHashMap<Activity, Boolean>())
    private val boundOuterCardDids = Collections.synchronizedMap(WeakHashMap<View, String>())
    private val boundCardImageViews = Collections.synchronizedMap(WeakHashMap<ImageView, String>())
    private val hookedInnerCardClasses = ConcurrentHashMap.newKeySet<String>()
    private val hookedToolbarClasses = ConcurrentHashMap.newKeySet<String>()
    private val busyDids = ConcurrentHashMap.newKeySet<String>()
    private val iconLoadingUrls = ConcurrentHashMap.newKeySet<String>()
    private val iconCache = object : LruCache<String, Bitmap>(4 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    private var persistOrderRunnable: Runnable? = null

    fun install(cl: ClassLoader) {
        if (!installed.compareAndSet(false, true)) return

        val homeActCls = ReflectCache.findClassOrNull("com.oplus.mydevices.deviceui.devicecard.DeviceCardHomeActivity", cl)
        val homeCardViewCls = ReflectCache.findClassOrNull("com.oplus.mydevices.deviceui.devicecard.view.homecard.HomeCardView", cl)
        val quickCardCls = ReflectCache.findClassOrNull("com.oplus.mydevices.domain.entities.cards.QuickCardDeviceData", cl)
            ?: ReflectCache.findClassOrNull("com.oplus.mydevices.domain.entities.device.QuickCardDeviceData", cl)

        if (homeActCls == null || homeCardViewCls == null) {
            XposedHookHelper.logInfo("MyDevicesHook", "Target MyDevices classes not found; skipping")
            return
        }

        // 1. DeviceCardHomeActivity list updater: non-static void (List, boolean, boolean)
        XposedHookHelper.hookMatchingMethods(homeActCls, { m ->
            !Modifier.isStatic(m.modifiers) &&
                m.returnType == Void.TYPE &&
                m.parameterCount == 3 &&
                List::class.java.isAssignableFrom(m.parameterTypes[0]) &&
                m.parameterTypes[1] == Boolean::class.javaPrimitiveType &&
                m.parameterTypes[2] == Boolean::class.javaPrimitiveType
        }) { chain ->
            val act = chain.thisObject as? Activity
            val origList = (chain.args[0] as? List<*>)?.filterNotNull().orEmpty()
            val isEmptyArg = chain.args[1] as? Boolean ?: false
            val noNetArg = chain.args[2] as? Boolean ?: false
            if (act != null) {
                activeHomeActivityRef = WeakReference(act)
                ensureObserver(act)
                loadLocalCacheIfNeeded(act)
                if (!homeRebindingInternal) {
                    refreshSnapshotAsync(act, syncCloud = false)
                    val nativeOnly = origList.filter { !extractQuickCardId(it).startsWith(PREFIX) }
                    savedOriginalCards[act] = nativeOnly
                    savedOriginalEmpty[act] = isEmptyArg
                    savedOriginalNoNet[act] = noNetArg
                    (chain.executable as? Method)?.let { savedListUpdaterMethod[act] = it }
                }
                val nativeCards = savedOriginalCards[act] ?: origList.filter { !extractQuickCardId(it).startsWith(PREFIX) }
                if (myDevicesEnabled && hostDevices.isNotEmpty() && quickCardCls != null) {
                    val virtualCards = hostDevices.mapNotNull { buildQuickCardData(cl, quickCardCls, it) }
                    val merged = orderDualLists(nativeCards, virtualCards)
                    displayedTotalCount = merged.size
                    val newArgs = chain.args.toTypedArray()
                    newArgs[0] = merged
                    newArgs[1] = false
                    val result = chain.proceed(newArgs)
                    mainHandler.post { syncHeaderDeviceCount(act, merged.size) }
                    return@hookMatchingMethods result
                }
                displayedTotalCount = nativeCards.size
                if (homeRebindingInternal) mainHandler.post { syncHeaderDeviceCount(act, nativeCards.size) }
            }
            chain.proceed()
        }

        // 2. Drag-and-drop reorder callback: non-static void (QuickCardDeviceData, List)
        if (quickCardCls != null) {
            XposedHookHelper.hookMatchingMethods(homeActCls, { m ->
                !Modifier.isStatic(m.modifiers) &&
                    m.returnType == Void.TYPE &&
                    m.parameterCount == 2 &&
                    m.parameterTypes[0] == quickCardCls &&
                    List::class.java.isAssignableFrom(m.parameterTypes[1])
            }) { chain ->
                lastHomeDragMoveMs = SystemClock.elapsedRealtime()
                val dragged = chain.args[0]
                val fullOrder = (chain.args[1] as? List<*>)?.mapNotNull { it?.toString() }.orEmpty()
                if (fullOrder.any { it.startsWith(PREFIX) }) {
                    customOrder = fullOrder
                    schedulePersistOrder(chain.thisObject as? Activity, fullOrder)
                    val nativeOnlyOrder = fullOrder.filter { !it.startsWith(PREFIX) }
                    if (extractQuickCardId(dragged).startsWith(PREFIX)) {
                        return@hookMatchingMethods null
                    }
                    val newArgs = chain.args.toTypedArray()
                    newArgs[1] = nativeOnlyOrder
                    return@hookMatchingMethods chain.proceed(newArgs)
                }
                chain.proceed()
            }
        }

        // 3. onNewIntent & onPostResume
        ReflectCache.findDeclaringClass(homeActCls, "onNewIntent", Intent::class.java)?.let { decl ->
            ReflectCache.findMethod(decl, "onNewIntent", Intent::class.java)?.let { m ->
                XposedHookHelper.hookAfter(m) { chain, res ->
                    val act = chain.thisObject as? Activity
                    val intent = chain.args[0] as? Intent
                    if (act != null && intent != null) {
                        act.intent = intent
                        consumePendingOpenSheet(act, cl)
                    }
                    res
                }
            }
        }
        ReflectCache.findDeclaringClass(homeActCls, "onPostResume")?.let { decl ->
            ReflectCache.findMethod(decl, "onPostResume")?.let { m ->
                XposedHookHelper.hookAfter(m) { chain, res ->
                    val act = chain.thisObject as? Activity
                    if (act != null && homeActCls.isInstance(act)) {
                        activeHomeActivityRef = WeakReference(act)
                        ensureObserver(act)
                        refreshSnapshotAsync(act, syncCloud = true)
                        mainHandler.postDelayed({ consumePendingOpenSheet(act, cl) }, 80L)
                    }
                    res
                }
            }
        }

        // 4. HomeCardView bind & touch interception
        installHomeCardViewHooks(cl, homeCardViewCls, quickCardCls)

        // 5. Known inner card binders (aa.Wh, aa.un, aa.vn)
        if (quickCardCls != null) {
            for (innerName in listOf("aa.Wh", "aa.un", "aa.vn")) {
                ReflectCache.findClassOrNull(innerName, cl)?.let { hookInnerCardClass(cl, it, quickCardCls) }
            }
        }

        XposedHookHelper.logInfo("MyDevicesHook", "Installed MyDevices hooks cleanly (libxposed API 102)")
    }

    private fun resolveCastStatusClass(cl: ClassLoader): Class<*>? =
        ReflectCache.findClassOrNull("com.oplus.mydevices.domain.entities.cards.CastStatus", cl)
            ?: ReflectCache.findClassOrNull("com.oplus.mydevices.quickapp.homecard.view.CastStatus", cl)
            ?: ReflectCache.findClassOrNull("com.oplus.mydevices.domain.entities.CastStatus", cl)

    private fun installHomeCardViewHooks(cl: ClassLoader, cardCls: Class<*>, quickCardCls: Class<*>?) {
        val indicatorCls = ReflectCache.findClassOrNull("com.oplus.mydevices.quickapp.homecard.view.IndicatorButtonView", cl)
        val castStatusCls = resolveCastStatusClass(cl)

        // Card bind: non-static void (QuickCardDeviceData), prefer "u"
        if (quickCardCls != null) {
            val bindMethods = cardCls.declaredMethods.filter { m ->
                !Modifier.isStatic(m.modifiers) && m.returnType == Void.TYPE && m.parameterCount == 1 && m.parameterTypes[0] == quickCardCls
            }
            val targetBind = bindMethods.firstOrNull { it.name == "u" } ?: bindMethods.firstOrNull()
            if (targetBind != null) {
                XposedHookHelper.hookAfter(targetBind) { chain, res ->
                    val view = chain.thisObject as? View
                    val dataObj = chain.args[0]
                    if (view != null) {
                        val id = extractQuickCardId(dataObj)
                        if (id.startsWith(PREFIX)) {
                            val did = id.removePrefix(PREFIX)
                            boundOuterCardDids[view] = did
                            val dev = hostDevices.firstOrNull { it.did == did }
                            view.contentDescription = "${dev?.name ?: "米家设备"}，点击快捷控制，长按拖动排序"
                            hookDynamicChildCardClasses(cl, view, quickCardCls)
                            bindInnerPowerButton(view, dev, indicatorCls, castStatusCls)
                            bindCardImage(view, dev, indicatorCls)
                        } else {
                            boundOuterCardDids.remove(view)
                            findMainImageView(view, indicatorCls)?.let { boundCardImageViews.remove(it) }
                        }
                    }
                    res
                }
            }
        }

        // Touch tracking for inner power button & card tap
        val touchStateMap = Collections.synchronizedMap(WeakHashMap<View, TouchState>())
        ReflectCache.findDeclaringClass(cardCls, "dispatchTouchEvent", MotionEvent::class.java)?.let { decl ->
            ReflectCache.findMethod(decl, "dispatchTouchEvent", MotionEvent::class.java)?.let { m ->
                XposedHookHelper.hook(m) { chain ->
                    val view = chain.thisObject as? View
                    val ev = chain.args[0] as? MotionEvent
                    val did = view?.let { boundOuterCardDids[it] }
                    if (view == null || ev == null || did == null) return@hook chain.proceed()

                    val st = touchStateMap.getOrPut(view) { TouchState() }
                    when (ev.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            st.downX = ev.rawX
                            st.downY = ev.rawY
                            st.downAtMs = SystemClock.uptimeMillis()
                            st.moved = false
                            st.hitPowerBtn = findHitPowerButton(view, ev.rawX, ev.rawY, indicatorCls)
                            if (st.hitPowerBtn != null) {
                                return@hook true
                            }
                        }
                        MotionEvent.ACTION_MOVE -> {
                            val slop = dp(view.context, 18).toFloat()
                            if (hypot((ev.rawX - st.downX).toDouble(), (ev.rawY - st.downY).toDouble()) > slop) {
                                st.moved = true
                            }
                            if (st.hitPowerBtn != null) return@hook true
                        }
                        MotionEvent.ACTION_UP -> {
                            val powerBtn = st.hitPowerBtn
                            st.hitPowerBtn = null
                            if (powerBtn != null) {
                                if (!st.moved) {
                                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                    toggleDeviceFromMyDevices(view.context, did)
                                }
                                return@hook true
                            }
                            val pressMs = SystemClock.uptimeMillis() - st.downAtMs
                            val longTimeout = maxOf(380L, ViewConfiguration.getLongPressTimeout().toLong())
                            if (!st.moved && pressMs < longTimeout && SystemClock.elapsedRealtime() - lastHomeDragMoveMs > 350L) {
                                val cancelEv = MotionEvent.obtain(ev).apply { action = MotionEvent.ACTION_CANCEL }
                                val newArgs = chain.args.toTypedArray()
                                newArgs[0] = cancelEv
                                try {
                                    chain.proceed(newArgs)
                                } finally {
                                    cancelEv.recycle()
                                }
                                view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                                val act = activeHomeActivityRef?.get()
                                if (act != null && !act.isFinishing && !act.isDestroyed) {
                                    openQuickControlBottomSheet(act, cl, did)
                                } else {
                                    Toast.makeText(view.context, "页面已失效，请重新打开设备空间", Toast.LENGTH_SHORT).show()
                                }
                                return@hook true
                            }
                        }
                        MotionEvent.ACTION_CANCEL -> st.hitPowerBtn = null
                    }
                    chain.proceed()
                }
            }
        }
    }

    private class TouchState {
        var downX = 0f
        var downY = 0f
        var downAtMs = 0L
        var moved = false
        var hitPowerBtn: View? = null
    }

    private fun hookDynamicChildCardClasses(cl: ClassLoader, root: View, quickCardCls: Class<*>) {
        if (root !is ViewGroup) return
        for (i in 0 until root.childCount) {
            val child = root.getChildAt(i)
            if (child is ViewGroup) {
                val name = child.javaClass.name
                if (!name.startsWith("android.") && !name.startsWith("androidx.")) {
                    hookInnerCardClass(cl, child.javaClass, quickCardCls)
                }
            }
        }
    }

    private fun hookInnerCardClass(cl: ClassLoader, innerCls: Class<*>, quickCardCls: Class<*>) {
        if (!hookedInnerCardClasses.add(innerCls.name)) return
        val indicatorCls = ReflectCache.findClassOrNull("com.oplus.mydevices.quickapp.homecard.view.IndicatorButtonView", cl)
        val castStatusCls = resolveCastStatusClass(cl)
        XposedHookHelper.hookMatchingMethods(innerCls, { m ->
            Modifier.isPublic(m.modifiers) && !Modifier.isStatic(m.modifiers) &&
                m.returnType == Void.TYPE && m.parameterCount == 1 && m.parameterTypes[0] == quickCardCls
        }) { chain ->
            val res = chain.proceed()
            val v = chain.thisObject as? View
            val id = extractQuickCardId(chain.args[0])
            if (v != null && id.startsWith(PREFIX)) {
                val dev = hostDevices.firstOrNull { it.did == id.removePrefix(PREFIX) }
                bindInnerPowerButton(v, dev, indicatorCls, castStatusCls)
                bindCardImage(v, dev, indicatorCls)
            }
            res
        }
    }

    private fun bindInnerPowerButton(root: View, dev: HostDev?, indicatorCls: Class<*>?, castStatusCls: Class<*>?) {
        if (dev == null || indicatorCls == null) return
        val btn = findViewByClass(root, indicatorCls) ?: return
        if (!dev.online || dev.sensorOnly || !dev.hasPowerSwitch) {
            btn.visibility = View.GONE
            btn.setOnClickListener(null)
            return
        }
        btn.visibility = View.VISIBLE
        val busy = dev.did in busyDids
        val statusName = when {
            !dev.online -> "DISABLED"
            busy -> if (dev.powerOn) "CLOSING" else "OPENING"
            dev.powerOn -> "ON"
            else -> "OFF"
        }
        val castEnum = ReflectCache.findEnumConstant(castStatusCls, statusName, "OFF")
        if (castEnum != null) {
            runCatching {
                val m = indicatorCls.getDeclaredMethod("k", castStatusCls, Boolean::class.javaPrimitiveType)
                m.isAccessible = true
                m.invoke(btn, castEnum, dev.online && !busy)
            }
        }
        btn.isEnabled = dev.online && !busy
        btn.isClickable = dev.online && !busy
        btn.contentDescription = dev.name + if (dev.powerOn) "，关闭电源" else "，开启电源"
        btn.setOnClickListener { toggleDeviceFromMyDevices(btn.context, dev.did) }
    }

    private fun bindCardImage(root: View, dev: HostDev?, indicatorCls: Class<*>?) {
        if (dev == null) return
        val iv = findMainImageView(root, indicatorCls) ?: return
        iv.visibility = View.VISIBLE
        iv.scaleType = ImageView.ScaleType.FIT_CENTER
        iv.alpha = if (dev.online) 1f else 0.55f
        val url = dev.iconUrl
        if (url.isBlank()) { boundCardImageViews.remove(iv); return }
        boundCardImageViews[iv] = url
        iconCache.get(url)?.let { bmp ->
            if (!bmp.isRecycled) {
                iv.setImageDrawable(BitmapDrawable(iv.resources, bmp))
                iv.post {
                    if (boundCardImageViews[iv] == url && !bmp.isRecycled) {
                        iv.setImageDrawable(BitmapDrawable(iv.resources, bmp))
                    }
                }
                return
            }
        }
        if (!iconLoadingUrls.add(url)) return
        val ctx = root.context.applicationContext
        worker.execute {
            try {
                val resp = HostProviderBridge.callProvider(
                    ctx,
                    ProviderContract.METHOD_GET_DEVICE_ICON,
                    url,
                    Bundle().apply { putString("url", url) },
                )
                val png = resp?.getByteArray("png") ?: return@execute
                val bmp = BitmapFactory.decodeByteArray(png, 0, png.size) ?: return@execute
                iconCache.put(url, bmp)
                mainHandler.post {
                    refreshBoundCardImagesInPlace()
                    mainHandler.removeCallbacks(refreshIcons)
                    mainHandler.postDelayed(refreshIcons, 600L)
                }
            } finally {
                iconLoadingUrls.remove(url)
            }
        }
    }

    private fun refreshBoundCardImagesInPlace() {
        val snapshot = synchronized(boundCardImageViews) { HashMap(boundCardImageViews) }
        for ((iv, url) in snapshot) {
            val bmp = iconCache.get(url) ?: continue
            if (!bmp.isRecycled) {
                iv.setImageDrawable(BitmapDrawable(iv.resources, bmp))
                iv.invalidate()
            }
        }
    }

    private fun findHitPowerButton(root: View, rawX: Float, rawY: Float, indicatorCls: Class<*>?): View? {
        if (indicatorCls == null) return null
        val btn = findViewByClass(root, indicatorCls) ?: return null
        if (btn.visibility != View.VISIBLE || !btn.isEnabled) return null
        val loc = IntArray(2)
        btn.getLocationOnScreen(loc)
        val rect = Rect(loc[0] - 12, loc[1] - 12, loc[0] + btn.width + 12, loc[1] + btn.height + 12)
        return if (rect.contains(rawX.toInt(), rawY.toInt())) btn else null
    }

    private fun findViewByClass(root: View, target: Class<*>): View? {
        if (target.isInstance(root)) return root
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                findViewByClass(root.getChildAt(i), target)?.let { return it }
            }
        }
        return null
    }

    private fun findMainImageView(root: View, excludeCls: Class<*>?): ImageView? {
        runCatching {
            val id = root.resources.getIdentifier("mainImage", "id", root.context.packageName)
            if (id != 0) {
                (root.findViewById<View>(id) as? ImageView)?.let { return it }
            }
        }
        return findFirstProductImageView(root, excludeCls)
    }

    private fun findFirstProductImageView(root: View, excludeCls: Class<*>?): ImageView? {
        if (excludeCls != null && excludeCls.isInstance(root)) return null
        if (root is ImageView) {
            val resName = runCatching {
                if (root.id != View.NO_ID) root.resources.getResourceEntryName(root.id) else ""
            }.getOrDefault("")
            if (resName == "mainImage") return root
            if (!resName.contains("status", true) && !resName.contains("battery", true) && !resName.contains("indicator", true)) {
                return root
            }
        }
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                findFirstProductImageView(root.getChildAt(i), excludeCls)?.let { return it }
            }
        }
        return null
    }

    private fun buildQuickCardData(cl: ClassLoader, quickCardCls: Class<*>, d: HostDev): Any? {
        val inst = ReflectCache.instantiateWithDefaults(quickCardCls) ?: return null
        val busy = d.did in busyDids
        val hasSummary = d.online && !busy && d.sensorSummary.isNotBlank()
        val mainText: String
        val subText: String
        when {
            busy -> {
                mainText = "正在执行…"
                subText = d.roomName.ifBlank { "米家" }
            }
            !d.online -> {
                mainText = "设备离线"
                subText = if (d.roomName.isNotBlank()) "米家 · ${d.roomName}" else "米家"
            }
            hasSummary && (d.sensorOnly || !d.hasPowerSwitch) -> {
                mainText = d.sensorSummary
                subText = d.roomName.ifBlank { "米家" }
            }
            hasSummary -> {
                mainText = d.sensorSummary
                val st = if (d.powerOn) "已开" else "已关"
                subText = if (d.roomName.isNotBlank()) "$st · ${d.roomName}" else st
            }
            d.sensorOnly -> {
                mainText = "在线监测"
                subText = d.roomName.ifBlank { "米家" }
            }
            !d.hasPowerSwitch -> {
                mainText = "在线就绪"
                subText = if (d.roomName.isNotBlank()) "米家 · ${d.roomName}" else "米家"
            }
            else -> {
                mainText = if (d.powerOn) "已开启" else "已关闭"
                subText = if (d.roomName.isNotBlank()) "米家 · ${d.roomName}" else "米家直连"
            }
        }

        val connectState = when {
            !d.online -> "OFF_LINE"
            d.sensorOnly || !d.hasPowerSwitch || d.powerOn -> "CONNECTED"
            else -> "DISCONNECTED"
        }

        ReflectCache.setFieldQuiet(inst, "id", PREFIX + d.did)
        ReflectCache.setFieldQuiet(inst, "name", d.name)
        ReflectCache.setFieldQuiet(inst, "modelId", d.model)
        ReflectCache.setFieldQuiet(inst, "packageName", ProviderContract.MODULE_PACKAGE)
        ReflectCache.setFieldQuiet(inst, "icon", "")
        ReflectCache.setFieldQuiet(inst, "originalIconUri", "")
        ReflectCache.setFieldQuiet(inst, "shortcuts", emptyList<Any>())
        ReflectCache.setFieldQuiet(inst, "connectState", connectState)
        ReflectCache.setFieldQuiet(inst, "isShowSubTitle", true)
        ReflectCache.setFieldQuiet(inst, "isConnected", d.online && (d.sensorOnly || !d.hasPowerSwitch || d.powerOn))
        ReflectCache.setFieldQuiet(inst, "isShowBattery", false)
        ReflectCache.setFieldQuiet(inst, "isAnyBattery", false)
        ReflectCache.setFieldQuiet(inst, "isSupportMutiBattery", false)
        ReflectCache.setFieldQuiet(inst, "mutiBatteryType", "")
        ReflectCache.setFieldQuiet(inst, "abnormalText", "")
        ReflectCache.setFieldQuiet(inst, "color", "")
        ReflectCache.setFieldQuiet(inst, "isAnyEvent", !d.online)

        val typeName = when {
            d.category.contains("light", true) || d.name.contains("灯") -> "LAMP"
            d.category.contains("air-condition", true) || d.name.contains("空调") -> "AIR_CONDITIONER"
            d.isCamera -> "CAMERA"
            d.category.contains("tv", true) || d.name.contains("电视") -> "TV"
            d.category.contains("speaker", true) || d.name.contains("音箱") -> "BT_SPEAKER"
            else -> "OTHER"
        }
        ReflectCache.setFieldQuiet(inst, "type", typeName)
        ReflectCache.findClassOrNull("com.oplus.mydevices.domain.entities.device.DeviceType", cl)?.let { dtCls ->
            ReflectCache.findEnumConstant(dtCls, typeName, "OTHER")?.let {
                ReflectCache.setFieldQuiet(inst, "deviceType", it)
            }
        }
        ReflectCache.findClassOrNull("com.oplus.mydevices.domain.entities.cards.DeviceAbnormalState", cl)?.let { abCls ->
            ReflectCache.findEnumConstant(abCls, "NONE")?.let {
                ReflectCache.setFieldQuiet(inst, "abnormalState", it)
            }
        }
        if (!d.online) {
            ReflectCache.findClassOrNull("com.oplus.mydevices.domain.entities.cards.StatusRing", cl)?.let { srCls ->
                ReflectCache.findEnumConstant(srCls, "OFFLINE")?.let {
                    ReflectCache.setFieldQuiet(inst, "statusRing", it)
                }
            }
        }

        // DeviceStatus (constructor(String mainText, String subText, Integer errorCode, Integer ...))
        ReflectCache.findClassOrNull("com.oplus.mydevices.domain.entities.plugin.DeviceStatus", cl)?.let { stCls ->
            val stObj = runCatching {
                stCls.getConstructor(String::class.java, String::class.java, Int::class.javaObjectType, Int::class.javaObjectType)
                    .newInstance(mainText, subText, if (d.online || busy) null else 2, null)
            }.getOrNull() ?: ReflectCache.instantiateWithDefaults(stCls)?.also {
                ReflectCache.setFieldQuiet(it, "mainText", mainText)
                ReflectCache.setFieldQuiet(it, "subText", subText)
            }
            if (stObj != null) {
                ReflectCache.setFieldQuiet(inst, "subTitle", stObj)
                ReflectCache.setFieldQuiet(inst, "smartHomeSubTitle", stObj)
                ReflectCache.setFieldQuiet(inst, "smartHome4x2SubTitle", stObj)
            }
        }

        // ColorOS 17 DeviceCardDisplayState (controls statusText visibility, power icon vs light dot, green vs grey!)
        runCatching {
            val dispCls = ReflectCache.findClassOrNull("com.oplus.mydevices.domain.entities.cards.DeviceCardDisplayState", cl) ?: return@runCatching
            val indTypeCls = ReflectCache.findClassOrNull("com.oplus.mydevices.domain.entities.cards.IndicatorType", cl) ?: return@runCatching
            val indColorCls = ReflectCache.findClassOrNull("com.oplus.mydevices.domain.entities.cards.IndicatorLightColor", cl) ?: return@runCatching
            val subModeCls = ReflectCache.findClassOrNull("com.oplus.mydevices.domain.entities.cards.SubTitleDisplayMode", cl) ?: return@runCatching
            val connCatCls = ReflectCache.findClassOrNull("com.oplus.mydevices.domain.entities.cards.ConnectStateCategory", cl) ?: return@runCatching
            val stIconCls = ReflectCache.findClassOrNull("com.oplus.mydevices.domain.entities.cards.StatusIconType", cl) ?: return@runCatching

            val active = d.online && (d.sensorOnly || !d.hasPowerSwitch || d.powerOn)
            val dispObj = dispCls.getConstructor(indTypeCls, indColorCls, subModeCls, connCatCls, stIconCls).newInstance(
                ReflectCache.findEnumConstant(indTypeCls, if (d.sensorOnly || !d.hasPowerSwitch) "LIGHT" else "IMAGE"),
                ReflectCache.findEnumConstant(indColorCls, if (active) "CONNECT" else "DISCONNECT"),
                ReflectCache.findEnumConstant(subModeCls, "TITLE_ONLY"),
                ReflectCache.findEnumConstant(connCatCls, if (active) "CONNECTED" else "DISCONNECTED"),
                ReflectCache.findEnumConstant(stIconCls, "NONE"),
            )
            ReflectCache.setFieldQuiet(inst, "displayState", dispObj)
        }
        return inst
    }

    private fun extractQuickCardId(obj: Any?): String {
        if (obj == null) return ""
        return (ReflectCache.invokeQuiet(obj, "getId") as? String)
            ?: (ReflectCache.getFieldQuiet(obj, "id") as? String)
            ?: ""
    }

    private fun orderDualLists(nativeCards: List<Any>, virtualCards: List<Any>): List<Any> {
        val base = if (prepend) virtualCards + nativeCards else nativeCards + virtualCards
        if (customOrder.isEmpty()) return base
        val idxMap = customOrder.withIndex().associate { it.value to it.index }
        return base.sortedBy { idxMap[extractQuickCardId(it)] ?: Int.MAX_VALUE }
    }

    private fun syncHeaderDeviceCount(act: Activity, totalCount: Int) {
        if (totalCount < 0) return
        val label = "${totalCount}台设备"
        val decor = act.window?.decorView ?: return
        walkViews(decor) { v ->
            val clsName = v.javaClass.name
            if (clsName.contains("RecyclerView")) return@walkViews false
            if (clsName.contains("Toolbar") || clsName.contains("AppBar") || clsName.contains("Collapsing")) {
                hookToolbarSubtitle(v.javaClass)
                ReflectCache.invokeQuiet(v, "setSubtitle", label)
                ReflectCache.invokeQuiet(v, "setSubTitle", label)
            }
            if (v is TextView) {
                val t = v.text?.toString().orEmpty()
                if (DEVICE_COUNT_REGEX.matches(t) || t in listOf("暂无设备", "未添加设备", "No devices")) {
                    if (t != label) v.text = label
                    if (v.getTag(0x524D4A01) == null) {
                        v.setTag(0x524D4A01, true)
                        v.addTextChangedListener(object : TextWatcher {
                            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                            override fun afterTextChanged(s: Editable?) {
                                val cur = s?.toString().orEmpty()
                                val wanted = "${displayedTotalCount}台设备"
                                if (displayedTotalCount >= 0 && cur != wanted && DEVICE_COUNT_REGEX.matches(cur)) {
                                    v.text = wanted
                                }
                            }
                        })
                    }
                }
            }
            true
        }
    }

    private fun hookToolbarSubtitle(toolbarCls: Class<*>) {
        if (!hookedToolbarClasses.add(toolbarCls.name)) return
        for (name in listOf("setSubtitle", "setSubTitle")) {
            ReflectCache.findMethod(toolbarCls, name, CharSequence::class.java)?.let { m ->
                XposedHookHelper.hookBefore(m) { chain ->
                    val arg = chain.args[0]?.toString().orEmpty()
                    if (displayedTotalCount >= 0 && (DEVICE_COUNT_REGEX.matches(arg) || arg == "暂无设备")) {
                        val newArgs = chain.args.toTypedArray()
                        newArgs[0] = "${displayedTotalCount}台设备"
                        return@hookBefore XposedHookHelper.BeforeAction.ProceedWithArgs(newArgs)
                    }
                    XposedHookHelper.BeforeAction.Proceed
                }
            }
        }
    }

    private fun walkViews(v: View, visitor: (View) -> Boolean) {
        if (!visitor(v)) return
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) walkViews(v.getChildAt(i), visitor)
        }
    }

    // --- Quick Control Bottom Sheet inside MyDevices ---
    private fun consumePendingOpenSheet(act: Activity, cl: ClassLoader) {
        val did = act.intent?.getStringExtra("mijia_open_sheet_did")
        if (!did.isNullOrBlank()) {
            act.intent?.removeExtra("mijia_open_sheet_did")
            openQuickControlBottomSheet(act, cl, did)
        }
    }

    private fun openQuickControlBottomSheet(act: Activity, cl: ClassLoader, did: String) {
        val isDark = (act.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val palette = CouiSheetPalette.of(isDark)
        val hostDialog = createHostBottomSheetDialog(act, cl)
        val isHostCoui = hostDialog != null
        val dialog: Dialog = hostDialog ?: Dialog(act, android.R.style.Theme_Material_Dialog_NoActionBar).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            window?.setGravity(Gravity.BOTTOM)
            window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }

        val container = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            // Measure the loading and populated sheet against the same window bounds.
            minimumHeight = (act.windowManager.currentWindowMetrics.bounds.height() * 0.95f).toInt()
            isForceDarkAllowed = false
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setPadding(dp(act, 16), dp(act, 10), dp(act, 16), 0)
            clipToPadding = false
            if (!isHostCoui) {
                background = GradientDrawable().apply {
                    cornerRadii = floatArrayOf(dp(act, 28).toFloat(), dp(act, 28).toFloat(), dp(act, 28).toFloat(), dp(act, 28).toFloat(), 0f, 0f, 0f, 0f)
                    setColor(palette.sheetBg)
                }
            }
        }

        val loadingTv = TextView(act).apply {
            text = "正在加载设备状态…"
            setTextColor(palette.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            gravity = Gravity.CENTER
            setPadding(0, dp(act, 36), 0, dp(act, 36))
        }
        container.addView(loadingTv, LinearLayout.LayoutParams(-1, 0, 1f))
        dialog.setContentView(container)

        if (android.os.Build.VERSION.SDK_INT >= 31 && act.windowManager.isCrossWindowBlurEnabled) {
            dialog.window?.let { w ->
                w.addFlags(android.view.WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                w.attributes = w.attributes.apply { blurBehindRadius = dp(act, 12) }
            }
        }

        dialog.show()
        loadAndRenderTuner(act, cl, SheetSession(dialog), container, loadingTv, did, isDark)
    }

    internal class SheetSession(
        val host: Dialog? = null,
        val close: () -> Unit = {},
        val live: ((LinearLayout) -> Unit)? = null,
        val changeVisibility: ((String?, String) -> Unit)? = null,
        val menu: ((List<String>, (Int) -> Unit) -> Unit)? = null,
        val confirm: ((Boolean) -> Boolean)? = null,
    ) {
        var active = true
        val isShowing get() = host?.isShowing ?: active
        fun dismiss() = host?.dismiss() ?: close()
        fun openPanel(act: Activity, did: String) {
            launchMijiaOrOverlay(act, did, openOverlay = true)
            dismiss()
        }
    }

    internal fun bindAppSheet(act: Activity, did: String, dark: Boolean, session: SheetSession): View {
        val root = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(act, 16), 0, dp(act, 16), 0)
        }
        val loading = TextView(act).apply {
            text = "正在加载设备状态…"
            gravity = Gravity.CENTER
            setTextColor(CouiSheetPalette.of(dark).textSecondary)
        }
        root.addView(loading, -1, dp(act, 96))
        loadAndRenderTuner(act, act.classLoader, session, root, loading, did, dark)
        return root
    }

    private fun loadAndRenderTuner(
        act: Activity,
        cl: ClassLoader,
        dialog: SheetSession,
        container: LinearLayout,
        loadingTv: TextView?,
        did: String,
        isDark: Boolean,
        syncDevices: Boolean = false,
    ) {
        val generation = Any()
        container.tag = generation
        if (syncDevices) Toast.makeText(act, "正在刷新设备在线状态", Toast.LENGTH_SHORT).show()
        worker.execute {
            if (syncDevices) {
                val sync = HostProviderBridge.callProvider(act.applicationContext, ProviderContract.METHOD_SYNC_DEVICES)
                if (sync?.getBoolean("ok") != true) mainHandler.post {
                    if (dialog.isShowing) Toast.makeText(act, "同步失败，显示上次状态", Toast.LENGTH_SHORT).show()
                }
                if (dialog.host != null) refreshSnapshotAsync(act, syncCloud = false)
            }
            val bundle = HostProviderBridge.callProvider(
                act.applicationContext,
                ProviderContract.METHOD_GET_DEVICESPACE_TUNER,
                did,
                Bundle().apply { putString("did", did); putBoolean("rich", true); putBoolean("force", true) },
            )
            mainHandler.post {
                if (!dialog.isShowing || container.tag !== generation) return@post
                if (bundle == null || !bundle.getBoolean("ok", false) || bundle.getString("did") != did) {
                    if (syncDevices && bundle?.getBoolean("deviceMissing") == true) {
                        dialog.dismiss()
                        Toast.makeText(act, "设备已移出列表", Toast.LENGTH_SHORT).show()
                        return@post
                    }
                    if (loadingTv == null) {
                        Toast.makeText(act, "刷新失败，请稍后重试", Toast.LENGTH_SHORT).show()
                        return@post
                    }
                    loadingTv.text = bundle?.getString("message") ?: "米家直连未响应，可能受系统后台启动限制"
                    loadingTv.setPadding(0, dp(act, 16), 0, dp(act, 12))
                    val colors = CouiSheetPalette.of(isDark)
                    val row = LinearLayout(act).apply { gravity = Gravity.CENTER }
                    row.addView(makeChipButton(act, "打开米家直连", colors.pillBg, colors.textPrimary) {
                        runCatching {
                            act.startActivity(Intent().setClassName(ProviderContract.MODULE_PACKAGE,
                                "com.mijiadirect.coui.ui.MainActivity"))
                        }.onFailure { Toast.makeText(act, "请从桌面打开米家直连", Toast.LENGTH_SHORT).show() }
                    })
                    row.addView(makeChipButton(act, "重试", colors.activeGreen, Color.WHITE) {
                        container.removeView(row)
                        loadingTv.text = "正在加载设备状态…"
                        loadAndRenderTuner(act, cl, dialog, container, loadingTv, did, isDark)
                    })
                    container.addView(row)
                    return@post
                }
                renderSheetContent(act, cl, dialog, container, did, bundle, isDark)
                if (loadingTv != null) {
                    container.alpha = 0f
                    container.animate().alpha(1f).setDuration(160L).start()
                }
            }
        }
    }

    private fun renderSheetContent(
        act: Activity,
        cl: ClassLoader,
        dialog: SheetSession,
        container: LinearLayout,
        did: String,
        b: Bundle,
        isDark: Boolean,
    ) {
        container.removeAllViews()
        val palette = CouiSheetPalette.of(isDark)

        val tr = com.mijiadirect.coui.xposed.PanelText(b.getInt("panelLanguage"))
        val name = b.getString("name").orEmpty()
        val room = b.getString("roomName").orEmpty().ifBlank { tr("米家") }
        val model = b.getString("model").orEmpty()
        val online = b.getBoolean("online", true)
        var currentPowerOn = b.getBoolean("powerOn", false)
        val powerKnown = b.getBoolean("powerKnown", true)
        val isSensorOnly = b.getBoolean("isSensorOnly", false)
        val hasPowerSwitch = b.getBoolean("hasPowerSwitch", false)
        val isCamera = b.getBoolean("isCamera", false)
        val hasHistorySupport = b.getBoolean("hasHistorySupport", false)
        val sensorSummary = b.getString("sensorSummary").orEmpty()
        val iconUrl = b.getString("iconUrl").orEmpty()

        val hidden = runCatching { JSONObject(b.getString("hiddenSwitchesJson").orEmpty()) }.getOrElse { JSONObject() }
        val subChannels = parseJsonArray(b.getString("subChannelsJson")).filterNot { hidden.has("sub:" + it.optString("did")) }
        val telemetry = parseJsonArray(b.getString("telemetryJson"))
        val primaryEnums = parseJsonArray(b.getString("primaryEnumsJson"))
        val secondaryEnums = parseJsonArray(b.getString("secondaryEnumsJson"))
        val allEnums = primaryEnums + secondaryEnums
        val allSliders = parseJsonArray(b.getString("primarySlidersJson")) + parseJsonArray(b.getString("secondarySlidersJson"))
        val switches = parseJsonArray(b.getString("switchesJson")).filterNot { hidden.has(it.optString("key")) }
        val actions = parseJsonArray(b.getString("actionsJson"))

        // Extract battery % for native ColorOS 17 inline battery badge if present
        val batteryItem = telemetry.firstOrNull {
            val n = it.optString("name")
            n.contains(tr("电量")) || n.contains("电池")
        }
        val batteryPct = batteryItem?.optString("value")?.replace("%", "")?.trim()?.toIntOrNull()

        // 1. ColorOS 17 Top Action Bar: left `关闭` pill, right `⋮` circular overflow button
        val inverted = b.getBoolean("polarityInverted", false)
        val canInvert = online && hasPowerSwitch && !hidden.has("sys:polarity")
        val items = arrayOf(
            tr("刷新设备状态"),
            if (inverted) tr("恢复默认开关方向") else tr("反转开关方向"),
            tr("在悬浮面板中打开"),
            tr("复制型号与设备 ID"),
        )
        fun visibility(key: String?, label: String) {
            dialog.changeVisibility?.invoke(key, label)
            loadAndRenderTuner(act, cl, dialog, container, null, did, isDark)
        }
        val labels = items.filterIndexed { index, _ ->
            (canInvert || index != 1) && (dialog.host != null || index != 2)
        }.toMutableList()
        if (dialog.changeVisibility != null && hidden.length() > 0) labels.add(tr("恢复已隐藏的开关"))
        val choose: (Int) -> Unit = { which ->
            when (items.indexOf(labels[which])) {
                -1 -> visibility(null, "")
                0 -> {
                    loadAndRenderTuner(act, cl, dialog, container, null, did, isDark, syncDevices = true)
                }
                1 -> worker.execute {
                    val result = HostProviderBridge.callProvider(act.applicationContext, ProviderContract.METHOD_TOGGLE_POLARITY_INVERT, did, Bundle().apply { putString("did", did) })
                    mainHandler.post {
                        if (result?.getBoolean("ok") == true && dialog.isShowing) {
                            loadAndRenderTuner(act, cl, dialog, container, null, did, isDark)
                        }
                    }
                }
                2 -> {
                    dialog.openPanel(act, did)
                }
                3 -> {
                    val cm = act.getSystemService(ClipboardManager::class.java)
                    cm?.setPrimaryClip(ClipData.newPlainText("MijiaDevice", "$name | model=$model | did=$did"))
                    Toast.makeText(act, tr("已复制设备信息"), Toast.LENGTH_SHORT).show()
                }
            }
        }
        if (dialog.menu != null) {
            dialog.menu(labels, choose)
        } else {
            val toolbar = HostSheetUi.toolbar(act, labels, { dialog.dismiss() }, choose)
            val header = toolbar ?: run {
                val topBar = LinearLayout(act).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                }
                val closePill = (TextView(act).apply {
                    background = GradientDrawable().apply {
                        cornerRadius = dp(act, 999).toFloat()
                        setColor(palette.pillBg)
                    }
                }).apply {
                    text = tr("关闭")
                    setTextColor(palette.textPrimary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    paint.isFakeBoldText = true
                    gravity = Gravity.CENTER
                    setPadding(0, 0, 0, 0)
                    layoutParams = LinearLayout.LayoutParams(dp(act, 60), dp(act, 40))
                    setOnClickListener {
                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        dialog.dismiss()
                    }
                }
                topBar.addView(closePill)
                topBar.addView(View(act).apply {
                    layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
                })
                val overflowBtn = CouiOverflowDotsView(act, palette).apply {
                    contentDescription = tr("更多选项")
                    layoutParams = LinearLayout.LayoutParams(dp(act, 40), dp(act, 40))
                    isClickable = true
                    setOnClickListener {
                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        HostSheetUi.menu(it, labels, choose)
                    }
                }
                topBar.addView(overflowBtn)
                topBar
            }
            container.addView(header, LinearLayout.LayoutParams(-1, -2).apply {
                if (toolbar != null) {
                    leftMargin = -container.paddingLeft
                    rightMargin = -container.paddingRight
                }
            })

        }

        // 2. Scrollable Body (bounded in onMeasure & claims touch scroll inside COUIBottomSheetDialog!)
        val maxScrollPx = (act.resources.displayMetrics.heightPixels * 0.95f).toInt()
        val scrollHost: ViewGroup = CouiMaxHeightScrollView(act, maxScrollPx).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(act, if (dialog.host == null) 0 else 4)
            }
        }
        val body = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setPadding(0, 0, 0, dp(act, 6))
        }

        // 2a. Large Left-Aligned ColorOS 17 Display Title
        body.addView(TextView(act).apply {
            text = name
            setTextColor(palette.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 30f)
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            setAutoSizeTextTypeUniformWithConfiguration(24, 30, 1, TypedValue.COMPLEX_UNIT_SP)
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            setPadding(0, 0, 0, dp(act, 4))
        })

        // 2b. Inline Meta Row (Battery badge / status dot | Room | Live reading)
        val metaRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(act, 6))
        }
        fun buildMetaText(powerOnNow: Boolean): String {
            val state = when {
                !online -> tr("设备离线")
                isSensorOnly -> sensorSummary.ifBlank { tr("在线监测") }
                !hasPowerSwitch && subChannels.isEmpty() -> sensorSummary.ifBlank { tr("在线就绪") }
                subChannels.isNotEmpty() -> {
                    val onCnt = subChannels.count { it.optBoolean("powerOn", false) }
                    "${tr("已开启")} $onCnt/${subChannels.size}"
                }
                !powerKnown -> tr("电源未同步")
                powerOnNow -> if (sensorSummary.isNotBlank()) tr("已开启") + "  |  $sensorSummary" else tr("已开启")
                else -> if (sensorSummary.isNotBlank()) tr("已关闭") + "  |  $sensorSummary" else tr("已关闭")
            }
            return "$room  |  $state"
        }
        if (batteryPct != null) {
            metaRow.addView(CouiBatteryIconView(act, batteryPct, palette).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    rightMargin = dp(act, 5)
                }
            })
            metaRow.addView(TextView(act).apply {
                text = "$batteryPct%  |  "
                setTextColor(palette.textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                paint.isFakeBoldText = true
            })
        } else {
            val statusDot = View(act).apply {
                layoutParams = LinearLayout.LayoutParams(dp(act, 7), dp(act, 7)).apply {
                    rightMargin = dp(act, 6)
                }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(
                        when {
                            !online -> palette.textTertiary
                            currentPowerOn || isSensorOnly || !hasPowerSwitch -> palette.activeGreen
                            else -> palette.textSecondary
                        },
                    )
                }
            }
            metaRow.addView(statusDot)
            metaRow.tag = statusDot
        }
        val metaTv = TextView(act).apply {
            text = buildMetaText(currentPowerOn)
            setTextColor(palette.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        }
        metaRow.addView(metaTv)
        body.addView(metaRow)

        // 2c. Hero Centered Product Photo (matching WESKONGXING & FreeBuds 7i!)
        val heroIv = ImageView(act).apply {
            layoutParams = LinearLayout.LayoutParams(dp(act, 144), dp(act, 144)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(act, 10)
                bottomMargin = dp(act, 16)
            }
            scaleType = ImageView.ScaleType.FIT_CENTER
            alpha = if (online) 1f else 0.48f
        }
        iconCache.get(iconUrl)?.takeIf { !it.isRecycled }?.let { bmp ->
            heroIv.setImageBitmap(bmp)
        } ?: if (iconUrl.isNotBlank()) {
            worker.execute {
                val resp = HostProviderBridge.callProvider(
                    act.applicationContext,
                    ProviderContract.METHOD_GET_DEVICE_ICON,
                    iconUrl,
                    Bundle().apply { putString("url", iconUrl) },
                )
                val png = resp?.getByteArray("png") ?: return@execute
                val bmp = BitmapFactory.decodeByteArray(png, 0, png.size) ?: return@execute
                iconCache.put(iconUrl, bmp)
                mainHandler.post {
                    if (dialog.isShowing && !bmp.isRecycled) heroIv.setImageBitmap(bmp)
                }
            }
        } else {
            heroIv.visibility = View.GONE
        }
        body.addView(heroIv)

        val panelSession = container.tag
        fun submit(method: String, target: String, values: Bundle): Bundle? {
            val result = HostProviderBridge.callProvider(act.applicationContext, method, target, values)
            if (result?.getBoolean("ok") != true) mainHandler.post {
                if (dialog.isShowing && container.tag === panelSession) {
                    Toast.makeText(act, result?.getString("message") ?: tr("设置失败，正在刷新"), Toast.LENGTH_SHORT).show()
                    // The switch poll below reconciles all rows without discarding scroll position.
                    if (values.getString("propType") != "bool") {
                        loadAndRenderTuner(act, cl, dialog, container, null, did, isDark)
                    }
                }
            }
            return result
        }

        // A mode change can reset a different property, e.g. fan level. Rebind in place.
        val enumViews = mutableMapOf<String, (Int) -> Unit>()
        var enumRevision = 0
        val refreshEnums = Runnable {
            if (!dialog.isShowing || container.tag !== panelSession) return@Runnable
            val revision = enumRevision
            worker.execute {
                val response = HostProviderBridge.callProvider(act.applicationContext,
                    ProviderContract.METHOD_GET_DEVICESPACE_TUNER, did,
                    Bundle().apply { putBoolean("poll", true); putBoolean("enumsOnly", true) })
                val items = parseJsonArray(response?.getString("enumsJson"))
                mainHandler.post {
                    if (!dialog.isShowing || container.tag !== panelSession || revision != enumRevision) return@post
                    for (item in items) {
                        val key = "${item.optInt("siid")}.${item.optInt("piid")}"
                        enumViews[key]?.invoke(item.optInt("currentValue", Int.MIN_VALUE))
                    }
                }
            }
        }
        fun setEnum(siid: Int, piid: Int, value: Int) {
            enumRevision++
            mainHandler.removeCallbacks(refreshEnums)
            propertyWrites.enqueue("$did.$siid.$piid") {
                val result = submit(ProviderContract.METHOD_SET_DEVICESPACE_PROP, did, Bundle().apply {
                    putString("did", did)
                    putInt("siid", siid)
                    putInt("piid", piid)
                    putString("propType", "int")
                    putInt("intValue", value)
                })
                if (result?.getBoolean("ok") == true && allEnums.size > 1) mainHandler.post {
                    mainHandler.removeCallbacks(refreshEnums)
                    mainHandler.postDelayed(refreshEnums, 450L)
                }
            }
        }

        // 2d. Hero Circular Action Row (matching FreeBuds 7i's 降噪/关闭/通透 row!)
        // Pick the best primary enum (prefer fan-level / motor-control / mode with 2..4 options) for hero circles
        var heroConsumedEnum: JSONObject? = null
        if (online && hasPowerSwitch && subChannels.isEmpty()) {
            val preferredHeroEnum = primaryEnums.firstOrNull { ev ->
                val opts = ev.optJSONArray("options")
                val pt = ev.optString("propType")
                opts != null && opts.length() in 2..4 &&
                    (pt.contains("fan-level") || pt.contains("speed-level") || pt == "motor-control")
            } ?: primaryEnums.firstOrNull { ev ->
                val opts = ev.optJSONArray("options")
                opts != null && opts.length() in 2..4
            }
            val heroRow = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(act, 2)
                    bottomMargin = dp(act, 18)
                }
            }
            val heroEnumOpts = preferredHeroEnum?.optJSONArray("options")
            val totalCircles = 1 + (heroEnumOpts?.length() ?: 0)
            val circleSizeDp = if (totalCircles >= 5) 48 else 56

            // Power Hero Circle
            val (powerCol, powerCircle) = makeCouiHeroCircleColumn(
                act,
                palette,
                circleSizeDp,
                HeroGlyph.POWER,
                if (!powerKnown) tr("刷新") else if (currentPowerOn) tr("已开启") else tr("电源"),
                currentPowerOn,
            ) {}
            powerCircle.setOnClickListener {
                powerCircle.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                if (!powerKnown) {
                    loadAndRenderTuner(act, cl, dialog, container, null, did, isDark, syncDevices = true)
                    return@setOnClickListener
                }
                val requested = !currentPowerOn
                if (dialog.confirm?.invoke(requested) == true) return@setOnClickListener
                powerCircle.isEnabled = false
                worker.execute {
                    val result = submit(ProviderContract.METHOD_TOGGLE_DEVICE, did,
                        Bundle().apply { putString("did", did); putBoolean("targetOn", requested) })
                    mainHandler.post {
                        powerCircle.isEnabled = true
                        if (!dialog.isShowing || result?.getBoolean("ok") != true) return@post
                        currentPowerOn = result.getBoolean("newOn", requested)
                        powerCircle.active = currentPowerOn
                        (powerCol.getChildAt(1) as? TextView)?.text = if (currentPowerOn) tr("已开启") else tr("电源")
                        metaTv.text = buildMetaText(currentPowerOn)
                        (metaRow.tag as? View)?.let { dot ->
                            (dot.background as? GradientDrawable)?.setColor(if (currentPowerOn) palette.activeGreen else palette.textSecondary)
                        }
                        if (dialog.host != null) refreshSnapshotAsync(act, syncCloud = false)
                    }
                }
            }
            heroRow.addView(powerCol)

            // Primary Enum Hero Circles (e.g. 1挡 / 2挡 / 3挡 / 恒湿)
            if (preferredHeroEnum != null && heroEnumOpts != null && heroEnumOpts.length() in 2..4) {
                heroConsumedEnum = preferredHeroEnum
                val siid = preferredHeroEnum.optInt("siid")
                val piid = preferredHeroEnum.optInt("piid")
                val propType = preferredHeroEnum.optString("propType")
                var activeVal = if (preferredHeroEnum.has("currentValue") && !preferredHeroEnum.isNull("currentValue")) {
                    preferredHeroEnum.optInt("currentValue", Int.MIN_VALUE)
                } else {
                    Int.MIN_VALUE
                }
                val circlePairs = mutableListOf<Pair<Int, CouiHeroCircleView>>()
                enumViews["$siid.$piid"] = { selected ->
                    activeVal = selected
                    circlePairs.forEach { (v, view) -> view.active = v == selected }
                }
                for (idx in 0 until heroEnumOpts.length()) {
                    val opt = heroEnumOpts.optJSONObject(idx) ?: continue
                    val valInt = opt.optInt("value", idx)
                    val label = tr(opt.optString("description")).ifBlank { valInt.toString() }
                    val glyph = resolveHeroGlyph(opt.optString("description"), propType)
                    val (col, cv) = makeCouiHeroCircleColumn(
                        act,
                        palette,
                        circleSizeDp,
                        glyph,
                        label,
                        valInt == activeVal,
                    ) {
                        activeVal = valInt
                        circlePairs.forEach { (v, view) -> view.active = (v == activeVal) }
                        setEnum(siid, piid, valInt)
                    }
                    circlePairs.add(valInt to cv)
                    heroRow.addView(col)
                }
            }
            body.addView(heroRow)
        }
        if (isCamera && online) dialog.live?.invoke(body)
        if ((isCamera && dialog.host != null) || !online) {
            val heroRow = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(act, 2)
                    bottomMargin = dp(act, 16)
                }
            }
            if (isCamera && online) {
                val (camCol, _) = makeCouiHeroCircleColumn(act, palette, 56, HeroGlyph.CAMERA, tr("悬浮实况"), online) {
                    dialog.openPanel(act, did)
                }
                heroRow.addView(camCol)
            }
            val (refCol, _) = makeCouiHeroCircleColumn(act, palette, 56, HeroGlyph.REFRESH, tr("刷新状态"), false) {
                loadAndRenderTuner(act, cl, dialog, container, null, did, isDark, syncDevices = true)
            }
            heroRow.addView(refCol)
            body.addView(heroRow)
        }

        // 3. Offline Notice Card
        if (!online) {
            val offCard = makeCouiCard(act, palette.cardBg)
            offCard.addView(TextView(act).apply {
                text = tr("设备当前离线")
                setTextColor(palette.textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                paint.isFakeBoldText = true
            })
            offCard.addView(TextView(act).apply {
                text = tr("请检查设备供电或 Wi-Fi 连接状态，恢复在线后可点击上方刷新。")
                setTextColor(palette.textSecondary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setPadding(0, dp(act, 4), 0, 0)
            })
            body.addView(offCard)
        }

        // 4. Real-Time Telemetry Summary Card (for sensors & appliances with env metrics)
        val displayTelemetry = if (batteryPct != null) {
            telemetry.filterNot { it === batteryItem }
        } else {
            telemetry
        }
        if (displayTelemetry.isNotEmpty()) {
            val telCard = makeCouiCard(act, palette.cardBg)
            var i = 0
            while (i < displayTelemetry.size) {
                val row = LinearLayout(act).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        if (i + 2 < displayTelemetry.size) bottomMargin = dp(act, 12)
                    }
                }
                for (col in 0..1) {
                    val item = displayTelemetry.getOrNull(i + col)
                    val cell = LinearLayout(act).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER_HORIZONTAL
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    }
                    if (item != null) {
                        cell.addView(TextView(act).apply {
                            text = item.optString("value")
                            setTextColor(palette.textPrimary)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
                            paint.isFakeBoldText = true
                            gravity = Gravity.CENTER
                        })
                        cell.addView(TextView(act).apply {
                            text = tr(item.optString("name"))
                            setTextColor(palette.textSecondary)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                            gravity = Gravity.CENTER
                            setPadding(0, dp(act, 3), 0, 0)
                        })
                    }
                    row.addView(cell)
                    if (col == 0 && displayTelemetry.getOrNull(i + 1) != null) {
                        row.addView(View(act).apply {
                            setBackgroundColor(palette.divider)
                            layoutParams = LinearLayout.LayoutParams(maxOf(1, dp(act, 1)), dp(act, 32))
                        })
                    }
                }
                telCard.addView(row)
                i += 2
            }
            body.addView(telCard)
        }

        // 5. 24-Hour Temperature & Humidity Curves (matching Mi Home Thermometer UI!)
        if (hasHistorySupport && online) {
            body.addView(makeCouiSectionHeader(act, tr("近 24 小时变化"), palette))
            val chartCard = makeCouiCard(act, palette.cardBg)
            val cachedSeries = SensorTrendChartView.parseSeriesFromJson(b.getString("historyJson"))
            val tempChart = SensorTrendChartView(act, palette, tr("温度"), "°C", isIntMetric = false, tr = tr).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            val humChart = SensorTrendChartView(act, palette, tr("湿度"), "%", isIntMetric = true, tr = tr).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(act, 14)
                }
            }
            val cachedTemp = cachedSeries.firstOrNull { it.first == "温度" }?.third.orEmpty()
            val cachedHum = cachedSeries.firstOrNull { it.first == "湿度" }?.third.orEmpty()
            tempChart.setData(cachedTemp, isLoading = cachedTemp.size < 2)
            humChart.setData(cachedHum, isLoading = cachedHum.size < 2)

            val hasTemp = b.getBoolean("hasTemperature", false)
            val hasHum = b.getBoolean("hasHumidity", false)
            if (hasTemp) chartCard.addView(tempChart)
            if (hasTemp && hasHum) chartCard.addView(makeCouiDivider(act, palette).apply {
                (layoutParams as LinearLayout.LayoutParams).topMargin = dp(act, 10)
            })
            if (hasHum) chartCard.addView(humChart)
            body.addView(chartCard)

            // Asynchronously pull full 24h cloud history so popup opens with 0ms delay
            worker.execute {
                val histBundle = HostProviderBridge.callProvider(
                    act.applicationContext,
                    ProviderContract.METHOD_GET_DEVICE_HISTORY,
                    did,
                    Bundle().apply { putString("did", did); putBoolean("force", (hasTemp && cachedTemp.size < 4) || (hasHum && cachedHum.size < 4)) },
                )
                val freshSeries = SensorTrendChartView.parseSeriesFromJson(histBundle?.getString("historyJson"))
                mainHandler.post {
                    if (!dialog.isShowing) return@post
                    val freshTemp = freshSeries.firstOrNull { it.first == "温度" }?.third ?: cachedTemp
                    val freshHum = freshSeries.firstOrNull { it.first == "湿度" }?.third ?: cachedHum
                    tempChart.setData(freshTemp, isLoading = false)
                    humChart.setData(freshHum, isLoading = false)
                }
            }
        }

        // 6. Multi-Gang Sub-Channels
        if (subChannels.isNotEmpty() && online) {
            body.addView(makeCouiSectionHeader(act, tr("分路开关"), palette))
            val subCard = makeCouiCard(act, palette.cardBg).apply { setPadding(paddingLeft, 0, paddingRight, 0) }
            val available = subChannels.filter { it.optBoolean("online") }
            if (available.size > 1 && !hidden.has("sub:__master__")) {
                val master = makeCouiSwitchRow(act, palette, tr("一键总控（全开 / 全关）"),
                    available.any { it.optBoolean("powerOn") }) { checked ->
                    // Use the same provider checks as individual channels, including safety lock.
                    subCard.isEnabled = false
                    for (i in 0 until subCard.childCount) subCard.getChildAt(i).isEnabled = false
                    worker.execute {
                        for (channel in available) {
                            val id = channel.optString("did")
                            val result = HostProviderBridge.callProvider(act.applicationContext,
                                ProviderContract.METHOD_TOGGLE_DEVICE, id, Bundle().apply {
                                    putString("did", id)
                                    putBoolean("targetOn", checked)
                                })
                            if (result?.getBoolean("ok") != true) {
                                mainHandler.post {
                                    Toast.makeText(act, result?.getString("message") ?: tr("分路控制未完成"), Toast.LENGTH_SHORT).show()
                                }
                                break
                            }
                        }
                        mainHandler.post {
                            if (dialog.isShowing && container.tag === panelSession)
                                loadAndRenderTuner(act, cl, dialog, container, null, did, isDark)
                        }
                    }
                }
                subCard.addView(master)
            }
            subChannels.forEach { sub ->
                if (subCard.childCount > 0) subCard.addView(makeCouiDivider(act, palette))
                val subDid = sub.optString("did")
                val subOn = sub.optBoolean("powerOn", false)
                subCard.addView(makeCouiSwitchRow(act, palette, sub.optString("name"), subOn) { checked ->
                    if (!sub.optBoolean("online")) return@makeCouiSwitchRow
                    worker.execute {
                        submit(ProviderContract.METHOD_TOGGLE_DEVICE,
                            subDid,
                            Bundle().apply { putString("did", subDid); putBoolean("targetOn", checked) },
                        )
                        if (dialog.host != null) refreshSnapshotAsync(act, syncCloud = false)
                        mainHandler.post {
                            if (dialog.isShowing && container.tag === panelSession)
                                loadAndRenderTuner(act, cl, dialog, container, null, did, isDark)
                        }
                    }
                }.apply {
                    if (dialog.changeVisibility != null) setOnLongClickListener {
                        visibility("sub:$subDid", sub.optString("name"))
                        true
                    }
                    if (!sub.optBoolean("online")) {
                        alpha = 0.5f
                        isEnabled = false
                        getChildAt(1).isEnabled = false
                        (getChildAt(0) as? TextView)?.text = sub.optString("name") + " · " + tr("离线")
                    }
                })
            }
            body.addView(subCard)
        }

        // 7. Sliders (COUI 17 thick capsule sliders + pill presets)
        if (online && allSliders.isNotEmpty()) {
            for (sl in allSliders) {
                val min = sl.optDouble("min", 0.0)
                val max = sl.optDouble("max", 100.0)
                val step = sl.optDouble("step", 1.0).takeIf { it > 0 } ?: 1.0
                val cur = sl.optDouble("value", min)
                val siid = sl.optInt("siid")
                val piid = sl.optInt("piid")
                val isFloat = sl.optBoolean("isFloat", false)
                val propType = sl.optString("propType")
                val unit = sl.optString("unit")
                val slName = tr(sl.optString("name"))
                val card = makeCouiCard(act, palette.cardBg)

                val valRow = LinearLayout(act).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, 0, 0, dp(act, 8))
                }
                valRow.addView(TextView(act).apply {
                    text = slName
                    setTextColor(palette.textPrimary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                    paint.isFakeBoldText = true
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
                val valTv = TextView(act).apply {
                    text = if (sl.optBoolean("known", true)) formatSliderDisplayValue(cur, isFloat, propType, unit) else tr("未同步")
                    setTextColor(palette.activeGreen)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                    paint.isFakeBoldText = true
                }
                valRow.addView(valTv)
                card.addView(valRow)

                fun writeSliderVal(v: Double) {
                    propertyWrites.enqueue("$did.$siid.$piid") {
                        submit(ProviderContract.METHOD_SET_DEVICESPACE_PROP,
                            did,
                            Bundle().apply {
                                putString("did", did)
                                putInt("siid", siid)
                                putInt("piid", piid)
                                putBoolean("isFloat", isFloat)
                                putString("propType", if (isFloat) "float" else "int")
                                if (isFloat) putDouble("doubleValue", v) else putInt("intValue", v.roundToInt())
                            },
                        )
                    }
                }

                val sliderView = CouiCapsuleSliderView(
                    act,
                    palette,
                    min,
                    max,
                    step,
                    cur,
                    onChanging = { v -> valTv.text = formatSliderDisplayValue(v, isFloat, propType, unit) },
                    onCommit = { v -> writeSliderVal(v) },
                ).apply {
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                }
                card.addView(sliderView)

                val presets = sl.optJSONArray("presets")
                if (presets != null && presets.length() > 0) {
                    val pScroll = HorizontalScrollView(act).apply {
                        isHorizontalScrollBarEnabled = false
                        setPadding(0, dp(act, 10), 0, 0)
                    }
                    val pRow = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
                    for (idx in 0 until presets.length()) {
                        val pr = presets.optJSONObject(idx) ?: continue
                        val pVal = pr.optDouble("value", min)
                        pRow.addView(makeChipButton(act, pr.optString("label"), palette.pillBg, palette.textPrimary) {
                            sliderView.setValueExternal(pVal)
                            valTv.text = formatSliderDisplayValue(pVal, isFloat, propType, unit)
                            writeSliderVal(pVal)
                        })
                    }
                    fillChipRow(pScroll, pRow)
                    card.addView(pScroll)
                }
                body.addView(card)
            }
        }

        // 8. Remaining Enums (skipping the one already promoted to the Hero Circular Row)
        val remainingEnums = allEnums.filterNot { it === heroConsumedEnum }
        if (online && remainingEnums.isNotEmpty()) {
            for (ev in remainingEnums) {
                val options = ev.optJSONArray("options") ?: continue
                if (options.length() == 0) continue
                val siid = ev.optInt("siid")
                val piid = ev.optInt("piid")
                var currentVal = if (ev.has("currentValue") && !ev.isNull("currentValue")) ev.optInt("currentValue", Int.MIN_VALUE) else Int.MIN_VALUE
                val card = makeCouiCard(act, palette.cardBg)
                card.addView(TextView(act).apply {
                    text = tr(ev.optString("name"))
                    setTextColor(palette.textPrimary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                    paint.isFakeBoldText = true
                })
                val hScroll = HorizontalScrollView(act).apply {
                    isHorizontalScrollBarEnabled = false
                    setPadding(0, dp(act, 12), 0, 0)
                }
                val chipRow = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
                val chipViews = mutableListOf<Pair<Int, TextView>>()
                fun refreshEnumChips() {
                    chipViews.forEach { (valInt, tv) ->
                        val active = valInt == currentVal
                        tv.setTextColor(if (active) Color.WHITE else palette.textPrimary)
                        (tv.background as? GradientDrawable)?.setColor(if (active) palette.activeGreen else palette.pillBg)
                    }
                }
                enumViews["$siid.$piid"] = { selected ->
                    currentVal = selected
                    refreshEnumChips()
                }
                for (idx in 0 until options.length()) {
                    val opt = options.optJSONObject(idx) ?: continue
                    val valInt = opt.optInt("value", idx)
                    val label = tr(opt.optString("description")).ifBlank { valInt.toString() }
                    val active = valInt == currentVal
                    val tv = makeChipButton(act, label, if (active) palette.activeGreen else palette.pillBg, if (active) Color.WHITE else palette.textPrimary) {
                        currentVal = valInt
                        refreshEnumChips()
                        setEnum(siid, piid, valInt)
                    }
                    chipViews.add(valInt to tv)
                    chipRow.addView(tv)
                }
                fillChipRow(hScroll, chipRow)
                card.addView(hScroll)
                body.addView(card)
            }
        }

        // 9. Auxiliary Switches (grouped in single COUI 17 card with outside header + hairline dividers!)
        if (online && switches.isNotEmpty()) {
            val rows = linkedMapOf<String, FunctionSwitchRow>()
            var revision = 0
            var writing = 0
            var binding = false
            val session = container.tag
            fun active() = dialog.isShowing && container.tag === session
            var failedReads = 0
            val poll = object : Runnable {
                override fun run() {
                    if (!active()) return
                    if (!container.hasWindowFocus() || writing > 0) {
                        mainHandler.postDelayed(this, 2000)
                        return
                    }
                    val expected = revision
                    worker.execute {
                        val fresh = HostProviderBridge.callProvider(act.applicationContext,
                            ProviderContract.METHOD_GET_DEVICESPACE_TUNER, did,
                            Bundle().apply { putBoolean("force", true); putBoolean("poll", true) })
                        mainHandler.post {
                            if (!active()) return@post
                            if (expected == revision && writing == 0) {
                                val states = parseJsonArray(fresh?.getString("switchesJson"))
                                    .associateBy { it.optString("key") }
                                failedReads = if (rows.keys.all { states[it]?.optBoolean("known", true) == true }) 0 else failedReads + 1
                                binding = true
                                try {
                                    rows.forEach { (key, row) ->
                                        val state = states[key]
                                        val known = state?.optBoolean("known", true) == true
                                        row.bind(if (known) state.optBoolean("checked") else null)
                                        (row.getChildAt(0) as TextView).text = row.tag.toString() + if (known) "" else " · " + tr("未同步")
                                    }
                                } finally { binding = false }
                            }
                            // A write schedules its own confirmation. Never replace it with an older read.
                            if (expected != revision) return@post
                            mainHandler.removeCallbacks(this)
                            mainHandler.postDelayed(this, if (failedReads == 0) 30000L else 90000L)
                        }
                    }
                }
            }
            mainHandler.postDelayed(poll, if (switches.any { !it.optBoolean("known", true) }) 4000L else 30000L)
            body.addView(makeCouiSectionHeader(act, tr("功能开关"), palette))
            val swCard = makeCouiCard(act, palette.cardBg).apply { setPadding(paddingLeft, 0, paddingRight, 0) }
            switches.forEachIndexed { idx, sw ->
                if (idx > 0) swCard.addView(makeCouiDivider(act, palette))
                val siid = sw.optInt("siid")
                val piid = sw.optInt("piid")
                val row = makeCouiSwitchRow(act, palette, tr(sw.optString("name")), sw.optBoolean("checked", false)) { checked ->
                    if (binding || !active()) return@makeCouiSwitchRow
                    android.util.Log.d("MijiaPanel", "tap $siid.$piid")
                    revision++
                    writing++
                    propertyWrites.enqueue("$did.$siid.$piid", replacePending = false) {
                        submit(ProviderContract.METHOD_SET_DEVICESPACE_PROP,
                            did,
                            Bundle().apply {
                                putString("did", did)
                                putInt("siid", siid)
                                putInt("piid", piid)
                                putString("propType", "bool")
                                putBoolean("boolValue", checked)
                            },
                        )
                        mainHandler.post {
                            writing--
                            if (active() && writing == 0) {
                                mainHandler.removeCallbacks(poll)
                                failedReads = 0
                                mainHandler.postDelayed(poll, 1200)
                            }
                        }
                    }
                }
                row.tag = tr(sw.optString("name"))
                if (!sw.optBoolean("known", true)) {
                    row.bind(null)
                    (row.getChildAt(0) as TextView).text = "${row.tag} · ${tr("未同步")}"
                }
                rows[sw.optString("key")] = row
                if (dialog.changeVisibility != null) row.setOnLongClickListener {
                    visibility(sw.optString("key"), tr(sw.optString("name")))
                    true
                }
                swCard.addView(row)
            }
            body.addView(swCard)
        }

        // 10. Quick Actions
        if (online && actions.isNotEmpty()) {
            body.addView(makeCouiSectionHeader(act, tr("快捷指令"), palette))
            val actCard = makeCouiCard(act, palette.cardBg)
            val aScroll = HorizontalScrollView(act).apply { isHorizontalScrollBarEnabled = false }
            val aRow = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
            for (a in actions) {
                val siid = a.optInt("siid")
                val aiid = a.optInt("aiid")
                val aName = tr(a.optString("name"))
                aRow.addView(makeChipButton(act, aName, palette.pillBg, palette.textPrimary) {
                    worker.execute {
                        val r = HostProviderBridge.callProvider(
                            act.applicationContext,
                            ProviderContract.METHOD_CALL_DEVICESPACE_ACTION,
                            did,
                            Bundle().apply { putString("did", did); putInt("siid", siid); putInt("aiid", aiid) },
                        )
                        mainHandler.post {
                            Toast.makeText(act, if (r?.getBoolean("ok", false) == true) "✓ $aName" else tr("执行失败"), Toast.LENGTH_SHORT).show()
                        }
                    }
                })
            }
            fillChipRow(aScroll, aRow)
            actCard.addView(aScroll)
            body.addView(actCard)
        }

        if (hasPowerSwitch && online && b.getBoolean("canSchedule", false)) {
            body.addView(makeCouiSectionHeader(act, tr("通用设置"), palette))
            val timerLabel = if (b.getBoolean("hardwareCountdown")) tr("定时关机") else tr("模块定时关机")
            val cdCard = makeCouiCard(act, palette.cardBg)
            var activeCdMin = b.getInt("providerCountdownMin", 0)
            val cdLabel = TextView(act).apply {
                text = if (activeCdMin > 0) "$timerLabel · $activeCdMin min" else timerLabel
                setTextColor(palette.textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                paint.isFakeBoldText = true
            }
            cdCard.addView(cdLabel)
            val cdScroll = HorizontalScrollView(act).apply {
                isFillViewport = true
                isHorizontalScrollBarEnabled = false
                setPadding(0, dp(act, 10), 0, 0)
            }
            val cdRow = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
            val cdViews = mutableListOf<Pair<Int, TextView>>()
            fun refreshCdChips() {
                cdViews.forEach { (mins, tv) ->
                    val sel = (mins == 0 && activeCdMin == 0) || (mins > 0 && activeCdMin == mins)
                    tv.setTextColor(if (sel) Color.WHITE else palette.textPrimary)
                    (tv.background as? GradientDrawable)?.setColor(if (sel) palette.activeGreen else palette.pillBg)
                }
            }
            listOf(tr("已关闭") to 0, tr("15分") to 15, tr("30分") to 30, tr("1小时") to 60, tr("2小时") to 120).forEach { (lbl, mins) ->
                val sel = (mins == 0 && activeCdMin == 0) || (mins > 0 && activeCdMin == mins)
                val tv = makeChipButton(act, lbl, if (sel) palette.activeGreen else palette.pillBg, if (sel) Color.WHITE else palette.textPrimary) {
                    activeCdMin = mins
                    refreshCdChips()
                    worker.execute {
                        val r = submit(ProviderContract.METHOD_SET_DEVICESPACE_PROP,
                            did,
                            Bundle().apply {
                                putString("did", did)
                                putString("propType", "countdown_minutes")
                                putInt("intValue", mins)
                            },
                        )
                        mainHandler.post {
                            cdLabel.text = r?.getString("message") ?: if (mins > 0) "$timerLabel · $mins min" else tr("定时关机")
                        }
                    }
                }
                tv.gravity = Gravity.CENTER
                tv.setPadding(dp(act, 6), dp(act, 9), dp(act, 6), dp(act, 9))
                tv.minWidth = dp(act, 48)
                (tv.layoutParams as LinearLayout.LayoutParams).apply {
                    weight = 1f
                    rightMargin = if (mins == 120) 0 else dp(act, 5)
                }
                cdViews.add(mins to tv)
                cdRow.addView(tv)
            }
            cdScroll.addView(cdRow)
            cdCard.addView(cdScroll)
            body.addView(cdCard)
        }

        scrollHost.addView(body)
        container.addView(scrollHost)
    }

    private fun makeCouiCard(ctx: Context, bg: Int): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(ctx, 16), dp(ctx, 16), dp(ctx, 16), dp(ctx, 16))
        background = GradientDrawable().apply {
            cornerRadius = dp(ctx, 24).toFloat()
            setColor(bg)
        }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(ctx, 12)
        }
    }

    // COUI switch widgets can be display-only in the host theme. The row owns the
    // gesture, and programmatic refreshes never run the user callback.
    private class FunctionSwitchRow(
        ctx: Context, palette: CouiSheetPalette, title: String, initial: Boolean,
        onChanged: (Boolean) -> Unit,
    ) : LinearLayout(ctx) {
        private var current = initial
        private val indicator = HostSheetUi.toggle(ctx, initial)
            ?: CouiToggleSwitchView(ctx, palette, initial) {}

        init {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(ctx, 8), 0, dp(ctx, 8))
            minimumHeight = dp(ctx, 48)
            addView(TextView(ctx).apply {
                text = title
                setTextColor(palette.textPrimary)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                paint.isFakeBoldText = true
                layoutParams = LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            })
            indicator.isClickable = false
            indicator.isFocusable = false
            indicator.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            addView(indicator)
            contentDescription = title
            isFocusable = true
            setOnClickListener {
                if (!isEnabled || indicator.visibility != View.VISIBLE) return@setOnClickListener
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                bind(!current, animate = true)
                onChanged(current)
            }
            bind(initial)
        }

        override fun onInterceptTouchEvent(ev: MotionEvent) = true

        override fun onInitializeAccessibilityNodeInfo(info: android.view.accessibility.AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(info)
            info.className = "android.widget.Switch"
            info.isCheckable = true
            info.isChecked = current
        }

        fun bind(value: Boolean?, animate: Boolean = false) {
            isEnabled = value != null
            indicator.visibility = if (value == null) View.INVISIBLE else View.VISIBLE
            stateDescription = when (value) { null -> "未同步"; true -> "已开启"; false -> "已关闭" }
            current = value ?: return
            when (indicator) {
                is android.widget.CompoundButton -> indicator.isChecked = value
                is CouiToggleSwitchView -> indicator.setChecked(value, animate)
            }
        }
    }

    private fun makeCouiSwitchRow(
        ctx: Context, palette: CouiSheetPalette, title: String, checked: Boolean,
        onChanged: (Boolean) -> Unit,
    ) = FunctionSwitchRow(ctx, palette, title, checked, onChanged)

    private fun formatSliderDisplayValue(v: Double, isFloat: Boolean, propType: String, unit: String): String = when {
        propType == "color-temperature" -> {
            val k = v.roundToInt()
            val tone = when {
                k <= 3300 -> "暖光"
                k <= 4500 -> "自然光"
                else -> "冷白光"
            }
            "${k}K · $tone"
        }
        unit.equals("celsius", true) || propType.contains("temperature") -> {
            if (isFloat) String.format(Locale.US, "%.1f°C", v) else "${v.roundToInt()}°C"
        }
        unit.equals("percentage", true) || propType == "brightness" || propType == "target-position" || propType == "target-humidity" -> "${v.roundToInt()}%"
        unit.equals("minutes", true) -> "${v.roundToInt()}分"
        unit.equals("seconds", true) -> "${(v / 60.0).roundToInt()}分"
        isFloat -> String.format(Locale.US, "%.1f", v)
        else -> v.roundToInt().toString()
    }

    private fun fillChipRow(scroll: HorizontalScrollView, row: LinearLayout) {
        scroll.isFillViewport = true
        for (i in 0 until row.childCount) {
            val chip = row.getChildAt(i) as TextView
            chip.gravity = Gravity.CENTER
            chip.setSingleLine()
            (chip.layoutParams as LinearLayout.LayoutParams).apply {
                weight = 1f
                if (i == row.childCount - 1) rightMargin = 0
            }
        }
        scroll.addView(row)
    }

    private fun makeChipButton(
        ctx: Context,
        label: String,
        bgColor: Int,
        textColor: Int,
        onClick: () -> Unit,
    ): TextView = TextView(ctx).apply {
        text = label
        setTextColor(textColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        paint.isFakeBoldText = true
        setPadding(dp(ctx, 16), dp(ctx, 8), dp(ctx, 16), dp(ctx, 8))
        background = GradientDrawable().apply {
            cornerRadius = dp(ctx, 999).toFloat()
            setColor(bgColor)
        }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            rightMargin = dp(ctx, 8)
        }
        setOnClickListener {
            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            onClick()
        }
    }

    private fun launchMijiaOrOverlay(act: Activity, did: String, openOverlay: Boolean) {
        if (openOverlay) {
            val i = Intent().apply {
                setClassName(ProviderContract.MODULE_PACKAGE, "${ProviderContract.MODULE_PACKAGE}.ui.overlay.OverlayPanelActivity")
                putExtra("target_did", did)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { act.startActivity(i) }
        }
    }

    private fun createHostBottomSheetDialog(act: Activity, cl: ClassLoader): Dialog? {
        val cls = ReflectCache.findClassOrNull("com.coui.appcompat.panel.COUIBottomSheetDialog", cl) ?: return null
        return runCatching {
            val styleId = runCatching {
                act.resources.getIdentifier("DefaultBottomSheetDialog", "style", act.packageName)
            }.getOrDefault(0)
            val dlg = if (styleId != 0) {
                cls.getConstructor(Context::class.java, Int::class.javaPrimitiveType).newInstance(act, styleId)
            } else {
                cls.getConstructor(Context::class.java).newInstance(act)
            } as? Dialog ?: return null

            // Configure exact ColorOS 17 wrap-content bottom sheet behavior (no fullscreen blank slab!)
            invokeBoolQuiet(cls, dlg, "setDraggable", true)
            invokeBoolQuiet(cls, dlg, "setCanPullUp", false)
            invokeBoolQuiet(cls, dlg, "setSkipCollapsed", true)
            invokeBoolQuiet(cls, dlg, "setFirstShowCollapsed", false)
            invokeBoolQuiet(cls, dlg, "setIsHandlePanel", false)
            invokeBoolQuiet(cls, dlg, "setIsShowInMaxHeight", true)
            invokeBoolQuiet(cls, dlg, "setExecuteNavColorAnimAfterDismiss", true)
            invokeIntQuiet(cls, dlg, "setHideDragViewHeight", 1)
            invokeBoolQuiet(cls, dlg, "setBackgroundBlur", true)
            invokeIntQuiet(cls, dlg, "setNavColor", Color.TRANSPARENT)
            dlg
        }.getOrNull()
    }

    private fun invokeBoolQuiet(cls: Class<*>, target: Any, methodName: String, value: Boolean) {
        runCatching {
            val m = cls.getMethod(methodName, Boolean::class.javaPrimitiveType)
            m.invoke(target, value)
        }
    }

    private fun invokeIntQuiet(cls: Class<*>, target: Any, methodName: String, value: Int) {
        runCatching {
            val m = cls.getMethod(methodName, Int::class.javaPrimitiveType)
            m.invoke(target, value)
        }
    }

    private fun toggleDeviceFromMyDevices(ctx: Context, did: String) {
        val target = hostDevices.firstOrNull { it.did == did } ?: return
        if (!target.online || !target.hasPowerSwitch || !busyDids.add(did)) return
        rebindHomeActivity()
        worker.execute {
            try {
                val res = HostProviderBridge.callProvider(
                    ctx.applicationContext,
                    ProviderContract.METHOD_TOGGLE_DEVICE,
                    did,
                    Bundle().apply { putString("did", did) },
                )
                if (res?.getBoolean("ok", false) == true) {
                    val newOn = res.getBoolean("newOn", false)
                    hostDevices = hostDevices.map { if (it.did == did) it.copy(powerOn = newOn) else it }
                } else {
                    mainHandler.post { Toast.makeText(ctx, res?.getString("message") ?: "电源切换失败", Toast.LENGTH_SHORT).show() }
                }
            } finally {
                busyDids.remove(did)
                mainHandler.post { rebindHomeActivity() }
            }
        }
    }

    private fun ensureObserver(act: Activity) {
        if (!observerRegistered.compareAndSet(false, true)) return
        val appCtx = act.applicationContext
        runCatching {
            appCtx.contentResolver.registerContentObserver(
                Uri.parse(ProviderContract.PROVIDER_URI_STR),
                true,
                object : ContentObserver(mainHandler) {
                    override fun onChange(selfChange: Boolean) {
                        activeHomeActivityRef?.get()?.let { refreshSnapshotAsync(it, syncCloud = false) }
                    }
                },
            )
            appCtx.registerReceiver(object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    activeHomeActivityRef?.get()?.let { refreshSnapshotAsync(it, syncCloud = false) }
                }
            }, IntentFilter(ProviderContract.ACTION_REFRESH_DEVICE_SPACE), Context.RECEIVER_EXPORTED)
        }
    }

    // Serialize reads so a slow pre-sync snapshot cannot overwrite a newer one.
    private val snapshotWorker = idleWorkers("MijiaSnapshot")

    private fun refreshSnapshotAsync(act: Activity, syncCloud: Boolean) {
        val appCtx = act.applicationContext
        snapshotWorker.execute {
            val b = HostProviderBridge.callProvider(
                appCtx,
                ProviderContract.METHOD_GET_DEVICESPACE_SNAPSHOT,
                null,
                Bundle().apply { putBoolean("sync", syncCloud) },
            ) ?: return@execute
            if (!b.getBoolean("ok", false)) return@execute
            myDevicesEnabled = b.getBoolean("myDevicesEnabled", true)
            prepend = b.getBoolean("prepend", true)
            customOrder = parseStringList(b.getString("customOrderJson"))
            hostDevices = parseDevices(b.getString("devicesJson"))
            saveLocalCache(appCtx, b)
            mainHandler.post {
                rebindHomeActivity()
                // ColorOS can reuse unchanged cards without invoking their bind method.
                val indicator = ReflectCache.findClassOrNull("com.oplus.mydevices.quickapp.homecard.view.IndicatorButtonView", act.classLoader)
                val cards = synchronized(boundOuterCardDids) { HashMap(boundOuterCardDids) }
                for ((view, id) in cards) {
                    if (view.isAttachedToWindow) bindCardImage(view, hostDevices.firstOrNull { it.did == id }, indicator)
                }
                mainHandler.removeCallbacks(refreshIcons)
                mainHandler.postDelayed(refreshIcons, 600L)
            }
        }
    }

    private val refreshIcons = Runnable { refreshBoundCardImagesInPlace() }

    private fun rebindHomeActivity() {
        val act = activeHomeActivityRef?.get() ?: return
        if (act.isFinishing || act.isDestroyed) return
        val method = savedListUpdaterMethod[act] ?: return
        val nativeCards = savedOriginalCards[act] ?: return
        val empty = savedOriginalEmpty[act] ?: false
        val noNet = savedOriginalNoNet[act] ?: false
        homeRebindingInternal = true
        try {
            method.invoke(act, nativeCards, empty, noNet)
        } catch (_: Throwable) {
        } finally {
            homeRebindingInternal = false
        }
    }

    private fun schedulePersistOrder(act: Activity?, fullOrder: List<String>) {
        if (act == null) return
        persistOrderRunnable?.let { mainHandler.removeCallbacks(it) }
        val r = Runnable {
            worker.execute {
                HostProviderBridge.callProvider(
                    act.applicationContext,
                    ProviderContract.METHOD_SAVE_DEVICESPACE_ORDER,
                    JSONArray(fullOrder).toString(),
                    Bundle().apply { putString("orderJson", JSONArray(fullOrder).toString()) },
                )
            }
        }
        persistOrderRunnable = r
        mainHandler.postDelayed(r, 220L)
    }

    private fun loadLocalCacheIfNeeded(ctx: Context) {
        if (hostDevices.isNotEmpty()) return
        runCatching {
            val p = ctx.applicationContext.getSharedPreferences("mijia_direct_host_snapshot_v1", Context.MODE_PRIVATE)
            if (!p.getBoolean("has_cache", false)) return
            myDevicesEnabled = p.getBoolean("myDevicesEnabled", true)
            prepend = p.getBoolean("prepend", true)
            customOrder = parseStringList(p.getString("customOrderJson", "[]"))
            hostDevices = parseDevices(p.getString("devicesJson", "[]"))
        }
    }

    private fun saveLocalCache(ctx: Context, b: Bundle) {
        runCatching {
            ctx.getSharedPreferences("mijia_direct_host_snapshot_v1", Context.MODE_PRIVATE).edit()
                .putBoolean("has_cache", true)
                .putBoolean("myDevicesEnabled", b.getBoolean("myDevicesEnabled", true))
                .putBoolean("prepend", b.getBoolean("prepend", true))
                .putString("customOrderJson", b.getString("customOrderJson", "[]"))
                .putString("devicesJson", b.getString("devicesJson", "[]"))
                .apply()
        }
    }

    private fun parseStringList(raw: String?): List<String> = runCatching {
        val arr = JSONArray(raw ?: "[]")
        List(arr.length()) { arr.optString(it) }.filter { it.isNotBlank() }
    }.getOrDefault(emptyList())

    private fun parseJsonArray(raw: String?): List<JSONObject> = runCatching {
        val arr = JSONArray(raw ?: "[]")
        List(arr.length()) { arr.getJSONObject(it) }
    }.getOrDefault(emptyList())

    private fun parseDevices(raw: String?): List<HostDev> = runCatching {
        val arr = JSONArray(raw ?: "[]")
        List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            HostDev(
                did = o.optString("did"),
                name = o.optString("name"),
                model = o.optString("model"),
                urn = o.optString("urn"),
                online = o.optBoolean("online", false),
                roomName = o.optString("roomName"),
                iconUrl = o.optString("icon"),
                category = o.optString("category"),
                powerOn = o.optBoolean("powerOn", false),
                hasPowerSwitch = o.optBoolean("hasPowerSwitch", false),
                sensorOnly = o.optBoolean("sensorOnly", false),
                isCamera = o.optBoolean("isCamera", false),
                sensorSummary = o.optString("sensorSummary"),
            )
        }
    }.getOrDefault(emptyList())

    private fun dp(ctx: Context, value: Int): Int =
        (value * ctx.resources.displayMetrics.density).toInt()
}
