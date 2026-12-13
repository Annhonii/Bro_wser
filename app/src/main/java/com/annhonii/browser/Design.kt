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
import android.os.Build
import android.graphics.drawable.GradientDrawable
import android.view.Choreographer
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

/**
 * Material 3 (Expressive) design system for a Pixel look: tonal surfaces, Monet colours on Android 12+,
 * full-round buttons and big shapes. Old iOS-style aliases (label, fill, tint ...) map onto the M3 roles.
 */
object Ds {
    var dark = false
    // ---- M3 roles ----
    var primary = 0; var onPrimary = 0; var primaryContainer = 0; var onPrimaryContainer = 0
    var secondaryContainer = 0; var onSecondaryContainer = 0
    var tertiary = 0; var tertiaryContainer = 0; var onTertiaryContainer = 0
    var surface = 0; var surfaceContainerLow = 0; var surfaceContainer = 0
    var surfaceContainerHigh = 0; var surfaceContainerHighest = 0
    var onSurface = 0; var onSurfaceVariant = 0
    var outline = 0; var outlineVariant = 0
    var error = 0; var errorContainer = 0
    var inverseSurface = 0; var inverseOnSurface = 0

    // ---- aliases used across the app ----
    var bg = 0; var grouped = 0; var cell = 0; var fill = 0; var fill2 = 0
    var label = 0; var label2 = 0; var label3 = 0; var sep = 0
    var tint = 0; var onTint = 0; var green = 0; var red = 0
    var toastBg = 0; var toastText = 0

    // ---- shapes (dp) ----
    const val R_FIELD = 28f      // search bar / inputs: full round
    const val R_CARD = 20f
    const val R_BUTTON = 100f    // full round
    const val R_SHEET = 28f
    const val R_LIST_OUT = 22f   // outer corners of a grouped list
    const val R_LIST_IN = 5f     // inner corners

    val semibold: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    val regular: Typeface = Typeface.create("sans-serif", Typeface.NORMAL)

    fun init(ctx: Context, incognito: Boolean = false) {
        dark = incognito || (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
        if (incognito) incognitoPalette()
        else if (Build.VERSION.SDK_INT >= 31) monet(ctx) else fallback()
        errorContainer = if (dark) mix(error, surface, 0.78f) else mix(error, surface, 0.86f)
        bg = surface; grouped = surfaceContainerLow; cell = surfaceContainer
        fill = surfaceContainerHigh; fill2 = surfaceContainerHighest
        label = onSurface; label2 = onSurfaceVariant; label3 = outline; sep = outlineVariant
        tint = primary; onTint = onPrimary
        green = if (dark) 0xFF81C995.toInt() else 0xFF1E8E3E.toInt(); red = error
        toastBg = inverseSurface; toastText = inverseOnSurface
    }

    private fun incognitoPalette() {
        primary = 0xFFD0BCFF.toInt(); onPrimary = 0xFF381E72.toInt()
        primaryContainer = 0xFF4F378B.toInt(); onPrimaryContainer = 0xFFEADDFF.toInt()
        secondaryContainer = 0xFF4A4458.toInt(); onSecondaryContainer = 0xFFE8DEF8.toInt()
        tertiary = 0xFFEFB8C8.toInt(); tertiaryContainer = 0xFF633B48.toInt(); onTertiaryContainer = 0xFFFFD8E4.toInt()
        surface = 0xFF141218.toInt(); surfaceContainerLow = 0xFF1D1B20.toInt()
        surfaceContainer = 0xFF211F26.toInt(); surfaceContainerHigh = 0xFF2B2930.toInt()
        surfaceContainerHighest = 0xFF36343B.toInt()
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
            primary = g(android.R.color.system_accent1_200); onPrimary = g(android.R.color.system_accent1_800)
            primaryContainer = g(android.R.color.system_accent1_700); onPrimaryContainer = g(android.R.color.system_accent1_100)
            secondaryContainer = g(android.R.color.system_accent2_700); onSecondaryContainer = g(android.R.color.system_accent2_100)
            tertiary = g(android.R.color.system_accent3_200)
            tertiaryContainer = g(android.R.color.system_accent3_700); onTertiaryContainer = g(android.R.color.system_accent3_100)
            surface = mix(n1_900, n1_1000, 0.3f)
            surfaceContainerLow = n1_900
            surfaceContainer = mix(n1_900, n1_800, 0.25f)
            surfaceContainerHigh = mix(n1_900, n1_800, 0.6f)
            surfaceContainerHighest = n1_800
            onSurface = n1_100; onSurfaceVariant = g(android.R.color.system_neutral2_200)
            outline = g(android.R.color.system_neutral2_400); outlineVariant = g(android.R.color.system_neutral2_700)
            inverseSurface = n1_100; inverseOnSurface = n1_800
            error = 0xFFF2B8B5.toInt()
        } else {
            primary = g(android.R.color.system_accent1_600); onPrimary = g(android.R.color.system_accent1_0)
            primaryContainer = g(android.R.color.system_accent1_100); onPrimaryContainer = g(android.R.color.system_accent1_900)
            secondaryContainer = g(android.R.color.system_accent2_100); onSecondaryContainer = g(android.R.color.system_accent2_900)
            tertiary = g(android.R.color.system_accent3_600)
            tertiaryContainer = g(android.R.color.system_accent3_100); onTertiaryContainer = g(android.R.color.system_accent3_900)
            surface = n1_10
            surfaceContainerLow = n1_50
            surfaceContainer = mix(n1_50, n1_100, 0.35f)
            surfaceContainerHigh = mix(n1_50, n1_100, 0.7f)
            surfaceContainerHighest = n1_100
            onSurface = g(android.R.color.system_neutral1_900); onSurfaceVariant = g(android.R.color.system_neutral2_700)
            outline = g(android.R.color.system_neutral2_500); outlineVariant = g(android.R.color.system_neutral2_200)
            inverseSurface = n1_800; inverseOnSurface = n1_50
            error = 0xFFB3261E.toInt()
        }
    }

