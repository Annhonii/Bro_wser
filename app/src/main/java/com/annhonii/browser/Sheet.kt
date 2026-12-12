package com.annhonii.browser

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import kotlin.math.max

/** ScrollView that never grows taller than maxH. */
class MaxHeightScroll(c: Context, private val maxH: Int) : ScrollView(c) {
    override fun onMeasure(w: Int, h: Int) {
        super.onMeasure(w, MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST))
    }
}

/** iOS-style modal bottom sheet: scrim, drag handle, swipe down / tap outside / back to dismiss. */
class Sheet(private val a: Activity, private val layer: FrameLayout) {
    private var scrim: View? = null
    private var panel: LinearLayout? = null
    private var cb: (() -> Unit)? = null

    val isShowing: Boolean get() = panel != null

    private var settle = Phys { }
    @SuppressLint("ClickableViewAccessibility")
    fun show(content: View, onDismiss: (() -> Unit)? = null) {
        if (panel != null) dismiss(false)
        cb = onDismiss
        val screenH = a.resources.displayMetrics.heightPixels

        val s = View(a).apply {
            setBackgroundColor(Color.BLACK)
            alpha = 0f
            setOnClickListener { dismiss() }
        }
        val p = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            background = rrTop(Ds.grouped, a.dpf(Ds.R_SHEET))
            isClickable = true
        }

        val handle = FrameLayout(a)
        handle.addView(
            View(a).apply { background = rr(Ds.outline, a.dpf(2f)) },
            FrameLayout.LayoutParams(a.dp(32), a.dp(4), Gravity.CENTER)
        )
        var startY = 0f
        settle = Phys { y -> p.translationY = y; s.alpha = 0.3f * (1f - (y / (p.height + 1f)).coerceIn(0f, 1f)) }
        var vt: VelocityTracker? = null
        handle.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startY = e.rawY
                    vt = VelocityTracker.obtain().also { it.addMovement(e) }
                    p.animate().cancel()
                    settle.cancel()
                }
                MotionEvent.ACTION_MOVE -> {
                    vt?.addMovement(e)
                    p.translationY = max(0f, e.rawY - startY)
                    s.alpha = 0.3f * (1f - (p.translationY / (p.height + 1f)).coerceIn(0f, 1f))
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    vt?.addMovement(e)
                    vt?.computeCurrentVelocity(1000)
                    val vy = vt?.yVelocity ?: 0f
                    vt?.recycle()
                    vt = null
                    if (e.actionMasked == MotionEvent.ACTION_UP && (p.translationY > p.height * 0.3f || vy > 1200f)) {
                        dismiss()
                    } else {
                        // spring back carrying the finger's velocity; the scrim follows the panel
                        settle.spring(p.translationY, 0f, vy, 0.82f, 20f, 0.4f, a)
                    }
                }
            }
            true
        }
        p.addView(handle, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, a.dp(24)))

        Ui.group(content)
        val sv = MaxHeightScroll(a, (screenH * 0.8f).toInt())
        sv.isVerticalScrollBarEnabled = false
        sv.addView(content, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        p.addView(sv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        p.addView(View(a), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, a.dp(16)))

        layer.addView(s, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        layer.addView(
            p,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM)
        )
        layer.visibility = View.VISIBLE
        p.translationY = screenH.toFloat()
        // start after the first (heavy) layout pass so the slide never skips its beginning
        p.afterFirstDraw {
            if (panel === p) {
                p.animate().translationY(0f).setDuration(380).setInterpolator(Motion.emphasizedDecel).withLayer().start()
                s.animate().alpha(0.3f).setDuration(300).start()
            }
        }
        scrim = s
        panel = p
    }

    fun dismiss(animated: Boolean = true) {
        val p = panel ?: return
        val s = scrim
        panel = null
        scrim = null
        val c = cb
        cb = null
        s?.setOnClickListener(null)
        s?.isClickable = false
        if (!animated) {
            p.animate().cancel()
            s?.animate()?.cancel()
            layer.removeView(p)
            s?.let { layer.removeView(it) }
            if (layer.childCount == 0) layer.visibility = View.GONE
            c?.invoke()
            return
        }
        settle.cancel()
        p.animate().translationY(p.height.toFloat() + a.dp(24)).setDuration(240)
            .setInterpolator(Motion.emphasizedAccel).withLayer()
            .withEndAction {
                layer.removeView(p)
                if (layer.childCount == 0) layer.visibility = View.GONE
            }.start()
        s?.animate()?.alpha(0f)?.setDuration(240)?.withEndAction { layer.removeView(s) }?.start()
        c?.invoke()
    }
}
