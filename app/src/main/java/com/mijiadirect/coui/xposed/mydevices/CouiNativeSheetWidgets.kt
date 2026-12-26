package com.mijiadirect.coui.xposed.mydevices

import com.mijiadirect.coui.core.spec.DeviceControls
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Authentic ColorOS 17 / COUI 17 native widgets built purely with Android Canvas/Views
 * so they render pixel-perfectly inside com.heytap.mydevices without relying on
 * obfuscated host resource IDs or stock Material widgets.
 */
internal data class CouiSheetPalette(
    val isDark: Boolean,
    val sheetBg: Int,
    val cardBg: Int,
    val pillBg: Int,
    val trackBg: Int,
    val activeGreen: Int,
    val chartBlue: Int,
    val textPrimary: Int,
    val textSecondary: Int,
    val textTertiary: Int,
    val divider: Int,
    val dangerRed: Int,
) {
    companion object {
        fun of(isDark: Boolean): CouiSheetPalette = if (isDark) {
            CouiSheetPalette(
                isDark = true,
                sheetBg = Color.rgb(20, 21, 23),
                cardBg = Color.argb(25, 255, 255, 255),
                pillBg = Color.argb(40, 255, 255, 255),
                trackBg = Color.rgb(50, 52, 58),
                activeGreen = Color.rgb(34, 175, 52),
                chartBlue = Color.rgb(45, 156, 255),
                textPrimary = Color.rgb(235, 235, 235),
                textSecondary = Color.rgb(180, 180, 180),
                textTertiary = Color.rgb(112, 115, 124),
                divider = Color.argb(26, 255, 255, 255),
                dangerRed = Color.rgb(255, 92, 92),
            )
        } else {
            CouiSheetPalette(
                isDark = false,
                sheetBg = Color.rgb(242, 243, 246),
                cardBg = Color.WHITE,
                pillBg = Color.rgb(230, 232, 237),
                trackBg = Color.rgb(220, 223, 230),
                activeGreen = Color.rgb(0, 179, 107),
                chartBlue = Color.rgb(30, 136, 229),
                textPrimary = Color.rgb(20, 21, 23),
                textSecondary = Color.rgb(104, 108, 118),
                textTertiary = Color.rgb(142, 146, 156),
                divider = Color.argb(20, 0, 0, 0),
                dangerRed = Color.rgb(229, 57, 53),
            )
        }
    }
}

internal enum class HeroGlyph {
    POWER, FAN_1, FAN_2, FAN_3, DROPLET, SNOW, HEAT, WIND, AUTO, CAMERA, REFRESH, OPEN, PAUSE, CLOSE, TEXT
}

/**
 * Circular COUI 17 action button (matches ColorOS 17 FreeBuds 7i 降噪/关闭/通透 buttons).
 */
