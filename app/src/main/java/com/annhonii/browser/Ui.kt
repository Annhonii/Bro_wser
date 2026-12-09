package com.annhonii.browser

import android.content.Context
import android.graphics.Typeface
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/** Small Material 3 building blocks used by the bottom sheets. */
object Ui {
    private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

    fun column(c: Context) = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }

    fun ripple(c: Context, v: View) {
        val tv = TypedValue()
        if (c.theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true)) {
            v.setBackgroundResource(tv.resourceId)
        }
    }

    fun title(c: Context, text: String) = TextView(c).apply {
        this.text = text
        textSize = 22f
        setTextColor(M3.onSurface)
        setPadding(c.dp(24), c.dp(4), c.dp(24), c.dp(12))
    }

    fun section(c: Context, text: String) = TextView(c).apply {
        this.text = text
        textSize = 13f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(M3.primary)
        setPadding(c.dp(24), c.dp(16), c.dp(24), c.dp(6))
    }

    fun body(c: Context, text: String) = TextView(c).apply {
        this.text = text
        textSize = 15f
        setTextColor(M3.onSurfaceVariant)
        setPadding(c.dp(24), 0, c.dp(24), c.dp(12))
    }

    fun row(
        c: Context, iconRes: Int, title: String, sub: String? = null,
        trailing: View? = null, onClick: (() -> Unit)? = null
    ): LinearLayout {
        val r = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = c.dp(56)
            setPadding(c.dp(24), c.dp(8), c.dp(24), c.dp(8))
        }
        if (iconRes != 0) {
            val ic = c.icon(iconRes, M3.onSurfaceVariant)
            r.addView(ic, LinearLayout.LayoutParams(c.dp(24), c.dp(24)).apply { marginEnd = c.dp(20) })
        }
        val col = column(c)
        col.addView(TextView(c).apply {
            text = title
            textSize = 16f
            setTextColor(M3.onSurface)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })
        if (sub != null) {
            val st = TextView(c).apply {
                text = sub
                textSize = 13f
                setTextColor(M3.onSurfaceVariant)
            }
            col.addView(st)
            r.tag = st   // lets callers update the subtitle later
        }
        r.addView(col, LinearLayout.LayoutParams(0, WRAP, 1f))
        if (trailing != null) {
            r.addView(trailing, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = c.dp(12) })
        }
        if (onClick != null) {
            ripple(c, r)
            r.setOnClickListener { onClick() }
        }
        return r
    }

    fun switchRow(
        c: Context, iconRes: Int, title: String, sub: String?, checked: Boolean, onChange: (Boolean) -> Unit
    ): View {
        val sw = M3Switch(c)
        sw.set(checked, false)
        val r = row(c, iconRes, title, sub, sw) { sw.performClick() }
        sw.onChange = onChange
        return r
    }

    /** Round-ish tonal action with a label under it (top row of the menu). */
    fun tile(c: Context, iconRes: Int, label: String, enabled: Boolean = true, onClick: () -> Unit): View {
        val t = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, c.dp(4), 0, c.dp(4))
        }
        val pill = FrameLayout(c).apply {
            background = rr(M3.secondaryContainer, c.dpf(20f))
        }
        pill.addView(
            c.icon(iconRes, M3.onSecondaryContainer),
            FrameLayout.LayoutParams(c.dp(24), c.dp(24), Gravity.CENTER)
        )
        t.addView(pill, LinearLayout.LayoutParams(c.dp(64), c.dp(48)))
        t.addView(TextView(c).apply {
            text = label
            textSize = 12f
            gravity = Gravity.CENTER
            setSingleLine()
            setTextColor(M3.onSurface)
            setPadding(0, c.dp(6), 0, 0)
        }, LinearLayout.LayoutParams(WRAP, WRAP))
        if (enabled) {
            t.setOnClickListener { onClick() }
            t.pressable(0.92f)
        } else {
            t.alpha = 0.38f
        }
        return t
    }

    /** kind: 0 = filled, 1 = tonal, 2 = text. */
    fun button(c: Context, text: String, kind: Int = 0, onClick: () -> Unit): TextView = TextView(c).apply {
        this.text = text
        textSize = 14f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setPadding(c.dp(24), 0, c.dp(24), 0)
        minHeight = c.dp(40)
        when (kind) {
            0 -> { setTextColor(M3.onPrimary); background = rr(M3.primary, c.dpf(20f)) }
            1 -> { setTextColor(M3.onSecondaryContainer); background = rr(M3.secondaryContainer, c.dpf(20f)) }
            else -> { setTextColor(M3.primary) }
        }
        setOnClickListener { onClick() }
        pressable(0.94f)
    }

    fun buttonRow(c: Context, vararg buttons: View): LinearLayout = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.END or Gravity.CENTER_VERTICAL
        setPadding(c.dp(24), c.dp(8), c.dp(24), c.dp(8))
        buttons.forEachIndexed { i, b ->
            addView(b, LinearLayout.LayoutParams(WRAP, c.dp(40)).apply { if (i > 0) marginStart = c.dp(8) })
        }
    }
}