    /** Google blue fallback for Android 11 and below. */
    private fun fallback() {
        if (dark) {
            primary = 0xFFA8C7FA.toInt(); onPrimary = 0xFF062E6F.toInt()
            primaryContainer = 0xFF0842A0.toInt(); onPrimaryContainer = 0xFFD3E3FD.toInt()
            secondaryContainer = 0xFF004A77.toInt(); onSecondaryContainer = 0xFFC2E7FF.toInt()
            tertiary = 0xFF6DD58C.toInt(); tertiaryContainer = 0xFF0F5223.toInt(); onTertiaryContainer = 0xFFC4EED0.toInt()
            surface = 0xFF131314.toInt(); surfaceContainerLow = 0xFF1B1B1D.toInt()
            surfaceContainer = 0xFF1E1F20.toInt(); surfaceContainerHigh = 0xFF282A2C.toInt()
            surfaceContainerHighest = 0xFF333537.toInt()
            onSurface = 0xFFE3E3E3.toInt(); onSurfaceVariant = 0xFFC4C7C5.toInt()
            outline = 0xFF8E918F.toInt(); outlineVariant = 0xFF444746.toInt()
            inverseSurface = 0xFFE3E3E3.toInt(); inverseOnSurface = 0xFF303030.toInt()
            error = 0xFFF2B8B5.toInt()
        } else {
            primary = 0xFF0B57D0.toInt(); onPrimary = 0xFFFFFFFF.toInt()
            primaryContainer = 0xFFD3E3FD.toInt(); onPrimaryContainer = 0xFF041E49.toInt()
            secondaryContainer = 0xFFC2E7FF.toInt(); onSecondaryContainer = 0xFF001D35.toInt()
            tertiary = 0xFF146C2E.toInt(); tertiaryContainer = 0xFFC4EED0.toInt(); onTertiaryContainer = 0xFF072711.toInt()
            surface = 0xFFF8FAFD.toInt(); surfaceContainerLow = 0xFFF8FAFD.toInt()
            surfaceContainer = 0xFFF0F4F9.toInt(); surfaceContainerHigh = 0xFFE9EEF6.toInt()
            surfaceContainerHighest = 0xFFDDE3EA.toInt()
            onSurface = 0xFF1F1F1F.toInt(); onSurfaceVariant = 0xFF444746.toInt()
            outline = 0xFF747775.toInt(); outlineVariant = 0xFFC4C7C5.toInt()
            inverseSurface = 0xFF303030.toInt(); inverseOnSurface = 0xFFF2F2F2.toInt()
            error = 0xFFB3261E.toInt()
        }
    }
}

/** Motion: critically-damped-ish spring (about 1% overshoot) plus quick ease-out / ease-in for non-spring moves. */
object Motion {
    val emphasizedDecel: Interpolator = PathInterpolator(0.2f, 0.9f, 0.25f, 1f)
    val emphasizedAccel: Interpolator = PathInterpolator(0.4f, 0f, 0.9f, 0.4f)
    /** Material 3 emphasized (decelerating) curve, used for container transforms. */
    val emphasized: Interpolator = PathInterpolator(0.05f, 0.7f, 0.1f, 1f)
    val standard: Interpolator = PathInterpolator(0.25f, 0.1f, 0.25f, 1f)
    /** x(t) = 1 - e^(-zeta*wn*t) (cos(wd t) + zeta/sqrt(1-zeta^2) sin(wd t)), settles at t = 1. */
    val spring: Interpolator = springOf(0.82f, 11f)
    val bouncy: Interpolator = springOf(0.7f, 13f)