internal class CouiHeroCircleView(
    context: Context,
    private val palette: CouiSheetPalette,
    private val glyph: HeroGlyph,
    private val glyphText: String = "",
    initialActive: Boolean = false,
) : View(context) {
    private val d = context.resources.displayMetrics.density
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }

    var active: Boolean = initialActive
        set(value) {
            if (field != value) {
                field = value
                ((parent as? LinearLayout)?.getChildAt(1) as? TextView)?.setTextColor(
                    if (value) palette.textPrimary else palette.textSecondary)
                invalidate()
            }
        }

    init {
        if (Build.VERSION.SDK_INT >= 29) isForceDarkAllowed = false
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val r = min(width, height) / 2f

        bgPaint.color = if (active) palette.activeGreen else palette.pillBg
        canvas.drawCircle(cx, cy, r, bgPaint)

        val fg = if (active) Color.WHITE else palette.textPrimary
        strokePaint.color = fg
        strokePaint.strokeWidth = 2.1f * d
        fillPaint.color = fg
        textPaint.color = fg

        val s = r * 0.44f
        when (glyph) {
            HeroGlyph.POWER -> {
                val arc = RectF(cx - s, cy - s, cx + s, cy + s)
                canvas.drawArc(arc, -52f, 284f, false, strokePaint)
                canvas.drawLine(cx, cy - s * 1.12f, cx, cy - s * 0.15f, strokePaint)
            }
            HeroGlyph.FAN_1, HeroGlyph.FAN_2, HeroGlyph.FAN_3 -> {
                val num = when (glyph) {
                    HeroGlyph.FAN_1 -> "1"
                    HeroGlyph.FAN_2 -> "2"
                    else -> "3"
                }
                // Subtle arc + bold gear numeral
                val arc = RectF(cx - s * 1.05f, cy - s * 1.05f, cx + s * 1.05f, cy + s * 1.05f)
                strokePaint.alpha = 110
                val sweep = when (glyph) {
                    HeroGlyph.FAN_1 -> 100f
                    HeroGlyph.FAN_2 -> 195f
                    else -> 290f
                }
                canvas.drawArc(arc, 135f, sweep, false, strokePaint)
                strokePaint.alpha = 255
                textPaint.textSize = r * 0.72f
                val fm = textPaint.fontMetrics
                canvas.drawText(num, cx, cy - (fm.ascent + fm.descent) / 2f, textPaint)
            }
            HeroGlyph.DROPLET -> {
                val path = Path().apply {
                    moveTo(cx, cy - s * 1.05f)
                    cubicTo(cx + s * 0.95f, cy - s * 0.05f, cx + s * 0.85f, cy + s * 0.95f, cx, cy + s * 0.95f)
                    cubicTo(cx - s * 0.85f, cy + s * 0.95f, cx - s * 0.95f, cy - s * 0.05f, cx, cy - s * 1.05f)
                    close()
                }
                canvas.drawPath(path, strokePaint)
            }
            HeroGlyph.SNOW -> {
                for (deg in listOf(0f, 60f, 120f)) {
                    canvas.save()
                    canvas.rotate(deg, cx, cy)
                    canvas.drawLine(cx, cy - s, cx, cy + s, strokePaint)
                    canvas.restore()
                }
            }
            HeroGlyph.HEAT -> {
                canvas.drawCircle(cx, cy, s * 0.45f, strokePaint)
                for (i in 0 until 8) {
                    canvas.save()
                    canvas.rotate(i * 45f, cx, cy)
                    canvas.drawLine(cx, cy - s * 0.75f, cx, cy - s * 1.05f, strokePaint)
                    canvas.restore()
                }
            }
            HeroGlyph.WIND -> {
                canvas.drawLine(cx - s, cy - s * 0.42f, cx + s * 0.65f, cy - s * 0.42f, strokePaint)
                canvas.drawLine(cx - s, cy, cx + s * 0.95f, cy, strokePaint)
                canvas.drawLine(cx - s * 0.6f, cy + s * 0.42f, cx + s * 0.45f, cy + s * 0.42f, strokePaint)
            }
            HeroGlyph.AUTO -> {
                textPaint.textSize = r * 0.62f
                val fm = textPaint.fontMetrics
                canvas.drawText("A", cx, cy - (fm.ascent + fm.descent) / 2f, textPaint)
            }
            HeroGlyph.CAMERA -> {
                val body = RectF(cx - s * 0.95f, cy - s * 0.62f, cx + s * 0.35f, cy + s * 0.62f)
                canvas.drawRoundRect(body, 3f * d, 3f * d, strokePaint)
                val tri = Path().apply {
                    moveTo(cx + s * 0.42f, cy - s * 0.25f)
                    lineTo(cx + s * 1.0f, cy - s * 0.55f)
                    lineTo(cx + s * 1.0f, cy + s * 0.55f)
                    lineTo(cx + s * 0.42f, cy + s * 0.25f)
                    close()
                }
                canvas.drawPath(tri, strokePaint)
            }
            HeroGlyph.REFRESH -> {
                val arc = RectF(cx - s * 0.9f, cy - s * 0.9f, cx + s * 0.9f, cy + s * 0.9f)
                canvas.drawArc(arc, -45f, 290f, false, strokePaint)
                canvas.drawLine(cx + s * 0.62f, cy - s * 0.95f, cx + s * 0.72f, cy - s * 0.35f, strokePaint)
                canvas.drawLine(cx + s * 0.15f, cy - s * 0.42f, cx + s * 0.72f, cy - s * 0.35f, strokePaint)
            }
            HeroGlyph.OPEN -> {
                canvas.drawLine(cx - s * 0.85f, cy, cx - s * 0.2f, cy - s * 0.55f, strokePaint)
                canvas.drawLine(cx - s * 0.85f, cy, cx - s * 0.2f, cy + s * 0.55f, strokePaint)
                canvas.drawLine(cx + s * 0.85f, cy, cx + s * 0.2f, cy - s * 0.55f, strokePaint)
                canvas.drawLine(cx + s * 0.85f, cy, cx + s * 0.2f, cy + s * 0.55f, strokePaint)
            }
            HeroGlyph.PAUSE -> {
                canvas.drawLine(cx - s * 0.35f, cy - s * 0.7f, cx - s * 0.35f, cy + s * 0.7f, strokePaint)
                canvas.drawLine(cx + s * 0.35f, cy - s * 0.7f, cx + s * 0.35f, cy + s * 0.7f, strokePaint)
            }
            HeroGlyph.CLOSE -> {
                canvas.drawLine(cx - s * 0.2f, cy, cx - s * 0.85f, cy - s * 0.55f, strokePaint)
                canvas.drawLine(cx - s * 0.2f, cy, cx - s * 0.85f, cy + s * 0.55f, strokePaint)
                canvas.drawLine(cx + s * 0.2f, cy, cx + s * 0.85f, cy - s * 0.55f, strokePaint)
                canvas.drawLine(cx + s * 0.2f, cy, cx + s * 0.85f, cy + s * 0.55f, strokePaint)
            }
            HeroGlyph.TEXT -> {
                val short = glyphText.take(2)
                textPaint.textSize = if (short.length <= 1) r * 0.65f else r * 0.48f
                val fm = textPaint.fontMetrics
                canvas.drawText(short, cx, cy - (fm.ascent + fm.descent) / 2f, textPaint)
            }
        }
    }
}

