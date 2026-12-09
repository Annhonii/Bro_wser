package com.annhonii.browser

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.annotation.TargetApi
import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.animation.Interpolator
import android.view.animation.PathInterpolator
import android.widget.ImageView
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.roundToInt

/** Material 3 colour roles. Monet (wallpaper) colours on Android 12+, a fixed palette below that. */
object M3 {
    var dark = false
    var primary = 0; var onPrimary = 0
    var primaryContainer = 0; var onPrimaryContainer = 0
    var secondaryContainer = 0; var onSecondaryContainer = 0
    var surface = 0; var surfaceLow = 0; var surfaceContainer = 0
    var surfaceHigh = 0; var surfaceHighest = 0
    var onSurface = 0; var onSurfaceVariant = 0
    var outline = 0; var outlineVariant = 0
    var inverseSurface = 0; var inverseOnSurface = 0
    var error = 0

    fun init(ctx: Context, incognito: Boolean = false) {
        if (incognito) {
            dark = true
            incognitoPalette()
            return
        }
        dark = (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
        if (Build.VERSION.SDK_INT >= 31) monet(ctx) else fallback()
    }

    /** Always-dark neutral palette with a violet accent, so incognito is unmistakable. */
    private fun incognitoPalette() {
        primary = 0xFFD0BCFF.toInt(); onPrimary = 0xFF381E72.toInt()
        primaryContainer = 0xFF4F378B.toInt(); onPrimaryContainer = 0xFFEADDFF.toInt()
        secondaryContainer = 0xFF4A4458.toInt(); onSecondaryContainer = 0xFFE8DEF8.toInt()
        surface = 0xFF141218.toInt(); surfaceLow = 0xFF1D1B20.toInt()
        surfaceContainer = 0xFF211F26.toInt(); surfaceHigh = 0xFF2B2930.toInt()
        surfaceHighest = 0xFF36343B.toInt()
        onSurface = 0xFFE6E0E9.toInt(); onSurfaceVariant = 0xFFCAC4D0.toInt()
        outline = 0xFF938F99.toInt(); outlineVariant = 0xFF49454F.toInt()
        inverseSurface = 0xFFE6E0E9.toInt(); inverseOnSurface = 0xFF322F35.toInt()
        error = 0xFFF2B8B5.toInt()
    }

    @TargetApi(31)
    private fun monet(c: Context) {
        fun g(id: Int) = c.getColor(id)
        val n1_10 = g(android.R.color.system_neutral1_10)
        val n1_50 = g(android.R.color.system_neutral1_50)
        val n1_100 = g(android.R.color.system_neutral1_100)
        val n1_800 = g(android.R.color.system_neutral1_800)
        val n1_900 = g(android.R.color.system_neutral1_900)
        val n1_1000 = g(android.R.color.system_neutral1_1000)
        if (dark) {
            primary = g(android.R.color.system_accent1_200)
            onPrimary = g(android.R.color.system_accent1_800)
            primaryContainer = g(android.R.color.system_accent1_700)
            onPrimaryContainer = g(android.R.color.system_accent1_100)
            secondaryContainer = g(android.R.color.system_accent2_700)
            onSecondaryContainer = g(android.R.color.system_accent2_100)
            surface = mix(n1_900, n1_1000, 0.3f)
            surfaceLow = n1_900
            surfaceContainer = mix(n1_900, n1_800, 0.25f)
            surfaceHigh = mix(n1_900, n1_800, 0.6f)
            surfaceHighest = n1_800
            onSurface = n1_100
            onSurfaceVariant = g(android.R.color.system_neutral2_200)
            outline = g(android.R.color.system_neutral2_400)
            outlineVariant = g(android.R.color.system_neutral2_700)
            inverseSurface = n1_100
            inverseOnSurface = n1_800
            error = 0xFFF2B8B5.toInt()
        } else {
            primary = g(android.R.color.system_accent1_600)
            onPrimary = g(android.R.color.system_accent1_0)
            primaryContainer = g(android.R.color.system_accent1_100)
            onPrimaryContainer = g(android.R.color.system_accent1_900)
            secondaryContainer = g(android.R.color.system_accent2_100)
            onSecondaryContainer = g(android.R.color.system_accent2_900)
            surface = n1_10
            surfaceLow = n1_50
            surfaceContainer = mix(n1_50, n1_100, 0.35f)
            surfaceHigh = mix(n1_50, n1_100, 0.7f)
            surfaceHighest = n1_100
            onSurface = g(android.R.color.system_neutral1_900)
            onSurfaceVariant = g(android.R.color.system_neutral2_700)
            outline = g(android.R.color.system_neutral2_500)
            outlineVariant = g(android.R.color.system_neutral2_200)
            inverseSurface = n1_800
            inverseOnSurface = n1_50
            error = 0xFFB3261E.toInt()
        }
    }

    private fun fallback() {
        if (dark) {
            primary = 0xFFFFB4AB.toInt(); onPrimary = 0xFF690007.toInt()
            primaryContainer = 0xFF93000A.toInt(); onPrimaryContainer = 0xFFFFDAD6.toInt()
            secondaryContainer = 0xFF5D3F3C.toInt(); onSecondaryContainer = 0xFFFFDAD6.toInt()
            surface = 0xFF1A1110.toInt(); surfaceLow = 0xFF231918.toInt()
            surfaceContainer = 0xFF271D1C.toInt(); surfaceHigh = 0xFF322826.toInt()
            surfaceHighest = 0xFF3D3231.toInt()
            onSurface = 0xFFF1DEDC.toInt(); onSurfaceVariant = 0xFFD8C2BF.toInt()
            outline = 0xFFA08C8A.toInt(); outlineVariant = 0xFF534342.toInt()
            inverseSurface = 0xFFF1DEDC.toInt(); inverseOnSurface = 0xFF392E2C.toInt()
            error = 0xFFF2B8B5.toInt()
        } else {
            primary = 0xFFB3282D.toInt(); onPrimary = 0xFFFFFFFF.toInt()
            primaryContainer = 0xFFFFDAD6.toInt(); onPrimaryContainer = 0xFF410004.toInt()
            secondaryContainer = 0xFFF9DEDC.toInt(); onSecondaryContainer = 0xFF2C1514.toInt()
            surface = 0xFFFFF8F7.toInt(); surfaceLow = 0xFFFFF0EF.toInt()
            surfaceContainer = 0xFFFCEAE8.toInt(); surfaceHigh = 0xFFF6E4E2.toInt()
            surfaceHighest = 0xFFF0DEDC.toInt()
            onSurface = 0xFF231918.toInt(); onSurfaceVariant = 0xFF534342.toInt()
            outline = 0xFF857371.toInt(); outlineVariant = 0xFFD8C2BF.toInt()
            inverseSurface = 0xFF392E2C.toInt(); inverseOnSurface = 0xFFFFEDEA.toInt()
            error = 0xFFB3261E.toInt()
        }
    }
}

/** Material 3 expressive motion: emphasized easing + an under-damped spring that ends exactly at 1. */
object Motion {
    val emphasizedDecel: Interpolator = PathInterpolator(0.05f, 0.7f, 0.1f, 1f)
    val emphasizedAccel: Interpolator = PathInterpolator(0.3f, 0f, 0.8f, 0.15f)
    val standard: Interpolator = PathInterpolator(0.2f, 0f, 0f, 1f)
    val spring: Interpolator = Interpolator { t ->
        1f - exp(-7f * t) * cos(6.2831855f * 1.25f * t)
    }
}

fun mix(a: Int, b: Int, t: Float): Int {
    fun l(x: Int, y: Int) = (x + (y - x) * t).roundToInt().coerceIn(0, 255)
    return Color.argb(255, l(Color.red(a), Color.red(b)), l(Color.green(a), Color.green(b)), l(Color.blue(a), Color.blue(b)))
}

fun withAlpha(c: Int, a: Int): Int = (c and 0xFFFFFF) or (a.coerceIn(0, 255) shl 24)

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()
fun Context.dpf(v: Float): Float = v * resources.displayMetrics.density

fun rr(color: Int, radius: Float, stroke: Int = 0, strokeW: Int = 0) = GradientDrawable().apply {
    setColor(color)
    cornerRadius = radius
    if (strokeW > 0) setStroke(strokeW, stroke)
}

fun rrTop(color: Int, r: Float) = GradientDrawable().apply {
    setColor(color)
    cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
}

fun View.clipRound(r: Float) {
    outlineProvider = object : ViewOutlineProvider() {
        override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, r) }
    }
    clipToOutline = true
}

