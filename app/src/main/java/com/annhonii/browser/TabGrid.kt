package com.annhonii.browser

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.ViewTreeObserver
import android.view.animation.Interpolator
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

private typealias FLP = FrameLayout.LayoutParams

fun tabLabel(t: Tab): String {
    if (t.title.isNotEmpty()) return t.title
    val u = t.url ?: return "New tab"
    if (u.startsWith("about:")) return "New tab"
    return Uri.parse(u).host?.removePrefix("www.") ?: u
}

/**
 * Chrome-style tab switcher with tab groups. The current page shrinks into its card (and grows back
 * out of the tapped card), cards swipe away to close, remaining cards glide into the freed slots.
 * Grouped tabs show up as ONE group card (2x2 preview); tap it to open the group. Long-press a tab
 * to add it to a group.
 */
class TabGrid(private val a: Activity, private val host: Host) : FrameLayout(a) {

    interface Host {
        val tabList: List<Tab>
        val currentIndex: Int
        /** x, y, width, height of the page area in window coordinates. */
        fun pageRect(out: IntArray)
        /** Make tab i the current one and show the browser UI under the grid. */
        fun gridSelect(i: Int)
        /** Remove tab i. Returns true when that left no tabs and a fresh one was created. */
        fun gridClose(i: Int): Boolean
        /** Create a new tab and return its index. */
        fun gridNew(): Int
        fun gridShown()
        fun gridHidden()

        // ---- groups
        fun gridSheet(): Sheet
        fun gridGroupNew(t: Tab, name: String, color: Int): TabGroup
        fun gridGroupAdd(t: Tab, g: TabGroup)
        fun gridGroupRemove(t: Tab)
        fun gridUngroup(g: TabGroup)
        /** Closes every tab of the group. Returns true when that left no tabs and a fresh one was created. */
        fun gridCloseGroup(g: TabGroup): Boolean
        fun gridNewInGroup(g: TabGroup): Int
        /** Name / colour of a group changed. */
        fun gridChanged()
    }

    companion object {
        private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
    }

    private val bg = View(a)
    private val title = TextView(a)
    private val headerRow = LinearLayout(a)
    private val backBtn = a.icon(R.drawable.ic_back, M3.onSurface, 48, 12)
    private val dot = View(a)
    private val menuBtn = a.icon(R.drawable.ic_more, M3.onSurface, 48, 12)
    private val scroll = ScrollView(a)
    private val canvas = FrameLayout(a)
    private val fab = LinearLayout(a)
    private val hero = Hero()
    private val cards = ArrayList<Card>()
    private val pad = a.dp(12)
    private val gap = a.dp(12)
    private val slop = ViewConfiguration.get(a).scaledTouchSlop
    private var cardW = 0
    private var cardH = 0
    private var thumbW = 0
    private var thumbH = 0

    /** null = top level (tabs + group cards); otherwise the tabs of this group are shown. */
    private var openGroup: TabGroup? = null

    var isOpen = false
        private set
    private var busy = false

    init {
        visibility = GONE
        isClickable = true
        bg.setBackgroundColor(M3.surface)
        addView(bg, FLP(MATCH, MATCH))

        val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        title.apply {
            textSize = 22f
            setTextColor(M3.onSurface)
            gravity = Gravity.CENTER_VERTICAL
            setSingleLine()
            ellipsize = TextUtils.TruncateAt.END
            setPadding(a.dp(24), 0, a.dp(24), 0)
        }
        headerRow.apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(backBtn, LinearLayout.LayoutParams(a.dp(48), a.dp(48)).apply { marginStart = a.dp(8) })
            addView(dot, LinearLayout.LayoutParams(a.dp(14), a.dp(14)).apply { marginStart = a.dp(4) })
            addView(title, LinearLayout.LayoutParams(0, MATCH, 1f))
            addView(menuBtn, LinearLayout.LayoutParams(a.dp(48), a.dp(48)).apply { marginEnd = a.dp(8) })
        }
        backBtn.setOnClickListener { enterGroup(null) }
        backBtn.pressable(0.88f)
        menuBtn.setOnClickListener { openGroup?.let { showGroupMenu(it) } }
        menuBtn.pressable(0.88f)
        col.addView(headerRow, LinearLayout.LayoutParams(MATCH, a.dp(64)))
        scroll.isVerticalScrollBarEnabled = false
        scroll.addView(canvas, FLP(MATCH, 0))
        col.addView(scroll, LinearLayout.LayoutParams(MATCH, 0, 1f))
        addView(col, FLP(MATCH, MATCH))