/**
 * Circular `⋮` overflow menu button (top-right of ColorOS 17 DeviceSpace sheets).
 */
internal class CouiOverflowDotsView(
    context: Context,
    private val palette: CouiSheetPalette,
) : View(context) {
    private val d = context.resources.displayMetrics.density
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        if (Build.VERSION.SDK_INT >= 29) isForceDarkAllowed = false
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        bgPaint.color = palette.pillBg
        canvas.drawCircle(cx, cy, min(width, height) / 2f, bgPaint)
        dotPaint.color = palette.textPrimary
        val dotR = 1.85f * d
        val gap = 5.4f * d
        canvas.drawCircle(cx, cy - gap, dotR, dotPaint)
        canvas.drawCircle(cx, cy, dotR, dotPaint)
        canvas.drawCircle(cx, cy + gap, dotR, dotPaint)
    }
}

/**
 * Subtle right chevron `>` matching ColorOS 17 list cards (`更多设置 >`, `耳机设置 >`).
 */
internal class CouiChevronView(
    context: Context,
    private val color: Int,
) : View(context) {
    private val d = context.resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    init {
        if (Build.VERSION.SDK_INT >= 29) isForceDarkAllowed = false
    }

    override fun onDraw(canvas: Canvas) {
        paint.color = color
        paint.strokeWidth = 1.7f * d
        val cx = width / 2f
        val cy = height / 2f
        val dx = 3.2f * d
        val dy = 5.2f * d
        canvas.drawLine(cx - dx * 0.5f, cy - dy, cx + dx, cy, paint)
        canvas.drawLine(cx + dx, cy, cx - dx * 0.5f, cy + dy, paint)
    }
}

/**
 * Inline horizontal battery badge matching ColorOS 17's `[🔋] 100` header indicator.
 */
internal class CouiBatteryIconView(
    context: Context,
    private val levelPct: Int,
    private val palette: CouiSheetPalette,
) : View(context) {
    private val d = context.resources.displayMetrics.density
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    init {
        if (Build.VERSION.SDK_INT >= 29) isForceDarkAllowed = false
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension((22f * d).roundToInt(), (12f * d).roundToInt())
    }

    override fun onDraw(canvas: Canvas) {
        val pct = levelPct.coerceIn(0, 100)
        val bodyW = width - 3.5f * d
        val bodyH = height - 1.5f * d
        val top = (height - bodyH) / 2f
        strokePaint.color = if (pct <= 15) palette.dangerRed else palette.textPrimary
        strokePaint.strokeWidth = 1.25f * d
        val bodyRect = RectF(0.8f * d, top, bodyW, top + bodyH)
        canvas.drawRoundRect(bodyRect, 2.5f * d, 2.5f * d, strokePaint)

        // Terminal nub
        fillPaint.color = strokePaint.color
        val nubTop = height * 0.3f
        val nubBot = height * 0.7f
        canvas.drawRoundRect(RectF(bodyW + 0.8f * d, nubTop, width - 0.5f * d, nubBot), 1f * d, 1f * d, fillPaint)

        // Inner fill
        val inset = 2.2f * d
        val maxFillW = (bodyRect.width() - inset * 2f).coerceAtLeast(0f)
        val fillW = maxFillW * (pct / 100f)
        if (fillW > 0.5f) {
            fillPaint.color = if (pct <= 15) palette.dangerRed else palette.textPrimary
            canvas.drawRoundRect(
                RectF(bodyRect.left + inset, bodyRect.top + inset, bodyRect.left + inset + fillW, bodyRect.bottom - inset),
                1.2f * d,
                1.2f * d,
                fillPaint,
            )
        }
    }
}

/**
 * Native-styled ColorOS 17 pill toggle switch with smooth thumb animation.
 */
