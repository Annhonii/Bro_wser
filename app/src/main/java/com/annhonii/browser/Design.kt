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
import android.graphics.Typeface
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
import kotlin.math.sin
import kotlin.math.sqrt

/** Design system: iOS-style flat colour roles (no blur, no gradients), type, radii and spring motion. */
object Ds {
    var dark = false
    var bg = 0; var grouped = 0; var cell = 0
    var fill = 0; var fill2 = 0
    var label = 0; var label2 = 0; var label3 = 0
    var sep = 0; var tint = 0; var onTint = 0xFFFFFFFF.toInt()
    var green = 0; var red = 0; var error = 0
    var toastBg = 0; var toastText = 0

    // radii (dp)
    const val R_FIELD = 10f
    const val R_CARD = 12f
    const val R_BUTTON = 12f
    const val R_SHEET = 14f

    val semibold: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    val regular: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)

    fun init(ctx: Context, incognito: Boolean = false) {
        dark = incognito || (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
        if (dark) {
            bg = 0xFF000000.toInt(); grouped = 0xFF1C1C1E.toInt(); cell = 0xFF2C2C2E.toInt()
            fill = 0xFF1C1C1E.toInt(); fill2 = 0xFF2C2C2E.toInt()
            label = 0xFFFFFFFF.toInt(); label2 = 0xFF98989F.toInt(); label3 = 0xFF636366.toInt()
            sep = 0xFF38383A.toInt()
            tint = if (incognito) 0xFFBF5AF2.toInt() else 0xFF0A84FF.toInt()
            green = 0xFF30D158.toInt(); red = 0xFFFF453A.toInt()
            toastBg = 0xFF3A3A3C.toInt(); toastText = 0xFFFFFFFF.toInt()
        } else {
            bg = 0xFFFFFFFF.toInt(); grouped = 0xFFF2F2F7.toInt(); cell = 0xFFFFFFFF.toInt()
            fill = 0xFFEFEFF1.toInt(); fill2 = 0xFFE3E3E8.toInt()
            label = 0xFF000000.toInt(); label2 = 0xFF8A8A8E.toInt(); label3 = 0xFFC4C4C7.toInt()
            sep = 0xFFD1D1D6.toInt()
            tint = 0xFF007AFF.toInt()
            green = 0xFF34C759.toInt(); red = 0xFFFF3B30.toInt()
            toastBg = 0xFF2C2C2E.toInt(); toastText = 0xFFFFFFFF.toInt()
        }
        error = red
    }
}

/** Motion: critically-damped-ish spring (about 1% overshoot) plus quick ease-out / ease-in for non-spring moves. */
object Motion {
    val emphasizedDecel: Interpolator = PathInterpolator(0.2f, 0.9f, 0.25f, 1f)
    val emphasizedAccel: Interpolator = PathInterpolator(0.4f, 0f, 0.9f, 0.4f)
    val standard: Interpolator = PathInterpolator(0.25f, 0.1f, 0.25f, 1f)
    /** x(t) = 1 - e^(-zeta*wn*t) (cos(wd t) + zeta/sqrt(1-zeta^2) sin(wd t)), settles at t = 1. */
    val spring: Interpolator = springOf(0.82f, 11f)
    val bouncy: Interpolator = springOf(0.7f, 13f)

    fun springOf(zeta: Float, wn: Float): Interpolator {
        val wd = wn * sqrt(1f - zeta * zeta)
        val k = zeta / sqrt(1f - zeta * zeta)
        return Interpolator { t ->
            if (t >= 1f) 1f else {
                val x = t * 0.6f * 1.0f   // 0..0.6s of physical time
                (1f - exp(-zeta * wn * x) * (cos(wd * x) + k * sin(wd * x))) /
                    (1f - exp(-zeta * wn * 0.6f) * (cos(wd * 0.6f) + k * sin(wd * 0.6f)))
            }
        }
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

/** iOS press feedback: slight scale + dim on touch, spring back on release. Clicks still work. */
@SuppressLint("ClickableViewAccessibility")
fun View.pressable(to: Float = 0.96f, dim: Float = 0.7f) {
    setOnTouchListener { v, e ->
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN ->
                v.animate().scaleX(to).scaleY(to).alpha(dim).setDuration(80).setInterpolator(Motion.standard).start()
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                v.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(320).setInterpolator(Motion.spring).start()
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
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ds.tint }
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

/** iOS switch: 51x31 green track, white thumb that stretches while pressed, spring motion. */
class IosSwitch(c: Context) : View(c) {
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
        va.duration = 380
        va.interpolator = Motion.spring
        va.addUpdateListener { t = it.animatedValue as Float; invalidate() }
        anim = va
        va.start()
    }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(context.dp(51), context.dp(31))

    override fun onDraw(cv: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val tt = t.coerceIn(0f, 1f)
        p.style = Paint.Style.FILL
        p.color = mix(Ds.fill2, Ds.green, tt)
        cv.drawRoundRect(0f, 0f, w, h, h / 2, h / 2, p)
        val m = context.dpf(2f)
        val r = h / 2 - m
        val cx = h / 2 + (w - h) * t
        p.color = 0x26000000
        cv.drawCircle(cx, h / 2 + context.dpf(1.2f), r + context.dpf(0.6f), p)
        p.color = Color.WHITE
        cv.drawCircle(cx, h / 2, r, p)
    }
}