        fab.apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(a.dp(20), 0, a.dp(24), 0)
            background = rr(M3.primaryContainer, a.dpf(28f))
            elevation = a.dpf(6f)
            addView(a.icon(R.drawable.ic_add, M3.onPrimaryContainer), LinearLayout.LayoutParams(a.dp(24), a.dp(24)))
            addView(TextView(a).apply {
                text = "New tab"
                textSize = 16f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(M3.onPrimaryContainer)
                setPadding(a.dp(10), 0, 0, 0)
            })
            setOnClickListener { newTab() }
            pressable(0.94f)
        }
        addView(fab, FLP(WRAP, a.dp(56), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = a.dp(24) })

        hero.visibility = GONE
        addView(hero, FLP(0, 0))
    }

    // ---------- model helpers ----------

    private fun curTab(): Tab? = host.tabList.getOrNull(host.currentIndex)

    private fun groupsOf(): List<TabGroup> {
        val out = ArrayList<TabGroup>()
        for (t in host.tabList) {
            val g = t.group
            if (g != null && g !in out) out.add(g)
        }
        return out
    }

    private fun membersOf(g: TabGroup): List<Tab> = host.tabList.filter { it.group === g }

    private fun countText(n: Int) = if (n == 1) "1 tab" else "$n tabs"

    private class Item(val tab: Tab?, val group: TabGroup?)

    private fun normalize() {
        val g = openGroup
        if (g != null && host.tabList.none { it.group === g }) openGroup = null
    }

    /** What the grid shows right now: top level = ungrouped tabs + one card per group, else the group's tabs. */
    private fun items(): List<Item> {
        normalize()
        val out = ArrayList<Item>()
        val g = openGroup
        if (g != null) {
            for (t in host.tabList) if (t.group === g) out.add(Item(t, null))
            return out
        }
        val seen = HashSet<TabGroup>()
        for (t in host.tabList) {
            val tg = t.group
            if (tg == null) out.add(Item(t, null))
            else if (seen.add(tg)) out.add(Item(null, tg))
        }
        return out
    }

    // ---------- shared-element "hero" that flies between page and card ----------

    private inner class Hero : FrameLayout(a) {
        private var corner = 0f
        private val iv = ImageView(a)
        private var bmp: android.graphics.Bitmap? = null

        init {
            setBackgroundColor(M3.surface)
            iv.scaleType = ImageView.ScaleType.MATRIX
            addView(iv, FLP(MATCH, MATCH))
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, corner) }
            }
            clipToOutline = true
            elevation = a.dpf(6f)
        }

        fun setBitmap(b: android.graphics.Bitmap?) {
            bmp = b
            iv.setImageBitmap(b)
            iv.visibility = if (b == null) GONE else VISIBLE
        }

        fun place(b: IntArray, r: Float) {
            val lp = layoutParams as FLP
            lp.width = max(b[2], 1)
            lp.height = max(b[3], 1)
            lp.leftMargin = b[0]
            lp.topMargin = b[1]
            lp.gravity = Gravity.TOP or Gravity.START
            layoutParams = lp
            corner = r
            invalidateOutline()
            val bm = bmp
            if (bm != null && bm.width > 0) {
                val s = b[2].toFloat() / bm.width
                iv.imageMatrix = Matrix().apply { setScale(s, s) }
            }
        }
    }

    private fun flyHero(from: IntArray, to: IntArray, r0: Float, r1: Float, dur: Long, ip: Interpolator, end: () -> Unit) {
        val va = ValueAnimator.ofFloat(0f, 1f)
        va.duration = dur
        va.interpolator = ip
        va.addUpdateListener {
            val t = it.animatedValue as Float
            val box = IntArray(4) { i -> (from[i] + (to[i] - from[i]) * t).toInt() }
            hero.place(box, r0 + (r1 - r0) * t)
        }
        va.onEnd(end)
        va.start()
    }

    // ---------- 2x2 preview of a group ----------

    private inner class Mosaic : View(a) {
        var tabs: List<Tab> = emptyList()
        private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.DEFAULT_BOLD
        }
        private val path = Path()
        private val rect = RectF()

        override fun onDraw(c: Canvas) {
            val g = a.dpf(6f)
            val cw = (width - 3 * g) / 2f
            val ch = (height - 3 * g) / 2f
            if (cw <= 0f || ch <= 0f) return
            for (i in 0 until 4) {
                val l = g + (i % 2) * (cw + g)
                val t = g + (i / 2) * (ch + g)
                rect.set(l, t, l + cw, t + ch)
                path.reset()
                path.addRoundRect(rect, a.dpf(10f), a.dpf(10f), Path.Direction.CW)
                c.save()
                c.clipPath(path)
                val tab = tabs.getOrNull(i)
                if (tabs.size > 4 && i == 3) {
                    p.color = M3.secondaryContainer
                    c.drawRect(rect, p)
                    tp.color = M3.onSecondaryContainer
                    tp.textSize = a.dpf(20f)
                    c.drawText("+" + (tabs.size - 3), rect.centerX(), rect.centerY() + tp.textSize / 3f, tp)
                } else if (tab != null) {
                    p.color = M3.surface
                    c.drawRect(rect, p)
                    val b = tab.thumb
                    if (b != null && b.width > 0) {
                        val srcH = min(b.height.toFloat(), b.width * ch / cw).toInt().coerceAtLeast(1)
                        c.drawBitmap(b, Rect(0, 0, b.width, srcH), rect, p)
                    }
                } else {
                    p.color = withAlpha(M3.onSurface, 16)
                    c.drawRect(rect, p)
                }
                c.restore()
            }
        }
    }

    // ---------- cards ----------

    /** A tab card (group == null) or a group card (group != null; tab = its first tab). */
    private inner class Card(var tab: Tab, val group: TabGroup?) : LinearLayout(a) {
        private val titleTv = TextView(a)
        val thumbBox = FrameLayout(a)
        private val iv = ImageView(a)
        private val ph = TextView(a)
        private val mosaic = Mosaic()
        private val dotV = View(a)
        private var downX = 0f
        private var downY = 0f
        private var baseX = 0f
        private var drag = false
        private var longFired = false
        private var vt: VelocityTracker? = null

        private val longPress = Runnable {
            if (!drag) {
                longFired = true
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                val g = group
                if (g != null) showGroupMenu(g) else showTabMenu(tab)
            }
        }

        fun holds(t: Tab?): Boolean {
            if (t == null) return false
            val g = group
            return if (g != null) t.group === g else t === tab
        }

        @SuppressLint("ClickableViewAccessibility")
        private fun setup() {
            orientation = VERTICAL
            setPadding(a.dp(6), a.dp(2), a.dp(6), a.dp(6))
            val head = LinearLayout(a).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            if (group != null) {
                head.addView(dotV, LinearLayout.LayoutParams(a.dp(12), a.dp(12)).apply { marginStart = a.dp(10) })
            }
            titleTv.apply {
                textSize = 13f
                setTextColor(M3.onSurface)
                setSingleLine()
                ellipsize = TextUtils.TruncateAt.END
                setPadding(a.dp(8), 0, a.dp(4), 0)
            }
            head.addView(titleTv, LinearLayout.LayoutParams(0, MATCH, 1f))
            val x = if (group != null) a.icon(R.drawable.ic_more, M3.onSurfaceVariant, 32, 6)
            else a.icon(R.drawable.ic_close, M3.onSurfaceVariant, 32, 8)
            x.setOnClickListener {
                val g = group
                if (g != null) showGroupMenu(g) else dismissCard(this, 0f)
            }
            head.addView(x, LinearLayout.LayoutParams(a.dp(32), a.dp(32)))
            addView(head, LinearLayout.LayoutParams(MATCH, a.dp(40)))

            thumbBox.setBackgroundColor(if (group != null) M3.surfaceContainer else M3.surface)
            thumbBox.clipRound(a.dpf(18f))
            if (group != null) {
                thumbBox.addView(mosaic, FLP(MATCH, MATCH))
            } else {
                iv.scaleType = ImageView.ScaleType.MATRIX
                thumbBox.addView(iv, FLP(MATCH, MATCH))
                ph.apply {
                    textSize = 13f
                    gravity = Gravity.CENTER
                    setTextColor(M3.onSurfaceVariant)
                }
                thumbBox.addView(ph, FLP(MATCH, MATCH))
            }
            addView(thumbBox, LinearLayout.LayoutParams(MATCH, thumbH))

            val card = this
            setOnTouchListener { v, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = e.rawX
                        downY = e.rawY
                        baseX = v.translationX
                        drag = false
                        longFired = false
                        vt = VelocityTracker.obtain().also { it.addMovement(e) }
                        v.animate().scaleX(0.97f).scaleY(0.97f).setStartDelay(0).setDuration(90).start()
                        v.postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
                    }
                    MotionEvent.ACTION_MOVE -> {
                        vt?.addMovement(e)
                        val dx = e.rawX - downX
                        val dy = e.rawY - downY
                        if (!drag && !longFired && group == null && abs(dx) > slop && abs(dx) > abs(dy)) {
                            drag = true
                            v.removeCallbacks(longPress)
                            v.parent.requestDisallowInterceptTouchEvent(true)
                        } else if (!drag && (abs(dx) > slop || abs(dy) > slop)) {
                            v.removeCallbacks(longPress)
                        }
                        if (drag) {
                            v.translationX = baseX + dx
                            v.alpha = 1f - min(1f, abs(dx) / (v.width * 0.9f))
                            v.rotation = dx / v.width * 6f
                        }
                    }
                    MotionEvent.ACTION_UP -> {
                        v.removeCallbacks(longPress)
                        vt?.addMovement(e)
                        vt?.computeCurrentVelocity(1000)
                        val vx = vt?.xVelocity ?: 0f
                        vt?.recycle()
                        vt = null
                        val dx = e.rawX - downX
                        if (longFired) {
                            springBack(v)
                        } else if (drag) {
                            if (abs(dx) > v.width * 0.4f || (abs(vx) > 900f && vx * dx > 0)) {
                                dismissCard(card, if (dx > 0) 1f else -1f)
                            } else springBack(v)
                        } else {
                            springBack(v)
                            if (abs(dx) < slop && abs(e.rawY - downY) < slop) {
                                val g = group
                                if (g != null) enterGroup(g) else closeInto(card, card.tab)
                            }
                        }
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        v.removeCallbacks(longPress)
                        vt?.recycle()
                        vt = null
                        springBack(v)
                    }
                }
                true
            }
        }

        init { setup() }

        fun refresh(selected: Boolean) {
            val g = group
            if (g != null) {
                val members = membersOf(g)
                members.firstOrNull()?.let { tab = it }
                titleTv.text = if (g.name.isEmpty()) countText(members.size) else g.name + " · " + members.size
                dotV.background = rr(g.color, a.dpf(6f))
                background = rr(M3.surfaceHigh, a.dpf(24f), g.color, if (selected) a.dp(4) else a.dp(2))
                mosaic.tabs = members
                mosaic.invalidate()
                return
            }
            titleTv.text = tabLabel(tab)
            val tg = tab.group
            background = when {
                selected -> rr(M3.surfaceHigh, a.dpf(24f), M3.primary, a.dp(3))
                openGroup != null && tg != null -> rr(M3.surfaceHigh, a.dpf(24f), tg.color, a.dp(2))
                else -> rr(M3.surfaceHigh, a.dpf(24f))
            }
            val b = tab.thumb
            if (b != null) {
                iv.visibility = VISIBLE
                iv.setImageBitmap(b)
                val s = thumbW.toFloat() / b.width
                iv.imageMatrix = Matrix().apply { setScale(s, s) }
                ph.visibility = GONE
            } else {
                iv.visibility = GONE
                ph.visibility = VISIBLE
                ph.text = if ((tab.url ?: "").startsWith("about:")) "" else tabLabel(tab)
            }
        }
    }

    private fun springBack(v: View) {
        v.animate().translationX(slotXOf(v)).alpha(1f).rotation(0f).scaleX(1f).scaleY(1f)
            .setStartDelay(0).setDuration(420).setInterpolator(Motion.spring).start()
    }

    private fun slotXOf(v: View): Float {
        val i = cards.indexOfFirst { it === v }
        return if (i < 0) v.translationX else slotX(i).toFloat()
    }

    private fun slotX(i: Int) = pad + (i % 2) * (cardW + gap)
    private fun slotY(i: Int) = pad + (i / 2) * (cardH + gap)

    private fun canvasHeight(): Int {
        val rows = ceil(cards.size / 2f).toInt()
        return pad + rows * (cardH + gap) + a.dp(110)
    }

    private fun applyCanvasHeight() {
        val lp = canvas.layoutParams
        lp.height = canvasHeight()
        canvas.layoutParams = lp
    }

    private fun createCard(item: Item): Card {
        val g = item.group
        val first = item.tab ?: membersOf(g!!).first()
        val c = Card(first, g)
        canvas.addView(c, FLP(cardW, cardH))
        return c
    }

    private fun buildCards() {
        cards.clear()
        canvas.removeAllViews()
        val w = a.resources.displayMetrics.widthPixels
        cardW = (w - 2 * pad - gap) / 2
        thumbW = cardW - a.dp(12)
        thumbH = (thumbW * 1.3f).toInt()
        cardH = a.dp(2) + a.dp(40) + thumbH + a.dp(6)
        for (item in items()) cards.add(createCard(item))
        applyCanvasHeight()
        reslot(false)
        updateHeader()
    }

    /**
     * Brings the cards in line with the model after groups / tabs changed: cards that still apply are
     * kept and glide to their new slot, new ones pop in, obsolete ones fade out.
     */
    private fun syncCards(animated: Boolean) {
        val want = items()
        val old = ArrayList(cards)
        val next = ArrayList<Card>()
        val fresh = ArrayList<Card>()
        for (item in want) {
            val ex = old.firstOrNull { c ->
                if (item.group != null) c.group === item.group else (c.group == null && c.tab === item.tab)
            }
            if (ex != null) {
                old.remove(ex)
                next.add(ex)
            } else {
                val c = createCard(item)
                fresh.add(c)
                next.add(c)
            }
        }
        for (c in old) {
            c.animate().cancel()
            c.animate().alpha(0f).scaleX(0.7f).scaleY(0.7f).setStartDelay(0).setDuration(200)
                .setInterpolator(Motion.emphasizedAccel).withEndAction { canvas.removeView(c) }.start()
        }
        cards.clear()
        cards.addAll(next)
        applyCanvasHeight()
        updateHeader()
        refreshSelection()
        for (c in fresh) {
            val i = cards.indexOf(c)
            c.translationX = slotX(i).toFloat()
            c.translationY = slotY(i).toFloat()
            c.scaleX = 0.6f
            c.scaleY = 0.6f
            c.alpha = 0f
            c.animate().alpha(1f).scaleX(1f).scaleY(1f).setStartDelay(0).setDuration(380)
                .setInterpolator(Motion.spring).start()
        }
        reslot(animated)
    }

    private fun reslot(animated: Boolean) {
        cards.forEachIndexed { i, c ->
            val x = slotX(i).toFloat()
            val y = slotY(i).toFloat()
            if (!animated) {
                c.translationX = x
                c.translationY = y
            } else {
                c.animate().translationX(x).translationY(y).setStartDelay(0).setDuration(380)
                    .setInterpolator(Motion.emphasizedDecel).start()
            }
        }
    }

    private fun refreshSelection() {
        val cur = curTab()
        cards.forEach { it.refresh(it.holds(cur)) }
    }

    private fun updateHeader() {
        val g = openGroup
        if (g == null) {
            backBtn.visibility = GONE
            dot.visibility = GONE
            menuBtn.visibility = GONE
            title.setPadding(a.dp(24), 0, a.dp(24), 0)
            title.setOnClickListener(null)
            title.isClickable = false
            title.text = countText(host.tabList.size)
        } else {
            backBtn.visibility = VISIBLE
            dot.visibility = VISIBLE
            menuBtn.visibility = VISIBLE
            dot.background = rr(g.color, a.dpf(7f))
            title.setPadding(a.dp(8), 0, a.dp(8), 0)
            val n = membersOf(g).size
            title.text = if (g.name.isEmpty()) countText(n) else g.name + " · " + n
            title.setOnClickListener { editGroup(g) }
        }
    }

    /** Opens a group (or goes back to the top level with null). */
    private fun enterGroup(g: TabGroup?) {
        if (busy) return
        openGroup = g
        scroll.scrollTo(0, 0)
        syncCards(true)
    }

    // ---------- geometry ----------

    private fun pageBox(): IntArray {
        val loc = IntArray(2)
        getLocationInWindow(loc)
        val pr = IntArray(4)
        host.pageRect(pr)
        return intArrayOf(pr[0] - loc[0], pr[1] - loc[1], pr[2], pr[3])
    }

    private fun thumbBoxOf(c: Card): IntArray {
        val loc = IntArray(2)
        getLocationInWindow(loc)
        val l = IntArray(2)
        c.thumbBox.getLocationInWindow(l)
        return intArrayOf(l[0] - loc[0], l[1] - loc[1], c.thumbBox.width, c.thumbBox.height)
    }

    // ---------- open / close ----------

    fun open() {
        if (isOpen || busy) return
        isOpen = true
        busy = true
        openGroup = null
        visibility = VISIBLE
        bg.animate().cancel()
        bg.alpha = 0f
        headerRow.alpha = 0f
        fab.alpha = 0f
        buildCards()
        val curT = host.tabList[host.currentIndex.coerceIn(0, host.tabList.size - 1)]
        val cur = cards.indexOfFirst { it.holds(curT) }.coerceAtLeast(0)
        refreshSelection()
        cards.forEachIndexed { i, c ->
            c.alpha = 0f
            if (i != cur) { c.scaleX = 0.8f; c.scaleY = 0.8f }
        }
        viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                viewTreeObserver.removeOnPreDrawListener(this)
                runOpen(cur, curT)
                return true
            }
        })
    }

    private fun runOpen(cur: Int, curT: Tab) {
        val viewportH = scroll.height
        val maxScroll = max(0, canvasHeight() - viewportH)
        scroll.scrollTo(0, (slotY(cur) - (viewportH - cardH) / 2).coerceIn(0, maxScroll))

        val from = pageBox()
        val to = thumbBoxOf(cards[cur])
        hero.setBitmap(curT.thumb)
        hero.alpha = 1f
        hero.visibility = VISIBLE
        hero.place(from, a.dpf(16f))

        bg.animate().alpha(1f).setStartDelay(0).setDuration(280).setInterpolator(Motion.standard).start()
        headerRow.animate().alpha(1f).setStartDelay(120).setDuration(260).start()
        fab.scaleX = 0.6f
        fab.scaleY = 0.6f
        fab.animate().alpha(1f).scaleX(1f).scaleY(1f).setStartDelay(160).setDuration(480)
            .setInterpolator(Motion.spring).start()
        cards.forEachIndexed { i, c ->
            if (i != cur) {
                c.animate().alpha(1f).scaleX(1f).scaleY(1f)
                    .setStartDelay(min(abs(i - cur), 6) * 25L).setDuration(380)
                    .setInterpolator(Motion.emphasizedDecel).start()
            }
        }
        flyHero(from, to, a.dpf(16f), a.dpf(18f), 360, Motion.emphasizedDecel) {
            val c = cards[cur]
            c.alpha = 1f
            hero.visibility = GONE
            busy = false
            host.gridShown()
        }
    }

    /** Shrinks the grid into [tab] (flying from [card]'s preview) and shows that tab. */
    private fun closeInto(card: Card, tab: Tab) {
        if (busy || card !in cards) return
        busy = true
        host.gridSelect(host.tabList.indexOf(tab))
        val to = pageBox()
        val from = thumbBoxOf(card)
        hero.setBitmap(tab.thumb)
        hero.alpha = 1f
        hero.visibility = VISIBLE
        hero.place(from, a.dpf(18f))
        card.alpha = 0f
        cards.forEach { c ->
            if (c !== card) {
                c.animate().alpha(0f).scaleX(0.85f).scaleY(0.85f).setStartDelay(0).setDuration(220)
                    .setInterpolator(Motion.emphasizedAccel).start()
            }
        }
        headerRow.animate().alpha(0f).setStartDelay(0).setDuration(160).start()
        fab.animate().alpha(0f).scaleX(0.6f).scaleY(0.6f).setStartDelay(0).setDuration(180).start()
        bg.animate().alpha(0f).setStartDelay(120).setDuration(240).setInterpolator(Motion.standard).start()
        flyHero(from, to, a.dpf(18f), a.dpf(16f), 340, Motion.emphasizedDecel) {
            hero.animate().alpha(0f).setStartDelay(0).setDuration(140).withEndAction { finishClose() }.start()
        }
    }

    private fun finishClose() {
        hero.visibility = GONE
        visibility = GONE
        canvas.removeAllViews()
        cards.clear()
        openGroup = null
        isOpen = false
        busy = false
        host.gridHidden()
    }

    /** Back press: inside a group go up to the top level, otherwise close the grid into the current tab. */
    fun back(): Boolean {
        if (!isOpen) return false
        if (busy) return true
        if (openGroup != null) {
            enterGroup(null)
            return true
        }
        val cur = curTab()
        val card = cards.firstOrNull { it.holds(cur) } ?: cards.firstOrNull()
        if (card != null && cur != null) closeInto(card, cur)
        return true
    }

    /** No animation (e.g. rotation). */
    fun hideNow() {
        if (!isOpen) return
        hero.animate().cancel()
        hero.visibility = GONE
        visibility = GONE
        canvas.removeAllViews()
        cards.clear()
        openGroup = null
        isOpen = false
        busy = false
        host.gridHidden()
    }

    // ---------- closing and creating tabs from inside the grid ----------

    private fun dismissCard(c: Card, dir: Float) {
        if (busy || c !in cards || c.group != null) return
        c.animate().cancel()
        val anim = c.animate().alpha(0f).setStartDelay(0).setDuration(220).setInterpolator(Motion.emphasizedAccel)
        if (dir != 0f) anim.translationX(c.translationX + dir * c.width * 1.2f)
        else anim.scaleX(0.7f).scaleY(0.7f)
        anim.withEndAction { removeCard(c) }.start()
    }

    private fun removeCard(c: Card) {
        val i = cards.indexOf(c)
        if (i < 0) return
        canvas.removeView(c)
        cards.removeAt(i)
        val emptied = host.gridClose(host.tabList.indexOf(c.tab))
        if (emptied) {
            afterEmptied()
            return
        }
        syncCards(true)
    }

    /** Every tab was closed and a fresh one exists: show it and drop into it. */
    private fun afterEmptied() {
        openGroup = null
        buildCards()
        refreshSelection()
        val n = cards[0]
        n.scaleX = 0.6f
        n.scaleY = 0.6f
        n.alpha = 0f
        n.animate().alpha(1f).scaleX(1f).scaleY(1f).setStartDelay(0).setDuration(320)
            .setInterpolator(Motion.spring).start()
        postDelayed({ closeInto(n, n.tab) }, 380)
    }

    private fun newTab() {
        if (busy) return
        val g = openGroup
        val idx = if (g != null) host.gridNewInGroup(g) else host.gridNew()
        val tab = host.tabList[idx]
        syncCards(true)
        val c = cards.firstOrNull { it.holds(tab) } ?: return
        scroll.post { scroll.smoothScrollTo(0, max(0, canvasHeight() - scroll.height)) }
        postDelayed({ closeInto(c, tab) }, 360)
    }

    // ---------- groups: menus ----------

    private fun showTabMenu(tab: Tab) {
        if (busy) return
        val sheet = host.gridSheet()
        val box = Ui.column(a)
        box.addView(Ui.title(a, tabLabel(tab)))
        box.addView(Ui.row(a, R.drawable.ic_add, "Add to new group") {
            sheet.dismiss()
            groupEditor("New group", "", GroupColors.next(groupsOf().map { it.color }), "Create") { n, col ->
                host.gridGroupNew(tab, n, col)
                syncCards(true)
            }
        })
        val others = groupsOf().filter { it !== tab.group }
        if (others.isNotEmpty()) {
            box.addView(Ui.row(a, R.drawable.ic_group, "Add to existing group", countText(others.size).replace("tab", "group")) {
                sheet.dismiss()
                pickGroup(tab, others)
            })
        }
        if (tab.group != null) {
            box.addView(Ui.row(a, R.drawable.ic_back, "Remove from group") {
                sheet.dismiss()
                host.gridGroupRemove(tab)
                syncCards(true)
            })
        }
        box.addView(Ui.row(a, R.drawable.ic_delete, "Close tab") {
            sheet.dismiss()
            cards.firstOrNull { it.group == null && it.tab === tab }?.let { dismissCard(it, 0f) }
        })
        sheet.show(box)
    }

    private fun pickGroup(tab: Tab, groups: List<TabGroup>) {
        val sheet = host.gridSheet()
        val box = Ui.column(a)
        box.addView(Ui.title(a, "Add to group"))
        for (g in groups) {
            val swatch = View(a).apply {
                background = rr(g.color, a.dpf(8f))
                minimumWidth = a.dp(16)
                minimumHeight = a.dp(16)
            }
            box.addView(Ui.row(a, 0, g.name.ifEmpty { "Unnamed group" }, countText(membersOf(g).size), swatch) {
                sheet.dismiss()
                host.gridGroupAdd(tab, g)
                syncCards(true)
            })
        }
        sheet.show(box)
    }

    private fun showGroupMenu(g: TabGroup) {
        if (busy) return
        val sheet = host.gridSheet()
        val box = Ui.column(a)
        box.addView(Ui.title(a, if (g.name.isEmpty()) "Tab group" else g.name))
        box.addView(Ui.row(a, R.drawable.ic_tune, "Rename and recolor") {
            sheet.dismiss()
            editGroup(g)
        })
        box.addView(Ui.row(a, R.drawable.ic_add, "New tab in group") {
            sheet.dismiss()
            openGroupAndNewTab(g)
        })
        box.addView(Ui.row(a, R.drawable.ic_close, "Ungroup tabs", "Tabs stay open, just not grouped") {
            sheet.dismiss()
            host.gridUngroup(g)
            syncCards(true)
        })
        box.addView(Ui.row(a, R.drawable.ic_delete, "Close group", "Closes " + countText(membersOf(g).size)) {
            sheet.dismiss()
            confirmCloseGroup(g)
        })
        sheet.show(box)
    }

    private fun openGroupAndNewTab(g: TabGroup) {
        if (busy) return
        val tab = host.tabList[host.gridNewInGroup(g)]
        openGroup = g
        scroll.scrollTo(0, 0)
        syncCards(true)
        val c = cards.firstOrNull { it.holds(tab) } ?: return
        scroll.post { scroll.smoothScrollTo(0, max(0, canvasHeight() - scroll.height)) }
        postDelayed({ closeInto(c, tab) }, 360)
    }

    private fun editGroup(g: TabGroup) {
        groupEditor("Edit group", g.name, g.color, "Save") { n, col ->
            g.name = n
            g.color = col
            host.gridChanged()
            syncCards(false)
        }
    }

    private fun confirmCloseGroup(g: TabGroup) {
        val sheet = host.gridSheet()
        val box = Ui.column(a)
        box.addView(Ui.title(a, "Close group?"))
        box.addView(Ui.body(a, "All " + countText(membersOf(g).size) + " in this group will be closed."))
        box.addView(Ui.buttonRow(a,
            Ui.button(a, "Cancel", 2) { sheet.dismiss() },
            Ui.button(a, "Close group", 0) {
                sheet.dismiss()
                if (host.gridCloseGroup(g)) afterEmptied() else syncCards(true)
            }))
        sheet.show(box)
    }

    /** Name + colour picker used for creating and editing a group. */
    private fun groupEditor(heading: String, name0: String, color0: Int, ok: String, done: (String, Int) -> Unit) {
        val sheet = host.gridSheet()
        val box = Ui.column(a)
        box.addView(Ui.title(a, heading))
        val et = EditText(a).apply {
            setText(name0)
            hint = "Group name (optional)"
            setHintTextColor(M3.onSurfaceVariant)
            setSingleLine()
            textSize = 16f
            setTextColor(M3.onSurface)
            background = rr(M3.surfaceHigh, a.dpf(16f))
            setPadding(a.dp(16), a.dp(14), a.dp(16), a.dp(14))
            setSelection(text.length)
        }
        box.addView(et, LinearLayout.LayoutParams(MATCH, WRAP).apply {
            marginStart = a.dp(24); marginEnd = a.dp(24); bottomMargin = a.dp(14)
        })
        var sel = color0
        val checks = ArrayList<ImageView>()
        val chips = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(a.dp(21), 0, a.dp(21), a.dp(8))
        }
        GroupColors.list.forEachIndexed { i, col ->
            val chip = FrameLayout(a).apply { background = rr(col, a.dpf(18f)) }
            val tick = if (col == GroupColors.list[2]) 0xFF3C2E00.toInt() else Color.WHITE
            val ck = a.icon(R.drawable.ic_check, tick, 20)
            ck.visibility = if (col == sel) VISIBLE else INVISIBLE
            chip.addView(ck, FLP(a.dp(20), a.dp(20), Gravity.CENTER))
            chip.setOnClickListener {
                sel = col
                checks.forEachIndexed { j, c -> c.visibility = if (j == i) VISIBLE else INVISIBLE }
            }
            chip.pressable(0.88f)
            chips.addView(chip, LinearLayout.LayoutParams(0, a.dp(36), 1f).apply {
                marginStart = a.dp(3); marginEnd = a.dp(3)
            })
            checks.add(ck)
        }
        box.addView(chips)
        box.addView(Ui.buttonRow(a,
            Ui.button(a, "Cancel", 2) { sheet.dismiss() },
            Ui.button(a, ok, 0) {
                val n = et.text.toString().trim()
                sheet.dismiss()
                done(n, sel)
            }))
        sheet.show(box)
        et.postDelayed({
            et.requestFocus()
            (a.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(et, 0)
        }, 350)
    }
}
