package com.mijiadirect.coui.xposed.systemui

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.mijiadirect.coui.ipc.ProviderContract
import com.mijiadirect.coui.xposed.HostProviderBridge
import com.mijiadirect.coui.xposed.ReflectCache
import com.mijiadirect.coui.xposed.XposedHookHelper
import org.json.JSONArray
import java.lang.ref.WeakReference
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

object SystemUiQsCardHook {
    private const val CARD_TAG = "mijia_direct_qs_plugin_card"

    private val installed = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "MijiaQsCardWorker").apply { isDaemon = true }
    }

    @Volatile
    private var pluginEnabled = false

    @Volatile
    private var cardStyle = "horizontal"

    @Volatile
    private var frostedBg = true

    @Volatile
    private var exitEditCooldownUntilMs = 0L

    @Volatile
    private var lastFetchMs = 0L

    @Volatile
    private var rootViewRef: WeakReference<FrameLayout>? = null

    @Volatile
    private var cellAreaProviderRef: WeakReference<Any>? = null

    private data class CardDevice(
        val did: String,
        val name: String,
        val room: String,
        val online: Boolean,
        val powerOn: Boolean,
        val isCamera: Boolean,
        val hasPower: Boolean,
        val sensorOnly: Boolean,
        val summary: String,
    )

    @Volatile
    private var cachedDevices: List<CardDevice> = emptyList()

    fun install(context: Context, cl: ClassLoader, initialFuseBundle: Bundle?) {
        if (!installed.compareAndSet(false, true)) return
        if (initialFuseBundle != null) {
            pluginEnabled = initialFuseBundle.getBoolean("pluginEnabled", false)
            cardStyle = initialFuseBundle.getString("cardStyle", "horizontal")
            frostedBg = initialFuseBundle.getBoolean("frostedBg", true)
        }

        // 1. CellCalculatorManager.allocateCellSpace(int, boolean) -> reserve 88dp row in portrait when card active
        ReflectCache.findClassOrNull("com.oplus.systemui.plugins.qs.CellCalculatorManager", cl)?.let { calcCls ->
            ReflectCache.findMethod(calcCls, "allocateCellSpace", Int::class.javaPrimitiveType!!, Boolean::class.javaPrimitiveType!!)?.let { m ->
                XposedHookHelper.hookBefore(m) { chain ->
                    ReflectCache.getFieldQuiet(chain.thisObject, "cellAreaProvider")?.let {
                        cellAreaProviderRef = WeakReference(it)
                    }
                    val isLandscape = chain.args[1] as? Boolean ?: false
                    if (pluginEnabled && !SystemUiHook.isQsInEditMode && !isLandscape) {
                        val heightPx = chain.args[0] as? Int ?: 0
                        val rowReservePx = dp(context, 88)
                        if (heightPx > rowReservePx * 3) {
                            val newArgs = chain.args.toTypedArray()
                            newArgs[0] = heightPx - rowReservePx
                            return@hookBefore XposedHookHelper.BeforeAction.ProceedWithArgs(newArgs)
                        }
                    }
                    XposedHookHelper.BeforeAction.Proceed
                }
            }
        }

        // 2. OplusQSRootView
        ReflectCache.findClassOrNull("com.oplus.systemui.plugins.qs.OplusQSRootView", cl)?.let { rootCls ->
            for (mName in listOf("onFinishInflate", "onConfigurationChanged")) {
                XposedHookHelper.hookAllMethods(rootCls, mName) { chain ->
                    val res = chain.proceed()
                    val fl = chain.thisObject as? FrameLayout
                    if (fl != null) {
                        rootViewRef = WeakReference(fl)
                        mainHandler.post { syncCardInRoot(fl, forceFetch = true) }
                    }
                    res
                }
            }
            ReflectCache.findMethod(rootCls, "setAlpha", Float::class.javaPrimitiveType!!)?.let { m ->
                XposedHookHelper.hookAfter(m) { chain, res ->
                    val alpha = chain.args[0] as? Float ?: 1f
                    val fl = chain.thisObject as? FrameLayout
                    val card = fl?.findViewWithTag<View>(CARD_TAG)
                    if (card != null) {
                        if (alpha <= 0.08f) {
                            card.visibility = View.GONE
                        } else if (pluginEnabled && !SystemUiHook.isQsInEditMode && SystemClock.elapsedRealtime() >= exitEditCooldownUntilMs) {
                            card.visibility = View.VISIBLE
                            card.alpha = alpha
                            if (alpha >= 0.96f && SystemClock.elapsedRealtime() - lastFetchMs > 4_500L) {
                                mainHandler.postDelayed({ fl.let { syncCardInRoot(it, forceFetch = true) } }, 260L)
                            }
                        }
                    }
                    res
                }
            }
        }

        // 3. OplusQSRootViewComponent edit mode / visibility / resource hooks
        ReflectCache.findClassOrNull("com.oplus.systemui.plugins.qs.OplusQSRootViewComponent", cl)?.let { compCls ->
            XposedHookHelper.hookAllMethods(compCls, "enterEditMode") { chain ->
                onEditModeChanged(true)
                chain.proceed()
            }
            XposedHookHelper.hookAllMethods(compCls, "enterAddingMode") { chain ->
                onEditModeChanged(true)
                chain.proceed()
            }
            XposedHookHelper.hookAllMethods(compCls, "exitEditMode") { chain ->
                val res = chain.proceed()
                onEditModeChanged(false)
                res
            }
            for (mName in listOf("setQsVisible", "setListening", "onViewAttached", "updateResource")) {
                XposedHookHelper.hookAllMethods(compCls, mName) { chain ->
                    val res = chain.proceed()
                    rootViewRef?.get()?.let { fl ->
                        mainHandler.postDelayed({ syncCardInRoot(fl, forceFetch = mName == "setQsVisible") }, 80L)
                    }
                    res
                }
            }
        }

        // 4. CellAreaProvider.setEditMode
        ReflectCache.findClassOrNull("com.oplus.systemui.plugins.qs.CellAreaProvider", cl)?.let { capCls ->
            XposedHookHelper.hookAllMethods(capCls, "setEditMode") { chain ->
                val editing = chain.args.firstOrNull() as? Boolean ?: false
                onEditModeChanged(editing)
                chain.proceed()
            }
        }

        XposedHookHelper.logInfo("SysUiQsCard", "Installed SystemUI QS plugin card hooks")
    }

    private fun onEditModeChanged(editing: Boolean) {
        SystemUiHook.isQsInEditMode = editing
        val fl = rootViewRef?.get()
        if (editing) {
            mainHandler.post {
                fl?.findViewWithTag<View>(CARD_TAG)?.let {
                    it.alpha = 0f
                    it.visibility = View.GONE
                }
                cellAreaProviderRef?.get()?.let { ReflectCache.invokeQuiet(it, "updateCellAreaConfig") }
            }
        } else {
            exitEditCooldownUntilMs = SystemClock.elapsedRealtime() + 400L
            mainHandler.postDelayed({
                if (!SystemUiHook.isQsInEditMode) {
                    fl?.let { syncCardInRoot(it, forceFetch = true) }
                }
            }, 400L)
        }
    }

    fun triggerRefresh() {
        rootViewRef?.get()?.let { fl -> mainHandler.post { syncCardInRoot(fl, forceFetch = true) } }
    }

    private fun syncCardInRoot(root: FrameLayout, forceFetch: Boolean) {
        val ctx = root.context
        if (forceFetch || SystemClock.elapsedRealtime() - lastFetchMs > 5_000L) {
            lastFetchMs = SystemClock.elapsedRealtime()
            worker.execute {
                val b = HostProviderBridge.callFromSysUiWithTileWake(ctx, ProviderContract.METHOD_GET_FAVORITE_DEVICES, null, null)
                    ?: return@execute
                pluginEnabled = b.getBoolean("pluginEnabled", false)
                cardStyle = b.getString("cardStyle", "horizontal")
                frostedBg = b.getBoolean("frostedBg", true)
                cachedDevices = parseCardDevices(b.getString("devicesJson"))
                mainHandler.post { renderCard(root) }
            }
        } else {
            renderCard(root)
        }
    }

    private fun renderCard(root: FrameLayout) {
        val existing = root.findViewWithTag<View>(CARD_TAG)
        val isLandscape = root.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        if (!pluginEnabled || SystemUiHook.isQsInEditMode || isLandscape || cachedDevices.isEmpty()) {
            existing?.visibility = View.GONE
            return
        }
        val ctx = root.context
        val isDark = (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val card = (existing as? LinearLayout) ?: LinearLayout(ctx).apply {
            tag = CARD_TAG
            orientation = LinearLayout.VERTICAL
            val lp = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM,
            ).apply {
                leftMargin = dp(ctx, 16)
                rightMargin = dp(ctx, 16)
                bottomMargin = dp(ctx, 18)
            }
            root.addView(this, lp)
        }

        card.visibility = View.VISIBLE
        card.removeAllViews()
        card.setPadding(dp(ctx, 12), dp(ctx, 10), dp(ctx, 12), dp(ctx, 10))
        card.background = GradientDrawable().apply {
            cornerRadius = dp(ctx, 22).toFloat()
            val bgColor = when {
                isDark && frostedBg -> Color.argb(176, 36, 39, 46)
                isDark -> Color.rgb(38, 40, 46)
                frostedBg -> Color.argb(198, 248, 250, 252)
                else -> Color.WHITE
            }
            setColor(bgColor)
            setStroke(dp(ctx, 1), if (isDark) Color.argb(38, 255, 255, 255) else Color.argb(24, 0, 0, 0))
        }

        val textPrimary = if (isDark) Color.WHITE else Color.rgb(24, 26, 30)
        val textSecondary = if (isDark) Color.argb(175, 255, 255, 255) else Color.argb(150, 0, 0, 0)

        // Header row
        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(TextView(ctx).apply {
            text = "米家直连"
            setTextColor(textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            paint.isFakeBoldText = true
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        header.addView(TextView(ctx).apply {
            text = "悬浮面板 ↗"
            setTextColor(Color.parseColor("#2AD181"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(ctx, 10), dp(ctx, 4), dp(ctx, 10), dp(ctx, 4))
            background = GradientDrawable().apply {
                cornerRadius = dp(ctx, 999).toFloat()
                setColor(Color.argb(32, 42, 209, 129))
            }
            setOnClickListener { SystemUiHook.collapseControlCenterAndLaunchOverlay(ctx, null) }
        })
        card.addView(header)

        // Device chips (horizontal scroll strip or 2x2 grid)
        val topDevices = cachedDevices.take(if (cardStyle == "grid") 4 else 10)
        if (cardStyle == "grid") {
            val rows = topDevices.chunked(2)
            rows.forEach { pair ->
                val rowView = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, dp(ctx, 8), 0, 0)
                }
                pair.forEachIndexed { idx, d ->
                    val tile = buildDeviceChipView(ctx, d, isDark, textPrimary, textSecondary)
                    rowView.addView(
                        tile,
                        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                            if (idx == 0) rightMargin = dp(ctx, 8)
                        },
                    )
                }
                if (pair.size == 1) {
                    rowView.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
                }
                card.addView(rowView)
            }
        } else {
            val hsv = object : HorizontalScrollView(ctx) {
                override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
                    if (ev.actionMasked == MotionEvent.ACTION_DOWN || ev.actionMasked == MotionEvent.ACTION_MOVE) {
                        parent?.requestDisallowInterceptTouchEvent(true)
                        ReflectCache.invokeQuiet(root, "setDisallowChildIntercept", false)
                    }
                    return super.dispatchTouchEvent(ev)
                }
            }.apply {
                isHorizontalScrollBarEnabled = false
                setPadding(0, dp(ctx, 8), 0, 0)
            }
            val strip = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
            topDevices.forEach { d ->
                val chip = buildDeviceChipView(ctx, d, isDark, textPrimary, textSecondary)
                strip.addView(
                    chip,
                    LinearLayout.LayoutParams(dp(ctx, 118), ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        rightMargin = dp(ctx, 8)
                    },
                )
            }
            hsv.addView(strip)
            card.addView(hsv)
        }
    }

    private fun buildDeviceChipView(
        ctx: Context,
        d: CardDevice,
        isDark: Boolean,
        textPrimary: Int,
        textSecondary: Int,
    ): View {
        val active = d.online && (!d.hasPower || d.powerOn)
        val chip = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(ctx, 10), dp(ctx, 8), dp(ctx, 10), dp(ctx, 8))
            background = GradientDrawable().apply {
                cornerRadius = dp(ctx, 16).toFloat()
                setColor(
                    when {
                        active -> Color.argb(if (isDark) 58 else 36, 42, 209, 129)
                        isDark -> Color.argb(30, 255, 255, 255)
                        else -> Color.argb(18, 0, 0, 0)
                    },
                )
            }
        }
        chip.addView(TextView(ctx).apply {
            text = d.name
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            paint.isFakeBoldText = active
        })
        chip.addView(TextView(ctx).apply {
            text = when {
                !d.online -> "离线"
                d.sensorOnly -> d.summary.ifBlank { "监测中" }
                !d.hasPower -> "在线就绪"
                d.isCamera -> if (d.powerOn) "监控中" else "休眠"
                d.powerOn -> "已开启"
                else -> "已关闭"
            }
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(if (active) Color.parseColor("#2AD181") else textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        })
        chip.setOnClickListener {
            if (!d.online || !d.hasPower || d.isCamera || d.sensorOnly) {
                SystemUiHook.collapseControlCenterAndLaunchOverlay(ctx, d.did)
            } else {
                worker.execute {
                    val res = HostProviderBridge.callFromSysUiWithTileWake(
                        ctx,
                        ProviderContract.METHOD_TOGGLE_DEVICE,
                        d.did,
                        Bundle().apply { putString("did", d.did) },
                    )
                    if (res?.getBoolean("ok", false) == true) {
                        val newOn = res.getBoolean("newOn", !d.powerOn)
                        cachedDevices = cachedDevices.map { if (it.did == d.did) it.copy(powerOn = newOn) else it }
                        rootViewRef?.get()?.let { fl -> mainHandler.post { renderCard(fl) } }
                    }
                }
            }
        }
        chip.setOnLongClickListener {
            SystemUiHook.collapseControlCenterAndLaunchOverlay(ctx, d.did)
            true
        }
        return chip
    }

    private fun parseCardDevices(raw: String?): List<CardDevice> = runCatching {
        val arr = JSONArray(raw ?: "[]")
        List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            CardDevice(
                did = o.optString("did"),
                name = o.optString("name"),
                room = o.optString("roomName"),
                online = o.optBoolean("online", false),
                powerOn = o.optBoolean("powerOn", false),
                isCamera = o.optBoolean("isCamera", false),
                hasPower = o.optBoolean("hasPowerSwitch", false),
                sensorOnly = o.optBoolean("sensorOnly", false),
                summary = o.optString("sensorSummary"),
            )
        }
    }.getOrDefault(emptyList())

    private fun dp(ctx: Context, value: Int): Int =
        (value * ctx.resources.displayMetrics.density).toInt()
}
