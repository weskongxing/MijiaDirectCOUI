package com.mijiadirect.coui.xposed.systemui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.Drawable
import android.widget.ImageView
import java.lang.ref.WeakReference
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.mijiadirect.coui.ipc.ProviderContract
import com.mijiadirect.coui.xposed.HostProviderBridge
import com.mijiadirect.coui.xposed.ReflectCache
import com.mijiadirect.coui.xposed.XposedHookHelper
import org.json.JSONArray
import com.mijiadirect.coui.core.idleWorkers
import java.util.concurrent.atomic.AtomicBoolean

object SystemUiQsCardHook {
    private const val CARD_TAG = "mijia_direct_qs_plugin_card"

    private val installed = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val worker = idleWorkers("MijiaQsCardWorker")

    private const val QS = "com.oplus.systemui.plugins.qs"
    private var component = WeakReference<Any>(null)
    private var reserved = 0
    private var requested = 0
    private var tr = com.mijiadirect.coui.xposed.PanelText(0)
    private var mode = "auto"
    private var glassParams: Any? = null
    private val icons = android.util.LruCache<String, Bitmap>(32)
    @Volatile private var enabled = false
    private var devices = emptyList<CardDevice>()
    @Volatile private var screenOff = false
    private var busy = false
    private var again = false


    private data class CardDevice(val did: String, val name: String, val status: String,
                                  val active: Boolean, val togglable: Boolean, val icon: String)

