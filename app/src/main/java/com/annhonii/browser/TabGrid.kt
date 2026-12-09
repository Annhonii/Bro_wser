package com.annhonii.browser

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Typeface
import android.net.Uri
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.ViewTreeObserver
import android.view.animation.Interpolator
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
 * Chrome-style tab switcher. The current page shrinks into its card (and grows back out of the
 * tapped card), cards swipe away to close, remaining cards glide into the freed slots.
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
    }

    companion object {
        private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
    }

    private val bg = View(a)
    private val title = TextView(a)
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
            setPadding(a.dp(24), 0, a.dp(24), 0)
        }
        col.addView(title, LinearLayout.LayoutParams(MATCH, a.dp(64)))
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

    // ---------- cards ----------

    private inner class Card(val tab: Tab) : LinearLayout(a) {
        private val titleTv = TextView(a)
        val thumbBox = FrameLayout(a)
        private val iv = ImageView(a)
        private val ph = TextView(a)
        private var downX = 0f
        private var downY = 0f
        private var baseX = 0f
        private var drag = false
        private var vt: VelocityTracker? = null

        @SuppressLint("ClickableViewAccessibility")
        private fun setup() {
            orientation = VERTICAL
            setPadding(a.dp(6), a.dp(2), a.dp(6), a.dp(6))
            val head = LinearLayout(a).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            titleTv.apply {
                textSize = 13f
                setTextColor(M3.onSurface)
                setSingleLine()
                ellipsize = TextUtils.TruncateAt.END
                setPadding(a.dp(8), 0, a.dp(4), 0)
            }
            head.addView(titleTv, LinearLayout.LayoutParams(0, MATCH, 1f))
            val x = a.icon(R.drawable.ic_close, M3.onSurfaceVariant, 32, 8)
            x.setOnClickListener { dismissCard(this, 0f) }
            head.addView(x, LinearLayout.LayoutParams(a.dp(32), a.dp(32)))
            addView(head, LinearLayout.LayoutParams(MATCH, a.dp(40)))

            thumbBox.setBackgroundColor(M3.surface)
            thumbBox.clipRound(a.dpf(18f))
            iv.scaleType = ImageView.ScaleType.MATRIX
            thumbBox.addView(iv, FLP(MATCH, MATCH))
            ph.apply {
                textSize = 13f
                gravity = Gravity.CENTER
                setTextColor(M3.onSurfaceVariant)
            }
            thumbBox.addView(ph, FLP(MATCH, MATCH))
            addView(thumbBox, LinearLayout.LayoutParams(MATCH, thumbH))

            val card = this
            setOnTouchListener { v, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = e.rawX
                        downY = e.rawY
                        baseX = v.translationX
                        drag = false
                        vt = VelocityTracker.obtain().also { it.addMovement(e) }
                        v.animate().scaleX(0.97f).scaleY(0.97f).setStartDelay(0).setDuration(90).start()
                    }
                    MotionEvent.ACTION_MOVE -> {
                        vt?.addMovement(e)
                        val dx = e.rawX - downX
                        val dy = e.rawY - downY
                        if (!drag && abs(dx) > slop && abs(dx) > abs(dy)) {
                            drag = true
                            v.parent.requestDisallowInterceptTouchEvent(true)
                        }
                        if (drag) {
                            v.translationX = baseX + dx
                            v.alpha = 1f - min(1f, abs(dx) / (v.width * 0.9f))
                            v.rotation = dx / v.width * 6f
                        }
                    }
                    MotionEvent.ACTION_UP -> {
                        vt?.addMovement(e)
                        vt?.computeCurrentVelocity(1000)
                        val vx = vt?.xVelocity ?: 0f
                        vt?.recycle()
                        vt = null
                        val dx = e.rawX - downX
                        if (drag) {
                            if (abs(dx) > v.width * 0.4f || (abs(vx) > 900f && vx * dx > 0)) {
                                dismissCard(card, if (dx > 0) 1f else -1f)
                            } else springBack(v)
                        } else {
                            springBack(v)
                            if (abs(dx) < slop && abs(e.rawY - downY) < slop) closeInto(cards.indexOf(card))
                        }
                    }
                    MotionEvent.ACTION_CANCEL -> {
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
            titleTv.text = tabLabel(tab)
            background = rr(M3.surfaceHigh, a.dpf(24f), M3.primary, if (selected) a.dp(3) else 0)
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

    private fun addCard(t: Tab): Card {
        val c = Card(t)
        canvas.addView(c, FLP(cardW, cardH))
        cards.add(c)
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
        for (t in host.tabList) addCard(t)
        applyCanvasHeight()
        reslot(false)
        updateTitle()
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
        val cur = host.currentIndex
        cards.forEachIndexed { i, c -> c.refresh(i == cur) }
    }

    private fun updateTitle() {
        val n = cards.size
        title.text = if (n == 1) "1 tab" else "$n tabs"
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
        visibility = VISIBLE
        bg.animate().cancel()
        bg.alpha = 0f
        title.alpha = 0f
        fab.alpha = 0f
        buildCards()
        val cur = host.currentIndex.coerceIn(0, max(cards.size - 1, 0))
        cards.forEachIndexed { i, c ->
            c.refresh(i == cur)
            c.alpha = 0f
            if (i != cur) { c.scaleX = 0.8f; c.scaleY = 0.8f }
        }
        viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                viewTreeObserver.removeOnPreDrawListener(this)
                runOpen(cur)
                return true
            }
        })
    }

    private fun runOpen(cur: Int) {
        val viewportH = scroll.height
        val maxScroll = max(0, canvasHeight() - viewportH)
        scroll.scrollTo(0, (slotY(cur) - (viewportH - cardH) / 2).coerceIn(0, maxScroll))

        val from = pageBox()
        val to = thumbBoxOf(cards[cur])
        hero.setBitmap(host.tabList[cur].thumb)
        hero.alpha = 1f
        hero.visibility = VISIBLE
        hero.place(from, a.dpf(16f))

        bg.animate().alpha(1f).setStartDelay(0).setDuration(280).setInterpolator(Motion.standard).start()
        title.animate().alpha(1f).setStartDelay(120).setDuration(260).start()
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

    private fun closeInto(idx: Int) {
        if (busy || idx !in cards.indices) return
        busy = true
        val tab = host.tabList[idx]
        host.gridSelect(idx)
        val card = cards[idx]
        val to = pageBox()
        val from = thumbBoxOf(card)
        hero.setBitmap(tab.thumb)
        hero.alpha = 1f
        hero.visibility = VISIBLE
        hero.place(from, a.dpf(18f))
        card.alpha = 0f
        cards.forEachIndexed { i, c ->
            if (i != idx) {
                c.animate().alpha(0f).scaleX(0.85f).scaleY(0.85f).setStartDelay(0).setDuration(220)
                    .setInterpolator(Motion.emphasizedAccel).start()
            }
        }
        title.animate().alpha(0f).setStartDelay(0).setDuration(160).start()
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
        isOpen = false
        busy = false
        host.gridHidden()
    }

    /** Back press: close the grid into the current tab. Returns true if the grid consumed it. */
    fun back(): Boolean {
        if (!isOpen) return false
        if (!busy) closeInto(host.currentIndex.coerceIn(0, max(cards.size - 1, 0)))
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
        isOpen = false
        busy = false
        host.gridHidden()
    }

    // ---------- closing and creating tabs from inside the grid ----------

    private fun dismissCard(c: Card, dir: Float) {
        if (busy || c !in cards) return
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
        val emptied = host.gridClose(i)
        if (emptied) {
            buildCards()
            refreshSelection()
            val n = cards[0]
            n.scaleX = 0.6f
            n.scaleY = 0.6f
            n.alpha = 0f
            n.animate().alpha(1f).scaleX(1f).scaleY(1f).setStartDelay(0).setDuration(320)
                .setInterpolator(Motion.spring).start()
            postDelayed({ closeInto(0) }, 380)
            return
        }
        applyCanvasHeight()
        updateTitle()
        refreshSelection()
        reslot(true)
    }

    private fun newTab() {
        if (busy) return
        val idx = host.gridNew()
        val c = addCard(host.tabList[idx])
        applyCanvasHeight()
        c.translationX = slotX(idx).toFloat()
        c.translationY = slotY(idx).toFloat()
        c.scaleX = 0.6f
        c.scaleY = 0.6f
        c.alpha = 0f
        refreshSelection()
        updateTitle()
        c.animate().alpha(1f).scaleX(1f).scaleY(1f).setStartDelay(0).setDuration(380)
            .setInterpolator(Motion.spring).start()
        scroll.post { scroll.smoothScrollTo(0, max(0, canvasHeight() - scroll.height)) }
        postDelayed({ closeInto(idx) }, 360)
    }
}
