package com.annhonii.browser

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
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
    private val p = Paint().apply { color = Ds.sep }

    override fun dispatchDraw(cv: Canvas) {
        super.dispatchDraw(cv)
        if (!last) {
            val left = context.dp(if (hasIcon) 60 else 16).toFloat()
            cv.drawRect(left, height - 1f, width.toFloat(), height.toFloat(), p)
        }
    }
}

/** iOS-style building blocks for sheets: inset grouped lists, large-title headers, flat buttons. */
object Ui {
    private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

    fun column(c: Context) = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }

    /** Plain highlight-on-press background (iOS style, no ripple). */
    fun ripple(c: Context, v: View) {
        v.background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), rr(Ds.fill2, 0f))
            addState(intArrayOf(), rr(0, 0f))
        }
    }

    /** Gap between groups of rows. */
    fun gap(c: Context, dp: Int = 16): View = View(c).apply {
        layoutParams = LinearLayout.LayoutParams(MATCH, c.dp(dp))
    }

    fun title(c: Context, text: String) = TextView(c).apply {
        this.text = text
        textSize = 17f
        typeface = Ds.semibold
        gravity = Gravity.CENTER
        setTextColor(Ds.label)
        setPadding(c.dp(24), c.dp(2), c.dp(24), c.dp(14))
    }

    fun section(c: Context, text: String) = TextView(c).apply {
        this.text = text.uppercase()
        textSize = 13f
        setTextColor(Ds.label2)
        setPadding(c.dp(32), c.dp(18), c.dp(24), c.dp(6))
    }

    fun body(c: Context, text: String) = TextView(c).apply {
        this.text = text
        textSize = 15f
        gravity = Gravity.CENTER_HORIZONTAL
        setTextColor(Ds.label2)
        setPadding(c.dp(28), 0, c.dp(28), c.dp(16))
    }

    private fun tileColor(res: Int): Int = when (res) {
        R.drawable.ic_download -> 0xFF34C759
        R.drawable.ic_incognito -> 0xFF5E5CE6
        R.drawable.ic_history -> 0xFFFF9500
        R.drawable.ic_translate -> 0xFFAF52DE
        R.drawable.ic_delete, R.drawable.ic_exit -> 0xFFFF3B30
        R.drawable.ic_shield -> 0xFF30B0C7
        R.drawable.ic_image -> 0xFFFF2D55
        R.drawable.ic_desktop, R.drawable.ic_person -> 0xFF8E8E93
        R.drawable.ic_location, R.drawable.ic_camera, R.drawable.ic_mic -> 0xFF34AADC
        else -> 0xFF007AFF
    }.toInt()

    fun row(
        c: Context, iconRes: Int, title: String, sub: String? = null,
        trailing: View? = null, onClick: (() -> Unit)? = null
    ): Row {
        val r = Row(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = c.dp(48)
            setPadding(c.dp(16), c.dp(9), c.dp(16), c.dp(9))
            hasIcon = iconRes != 0
            layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply {
                marginStart = c.dp(16); marginEnd = c.dp(16)
            }
        }
        if (iconRes != 0) {
            val tile = FrameLayout(c).apply { background = rr(tileColor(iconRes), c.dpf(7f)) }
            tile.addView(c.icon(iconRes, 0xFFFFFFFF.toInt()), FrameLayout.LayoutParams(c.dp(18), c.dp(18), Gravity.CENTER))
            r.addView(tile, LinearLayout.LayoutParams(c.dp(29), c.dp(29)).apply { marginEnd = c.dp(14) })
        }
        val col = column(c)
        col.addView(TextView(c).apply {
            text = title
            textSize = 17f
            setTextColor(Ds.label)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })
        if (sub != null) {
            val st = TextView(c).apply {
                text = sub
                textSize = 13f
                setTextColor(Ds.label2)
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
                    val big = ctx.dpf(Ds.R_CARD)
                    val tl = if (k == i) big else 0f
                    val bl = if (k == j) big else 0f
                    fun shape(col: Int) = GradientDrawable().apply {
                        setColor(col)
                        cornerRadii = floatArrayOf(tl, tl, tl, tl, bl, bl, bl, bl)
                    }
                    r.last = k == j
                    r.background = if (r.hasOnClickListeners()) StateListDrawable().apply {
                        addState(intArrayOf(android.R.attr.state_pressed), shape(Ds.fill2))
                        addState(intArrayOf(), shape(Ds.cell))
                    } else shape(Ds.cell)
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

    /** Square action with a label under it (top row of the menu). */
    fun tile(c: Context, iconRes: Int, label: String, enabled: Boolean = true, onClick: () -> Unit): View {
        val t = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, c.dp(4), 0, c.dp(4))
        }
        val box = FrameLayout(c).apply { background = rr(Ds.cell, c.dpf(Ds.R_CARD)) }
        box.addView(c.icon(iconRes, Ds.tint), FrameLayout.LayoutParams(c.dp(24), c.dp(24), Gravity.CENTER))
        t.addView(box, LinearLayout.LayoutParams(c.dp(60), c.dp(52)))
        t.addView(TextView(c).apply {
            text = label
            textSize = 11f
            gravity = Gravity.CENTER
            setSingleLine()
            setTextColor(Ds.label2)
            setPadding(0, c.dp(6), 0, 0)
        }, LinearLayout.LayoutParams(WRAP, WRAP))
        if (enabled) {
            t.setOnClickListener { onClick() }
            t.pressable(0.94f)
        } else {
            t.alpha = 0.35f
        }
        return t
    }

    /** kind: 0 = filled, 1 = tinted, 2 = plain text. */
    fun button(c: Context, text: String, kind: Int = 0, onClick: () -> Unit): TextView = TextView(c).apply {
        this.text = text
        textSize = 17f
        typeface = if (kind == 2) Ds.regular else Ds.semibold
        gravity = Gravity.CENTER
        setPadding(c.dp(20), 0, c.dp(20), 0)
        minHeight = c.dp(50)
        when (kind) {
            0 -> { setTextColor(Ds.onTint); background = rr(Ds.tint, c.dpf(Ds.R_BUTTON)) }
            1 -> { setTextColor(Ds.tint); background = rr(Ds.cell, c.dpf(Ds.R_BUTTON)) }
            else -> { setTextColor(Ds.tint); background = rr(Ds.cell, c.dpf(Ds.R_BUTTON)) }
        }
        setOnClickListener { onClick() }
        pressable(0.97f)
    }

    fun buttonRow(c: Context, vararg buttons: View): LinearLayout = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(c.dp(16), c.dp(4), c.dp(16), c.dp(8))
        buttons.forEachIndexed { i, b ->
            addView(b, LinearLayout.LayoutParams(0, c.dp(50), 1f).apply { if (i > 0) marginStart = c.dp(10) })
        }
    }
}