    private fun field(obj: Any?, key: String) = ReflectCache.getFieldQuiet(obj, key)
    fun install(context: Context, cl: ClassLoader, initialFuseBundle: Bundle?) {
        if (!installed.compareAndSet(false, true)) return
        enabled = initialFuseBundle?.getBoolean("pluginEnabled") == true
        context.registerReceiver(object : android.content.BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: android.content.Intent) {
                screenOff = intent.action == android.content.Intent.ACTION_SCREEN_OFF
                renderAll()
                if (screenOff) mainHandler.removeCallbacks(refresh)
            }
        }, android.content.IntentFilter(android.content.Intent.ACTION_SCREEN_OFF).apply {
            addAction(android.content.Intent.ACTION_USER_PRESENT)
            addAction(android.content.Intent.ACTION_SCREEN_ON)
        }, Context.RECEIVER_NOT_EXPORTED)
        context.registerReceiver(object : android.content.BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: android.content.Intent) {
                if (intent.data?.schemeSpecificPart != ProviderContract.MODULE_PACKAGE) return
                if (intent.action == android.content.Intent.ACTION_PACKAGE_REMOVED) {
                    if (intent.getBooleanExtra(android.content.Intent.EXTRA_REPLACING, false)) return
                    packageGeneration++
                    enabled = false
                    devices = emptyList()
                    icons.evictAll()
                    renderAll()
                } else triggerRefresh()
            }
        }, android.content.IntentFilter(android.content.Intent.ACTION_PACKAGE_REMOVED).apply {
            addAction(android.content.Intent.ACTION_PACKAGE_ADDED)
            addDataScheme("package")
        }, Context.RECEIVER_NOT_EXPORTED)
        val config = ReflectCache.findClassOrNull("$QS.CellAreaConfig", cl) ?: return
        val calculator = ReflectCache.findClassOrNull("$QS.CellCalculatorManager", cl) ?: return
        val gap = ReflectCache.findMethod(config, "getC4Height") ?: return
        val allocate = ReflectCache.findMethod(calculator, "allocateCellSpace",
            Int::class.javaPrimitiveType!!, Boolean::class.javaPrimitiveType!!) ?: return
        // C4 is ColorOS's gap between the two grids. Account for the extra pixels
        // before SystemUI computes the number of rows per page.
        XposedHookHelper.hookAfter(gap) { chain, original ->
            if (chain.thisObject === areaConfig()) (original as Int) + reserved else original
        } ?: return
        XposedHookHelper.hookBefore(allocate) { chain ->
            val available = chain.args[0] as Int
            reserved = if (chain.args[1] == false && !SystemUiHook.isQsInEditMode &&
                areaConfig() != null && available - requested >= dp(context, 92)) requested else 0
            if (reserved == 0) XposedHookHelper.BeforeAction.Proceed
            else XposedHookHelper.BeforeAction.ProceedWithArgs(arrayOf(available - reserved, false))
        } ?: return
        val glass = ReflectCache.findClassOrNull("com.oplus.systemui.qs.base.res.drawable.FluidGlassTileDrawable", cl)
        glassParams = glass?.let { ReflectCache.getStaticFieldQuiet(it, "QS_TILE_STROKE_PARAMS") }
        ReflectCache.findClassOrNull("$QS.OplusQSRootViewComponent", cl)?.let { cls ->
            XposedHookHelper.hookAllMethods(cls, "onViewAttached") { chain ->
                val result = chain.proceed()
                component = WeakReference(chain.thisObject)
                requested = 0
                reserved = 0
                container()?.post { renderAll(); triggerRefresh() }
                result
            }
            for (name in listOf("enterEditMode", "enterAddingMode", "exitEditMode", "setQsVisible")) {
                XposedHookHelper.hookAllMethods(cls, name) { chain ->
                    val result = chain.proceed()
                    if (component.get() == null) component = WeakReference(chain.thisObject)
                    if (name != "setQsVisible") setEditing(name != "exitEditMode")
                    else if (chain.args.firstOrNull() != false) mainHandler.post { renderAll(); triggerRefresh() }
                    result
                }
            }
        }
        ReflectCache.findClassOrNull("com.oplus.systemui.plugins.qs.CellAreaProvider", cl)?.let { cls ->
            XposedHookHelper.hookAllMethods(cls, "setEditMode") { chain ->
                setEditing(chain.args.firstOrNull() == true)
                chain.proceed()
            }
        }
    }

    private fun setEditing(editing: Boolean) {
        SystemUiHook.isQsInEditMode = editing
        mainHandler.post { renderAll() }
    }

    private fun container() = field(component.get(), "panelContainer") as? ViewGroup
    private fun provider() = field(component.get(), "cellAreaProvider")
    private fun areaConfig() = field(provider(), "cellAreaConfig")

    private var packageGeneration = 0
    private var retry = false
    private val refresh = Runnable {
        val ctx = container()?.context ?: return@Runnable
        if (screenOff) return@Runnable
        if (busy) { again = true; return@Runnable }
        val generation = packageGeneration
        busy = true
        worker.execute {
            val bundle = runCatching { HostProviderBridge.callFromSysUiWithTileWake(
                ctx, ProviderContract.METHOD_GET_FAVORITE_DEVICES, null, null) }.getOrNull()
            // Only a complete provider reply can replace the last unlocked snapshot.
            val labels = com.mijiadirect.coui.xposed.PanelText(bundle?.getInt("panelLanguage") ?: 0)
            val snapshot = bundle?.takeIf { it.getBoolean("ok") && it.containsKey("pluginEnabled") &&
                it.containsKey("authorized") }?.getString("devicesJson")?.let { parse(it, labels) }
            mainHandler.post {
                busy = false
                if (generation == packageGeneration && bundle != null && snapshot != null) {
                    retry = false
                    val nextMode = bundle.getString("cardStyle").orEmpty()
                    val changed = mode != nextMode || snapshot != devices || tr != labels
                    tr = labels
                    mode = nextMode
                    enabled = bundle.getBoolean("pluginEnabled") && bundle.getBoolean("authorized")
                    val remove = !enabled && devices.isNotEmpty()
                    devices = if (enabled) snapshot else emptyList()
                    if (changed || remove) renderAll()
                } else if (generation == packageGeneration && !retry && !screenOff) {
                    retry = true
                    mainHandler.postDelayed({ triggerRefresh() }, 1500)
                }
                if (again) { again = false; triggerRefresh() }
            }
            if (snapshot == null || !bundle.getBoolean("pluginEnabled") ||
                !bundle.getBoolean("authorized")) return@execute
            var loaded = false
            for (url in snapshot.map { it.icon }.distinct()) {
                if (screenOff) break
                if (url.isBlank() || icons.get(url) != null) continue
                runCatching {
                    val png = HostProviderBridge.callProvider(ctx, ProviderContract.METHOD_GET_DEVICE_ICON,
                        url, Bundle().apply { putString("url", url) })?.getByteArray("png") ?: return@runCatching
                    val icon = BitmapFactory.decodeByteArray(png, 0, png.size) ?: return@runCatching
                    icons.put(url, icon)
                    loaded = true
                }
            }
            if (loaded) mainHandler.post { renderAll() }
        }
    }

    fun triggerRefresh() {
        mainHandler.removeCallbacks(refresh)
        mainHandler.postDelayed(refresh, 100)
    }

    private fun parse(raw: String?, tr: com.mijiadirect.coui.xposed.PanelText) = runCatching {
        val arr = JSONArray(raw ?: "[]")
        List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            val online = o.optBoolean("online")
            val known = o.optBoolean("knownPowerState")
            val on = o.optBoolean("powerOn")
            val sensor = o.optBoolean("sensorOnly")
            val status = when {
                !online -> tr("离线")
                sensor -> o.optString("sensorSummary").ifBlank { tr("在线") }
                !known -> tr("在线")
                on -> tr("已开启")
                else -> tr("已关闭")
            }
            CardDevice(o.getString("did"), o.getString("name"), status, online && (!known || on),
                online && known && !sensor && !o.optBoolean("isCamera"), o.optString("icon"))
        }
    }.getOrNull()

    private fun renderAll() {
        runCatching { layoutPanel() }.onFailure { XposedHookHelper.logError("MijiaPanel", "Layout failed", it) }
    }

    private fun layoutPanel() {
        val parent = container() ?: return
        val top = field(component.get(), "personalContainerView") as? View ?: return
        val lower = field(component.get(), "otherTilesContainerView") as? View ?: return
        val ctx = parent.context
        val portrait = ctx.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
        val rows = if (enabled && portrait && unlocked(ctx)) PanelTileLayout.rows(devices.size, mode) else 0
        // Editing stretches the upper container. Measure a single 1x1 column
        // instead of using that temporary height as the next grid size.
        val pitch = (lower as? ViewGroup)?.getChildAt(0)?.width
            ?.takeIf { it > 0 && it <= parent.width / 4 }
            ?: (top.height / 4).takeIf { it > 0 }
            ?: dp(ctx, 76)
        val height = pitch * rows
        val old = parent.findViewWithTag<View>(CARD_TAG)
        if (height != requested || height != reserved) {
            requested = height
            ReflectCache.invokeQuiet(provider(), "updateCellAreaConfig")
            // ColorOS may keep the same small-tile row count and skip applying
            // the new constraints when only the strip height changes.
            if (!SystemUiHook.isQsInEditMode && portrait) {
                ReflectCache.invokeQuiet(component.get(), "updateResource", "MijiaPanel", false)
            }
        }
        if (height == 0 || height != reserved || top.width == 0) {
            if (old != null) parent.removeView(old)
            return
        }
        val width = pitch * 4 - dp(ctx, 14)
        val panel = old as? LinearLayout ?: LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            tag = CARD_TAG
            id = View.generateViewId()
            followTiles(this, lower as ViewGroup)
            addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                v.visibility = if (v.top >= top.bottom && v.bottom <= lower.top) View.VISIBLE else View.INVISIBLE
            }
        }
        val lp = parent.javaClass.classLoader.loadClass("androidx.constraintlayout.widget.ConstraintLayout\$LayoutParams")
            .getConstructor(Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
            .newInstance(width, height - dp(ctx, 14)) as ViewGroup.MarginLayoutParams
        ReflectCache.setFieldQuiet(lp, "topToBottom", top.id)
        ReflectCache.setFieldQuiet(lp, "leftToLeft", 0)
        ReflectCache.setFieldQuiet(lp, "rightToRight", 0)
        lp.topMargin = dp(ctx, 2)
        if (old == null) parent.addView(panel, lp) else if (old.height != lp.height || old.width != width) old.layoutParams = lp
        val previous = (panel.getChildAt(0) as? Pages)?.takeIf { it.count > 1 }?.page ?: 0
        panel.removeAllViews()
        glass(panel, if (rows == 1) 23 else 30)
        val inset = dp(ctx, 6)
        panel.setPadding(inset, inset, inset, inset)
        val capacity = PanelTileLayout.capacity(devices.size, rows)
        val pages = PanelTileLayout.pages(devices.size, rows)
        val detailed = rows == 2 && capacity == 4
        val w = width - 2 * inset
        val scroller = Pages(ctx, w, pages, previous)
        panel.addView(scroller, -1, -1)
        val strip = LinearLayout(ctx)
        scroller.addView(strip, -2, -1)
        repeat(pages) { p ->
            val page = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            strip.addView(page, w, -1)
            val cols = if (detailed) 2 else minOf(4, devices.size + 1)
            repeat(rows) { y ->
                val line = LinearLayout(ctx)
                page.addView(line, LinearLayout.LayoutParams(-1, 0, 1f))
                repeat(cols) { col ->
                    val index = p * capacity + y * cols + col
                    val item = if (index > devices.size) View(ctx)
                        else cell(ctx, devices.getOrNull(index), !detailed)
                    line.addView(item, LinearLayout.LayoutParams(0, -1, 1f))
                }
            }
        }
    }

    private class Pages(ctx: Context, val pitch: Int, val count: Int, initial: Int) :
        android.widget.HorizontalScrollView(ctx) {
        var page = initial.coerceIn(0, count - 1)
        init {
            isHorizontalScrollBarEnabled = false
            overScrollMode = OVER_SCROLL_NEVER
            post { scrollTo(page * pitch, 0) }
        }
        override fun dispatchTouchEvent(e: android.view.MotionEvent): Boolean {
            if (count > 1 && e.actionMasked == android.view.MotionEvent.ACTION_DOWN)
                parent.requestDisallowInterceptTouchEvent(true)
            return super.dispatchTouchEvent(e)
        }
        override fun fling(velocityX: Int) {
            val target = page + velocityX.compareTo(0)
            if (target in 0 until count) snap(target)
        }
        private fun snap(target: Int) {
            page = target.coerceIn(0, count - 1)
            smoothScrollTo(page * pitch, 0)
        }
        override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
            val before = page
            val handled = super.onTouchEvent(e)
            if (before == page && (e.actionMasked == android.view.MotionEvent.ACTION_UP ||
                    e.actionMasked == android.view.MotionEvent.ACTION_CANCEL))
                snap((scrollX + pitch / 2) / pitch)
            return handled
        }
    }

    private fun followTiles(panel: View, grid: ViewGroup) {
        val sync = android.view.ViewTreeObserver.OnPreDrawListener {
            val tile = grid.getChildAt(0)
            if (tile != null) {
                val fade = tile.transitionAlpha
                panel.alpha = if (grid.visibility == View.VISIBLE) grid.alpha * tile.alpha * fade else 0f
                panel.translationY = grid.translationY + tile.translationY
                panel.scaleX = tile.scaleX
                panel.scaleY = tile.scaleY
            }
            true
        }
        panel.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = v.viewTreeObserver.addOnPreDrawListener(sync)
            override fun onViewDetachedFromWindow(v: View) = v.viewTreeObserver.removeOnPreDrawListener(sync)
        })
    }

    // Mask only the OEM highlight. Keep the content and glass fill opaque.
    private class FadedEdge(private val edge: Drawable) : Drawable() {
        private val mask = android.graphics.Paint().apply {
            blendMode = android.graphics.BlendMode.DST_IN
        }

        override fun onBoundsChange(b: android.graphics.Rect) {
            edge.bounds = b
            if (b.isEmpty) return
            val ramp = intArrayOf(0, 0x16ffffff, 0x7fffffff, 0xe9ffffff.toInt(), -1,
                -1, 0xe9ffffff.toInt(), 0x7fffffff, 0x16ffffff, 0)
            mask.shader = android.graphics.LinearGradient(b.left.toFloat(), 0f, b.right.toFloat(), 0f,
                ramp, floatArrayOf(0f,.04f,.10f,.16f,.20f,.80f,.84f,.90f,.96f,1f),
                android.graphics.Shader.TileMode.CLAMP)
        }

        override fun draw(canvas: android.graphics.Canvas) {
            val save = canvas.saveLayerAlpha(0f, 0f, bounds.right.toFloat(), bounds.bottom.toFloat(), 155)
            edge.draw(canvas)
            canvas.drawRect(bounds, mask)
            canvas.restoreToCount(save)
        }

        override fun setAlpha(alpha: Int) { edge.alpha = alpha; invalidateSelf() }
        override fun setColorFilter(filter: android.graphics.ColorFilter?) { edge.colorFilter = filter; invalidateSelf() }
        override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
    }

    private fun glass(panel: View, radius: Int) {
        val ctx = panel.context
        val r = dp(ctx, radius).toFloat()
        val fill = GradientDrawable().apply {
            cornerRadius = r
            setColor(0x1cffffff)
        }
        panel.background = fill
        val edge = runCatching {
            val params = glassParams ?: return@runCatching null
            val type = panel.parent.javaClass.classLoader.loadClass("com.coui.appcompat.shadowedge.COUIShadowEdgeDrawable")
            val drawable = type.getDeclaredConstructor().newInstance() as Drawable
            fun set(method: String, vararg args: Any?) = ReflectCache.invokeQuiet(drawable, method, *args)
            set("setEdgeEnable", true)
            set("setShadowEnable", true)
            set("setIsDarkMode", field(params, "isDarkMode"))
            for (key in listOf("cornerType", "edgeStyle", "shadowStyle", "lineWidth", "lineAlpha", "lineAngle", "fadeWidthScale")) {
                set("set" + key.replaceFirstChar { it.uppercase() }, field(params, key))
            }
            set("setFadeAlpha", field(params, "fadeAlphaIn"), field(params, "fadeAlphaOut"))
            set("setCornerRadius", r)
            set("setWeight", 1f)
            drawable
        }.getOrNull()
        if (edge == null) fill.setStroke(2, 0x44ffffff)
        panel.foreground = edge?.let { FadedEdge(it) }
        panel.contentDescription = tr("米家直连")
    }

    private fun cell(ctx: Context, d: CardDevice?, small: Boolean): View {
        val row = LinearLayout(ctx).apply {
            gravity = if (small) Gravity.CENTER else Gravity.CENTER_VERTICAL
            setPadding(dp(ctx, 4), 0, dp(ctx, 4), 0)
            contentDescription = if (d == null) tr("全部设备") else d.name + "，" + d.status
            setOnClickListener { open(ctx, d?.did) }
            if (d != null) setOnLongClickListener { open(ctx, null); true }
        }
        val size = dp(ctx, if (small) 48 else 39)
        val bitmap = d?.let { icons.get(it.icon) }
        val icon = if (bitmap != null) ImageView(ctx).apply {
            setImageBitmap(bitmap)
            scaleType = ImageView.ScaleType.FIT_CENTER
            val pad = dp(ctx, 5)
            setPadding(pad, pad, pad, pad)
        } else label(ctx, if (d == null) "•••" else PanelTileLayout.label(d.name).take(1), 15f).apply {
            gravity = Gravity.CENTER
        }
        icon.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(if (d?.togglable == true && d.active) 0x6645cd8c else 0x25ffffff)
        }
        if (d?.togglable == true) {
            icon.contentDescription = tr("切换") + d.name
            icon.setOnClickListener { toggle(ctx, d) }
            icon.setOnLongClickListener { open(ctx, d.did); true }
        }
        row.addView(icon, size, size)
        if (!small) {
            val texts = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(ctx, 6), 0, 0, 0)
                addView(label(ctx, d?.let { PanelTileLayout.label(it.name) } ?: tr("全部设备"), 13f))
                addView(label(ctx, d?.let { PanelTileLayout.reading(it.status) } ?: tr("打开面板 ↗"), 11f).apply {
                    setTextColor(if (d?.active == true && d.togglable) 0xff97fbc3.toInt() else 0xccffffff.toInt())
                })
            }
            row.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
        }
        return row
    }

    private fun label(ctx: Context, value: String, sp: Float) = TextView(ctx).apply {
        text = value
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        setTextColor(Color.WHITE)
        isSingleLine = true
        ellipsize = TextUtils.TruncateAt.END
        paint.isFakeBoldText = true
    }

    private fun unlocked(ctx: Context) = !screenOff && !SystemUiHook.isQsInEditMode &&
        ctx.getSystemService(android.app.KeyguardManager::class.java)?.isDeviceLocked == false

    private fun open(ctx: Context, did: String?) {
        if (unlocked(ctx)) SystemUiHook.collapseControlCenterAndLaunchOverlay(ctx, did)
    }

    private val pending = mutableSetOf<String>()
    private fun toggle(ctx: Context, d: CardDevice) {
        if (!unlocked(ctx) || d !in devices || !pending.add(d.did)) return
        worker.execute {
            val result = runCatching {
                HostProviderBridge.callProvider(ctx, ProviderContract.METHOD_TOGGLE_DEVICE,
                    d.did, Bundle().apply { putString("did", d.did); putBoolean("targetOn", !d.active) })
            }.getOrNull()
            mainHandler.post {
                pending.remove(d.did)
                if (result?.getBoolean("ok") != true && result?.getBoolean("safetyLocked") != true) {
                    android.widget.Toast.makeText(ctx, tr("控制失败，请稍后重试"), android.widget.Toast.LENGTH_SHORT).show()
                }
                triggerRefresh()
            }
        }
    }

    private fun dp(ctx: Context, value: Int) = (value * ctx.resources.displayMetrics.density).toInt()
}