internal class CouiToggleSwitchView(
    context: Context,
    private val palette: CouiSheetPalette,
    initialChecked: Boolean,
    private val onToggle: (Boolean) -> Unit,
) : View(context) {
    private val d = context.resources.displayMetrics.density
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var animator: ValueAnimator? = null
    private var progress: Float = if (initialChecked) 1f else 0f

    var isChecked: Boolean = initialChecked
        private set

    init {
        if (Build.VERSION.SDK_INT >= 29) isForceDarkAllowed = false
        isClickable = true
        setOnClickListener {
            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            setChecked(!isChecked, animate = true)
            onToggle(isChecked)
        }
    }

    fun setChecked(checked: Boolean, animate: Boolean) {
        if (isChecked == checked) return
        isChecked = checked
        animator?.cancel()
        if (!animate) {
            progress = if (checked) 1f else 0f
            invalidate()
            return
        }
        animator = ValueAnimator.ofFloat(progress, if (checked) 1f else 0f).apply {
            duration = 180L
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                progress = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension((48f * d).roundToInt(), (28f * d).roundToInt())
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val r = h / 2f
        val offColor = if (palette.isDark) Color.rgb(74, 77, 86) else Color.rgb(206, 210, 219)
        trackPaint.color = blendColor(offColor, palette.activeGreen, progress)
        canvas.drawRoundRect(RectF(0f, 0f, w, h), r, r, trackPaint)

        val pad = 3f * d
        val thumbR = (h - pad * 2f) / 2f
        val cx = pad + thumbR + progress * (w - pad * 2f - thumbR * 2f)
        thumbPaint.color = Color.WHITE
        canvas.drawCircle(cx, h / 2f, thumbR, thumbPaint)
    }

    private fun blendColor(from: Int, to: Int, ratio: Float): Int {
        val inv = 1f - ratio
        val r = (Color.red(from) * inv + Color.red(to) * ratio).roundToInt()
        val g = (Color.green(from) * inv + Color.green(to) * ratio).roundToInt()
        val b = (Color.blue(from) * inv + Color.blue(to) * ratio).roundToInt()
        return Color.rgb(r, g, b)
    }
}

/**
 * ColorOS 17 thick capsule slider (rounded pill fill bar, haptic step ticks, NestedScrollView-safe).
 */
internal class CouiCapsuleSliderView(
    context: Context,
    private val palette: CouiSheetPalette,
    private val minVal: Double,
    private val maxVal: Double,
    private val stepVal: Double,
    initialVal: Double,
    private val onChanging: (Double) -> Unit,
    private val onCommit: (Double) -> Unit,
) : View(context) {
    private val d = context.resources.displayMetrics.density
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private var currentValue: Double = initialVal.coerceIn(minVal, maxVal)
    private var lastHapticStep: Int = -1

    init {
        if (Build.VERSION.SDK_INT >= 29) isForceDarkAllowed = false
    }

    fun setValueExternal(v: Double) {
        currentValue = snap(v)
        invalidate()
    }

    private fun snap(raw: Double): Double = DeviceControls.snap(raw, minVal, maxVal, stepVal)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(w, (38f * d).roundToInt())
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val trackH = 26f * d
        val top = (h - trackH) / 2f
        val radius = trackH / 2f

        trackPaint.color = palette.trackBg
        canvas.drawRoundRect(RectF(0f, top, w, top + trackH), radius, radius, trackPaint)

        val span = (maxVal - minVal).coerceAtLeast(0.0001)
        val ratio = ((currentValue - minVal) / span).toFloat().coerceIn(0f, 1f)
        val fillW = max(trackH, ratio * w)
        fillPaint.color = palette.activeGreen
        canvas.drawRoundRect(RectF(0f, top, fillW, top + trackH), radius, radius, fillPaint)

        // Subtle vertical pill grip inside the right edge of active fill (ColorOS 17 style)
        handlePaint.color = Color.argb(235, 255, 255, 255)
        val gripW = 3.2f * d
        val gripH = 11f * d
        val gx = (fillW - radius * 0.85f).coerceIn(radius * 0.65f, w - radius * 0.65f)
        canvas.drawRoundRect(
            RectF(gx - gripW / 2f, h / 2f - gripH / 2f, gx + gripW / 2f, h / 2f + gripH / 2f),
            gripW / 2f,
            gripW / 2f,
            handlePaint,
        )
    }

    private var beforeDrag = 0.0
    private var startX = 0f
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                beforeDrag = currentValue
                startX = event.x
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (abs(event.x - startX) < android.view.ViewConfiguration.get(context).scaledTouchSlop) return true
                parent?.requestDisallowInterceptTouchEvent(true)
                updateFromX(event.x)
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                setValueExternal(beforeDrag)
                onChanging(beforeDrag)
                return true
            }
            MotionEvent.ACTION_UP -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                updateFromX(event.x)
                onCommit(currentValue)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun updateFromX(x: Float) {
        val pad = 12f * d
        val usable = (width - pad * 2f).coerceAtLeast(1f)
        val ratio = ((x - pad) / usable).coerceIn(0f, 1f).toDouble()
        val snapped = snap(minVal + ratio * (maxVal - minVal))
        val step = if (stepVal > 0.0) stepVal else 1.0
        val stepIdx = ((snapped - minVal) / step).roundToInt()
        if (snapped != currentValue) {
            currentValue = snapped
            if (stepIdx != lastHapticStep) {
                lastHapticStep = stepIdx
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
            onChanging(currentValue)
            invalidate()
        }
    }
}