/** Press feedback: shrinks a little on touch, springs back on release. Clicks still work. */
@SuppressLint("ClickableViewAccessibility")
fun View.pressable(to: Float = 0.94f) {
    setOnTouchListener { v, e ->
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN ->
                v.animate().scaleX(to).scaleY(to).setDuration(90).setInterpolator(Motion.standard).start()
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                v.animate().scaleX(1f).scaleY(1f).setDuration(380).setInterpolator(Motion.spring).start()
        }
        false
    }
}

fun Animator.onEnd(block: () -> Unit) {
    addListener(object : AnimatorListenerAdapter() {
        var cancelled = false
        override fun onAnimationCancel(a: Animator) { cancelled = true }
        override fun onAnimationEnd(a: Animator) { if (!cancelled) block() }
    })
}

fun Context.icon(res: Int, tint: Int, sizeDp: Int = 24, padDp: Int = 0): ImageView = ImageView(this).apply {
    setImageResource(res)
    setColorFilter(tint)
    scaleType = ImageView.ScaleType.FIT_CENTER
    val p = dp(padDp)
    setPadding(p, p, p, p)
    layoutParams = android.view.ViewGroup.LayoutParams(dp(sizeDp), dp(sizeDp))
}

/** Thin page-load bar. Smoothly eases toward the reported progress, then fades out. */
class ProgressLine(c: Context) : View(c) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = M3.primary }
    private var shown = 0f
    private var anim: ValueAnimator? = null

    init { visibility = INVISIBLE }

    private fun go(to: Float, dur: Long, end: (() -> Unit)? = null) {
        anim?.cancel()
        val va = ValueAnimator.ofFloat(shown, to)
        va.duration = dur
        va.interpolator = Motion.standard
        va.addUpdateListener { shown = it.animatedValue as Float; invalidate() }
        if (end != null) va.onEnd(end)
        anim = va
        va.start()
    }

    fun begin() {
        anim?.cancel()
        animate().cancel()
        shown = 0.04f
        alpha = 1f
        visibility = VISIBLE
        invalidate()
    }

    fun set(p: Int) {
        if (p >= 100) { finish(); return }
        if (visibility != VISIBLE) begin()
        go(max(shown, p / 100f), 280)
    }

    fun finish() {
        if (visibility != VISIBLE) return
        go(1f, 200) {
            animate().alpha(0f).setDuration(220).withEndAction { visibility = INVISIBLE; shown = 0f }.start()
        }
    }

    fun hideNow() {
        anim?.cancel()
        animate().cancel()
        visibility = INVISIBLE
        shown = 0f
    }

    override fun onDraw(c: Canvas) {
        c.drawRect(0f, 0f, width * shown, height.toFloat(), paint)
    }
}