    fun springOf(zeta: Float, wn: Float): Interpolator {
        val wd = wn * sqrt(1f - zeta * zeta)
        val k = zeta / sqrt(1f - zeta * zeta)
        val norm = 1f / (1f - exp(-zeta * wn * 0.6f) * (cos(wd * 0.6f) + k * sin(wd * 0.6f)))
        return Interpolator { t ->
            if (t >= 1f) 1f else {
                val x = t * 0.6f   // 0..0.6s of physical time
                (1f - exp(-zeta * wn * x) * (cos(wd * x) + k * sin(wd * x))) * norm
            }
        }
    }
}

/**
 * Frame-rate independent physics (spring / fling) driven by Choreographer frame times, so it keeps the
 * finger's release velocity and runs at whatever refresh rate the display actually uses.
 * One instance animates one value; starting a new motion replaces the old one.
 */
class Phys(private val onValue: (Float) -> Unit) {
    var value = 0f
        private set
    var velocity = 0f
        private set
    val running get() = active
    private var active = false
    private var last = 0L
    private var target = 0f
    private var wn = 0f
    private var zeta = 0f
    private var eps = 0.5f
    private var fling = false
    private var friction = 0f
    private var lo = 0f
    private var hi = 0f
    private var scale = 1f
    private var end: (() -> Unit)? = null
    private val cb = Choreographer.FrameCallback { t -> frame(t) }

    private fun durationScale(ctx: Context?): Float = try {
        if (ctx == null) 1f else android.provider.Settings.Global.getFloat(
            ctx.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    } catch (_: Throwable) { 1f }

    /** Spring [from] to [to] keeping [v0] (units per second). Natural response about 0.35 s. */
    fun spring(from: Float, to: Float, v0: Float = 0f, damping: Float = 0.86f, omega: Float = 18f,
               eps: Float = 0.5f, ctx: Context? = null, onEnd: (() -> Unit)? = null) {
        value = from; velocity = v0; target = to
        zeta = damping; wn = omega; this.eps = eps; fling = false; end = onEnd
        begin(ctx)
    }

    /** Friction fling from [from] with [v0]; running into [lo]..[hi] hands over to a spring (rubber band). */
    fun fling(from: Float, v0: Float, lo: Float, hi: Float, friction: Float = 3.6f, eps: Float = 0.5f,
              ctx: Context? = null, onEnd: (() -> Unit)? = null) {
        value = from; velocity = v0; this.lo = lo; this.hi = hi
        this.friction = friction; this.eps = eps; fling = true; end = onEnd
        zeta = 0.9f; wn = 16f
        begin(ctx)
    }

    private fun begin(ctx: Context?) {
        scale = durationScale(ctx)
        if (scale <= 0f) {   // animations switched off in system settings
            if (!fling) { value = target; velocity = 0f; onValue(value) }
            active = false; finish(); return
        }
        if (!active) { active = true; last = 0L; Choreographer.getInstance().postFrameCallback(cb) }
        else last = 0L
    }

    fun cancel() {
        if (!active) return
        active = false
        Choreographer.getInstance().removeFrameCallback(cb)
        end = null
    }

    private fun finish() { val e = end; end = null; e?.invoke() }

    private fun frame(nanos: Long) {
        if (!active) return
        if (last == 0L) { last = nanos; Choreographer.getInstance().postFrameCallback(cb); return }
        var dt = ((nanos - last) / 1e9f).coerceIn(0f, 0.05f) / scale
        last = nanos
        // fixed small sub-steps keep the integration stable on slow frames
        while (dt > 0f) {
            val h = if (dt > 1f / 240f) 1f / 240f else dt
            dt -= h
            step(h)
        }
        onValue(value)
        if (!active) { finish(); return }
        Choreographer.getInstance().postFrameCallback(cb)
    }

    private fun step(h: Float) {
        if (fling && (value in lo..hi)) {
            velocity *= exp(-friction * h)
            value += velocity * h
            if (value < lo || value > hi) { target = value.coerceIn(lo, hi); fling = false; velocity *= 0.6f }
            else if (kotlin.math.abs(velocity) < eps * 20f) { active = false }
            return
        }
        if (fling) { target = value.coerceIn(lo, hi); fling = false }
        val a = -wn * wn * (value - target) - 2f * zeta * wn * velocity
        velocity += a * h
        value += velocity * h
        if (kotlin.math.abs(value - target) < eps && kotlin.math.abs(velocity) < eps * 12f) {
            value = target; velocity = 0f; active = false
        }
    }
}

/** Runs [block] right after the view's first layout/draw pass, so heavy first-frame work never eats an animation's start. */
fun View.afterFirstDraw(block: () -> Unit) {
    viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
        override fun onPreDraw(): Boolean {
            if (viewTreeObserver.isAlive) viewTreeObserver.removeOnPreDrawListener(this)
            block()
            return true
        }
    })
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

