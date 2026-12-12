package com.annhonii.browser

import android.content.Context
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/** A list row. Consecutive rows in one column are merged into an inset-grouped card by [Ui.group]. */
class Row(c: Context) : LinearLayout(c) {
    var hasIcon = false
    var last = true

}

/** Material 3 building blocks: tonal grouped list tiles, headline titles, pill buttons. */
object Ui {
    private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

    fun column(c: Context) = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }

    /** Unbounded-looking state layer for plain rows / custom views. */
    fun ripple(c: Context, v: View) {
        v.background = rippled(c, 0, radii(0f))
    }

    /** Gap between groups of rows. */
    fun gap(c: Context, dp: Int = 16): View = View(c).apply {
        layoutParams = LinearLayout.LayoutParams(MATCH, c.dp(dp))
    }

    fun title(c: Context, text: String) = TextView(c).apply {
        this.text = text
        textSize = 24f
        setTextColor(Ds.onSurface)
        setPadding(c.dp(24), c.dp(8), c.dp(24), c.dp(16))
    }

    fun section(c: Context, text: String) = TextView(c).apply {
        this.text = text
        textSize = 14f
        typeface = Ds.semibold
        setTextColor(Ds.primary)
        setPadding(c.dp(28), c.dp(16), c.dp(24), c.dp(8))
    }

    fun body(c: Context, text: String) = TextView(c).apply {
        this.text = text
        textSize = 14f
        setTextColor(Ds.onSurfaceVariant)
        setPadding(c.dp(24), 0, c.dp(24), c.dp(16))
    }

    fun row(
        c: Context, iconRes: Int, title: String, sub: String? = null,
        trailing: View? = null, onClick: (() -> Unit)? = null
    ): Row {
        val r = Row(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = c.dp(64)
            setPadding(c.dp(16), c.dp(10), c.dp(16), c.dp(10))
            hasIcon = iconRes != 0
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply {
                marginStart = c.dp(16); marginEnd = c.dp(16); bottomMargin = c.dp(2)
            }
        }
        if (iconRes != 0) {
            val danger = iconRes == R.drawable.ic_delete || iconRes == R.drawable.ic_exit
            val tile = FrameLayout(c).apply {
                background = rr(if (danger) Ds.errorContainer else Ds.primaryContainer, c.dpf(100f))
            }
            tile.addView(
                c.icon(iconRes, if (danger) Ds.error else Ds.onPrimaryContainer),
                FrameLayout.LayoutParams(c.dp(22), c.dp(22), Gravity.CENTER)
            )
            r.addView(tile, LinearLayout.LayoutParams(c.dp(40), c.dp(40)).apply { marginEnd = c.dp(16) })
        }
        val col = column(c)
        col.addView(TextView(c).apply {
            text = title
            textSize = 16f
            setTextColor(Ds.onSurface)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })
        if (sub != null) {
            val st = TextView(c).apply {
                text = sub
                textSize = 14f
                setTextColor(Ds.onSurfaceVariant)
            }
            col.addView(st)
            r.tag = st   // lets callers update the subtitle later
        }
        r.addView(col, LinearLayout.LayoutParams(0, WRAP, 1f))
        if (trailing != null) {
            r.addView(trailing, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = c.dp(12) })
        }
        if (onClick != null) r.setOnClickListener { onClick() }
        return r
    }

    /** Walks a column and rounds / separates each run of consecutive [Row]s as one grouped card. */
    fun group(v: View) {
        if (v !is ViewGroup) return
        if (v is LinearLayout && v.orientation == LinearLayout.VERTICAL) {
            val n = v.childCount
            var i = 0
            while (i < n) {
                if (v.getChildAt(i) !is Row) { group(v.getChildAt(i)); i++; continue }
                var j = i
                while (j + 1 < n && v.getChildAt(j + 1) is Row) j++
                for (k in i..j) {
                    val r = v.getChildAt(k) as Row
                    val ctx = r.context
                    val big = ctx.dpf(Ds.R_LIST_OUT)
                    val small = ctx.dpf(Ds.R_LIST_IN)
                    val tl = if (k == i) big else small
                    val bl = if (k == j) big else small
                    r.last = k == j
                    r.background = rippled(ctx, Ds.fill, floatArrayOf(tl, tl, tl, tl, bl, bl, bl, bl))
                }
                i = j + 1
            }
        } else {
            for (k in 0 until v.childCount) group(v.getChildAt(k))
        }
    }

    fun switchRow(
        c: Context, iconRes: Int, title: String, sub: String?, checked: Boolean, onChange: (Boolean) -> Unit
    ): View {
        val sw = IosSwitch(c)
        sw.set(checked, false)
        val r = row(c, iconRes, title, sub, sw) { sw.performClick() }
        sw.onChange = onChange
        return r
    }

    /** Quick action: tonal rounded square with the label under it (top row of the menu). */
    fun tile(c: Context, iconRes: Int, label: String, enabled: Boolean = true, onClick: () -> Unit): View {
        val t = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, c.dp(4), 0, c.dp(4))
        }
        val box = FrameLayout(c).apply { background = rippled(c, Ds.secondaryContainer, radii(c.dpf(20f)), Ds.onSecondaryContainer) }
        box.addView(c.icon(iconRes, Ds.onSecondaryContainer), FrameLayout.LayoutParams(c.dp(24), c.dp(24), Gravity.CENTER))
        t.addView(box, LinearLayout.LayoutParams(c.dp(64), c.dp(56)))
        t.addView(TextView(c).apply {
            text = label
            textSize = 12f
            typeface = Ds.semibold
            gravity = Gravity.CENTER
            setSingleLine()
            setTextColor(Ds.onSurfaceVariant)
            setPadding(0, c.dp(6), 0, 0)
        }, LinearLayout.LayoutParams(WRAP, WRAP))
        if (enabled) {
            box.setOnClickListener { onClick() }
            t.setOnClickListener { onClick() }
        } else {
            t.alpha = 0.38f
        }
        return t
    }

    /** kind: 0 = filled, 1 = tonal, 2 = text, 3 = outlined. Always fully round, 48dp tall. */
    fun button(c: Context, text: String, kind: Int = 0, onClick: () -> Unit): TextView = TextView(c).apply {
        this.text = text
        textSize = 15f
        typeface = Ds.semibold
        gravity = Gravity.CENTER
        setPadding(c.dp(24), 0, c.dp(24), 0)
        minHeight = c.dp(48)
        val full = radii(c.dpf(100f))
        when (kind) {
            0 -> { setTextColor(Ds.onPrimary); background = rippled(c, Ds.primary, full, Ds.onPrimary) }
            1 -> { setTextColor(Ds.onSecondaryContainer); background = rippled(c, Ds.secondaryContainer, full, Ds.onSecondaryContainer) }
            2 -> { setTextColor(Ds.primary); background = rippled(c, 0, full, Ds.primary) }
            else -> {
                setTextColor(Ds.primary)
                background = android.graphics.drawable.LayerDrawable(arrayOf(
                    rr(0, c.dpf(100f), Ds.outline, c.dp(1)), rippled(c, 0, full, Ds.primary)
                ))
            }
        }
        setOnClickListener { onClick() }
        pressable(0.97f)
    }

    fun buttonRow(c: Context, vararg buttons: View): LinearLayout = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(c.dp(24), c.dp(8), c.dp(24), c.dp(8))
        buttons.forEachIndexed { i, b ->
            addView(b, LinearLayout.LayoutParams(0, c.dp(48), 1f).apply { if (i > 0) marginStart = c.dp(10) })
        }
    }
}