/**
 * Mi Home-style 24-hour temperature / humidity trend curve inside a ColorOS 17 card:
 * - Dashed horizontal grid lines + right-aligned Y-axis labels
 * - 5 evenly spaced HH:mm time ticks on X-axis
 * - Crisp blue line + vertical gradient fill underneath
 * - Min & max white-ring point dots with floating blue pill callout badges
 * - Interactive touch scrubbing with live HH:mm + value tooltip
 */
internal class SensorTrendChartView(
    context: Context,
    private val palette: CouiSheetPalette,
    private val title: String,
    private val unit: String,
    private val isIntMetric: Boolean,
) : View(context) {
    data class Point(val timeSec: Long, val value: Double)

    private val d = context.resources.displayMetrics.density
    private val timeFmt = SimpleDateFormat("HH:mm", Locale.getDefault())

    private var points: List<Point> = emptyList()
    private var loading: Boolean = false
    private var scrubIndex: Int = -1

    private val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 14.5f * d
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val liveValPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 14f * d
        textAlign = Paint.Align.RIGHT
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 10.5f * d
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 0.85f * d
        pathEffect = DashPathEffect(floatArrayOf(4f * d, 4f * d), 0f)
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.4f * d
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val areaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 10.5f * d
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val dotFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = Color.WHITE }
    private val dotStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.2f * d }
    private val scrubLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * d
        pathEffect = DashPathEffect(floatArrayOf(3f * d, 3f * d), 0f)
    }

    init {
        if (Build.VERSION.SDK_INT >= 29) isForceDarkAllowed = false
    }

    fun setData(pts: List<Point>, isLoading: Boolean = false) {
        points = pts.sortedBy { it.timeSec }
        loading = isLoading
        scrubIndex = -1
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(w, (192f * d).roundToInt())
    }

    private fun formatNum(v: Double): String =
        if (isIntMetric) v.roundToInt().toString() else String.format(Locale.US, "%.1f", v)

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        // Top header row inside chart
        titlePaint.color = palette.textPrimary
        canvas.drawText(title, 0f, 16f * d, titlePaint)

        val latest = points.lastOrNull()
        val headerRight = if (scrubIndex in points.indices) {
            val sp = points[scrubIndex]
            "${timeFmt.format(Date(sp.timeSec * 1000L))} · ${formatNum(sp.value)}$unit"
        } else if (latest != null) {
            "${formatNum(latest.value)}$unit"
        } else {
            if (loading) "同步中…" else "暂无记录"
        }
        liveValPaint.color = palette.chartBlue
        canvas.drawText(headerRight, w, 16f * d, liveValPaint)

        val plotLeft = 4f * d
        val plotRight = w - 42f * d
        val plotTop = 36f * d
        val plotBottom = h - 24f * d
        val plotW = (plotRight - plotLeft).coerceAtLeast(1f)
        val plotH = (plotBottom - plotTop).coerceAtLeast(1f)

        // Compute nice Y axis range
        val rawMin = points.minOfOrNull { it.value } ?: if (isIntMetric) 40.0 else 20.0
        val rawMax = points.maxOfOrNull { it.value } ?: if (isIntMetric) 60.0 else 28.0
        val span = (rawMax - rawMin).coerceAtLeast(if (isIntMetric) 8.0 else 3.0)
        val step = chooseNiceStep(span / 4.0, isIntMetric)
        val yMin = floor((rawMin - step * 0.4) / step) * step
        var yMax = ceil((rawMax + step * 0.4) / step) * step
        if (yMax - yMin < step * 4.0) yMax = yMin + step * 4.0
        val ySpan = (yMax - yMin).coerceAtLeast(1.0)

        // Horizontal dashed grid lines + right-aligned Y-axis labels
        gridPaint.color = if (palette.isDark) Color.argb(44, 255, 255, 255) else Color.argb(32, 0, 0, 0)
        axisPaint.color = palette.textSecondary
        axisPaint.textAlign = Paint.Align.RIGHT
        val gridRows = 4
        for (i in 0..gridRows) {
            val frac = i.toFloat() / gridRows.toFloat()
            val y = plotBottom - frac * plotH
            val valAtY = yMin + frac * ySpan
            canvas.drawLine(plotLeft, y, plotRight, y, gridPaint)
            val label = "${valAtY.roundToInt()}$unit"
            canvas.drawText(label, w, y + 3.5f * d, axisPaint)
        }

        // X-axis 24h time ticks (5 labels: t0 .. tNow)
        val nowSec = points.lastOrNull()?.timeSec ?: (System.currentTimeMillis() / 1000L)
        val minTimeSec = if (points.size >= 2) {
            min(points.first().timeSec, nowSec - 3600L)
        } else {
            nowSec - 86_400L
        }
        val tSpan = (nowSec - minTimeSec).coerceAtLeast(3600L).toDouble()
        axisPaint.textAlign = Paint.Align.CENTER
        val xTicks = 4
        for (i in 0..xTicks) {
            val frac = i.toFloat() / xTicks.toFloat()
            val x = plotLeft + frac * plotW
            val tSec = minTimeSec + (frac * tSpan).toLong()
            val lbl = timeFmt.format(Date(tSec * 1000L))
            val clampedX = when (i) {
                0 -> plotLeft + 16f * d
                xTicks -> plotRight - 16f * d
                else -> x
            }
            canvas.drawText(lbl, clampedX, h - 4f * d, axisPaint)
        }

        if (points.isEmpty()) {
            axisPaint.textAlign = Paint.Align.CENTER
            axisPaint.color = palette.textTertiary
            canvas.drawText(if (loading) "正在获取 24 小时历史曲线…" else "暂无历史数据", plotLeft + plotW / 2f, plotTop + plotH / 2f, axisPaint)
            return
        }

        fun ptX(p: Point): Float = if (points.size == 1) {
            plotRight - 8f * d
        } else {
            plotLeft + (((p.timeSec - minTimeSec).toDouble() / tSpan).toFloat().coerceIn(0f, 1f)) * plotW
        }

        fun ptY(p: Point): Float =
            plotBottom - (((p.value - yMin) / ySpan).toFloat().coerceIn(0f, 1f)) * plotH

        if (points.size == 1) {
            val p = points[0]
            val x = ptX(p)
            val y = ptY(p)
            linePaint.color = palette.chartBlue
            canvas.drawLine(plotLeft, y, x, y, gridPaint)
            drawCalloutPoint(canvas, x, y, formatNum(p.value), placeAbove = true, plotLeft, plotRight, plotTop)
            return
        }

        // Build smooth line + gradient area path
        val linePath = Path()
        val areaPath = Path()
        val xs = FloatArray(points.size)
        val ys = FloatArray(points.size)
        for (i in points.indices) {
            xs[i] = ptX(points[i])
            ys[i] = ptY(points[i])
            if (i == 0) {
                linePath.moveTo(xs[i], ys[i])
                areaPath.moveTo(xs[i], plotBottom)
                areaPath.lineTo(xs[i], ys[i])
            } else {
                linePath.lineTo(xs[i], ys[i])
                areaPath.lineTo(xs[i], ys[i])
            }
        }
        areaPath.lineTo(xs.last(), plotBottom)
        areaPath.close()

        areaPaint.shader = LinearGradient(
            0f,
            plotTop,
            0f,
            plotBottom,
            Color.argb(if (palette.isDark) 76 else 56, Color.red(palette.chartBlue), Color.green(palette.chartBlue), Color.blue(palette.chartBlue)),
            Color.argb(0, Color.red(palette.chartBlue), Color.green(palette.chartBlue), Color.blue(palette.chartBlue)),
            Shader.TileMode.CLAMP,
        )
        canvas.drawPath(areaPath, areaPaint)

        linePaint.color = palette.chartBlue
        canvas.drawPath(linePath, linePaint)

        // Highlight min & max points with Mi Home blue callout pills (or scrubbed point)
        if (scrubIndex in points.indices) {
            val sx = xs[scrubIndex]
            val sy = ys[scrubIndex]
            scrubLinePaint.color = palette.textSecondary
            canvas.drawLine(sx, plotTop, sx, plotBottom, scrubLinePaint)
            drawCalloutPoint(canvas, sx, sy, formatNum(points[scrubIndex].value), placeAbove = sy > plotTop + 26f * d, plotLeft, plotRight, plotTop)
        } else {
            var minIdx = 0
            var maxIdx = 0
            for (i in points.indices) {
                if (points[i].value < points[minIdx].value) minIdx = i
                if (points[i].value >= points[maxIdx].value) maxIdx = i
            }
            if (minIdx == maxIdx || abs(points[maxIdx].value - points[minIdx].value) < 0.05 || abs(xs[maxIdx] - xs[minIdx]) < 42f * d) {
                drawCalloutPoint(canvas, xs[maxIdx], ys[maxIdx], formatNum(points[maxIdx].value), placeAbove = true, plotLeft, plotRight, plotTop)
            } else {
                drawCalloutPoint(canvas, xs[minIdx], ys[minIdx], formatNum(points[minIdx].value), placeAbove = ys[minIdx] > plotBottom - 22f * d, plotLeft, plotRight, plotTop)
                drawCalloutPoint(canvas, xs[maxIdx], ys[maxIdx], formatNum(points[maxIdx].value), placeAbove = true, plotLeft, plotRight, plotTop)
            }
        }
    }

    private fun drawCalloutPoint(
        canvas: Canvas,
        x: Float,
        y: Float,
        text: String,
        placeAbove: Boolean,
        plotLeft: Float,
        plotRight: Float,
        plotTop: Float,
    ) {
        val pillPadH = 8f * d
        val pillH = 19f * d
        val textW = badgeTextPaint.measureText(text)
        val pillW = max(32f * d, textW + pillPadH * 2f)
        val cx = x.coerceIn(plotLeft + pillW / 2f, plotRight - pillW / 2f)
        val pillTop = if (placeAbove) {
            (y - 7f * d - pillH).coerceAtLeast(plotTop - 16f * d)
        } else {
            y + 7f * d
        }
        badgeBgPaint.color = palette.chartBlue
        canvas.drawRoundRect(RectF(cx - pillW / 2f, pillTop, cx + pillW / 2f, pillTop + pillH), pillH / 2f, pillH / 2f, badgeBgPaint)
        val fm = badgeTextPaint.fontMetrics
        canvas.drawText(text, cx, pillTop + pillH / 2f - (fm.ascent + fm.descent) / 2f, badgeTextPaint)

        dotStrokePaint.color = palette.chartBlue
        canvas.drawCircle(x, y, 4.4f * d, dotFillPaint)
        canvas.drawCircle(x, y, 4.4f * d, dotStrokePaint)
    }

    private fun chooseNiceStep(rawStep: Double, isInt: Boolean): Double {
        val candidates = if (isInt) listOf(1.0, 2.0, 5.0, 10.0, 15.0, 20.0) else listOf(0.5, 1.0, 2.0, 4.0, 5.0, 10.0)
        return candidates.firstOrNull { it >= rawStep } ?: ceil(rawStep)
    }

    private var touchX = 0f
    private var touchY = 0f
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (points.size < 2) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                    touchX = event.x
                    touchY = event.y
                } else if (abs(event.x - touchX) > abs(event.y - touchY)) {
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                val plotLeft = 4f * d
                val plotRight = width - 42f * d
                val frac = ((event.x - plotLeft) / (plotRight - plotLeft).coerceAtLeast(1f)).coerceIn(0f, 1f)
                val maxT = points.last().timeSec
                val minT = min(points.first().timeSec, maxT - 3600L)
                val targetT = minT + (frac * (maxT - minT)).toLong()
                var bestIdx = 0
                var bestDist = Long.MAX_VALUE
                for (i in points.indices) {
                    val dist = abs(points[i].timeSec - targetT)
                    if (dist < bestDist) {
                        bestDist = dist
                        bestIdx = i
                    }
                }
                if (bestIdx != scrubIndex) {
                    scrubIndex = bestIdx
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                scrubIndex = -1
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    companion object {
        fun parseSeriesFromJson(raw: String?): List<Triple<String, String, List<Point>>> {
            if (raw.isNullOrBlank()) return emptyList()
            return runCatching {
                val arr = JSONArray(raw)
                buildList {
                    for (i in 0 until arr.length()) {
                        val s = arr.optJSONObject(i) ?: continue
                        val label = s.optString("label")
                        val unit = s.optString("unit")
                        val ptsArr = s.optJSONArray("points") ?: continue
                        val pts = buildList {
                            for (j in 0 until ptsArr.length()) {
                                val p = ptsArr.optJSONObject(j) ?: continue
                                val t = p.optLong("timeSec", 0L)
                                val v = p.optDouble("value", Double.NaN)
                                if (t > 0L && !v.isNaN()) add(Point(t, v))
                            }
                        }
                        if (label.isNotBlank()) add(Triple(label, unit, pts))
                    }
                }
            }.getOrDefault(emptyList())
        }
    }
}

/**
 * Helper to create an authentic ColorOS 17 section group header placed OUTSIDE & ABOVE a card
 * (just like `通用设置` in ColorOS 17 FreeBuds 7i sheet).
 */
internal fun makeCouiSectionHeader(ctx: Context, title: String, palette: CouiSheetPalette): TextView {
    val d = ctx.resources.displayMetrics.density
    return TextView(ctx).apply {
        text = title
        setTextColor(palette.textSecondary)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        setPadding((14f * d).roundToInt(), (10f * d).roundToInt(), (14f * d).roundToInt(), (7f * d).roundToInt())
    }
}

internal fun makeCouiDivider(ctx: Context, palette: CouiSheetPalette): View {
    val d = ctx.resources.displayMetrics.density
    return View(ctx).apply {
        setBackgroundColor(palette.divider)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, max(1, (0.6f * d).roundToInt())).apply {
            topMargin = (2f * d).roundToInt()
            bottomMargin = (2f * d).roundToInt()
        }
    }
}