/** Material 3 switch: pill track, thumb grows when on, spring motion. */
class M3Switch(c: Context) : View(c) {
    var checked = false
        private set
    var onChange: ((Boolean) -> Unit)? = null
    private var t = 0f
    private var anim: ValueAnimator? = null
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        isClickable = true
        setOnClickListener { set(!checked, true); onChange?.invoke(checked) }
    }

    fun set(v: Boolean, animate: Boolean) {
        checked = v
        anim?.cancel()
        val to = if (v) 1f else 0f
        if (!animate) { t = to; invalidate(); return }
        val va = ValueAnimator.ofFloat(t, to)
        va.duration = 420
        va.interpolator = Motion.spring
        va.addUpdateListener { t = it.animatedValue as Float; invalidate() }
        anim = va
        va.start()
    }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(context.dp(52), context.dp(32))

    override fun onDraw(cv: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val tt = t.coerceIn(0f, 1f)
        p.style = Paint.Style.FILL
        p.color = mix(M3.surfaceHighest, M3.primary, tt)
        cv.drawRoundRect(0f, 0f, w, h, h / 2, h / 2, p)
        if (tt < 1f) {
            val sw = context.dpf(2f)
            p.style = Paint.Style.STROKE
            p.strokeWidth = sw
            p.color = withAlpha(M3.outline, ((1f - tt) * 255).toInt())
            cv.drawRoundRect(sw / 2, sw / 2, w - sw / 2, h - sw / 2, h / 2, h / 2, p)
        }
        val r = context.dpf(8f) + context.dpf(4f) * t
        val cx = h / 2 + (w - h) * t
        p.style = Paint.Style.FILL
        p.color = mix(M3.outline, M3.onPrimary, tt)
        cv.drawCircle(cx, h / 2, r, p)
    }
}