/** Press feedback: a gentle scale that springs back (state-layer / ripple comes from the background). */
@SuppressLint("ClickableViewAccessibility")
fun View.pressable(to: Float = 0.96f, dim: Float = 1f) {
    setOnTouchListener { v, e ->
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN ->
                v.animate().scaleX(to).scaleY(to).alpha(dim).setDuration(90).setInterpolator(Motion.standard).start()
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                v.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(360).setInterpolator(Motion.spring).start()
        }
        false
    }
}

/** Material ripple (12% on-surface) over [fill], clipped to the given corner radii. */
fun rippled(ctx: Context, fill: Int, radii: FloatArray, rippleColor: Int = Ds.onSurface): android.graphics.drawable.Drawable {
    fun shape(c: Int) = GradientDrawable().apply { setColor(c); cornerRadii = radii }
    val rc = Color.argb(31, Color.red(rippleColor), Color.green(rippleColor), Color.blue(rippleColor))
    return android.graphics.drawable.RippleDrawable(
        android.content.res.ColorStateList.valueOf(rc),
        if (Color.alpha(fill) == 0 && fill == 0) null else shape(fill),
        shape(Color.WHITE)
    )
}

fun radii(r: Float) = FloatArray(8) { r }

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

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        anim?.cancel(); animate().cancel()
    }

    override fun onDraw(c: Canvas) {
        c.drawRect(0f, 0f, width * shown, height.toFloat(), paint)
    }
}

/** Material 3 switch: 52x32 track, thumb grows when pressed / on and shows a check when on. */
class IosSwitch(c: Context) : View(c) {
    var checked = false
        private set
    var onChange: ((Boolean) -> Unit)? = null
    private var t = 0f
    private var press = 0f
    private var anim: ValueAnimator? = null
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    @Suppress("DEPRECATION")
    private val check = c.resources.getDrawable(R.drawable.ic_check, null).mutate().apply { setTint(Ds.onPrimaryContainer) }

    init {
        isClickable = true
        setOnClickListener { set(!checked, true); onChange?.invoke(checked); performHapticFeedback(android.view.HapticFeedbackConstants.VIRTUAL_KEY) }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> animPress(1f)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> animPress(0f)
        }
        return super.onTouchEvent(e)
    }

    private var pressAnim: ValueAnimator? = null

    private fun animPress(to: Float) {
        pressAnim?.cancel()
        val va = ValueAnimator.ofFloat(press, to)
        va.duration = 160
        va.interpolator = Motion.standard
        va.addUpdateListener { press = it.animatedValue as Float; invalidate() }
        pressAnim = va
        va.start()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        anim?.cancel(); pressAnim?.cancel()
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
        p.color = mix(Ds.surfaceContainerHighest, Ds.primary, tt)
        cv.drawRoundRect(0f, 0f, w, h, h / 2, h / 2, p)
        if (tt < 1f) {
            p.style = Paint.Style.STROKE
            p.strokeWidth = context.dpf(2f)
            p.color = Color.argb(((1f - tt) * 255).toInt(), Color.red(Ds.outline), Color.green(Ds.outline), Color.blue(Ds.outline))
            val i = p.strokeWidth / 2
            cv.drawRoundRect(i, i, w - i, h - i, h / 2, h / 2, p)
        }
        // thumb: 16dp off, 24dp on, 28dp pressed
        val r = context.dpf(8f + 4f * tt + 2f * press)
        val travel = w - h
        val cx = h / 2 + travel * t
        p.style = Paint.Style.FILL
        p.color = mix(Ds.outline, Ds.onPrimary, tt)
        cv.drawCircle(cx, h / 2, r, p)
        if (tt > 0.05f) {
            val s = context.dp(16)
            check.setBounds((cx - s / 2).toInt(), (h / 2 - s / 2).toInt(), (cx + s / 2).toInt(), (h / 2 + s / 2).toInt())
            check.setAlpha((tt * 255).toInt())
            check.draw(cv)
        }
    }
}