internal fun resolveHeroGlyph(label: String, propType: String): HeroGlyph {
    val l = label.replace("挡", "档").lowercase(Locale.ROOT)
    return when {
        l.contains("1档") || l == "low" || l == "低" || l == "低速" || l == "弱" -> HeroGlyph.FAN_1
        l.contains("2档") || l == "medium" || l == "中" || l == "中速" -> HeroGlyph.FAN_2
        l.contains("3档") || l == "high" || l == "高" || l == "高速" || l == "强" -> HeroGlyph.FAN_3
        l.contains("恒湿") || l.contains("除湿") || l.contains("加湿") -> HeroGlyph.DROPLET
        l.contains("制冷") || l.contains("冷") -> HeroGlyph.SNOW
        l.contains("制热") || l.contains("热") || l.contains("暖") -> HeroGlyph.HEAT
        l.contains("送风") || l.contains("自然风") || l.contains("换气") -> HeroGlyph.WIND
        l.contains("自动") || l == "auto" -> HeroGlyph.AUTO
        l.contains("打开") || l == "开" -> HeroGlyph.OPEN
        l.contains("暂停") || l == "停" -> HeroGlyph.PAUSE
        l.contains("关闭") || l == "关" -> HeroGlyph.CLOSE
        else -> HeroGlyph.TEXT
    }
}

/**
 * ScrollView bounded to a maximum height during measure (never clips inside COUIBottomSheetDialog)
 * and claims vertical scroll gestures so BottomSheetBehavior never swallows inner sheet scrolling.
 */
internal class CouiMaxHeightScrollView(
    context: Context,
    private val maxHeightPx: Int,
) : ScrollView(context) {
    init {
        if (Build.VERSION.SDK_INT >= 29) isForceDarkAllowed = false
        isFillViewport = false
        isVerticalScrollBarEnabled = false
        overScrollMode = OVER_SCROLL_NEVER
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val available = when (MeasureSpec.getMode(heightMeasureSpec)) {
            MeasureSpec.UNSPECIFIED -> maxHeightPx
            else -> minOf(maxHeightPx, MeasureSpec.getSize(heightMeasureSpec))
        }
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(available, MeasureSpec.AT_MOST))
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN && (canScrollVertically(1) || canScrollVertically(-1))) {
            parent?.requestDisallowInterceptTouchEvent(true)
        }
        return super.onInterceptTouchEvent(ev)
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (canScrollVertically(1) || canScrollVertically(-1)) {
            parent?.requestDisallowInterceptTouchEvent(true)
        }
        return super.onTouchEvent(ev)
    }
}

internal fun makeCouiHeroCircleColumn(
    ctx: Context,
    palette: CouiSheetPalette,
    circleDp: Int,
    glyph: HeroGlyph,
    label: String,
    active: Boolean,
    onClick: () -> Unit,
): Pair<LinearLayout, CouiHeroCircleView> {
    val d = ctx.resources.displayMetrics.density
    val circle = CouiHeroCircleView(ctx, palette, glyph, label, active).apply {
        val sz = (circleDp * d).roundToInt()
        layoutParams = LinearLayout.LayoutParams(sz, sz)
        isClickable = true
        setOnClickListener {
            performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            onClick()
        }
    }
    val col = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        addView(circle)
        addView(TextView(ctx).apply {
            text = label
            setTextColor(if (active) palette.textPrimary else palette.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            gravity = Gravity.CENTER
            maxLines = 1
            setPadding(0, (8f * d).roundToInt(), 0, 0)
        })
    }
    return col to circle
}
