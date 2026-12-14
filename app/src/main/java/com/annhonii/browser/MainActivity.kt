package com.annhonii.browser

import android.Manifest
import android.annotation.SuppressLint
import android.annotation.TargetApi
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ComponentCallbacks2
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.StrictMode
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.WindowManager
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

private typealias FP = FrameLayout.LayoutParams

open class MainActivity : Activity(), TabGrid.Host {

    /** True in IncognitoActivity: separate process + separate WebView data, nothing is saved. */
    internal open val incognito: Boolean get() = false

    private val tabs = ArrayList<Tab>()
    private var curIdx = -1

    private lateinit var root: FrameLayout
    private lateinit var mainUi: LinearLayout
    private lateinit var topBar: View
    private lateinit var bottomBar: View
    private lateinit var pageArea: FrameLayout
    private lateinit var webHost: FrameLayout
    private lateinit var peekHost: FrameLayout
    private lateinit var peekIv: ImageView
    private lateinit var peekLabel: TextView
    private lateinit var urlPill: FrameLayout
    private lateinit var cancelBtn: TextView
    private lateinit var menuBtn: View
    private lateinit var urlBar: EditText
    private lateinit var actionBtn: ImageView
    private lateinit var progress: ProgressLine
    private lateinit var tabsPill: LinearLayout
    private lateinit var capsule: FrameLayout
    private lateinit var thumb: View
    private lateinit var numRow: LinearLayout
    private lateinit var tabCount: TextView
    private var chipFirst = 0
    private var shownChips = 0
    private var lastActiveChip = -1
    private var scrubbing = false
    private lateinit var fullscreen: FrameLayout
    private lateinit var grid: TabGrid
    private lateinit var sheetLayer: FrameLayout
    private lateinit var snackView: TextView
    internal lateinit var sheet: Sheet
    internal lateinit var panels: Panels
    internal val exts by lazy { ExtRuntime(this) }

    private var customView: View? = null
    private var customCallback: WebChromeClient.CustomViewCallback? = null
    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private var pendingDownload: Array<String?>? = null
    private var pendingWeb: ((Boolean) -> Unit)? = null
    private var actionRes = 0
    private var swipeTarget = -1
    private val ui = Handler(Looper.getMainLooper())

    internal val profile by lazy { if (incognito) Profiles.P("incognito", "Incognito") else Profiles.active(this) }
    internal val permPrefs by lazy { getSharedPreferences("perm_${profile.id}", MODE_PRIVATE) }
    private val tabPrefs by lazy { getSharedPreferences("tabs_${profile.id}", MODE_PRIVATE) }
    internal val history: History? by lazy { if (incognito) null else History(this, profile.id) }
    private val offered = HashSet<String>()
    private lateinit var offerBar: LinearLayout
    private lateinit var offerText: TextView
    private lateinit var offerGo: TextView
    private val offerHide = Runnable { hideOffer() }
    internal val prefs by lazy { getSharedPreferences(if (incognito) "bro_incognito" else "bro", MODE_PRIVATE) }
    private val blobBridge by lazy { BlobBridge(this) { msg -> runOnUiThread { snack(msg) } } }

    internal val web: WebView get() = ensureWeb(tabs[curIdx])

    internal fun engine(): Engines.Engine = Engines.get(prefs.getString("engine", "google"))

    internal fun setEngine(id: String) {
        prefs.edit().putString("engine", id).apply()
        refreshSiteBtn()
        val t = curTab()
        if (t != null && (t.web?.url ?: t.url) == START_URL) t.web?.let { loadInto(it, START_URL) }
    }

    private var siteIcon: ImageView? = null
    private var siteBadge: TextView? = null

    /** On the home page the left button shows the search engine; on sites it opens site settings. */
    internal fun refreshSiteBtn() {
        val badge = siteBadge ?: return
        val home = !incognito && (curTab()?.let { it.web?.url ?: it.url } ?: START_URL) == START_URL
        if (home) {
            val e = engine()
            badge.text = e.letter
            badge.background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(e.color)
            }
        }
        badge.visibility = if (home) View.VISIBLE else View.GONE
        siteIcon?.visibility = if (home) View.GONE else View.VISIBLE
    }

    /** Remembers the previous visit of a site, so site settings can show "last visited". */
    private fun noteSiteVisit(host: String?) {
        if (incognito || host == null) return
        val now = System.currentTimeMillis()
        val key = "visit|$host"
        val cur = prefs.getLong("$key|cur", 0L)
        if (cur == 0L || now - cur > 30 * 60 * 1000L) {
            prefs.edit().putLong("$key|prev", cur).putLong("$key|cur", now).apply()
        }
    }

    companion object {
        private const val REQ_FILE = 1
        private const val REQ_STORAGE = 2
        private const val REQ_NOTIF = 3
        private const val REQ_WEBPERM = 4
        private const val REQ_EXT = 5
        private const val MAX_LIVE = 4
        private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        private const val DESKTOP_UA =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Safari/537.36"

        // Small built-in blocklist: saves data, RAM and CPU on low-end phones.
        private val AD_HOSTS = hashSetOf(
            "doubleclick.net", "googlesyndication.com", "googleadservices.com",
            "adservice.google.com", "google-analytics.com", "amazon-adsystem.com",
            "adnxs.com", "taboola.com", "outbrain.com", "criteo.com", "criteo.net",
            "scorecardresearch.com", "popads.net", "popcash.net", "propellerads.com",
            "adsterra.com", "exoclick.com", "moatads.com", "pubmatic.com",
            "rubiconproject.com", "openx.net", "media.net", "zedo.com", "adcolony.com",
            "unityads.unity3d.com", "applovin.com", "inmobi.com", "mgid.com"
        )
        private val EMPTY get() = WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (incognito) window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        Ds.init(this, incognito)
        if (incognito) startIncognitoSession()
        StrictMode.setVmPolicy(StrictMode.VmPolicy.Builder().build())
        buildUi()
        panels = Panels(this)
        if (!incognito) exts.startBackgrounds()
        initTabs(savedInstanceState == null)
    }

    // ---------- UI ----------

    @Suppress("DEPRECATION")
    private fun applySystemBars() {
        window.statusBarColor = Ds.bg
        window.navigationBarColor = Ds.bg
        var f = View.SYSTEM_UI_FLAG_VISIBLE
        if (!Ds.dark) {
            if (Build.VERSION.SDK_INT >= 23) f = f or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
            if (Build.VERSION.SDK_INT >= 26) f = f or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        }
        window.decorView.systemUiVisibility = f
    }

    private fun setPillStroke(focused: Boolean) {
        urlPill.background = if (focused) rr(Ds.fill, dpf(Ds.R_FIELD), Ds.primary, dp(2)) else rr(Ds.fill, dpf(Ds.R_FIELD))
        cancelBtn.visibility = if (focused) View.VISIBLE else View.GONE
        menuBtn.visibility = if (focused) View.GONE else View.VISIBLE
        urlBar.gravity = Gravity.START or Gravity.CENTER_VERTICAL
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildUi() {
        window.setBackgroundDrawable(ColorDrawable(Ds.bg))
        applySystemBars()

        root = FrameLayout(this).apply { setBackgroundColor(Ds.bg) }
        mainUi = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
        }

        // ---- top: Safari-style address field + menu
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(4), dp(8))
        }
        urlPill = FrameLayout(this)
        urlPill.clipRound(dpf(Ds.R_FIELD))
        val pillRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val siteBtn = FrameLayout(this).apply {
            setOnClickListener {
                if (siteBadge?.visibility == View.VISIBLE) panels.enginePicker() else panels.siteSettings()
            }
            pressable(0.9f)
        }
        siteIcon = icon(if (incognito) R.drawable.ic_incognito else R.drawable.ic_tune,
            if (incognito) Ds.primary else Ds.onSurfaceVariant)
        siteBtn.addView(siteIcon, FP(dp(20), dp(20), Gravity.CENTER))
        siteBadge = TextView(this).apply {
            gravity = Gravity.CENTER; textSize = 13f; setTextColor(0xFFFFFFFF.toInt())
            typeface = android.graphics.Typeface.DEFAULT_BOLD; visibility = View.GONE
        }
        siteBtn.addView(siteBadge, FP(dp(24), dp(24), Gravity.CENTER))
        pillRow.addView(siteBtn, LinearLayout.LayoutParams(dp(48), dp(48)))

        urlBar = EditText(this).apply {
            background = null
            hint = "Search or type URL"
            setHintTextColor(Ds.label2)
            setTextColor(Ds.label)
            textSize = 16f
            gravity = Gravity.CENTER
            setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            setPadding(dp(2), 0, dp(2), 0)
            setSelectAllOnFocus(true)
        }
        pillRow.addView(urlBar, LinearLayout.LayoutParams(0, MATCH, 1f))

        actionBtn = ImageView(this).apply {
            setColorFilter(Ds.label2)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(14), dp(14), dp(14), dp(14))
            setOnClickListener { onActionBtn() }
            pressable(0.85f)
        }
        pillRow.addView(actionBtn, LinearLayout.LayoutParams(dp(48), dp(48)))
        urlPill.addView(pillRow, FP(MATCH, dp(48)))
        top.addView(urlPill, LinearLayout.LayoutParams(0, dp(48), 1f))

        menuBtn = FrameLayout(this).apply {
            setOnClickListener { panels.menu() }
            pressable(0.88f)
        }
        menuBtn.background = rippled(this, 0, radii(dpf(100f)))
        (menuBtn as FrameLayout).addView(icon(R.drawable.ic_more, Ds.onSurfaceVariant), FP(dp(24), dp(24), Gravity.CENTER))
        top.addView(menuBtn, LinearLayout.LayoutParams(dp(48), dp(48)))
        cancelBtn = TextView(this).apply {
            text = "Cancel"
            textSize = 15f
            setTextColor(Ds.primary)
            typeface = Ds.semibold
            gravity = Gravity.CENTER
            setPadding(dp(12), 0, dp(12), 0)
            visibility = View.GONE
            setOnClickListener {
                urlBar.clearFocus(); hideKeyboard(); curTab()?.web?.requestFocus()
            }
            pressable(0.95f)
        }
        top.addView(cancelBtn, LinearLayout.LayoutParams(WRAP, dp(44)))
        setPillStroke(false)

        progress = ProgressLine(this)
        val topWrap = FrameLayout(this).apply { setBackgroundColor(Ds.bg) }
        topWrap.addView(top, FP(MATCH, WRAP))
        topWrap.addView(progress, FP(MATCH, dp(3), Gravity.BOTTOM))
        topBar = topWrap
        mainUi.addView(topWrap, LinearLayout.LayoutParams(MATCH, WRAP))

        urlBar.setOnEditorActionListener { _, id, ev ->
            if (id == EditorInfo.IME_ACTION_GO || ev?.keyCode == KeyEvent.KEYCODE_ENTER) {
                load(urlBar.text.toString()); true
            } else false
        }
        urlBar.setOnFocusChangeListener { _, focus ->
            setPillStroke(focus)
            if (focus) {
                urlBar.setText(editableUrl())
                urlBar.post { urlBar.selectAll() }
            } else {
                curTab()?.let { urlBar.setText(displayUrl(it.web?.url ?: it.url)) }
            }
            refreshActionIcon()
        }

        // ---- page area (live page + the neighbour tab shown while swiping)
        pageArea = FrameLayout(this).apply { clipChildren = false }
        webHost = FrameLayout(this).apply {
            setBackgroundColor(Ds.bg)
        }
        pageArea.addView(webHost, FP(MATCH, MATCH))
        peekHost = FrameLayout(this).apply {
            setBackgroundColor(Ds.bg)
            visibility = View.INVISIBLE
        }
        peekIv = ImageView(this).apply { scaleType = ImageView.ScaleType.MATRIX }
        peekLabel = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = 15f
            setTextColor(Ds.label2)
        }
        peekHost.addView(peekIv, FP(MATCH, MATCH))
        peekHost.addView(peekLabel, FP(MATCH, MATCH))
        pageArea.addView(peekHost, FP(MATCH, MATCH))
        mainUi.addView(pageArea, LinearLayout.LayoutParams(MATCH, 0, 1f))

        // ---- bottom: numbered tab chips (active one highlighted; hold + slide to switch)
        val bottom = FrameLayout(this).apply { clipChildren = false; setBackgroundColor(Ds.surface) }
        tabsPill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        capsule = FrameLayout(this).apply {
            background = rr(Ds.surfaceContainerHigh, dpf(100f))
            elevation = dpf(6f)
        }
        thumb = View(this).apply {
            background = rr(Ds.primary, dpf(100f))
        }
        capsule.addView(thumb, FP(dp(56), dp(40), Gravity.START or Gravity.CENTER_VERTICAL))
        numRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, dp(4), 0)
        }
        capsule.addView(numRow, FP(MATCH, MATCH))
        tabsPill.addView(capsule, LinearLayout.LayoutParams(dp(48), dp(56)))
        bottom.addView(tabsPill, FP(MATCH, MATCH))
        // tab manager button, far right
        val mgr = FrameLayout(this).apply {
            setOnClickListener { showTabs() }
            pressable(0.88f)
        }
        mgr.background = rippled(this, Ds.primaryContainer, radii(dpf(100f)), Ds.onPrimaryContainer)
        mgr.elevation = dpf(6f)
        tabCount = TextView(this).apply {
            textSize = 12f
            typeface = Ds.semibold
            gravity = Gravity.CENTER
            setTextColor(Ds.onPrimaryContainer)
            background = rr(0, dpf(5f), Ds.onPrimaryContainer, dp(2))
        }
        mgr.addView(tabCount, FP(dp(26), dp(22), Gravity.CENTER))
        tabsPill.addView(mgr, LinearLayout.LayoutParams(dp(56), dp(56)).apply { marginStart = dp(12) })
        bottomBar = bottom
        mainUi.addView(bottom, LinearLayout.LayoutParams(MATCH, dp(88)))
        setupPill()
        root.addView(mainUi, FP(MATCH, MATCH))

        // ---- overlays
        grid = TabGrid(this, this)
        root.addView(grid, FP(MATCH, MATCH))
        sheetLayer = FrameLayout(this).apply { visibility = View.GONE }
        root.addView(sheetLayer, FP(MATCH, MATCH))
        sheet = Sheet(this, sheetLayer)
        snackView = TextView(this).apply {
            textSize = 15f
            setTextColor(Ds.toastText)
            background = rr(Ds.toastBg, dpf(16f))
            setPadding(dp(16), dp(12), dp(16), dp(12))
            elevation = dpf(4f)
            visibility = View.GONE
        }
        root.addView(snackView, FP(WRAP, WRAP, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
            bottomMargin = dp(100); marginStart = dp(16); marginEnd = dp(16)
        })
        offerText = TextView(this).apply {
            textSize = 14f
            setTextColor(Ds.label)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        offerGo = TextView(this).apply {
            text = "Translate"
            textSize = 14f
            typeface = Ds.semibold
            setTextColor(Ds.tint)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            pressable(0.92f)
        }
        val offerX = icon(R.drawable.ic_close, Ds.label).apply {
            setPadding(dp(6), dp(6), dp(6), dp(6))
            setOnClickListener { hideOffer() }
        }
        offerBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rr(Ds.surfaceContainerHigh, dpf(20f))
            setPadding(dp(14), dp(4), dp(6), dp(4))
            elevation = dpf(4f)
            visibility = View.GONE
            addView(icon(R.drawable.ic_translate, Ds.label),
                LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(12) })
            addView(offerText, LinearLayout.LayoutParams(0, WRAP, 1f))
            addView(offerGo)
            addView(offerX, LinearLayout.LayoutParams(dp(32), dp(32)))
        }
        root.addView(offerBar, FP(MATCH, WRAP, Gravity.BOTTOM).apply {
            bottomMargin = dp(154); marginStart = dp(16); marginEnd = dp(16)
        })
        fullscreen = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            visibility = View.GONE
        }
        root.addView(fullscreen, FP(MATCH, MATCH))
        setContentView(root)
    }

    // ---------- translation ----------

    private fun showOffer(code: String) {
        val name = Translator.name(code)
        offerText.text = "Translate this page to $name?"
        offerGo.setOnClickListener { hideOffer(); translatePage(code, name) }
        offerBar.removeCallbacks(offerHide)
        offerBar.animate().cancel()
        offerBar.visibility = View.VISIBLE
        offerBar.alpha = 0f
        offerBar.translationY = dp(20).toFloat()
        offerBar.animate().alpha(1f).translationY(0f).setDuration(320).setInterpolator(Motion.emphasizedDecel).start()
        offerBar.postDelayed(offerHide, 9000)
    }

    private fun hideOffer() {
        offerBar.removeCallbacks(offerHide)
        if (offerBar.visibility != View.VISIBLE) return
        offerBar.animate().cancel()
        offerBar.animate().alpha(0f).translationY(dp(12).toFloat()).setDuration(180)
            .withEndAction { offerBar.visibility = View.GONE }.start()
    }

    /** Suggests translating when the page declares a language other than the target. */
    private fun maybeOffer(view: WebView, tab: Tab, url: String) {
        if (!url.startsWith("http") || tab.translatedTo != null || !prefs.getBoolean("tl_offer", true)) return
        val host = Uri.parse(url).host ?: return
        if (host in offered) return
        val target = prefs.getString("tl_target", null) ?: Translator.defaultCode()
        view.evaluateJavascript("(function(){return document.documentElement.lang||''})()") { r ->
            val base = (r ?: "").trim('"').lowercase().replace('_', '-').substringBefore('-')
            if (base.length in 2..3 && base != target.lowercase().substringBefore('-') &&
                isCur(tab) && tab.web === view && tab.translatedTo == null && offered.add(host)
            ) showOffer(target)
        }
    }

    internal fun translatePage(code: String, name: String) {
        val t = curTab() ?: return
        val w = t.web
        val br = t.bridge
        if (w == null || br == null || !(w.url ?: "").startsWith("http")) {
            snack("Open a web page first")
            return
        }
        prefs.edit().putString("tl_target", code).apply()
        br.failed = false
        br.enabled = true
        t.translatedTo = name
        w.evaluateJavascript(Translator.script(code), null)
        snack("Translating to $name\u2026")
    }

    internal fun showOriginal() {
        val t = curTab() ?: return
        t.bridge?.enabled = false
        t.translatedTo = null
        t.web?.evaluateJavascript("window.__broRestore&&window.__broRestore()", null)
        snack("Showing original")
    }

    private fun recordVisit(view: WebView, url: String) {
        if (incognito || !url.startsWith("http")) return
        history?.add(url, view.title)
        noteSiteVisit(Uri.parse(url).host)
    }

    internal fun snack(msg: String) {
        snackView.text = msg
        snackView.animate().cancel()
        snackView.visibility = View.VISIBLE
        snackView.alpha = 0f
        snackView.translationY = dp(24).toFloat()
        snackView.animate().alpha(1f).translationY(0f).setDuration(320)
            .setInterpolator(Motion.emphasizedDecel).start()
        ui.removeCallbacksAndMessages(null)
        ui.postDelayed({
            snackView.animate().alpha(0f).translationY(dp(12).toFloat()).setDuration(200)
                .withEndAction { snackView.visibility = View.GONE }.start()
        }, 2600)
    }

    private fun hideKeyboard() {
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(urlBar.windowToken, 0)
    }

    private fun displayUrl(url: String?): String {
        if (SpecialPages.isSpecial(url)) return "bro://" + SpecialPages.title(url).lowercase()
        if (url == null || url.startsWith("about:")) return ""
        return Uri.parse(url).host?.removePrefix("www.") ?: url
    }

    private fun editableUrl(): String {
        val u = curTab()?.let { it.web?.url ?: it.url } ?: return ""
        return if (u.startsWith("about:")) "" else u
    }

    private fun onActionBtn() {
        when {
            urlBar.hasFocus() -> urlBar.setText("")
            curTab()?.loading == true -> web.stopLoading()
            else -> {
                actionBtn.animate().rotationBy(360f).setDuration(520).setInterpolator(Motion.emphasizedDecel).start()
                web.reload()
            }
        }
    }

    private fun refreshActionIcon() {
        val res = if (urlBar.hasFocus() || curTab()?.loading == true) R.drawable.ic_close else R.drawable.ic_refresh
        if (res == actionRes) return
        val first = actionRes == 0
        actionRes = res
        if (first) { actionBtn.setImageResource(res); return }
        actionBtn.animate().scaleX(0f).scaleY(0f).setDuration(90).withEndAction {
            actionBtn.setImageResource(res)
            actionBtn.animate().scaleX(1f).scaleY(1f).setDuration(320).setInterpolator(Motion.spring).start()
        }.start()
    }

    private val chipW get() = dp(60)

    private fun refreshPill() = refreshChips(false)

    private fun updateTabCount(anim: Boolean = false) = refreshChips(anim)

    /** One numbered chip per tab (max 7 around the active one); a group colours the chip's outline. */
    private fun refreshChips(anim: Boolean) {
        val n = tabs.size
        if (n == 0) return
        val show = min(n, 4)
        tabCount.text = n.toString()
        if (!scrubbing) chipFirst = (curIdx - show / 2).coerceIn(0, n - show)
        shownChips = show
        val capW = show * chipW + dp(8)
        val lp = capsule.layoutParams
        if (lp.width != capW) { lp.width = capW; capsule.layoutParams = lp }
        // reuse the chip views: scrubbing and tab switches only change text / colour, never rebuild the row
        while (numRow.childCount > show) numRow.removeViewAt(numRow.childCount - 1)
        while (numRow.childCount < show) {
            numRow.addView(TextView(this).apply {
                textSize = 15f
                gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(dp(56), dp(40)).apply { marginStart = dp(2); marginEnd = dp(2) })
        }
        for (k in 0 until show) {
            val i = chipFirst + k
            if (i !in tabs.indices) break
            val active = i == curIdx
            val gc = tabs[i].group?.color
            val tv = numRow.getChildAt(k) as TextView
            val label = (i + 1).toString()
            if (tv.text.toString() != label) tv.text = label
            tv.typeface = if (active) Ds.semibold else Ds.regular
            tv.setTextColor(if (active) Ds.onPrimary else Ds.onSurfaceVariant)
            val key = if (gc != null) gc * 2 + (if (active) 1 else 0) else 0
            if (tv.tag != key) {
                tv.tag = key
                tv.background = if (gc != null) rr(0, dpf(16f), gc, dp(if (active) 2 else 1)) else null
            }
        }
        if (!scrubbing) {
            val x = dp(4) + (curIdx - chipFirst) * chipW + dp(2)
            thumb.animate().cancel()
            if (anim || thumb.width == 0 || lastActiveChip == -1) thumb.translationX = x.toFloat()
            else thumb.animate().translationX(x.toFloat()).scaleX(1f).scaleY(1f)
                .setDuration(380).setInterpolator(Motion.spring).start()
        }
        lastActiveChip = curIdx
    }

    /** Chip index (0-based within the visible window) under local x, or -1 when outside the chips. */
    private fun chipAt(x: Float, clamp: Boolean): Int {
        val cnt = shownChips
        if (cnt == 0) return -1
        val k = Math.floor(((x - capsule.left - dp(4)) / chipW).toDouble()).toInt()
        return if (clamp) k.coerceIn(0, cnt - 1) else if (k in 0 until cnt) k else -1
    }

    private fun scrubTo(i: Int, first: Boolean) {
        if (i == curIdx || i !in tabs.indices) return
        val dir = if (i > curIdx) 1f else -1f
        selectTab(i, first)
        tabsPill.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
        webHost.animate().cancel()
        webHost.translationX = dir * dp(40)
        webHost.alpha = 0.3f
        webHost.animate().translationX(0f).alpha(1f).setDuration(320).setInterpolator(Motion.spring).withLayer().start()
    }

    // ---------- tabs ----------

    internal fun curTab(): Tab? = tabs.getOrNull(curIdx)

    private fun isCur(t: Tab) = tabs.getOrNull(curIdx) === t

    /** Clean slate for a new incognito session. */
    private fun startIncognitoSession() {
        Incognito.wipeLive(this)
        getSharedPreferences("perm_incognito", MODE_PRIVATE).edit().clear().commit()
        // Start from the normal browser's settings (ad blocker, data saver ...) but never write back to them.
        val e = prefs.edit().clear()
        for ((k, v) in getSharedPreferences("bro", MODE_PRIVATE).all) {
            when (v) {
                is Boolean -> e.putBoolean(k, v)
                is String -> e.putString(k, v)
                is Int -> e.putInt(k, v)
                is Long -> e.putLong(k, v)
                is Float -> e.putFloat(k, v)
            }
        }
        e.commit()
    }

    private fun wipeIncognito() {
        Incognito.wipeLive(this)
        getSharedPreferences("perm_incognito", MODE_PRIVATE).edit().clear().commit()
        Incognito.wipeFiles(this)
    }

    /** Ends the incognito session: all its data is deleted and its process stops. */
    internal fun endIncognito() {
        if (!incognito) return
        if (DownloadService.tasks.any { it.state == DownloadService.STATE_RUNNING }) {
            panels.confirm("Close incognito?", "Downloads in progress will stop.", "Close") { finish() }
        } else {
            finish()
        }
    }

    internal fun openIncognito() {
        if (!Incognito.supported) {
            snack("Incognito needs Android 9 or newer")
            return
        }
        startActivity(Intent(this, IncognitoActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
    }

    internal fun openNormal() {
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun initTabs(fresh: Boolean) {
        if (incognito) {
            // Nothing is restored in incognito: always one empty tab.
            tabs.add(Tab(newTabUrl()))
            val data = if (fresh) intent?.dataString else null
            if (data != null) tabs.add(Tab(data))
            updateTabCount()
            selectTab(tabs.lastIndex)
            return
        }
        val groupMap = HashMap<String, TabGroup>()
        try {
            val ga = JSONArray(tabPrefs.getString("groups", "[]"))
            for (k in 0 until ga.length()) {
                val o = ga.getJSONObject(k)
                val id = o.getString("id")
                groupMap[id] = TabGroup(id, o.optString("n", ""), o.optInt("c", GroupColors.list[0]))
            }
        } catch (_: Exception) {
            groupMap.clear()
        }
        try {
            val a = JSONArray(tabPrefs.getString("list", "[]"))
            for (k in 0 until a.length()) {
                val o = a.getJSONObject(k)
                val t = Tab(o.optString("u", START_URL).ifEmpty { START_URL })
                t.title = o.optString("t", "")
                val gid = o.optString("g", "")
                if (gid.isNotEmpty()) t.group = groupMap[gid]
                tabs.add(t)
            }
        } catch (_: Exception) {
            tabs.clear()
        }
        var idx = tabPrefs.getInt("cur", 0).coerceIn(0, max(tabs.size - 1, 0))
        if (tabs.isEmpty()) {
            tabs.add(Tab(newTabUrl()))
            idx = 0
        }
        val data = if (fresh) intent?.dataString else null
        if (data != null) {
            tabs.add(Tab(data))
            idx = tabs.lastIndex
        }
        updateTabCount()
        selectTab(idx)
    }

    private fun saveTabs() {
        if (incognito || tabs.isEmpty()) return
        val a = JSONArray()
        val ga = JSONArray()
        val seen = HashSet<TabGroup>()
        for (t in tabs) {
            val u = t.web?.url?.takeIf { it.startsWith("http") || it.startsWith("about:") } ?: t.url ?: START_URL
            val o = JSONObject().put("u", u).put("t", t.title)
            t.group?.let { g ->
                o.put("g", g.id)
                if (seen.add(g)) ga.put(JSONObject().put("id", g.id).put("n", g.name).put("c", g.color))
            }
            a.put(o)
        }
        tabPrefs.edit().putString("list", a.toString()).putString("groups", ga.toString())
            .putInt("cur", max(curIdx, 0)).apply()
    }

    private fun ensureWeb(t: Tab): WebView {
        t.web?.let { return it }
        val w = createWebView(t)
        t.web = w
        loadInto(w, t.url ?: START_URL)
        return w
    }

    private fun loadInto(w: WebView, url: String) {
        if (url == START_URL) w.loadDataWithBaseURL(START_URL, StartPage.html(incognito, engine()), "text/html", "utf-8", START_URL)
        else if (SpecialPages.isSpecial(url)) w.loadDataWithBaseURL(url, SpecialPages.html(url, incognito), "text/html", "utf-8", url)
        else w.loadUrl(url)
    }

    /** Switches the model to tab i and shows its WebView. No animation here. */
    private fun selectTab(i: Int, capture: Boolean = true) {
        if (i !in tabs.indices) return
        val old = tabs.getOrNull(curIdx)
        if (old != null && curIdx != i) {
            if (capture) captureThumb(old)
            old.web?.onPause()
        }
        curIdx = i
        val t = tabs[i]
        t.lastUse = System.currentTimeMillis()
        val w = ensureWeb(t)
        if (w.parent !== webHost) {
            webHost.removeAllViews()
            webHost.addView(w, FP(MATCH, MATCH))
        }
        w.onResume()
        urlBar.clearFocus()
        urlBar.setText(displayUrl(w.url ?: t.url))
        refreshSiteBtn()
        if (t.loading) progress.set(t.prog) else progress.hideNow()
        refreshActionIcon()
        updateTabCount()
        w.requestFocus()
        trimLive()
    }

    /** Where a new tab opens: the home page, or the site the user picked (never in incognito). */
    internal fun newTabUrl(): String {
        if (incognito) return START_URL
        val u = prefs.getString("newtab_url", "") ?: ""
        return if (u.startsWith("http://") || u.startsWith("https://")) u else START_URL
    }

    internal fun openNewTab(url: String = newTabUrl()) {
        curTab()?.let { if (!grid.isOpen) captureThumb(it) }
        tabs.add(Tab(url))
        selectTab(tabs.lastIndex, false)
        updateTabCount(true)
        webHost.animate().cancel()
        webHost.alpha = 0f
        webHost.scaleX = 0.9f
        webHost.scaleY = 0.9f
        webHost.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(380)
            .setInterpolator(Motion.emphasizedDecel).withLayer().start()
    }

    /** Removes tab i from the model. Returns true when that emptied the list and a fresh tab was made. */
    private fun removeTab(i: Int): Boolean {
        if (i !in tabs.indices) return false
        val t = tabs[i]
        val wasCur = i == curIdx
        destroyWeb(t)
        t.thumb = null
        tabs.removeAt(i)
        if (tabs.isEmpty()) {
            tabs.add(Tab(newTabUrl()))
            curIdx = 0
            webHost.removeAllViews()
            updateTabCount()
            return true
        }
        if (wasCur) {
            curIdx = max(0, i - 1)
            webHost.removeAllViews()
        } else if (i < curIdx) {
            curIdx--
        }
        updateTabCount()
        return false
    }

    /** Back press on a tab with no history: the page shrinks away and the previous tab appears. */
    private fun closeCurrentAnimated() {
        val i = curIdx
        webHost.animate().cancel()
        webHost.animate().alpha(0f).scaleX(0.85f).scaleY(0.85f).setDuration(200)
            .setInterpolator(Motion.emphasizedAccel).withLayer().withEndAction {
                removeTab(i)
                selectTab(curIdx, false)
                updateTabCount(true)
                webHost.scaleX = 1f
                webHost.scaleY = 1f
                webHost.alpha = 0f
                webHost.animate().alpha(1f).setDuration(200).withLayer().start()
            }.start()
    }

    private fun destroyWeb(t: Tab) {
        val w = t.web ?: return
        val u = w.url
        if (u != null && (u.startsWith("http") || u.startsWith("about:"))) t.url = u
        t.web = null
        try {
            webHost.removeView(w)
            w.stopLoading()
            w.webViewClient = WebViewClient()
            w.webChromeClient = null
            w.destroy()
        } catch (_: Exception) { }
    }

    /** Keep only a few live WebViews; the rest reload lazily when selected. */
    private fun trimLive() {
        val live = tabs.filter { it.web != null }
        if (live.size <= MAX_LIVE) return
        live.filter { it !== curTab() }
            .sortedBy { it.lastUse }
            .take(live.size - MAX_LIVE)
            .forEach { destroyWeb(it) }
    }

    private fun captureThumb(t: Tab) {
        val w = t.web ?: return
        if (w.width <= 0 || w.height <= 0 || w.parent == null) return
        try {
            val tw = 400
            val s = tw.toFloat() / w.width
            val bmp = Bitmap.createBitmap(tw, (w.height * s).toInt().coerceAtLeast(1), Bitmap.Config.RGB_565)
            val c = Canvas(bmp)
            c.drawColor(Ds.bg)
            c.scale(s, s)
            w.draw(c)
            t.thumb = bmp
        } catch (_: Throwable) { }
    }

    // ---------- tab grid host ----------

    override val tabList: List<Tab> get() = tabs
    override val currentIndex: Int get() = curIdx

    override fun pageRect(out: IntArray) {
        val l = IntArray(2)
        webHost.getLocationInWindow(l)
        out[0] = l[0]; out[1] = l[1]; out[2] = webHost.width; out[3] = webHost.height
    }

    override fun gridSelect(i: Int) {
        // bars wait just off-screen (hidden under the grid) and slide in when the grid dissolves
        topBar.animate().cancel(); bottomBar.animate().cancel()
        topBar.alpha = 0f; topBar.translationY = -dp(14).toFloat()
        bottomBar.alpha = 0f; bottomBar.translationY = dp(14).toFloat()
        mainUi.visibility = View.VISIBLE
        selectTab(i, false)
    }

    override fun gridBarsIn() {
        topBar.animate().alpha(1f).translationY(0f).setDuration(320).setInterpolator(Motion.emphasized).withLayer().start()
        bottomBar.animate().alpha(1f).translationY(0f).setDuration(320).setStartDelay(30).setInterpolator(Motion.emphasized).withLayer().start()
    }

    override fun gridClose(i: Int): Boolean = removeTab(i)

    override fun gridNew(): Int {
        tabs.add(Tab(newTabUrl()))
        updateTabCount()
        return tabs.lastIndex
    }

    override fun gridSheet(): Sheet = sheet

    /** Runs [block] (which may reorder tabs) and keeps curIdx pointing at the same tab. */
    private fun keepCur(block: () -> Unit) {
        val c = curTab()
        block()
        if (c != null) {
            val i = tabs.indexOf(c)
            if (i >= 0) curIdx = i
        }
    }

    /** Puts [t] into group [g], right after the group's last tab (groups stay contiguous). */
    private fun placeInGroup(t: Tab, g: TabGroup) {
        tabs.remove(t)
        t.group = g
        val last = tabs.indexOfLast { it.group === g }
        tabs.add(if (last >= 0) last + 1 else tabs.size, t)
    }

    override fun gridGroupNew(t: Tab, name: String, color: Int): TabGroup {
        val g = TabGroup("g" + java.lang.Long.toString(System.nanoTime(), 36), name, color)
        t.group = g
        saveTabs()
        refreshPill()
        return g
    }

    override fun gridGroupAdd(t: Tab, g: TabGroup) {
        keepCur { placeInGroup(t, g) }
        saveTabs()
        refreshPill()
    }

    override fun gridGroupRemove(t: Tab) {
        val g = t.group ?: return
        keepCur {
            val i = tabs.indexOf(t)
            tabs.removeAt(i)
            t.group = null
            val last = tabs.indexOfLast { it.group === g }
            tabs.add(if (last >= 0) last + 1 else i, t)
        }
        saveTabs()
        refreshPill()
    }

    override fun gridUngroup(g: TabGroup) {
        for (t in tabs) if (t.group === g) t.group = null
        saveTabs()
        refreshPill()
    }

    override fun gridCloseGroup(g: TabGroup): Boolean {
        var emptied = false
        for (t in tabs.filter { it.group === g }) {
            if (removeTab(tabs.indexOf(t))) emptied = true
        }
        saveTabs()
        return emptied
    }

    override fun gridNewInGroup(g: TabGroup): Int {
        val t = Tab(newTabUrl())
        keepCur { placeInGroup(t, g) }
        updateTabCount()
        saveTabs()
        return tabs.indexOf(t)
    }

    override fun gridChanged() {
        saveTabs()
        refreshPill()
    }

    override fun gridPageReady(cb: () -> Unit) {
        val w = curTab()?.web
        if (w == null) { cb(); return }
        if (Build.VERSION.SDK_INT >= 23) {
            w.postVisualStateCallback(System.nanoTime(), object : WebView.VisualStateCallback() {
                override fun onComplete(requestId: Long) { w.postDelayed({ cb() }, 30) }
            })
        } else w.postDelayed({ cb() }, 150)
    }

    override val gridIncognito: Boolean get() = incognito

    override fun gridSwitchMode(toIncognito: Boolean) {
        if (toIncognito == incognito) return
        if (toIncognito) openIncognito()
        else { grid.hideNow(); endIncognito(); return }
        grid.hideNow()
    }

    override fun gridShown() { mainUi.visibility = View.INVISIBLE }

    override fun gridHidden() {
        topBar.animate().cancel(); bottomBar.animate().cancel()
        topBar.alpha = 1f; topBar.translationY = 0f
        bottomBar.alpha = 1f; bottomBar.translationY = 0f
        mainUi.visibility = View.VISIBLE
    }

    private fun showTabs() {
        if (grid.isOpen) return
        hideKeyboard()
        urlBar.clearFocus()
        curTab()?.web?.requestFocus()
        curTab()?.let { captureThumb(it) }
        grid.open()
    }

    // ---------- swipe the tab pill to change tab (page slides with the finger) ----------

    @SuppressLint("ClickableViewAccessibility")
    private fun setupPill() {
        var downRawX = 0f
        var firstSwitch = true
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        tabsPill.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = e.rawX
                    scrubbing = false
                    firstSwitch = true
                    webHost.animate().cancel()
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!scrubbing && abs(e.rawX - downRawX) > slop) {
                        scrubbing = true
                        v.parent.requestDisallowInterceptTouchEvent(true)
                        hideKeyboard()
                        thumb.animate().cancel()
                        thumb.animate().scaleX(1.1f).scaleY(1.1f).setDuration(160).setInterpolator(Motion.standard).start()
                    }
                    if (scrubbing) {
                        val lo = dp(6).toFloat()
                        val hi = (dp(4) + (shownChips - 1) * chipW + dp(2)).toFloat()
                        thumb.translationX = (e.x - capsule.left - dp(28)).coerceIn(lo, hi)
                        val k = chipAt(e.x, true)
                        if (k >= 0) {
                            val i = chipFirst + k
                            if (i != curIdx) { scrubTo(i, firstSwitch); firstSwitch = false }
                        }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val up = e.actionMasked == MotionEvent.ACTION_UP
                    if (!scrubbing && up) {
                        val k = chipAt(e.x, false)
                        if (k >= 0) {
                            val i = chipFirst + k
                            if (i != curIdx) scrubTo(i, true)
                        }
                    }
                    scrubbing = false
                    refreshChips(false)
                }
            }
            true
        }
    }

    private fun swipeMove(dx: Float) {
        val w = pageArea.width.toFloat()
        val gap = dp(10).toFloat()
        val s = if (dx > 0) 1 else -1                 // finger right = newer tab, finger left = older tab
        val target = curIdx + s
        val p = min(1f, abs(dx) / w)
        if (target !in tabs.indices) {
            // nothing on that side: rubber band
            if (swipeTarget != -1) { peekHost.visibility = View.INVISIBLE; swipeTarget = -1 }
            webHost.translationX = dx * 0.25f
            return
        }
        if (target != swipeTarget) startPeek(target)
        webHost.translationX = s * (w + gap) * p
        peekHost.translationX = -s * (w + gap) * (1f - p)
        tabsPill.translationX = dx * 0.12f
    }

    private fun startPeek(target: Int) {
        swipeTarget = target
        val t = tabs[target]
        val b = t.thumb
        peekHost.animate().cancel()
        peekHost.alpha = 1f
        if (b != null) {
            peekIv.visibility = View.VISIBLE
            peekIv.setImageBitmap(b)
            val sc = pageArea.width.toFloat() / b.width
            peekIv.imageMatrix = Matrix().apply { setScale(sc, sc) }
            peekLabel.visibility = View.GONE
        } else {
            peekIv.visibility = View.GONE
            peekLabel.visibility = View.VISIBLE
            peekLabel.text = if ((t.url ?: "").startsWith("about:")) "" else tabLabel(t)
        }
        peekHost.visibility = View.VISIBLE
    }

    private fun swipeEnd(dx: Float, vx: Float, up: Boolean) {
        val w = pageArea.width.toFloat()
        val gap = dp(10).toFloat()
        val s = if (dx > 0) 1 else -1
        val ok = swipeTarget in tabs.indices && swipeTarget == curIdx + s
        val commit = up && ok && (abs(dx) > w * 0.3f || (abs(vx) > 900f && vx * s > 0))
        tabsPill.animate().translationX(0f).setDuration(380).setInterpolator(Motion.spring).start()
        if (commit) {
            val target = swipeTarget
            webHost.animate().translationX(s * (w + gap)).setDuration(260).setInterpolator(Motion.emphasizedDecel).withLayer().start()
            peekHost.animate().translationX(0f).setDuration(260).setInterpolator(Motion.emphasizedDecel)
                .withEndAction { completeSwipe(target) }.start()
        } else {
            webHost.animate().translationX(0f).setDuration(420).setInterpolator(Motion.spring).withLayer().start()
            if (ok) {
                peekHost.animate().translationX(-s * (w + gap)).setDuration(260)
                    .setInterpolator(Motion.emphasizedAccel).withEndAction {
                        peekHost.visibility = View.INVISIBLE
                        swipeTarget = -1
                    }.start()
            } else {
                peekHost.visibility = View.INVISIBLE
                swipeTarget = -1
            }
        }
    }

    private fun completeSwipe(target: Int) {
        webHost.animate().cancel()
        selectTab(target)
        webHost.translationX = 0f
        // the snapshot stays on top for a moment, then dissolves into the live page
        peekHost.animate().alpha(0f).setStartDelay(140).setDuration(200).withEndAction {
            peekHost.visibility = View.INVISIBLE
            peekHost.translationX = 0f
            peekHost.alpha = 1f
            swipeTarget = -1
        }.start()
    }

    // ---------- WebView ----------

    @SuppressLint("SetJavaScriptEnabled")
    private fun applySettings(w: WebView) {
        w.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            loadWithOverviewMode = true
            useWideViewPort = true
            builtInZoomControls = true
            displayZoomControls = false
            mediaPlaybackRequiresUserGesture = true
            setSupportMultipleWindows(false)
            allowFileAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            loadsImagesAutomatically = !prefs.getBoolean("noimg", false)
            if (prefs.getBoolean("desktop", false)) userAgentString = DESKTOP_UA
        }
    }

    @SuppressLint("JavascriptInterface", "SetJavaScriptEnabled")
    private fun createWebView(tab: Tab): WebView {
        val w = WebView(this)
        w.setBackgroundColor(Ds.bg)
        applySettings(w)
        w.addJavascriptInterface(blobBridge, "BroBlob")
        val tr = TranslateBridge(w) { runOnUiThread { if (tab.translatedTo != null) snack("Couldn't translate (check connection)") } }
        tab.bridge = tr
        w.addJavascriptInterface(tr, "BroTr")
        val extBridge = ExtBridge(exts, w, false)
        if (!incognito) w.addJavascriptInterface(extBridge, "__broExt")

        w.webViewClient = object : WebViewClient() {
            @Deprecated("Deprecated in Java")
            override fun shouldOverrideUrlLoading(view: WebView, url: String) = handleScheme(view, url)

            @TargetApi(24)
            override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest) =
                handleScheme(view, req.url.toString())

            override fun shouldInterceptRequest(view: WebView, req: WebResourceRequest): WebResourceResponse? {
                if (!incognito && req.url.host?.startsWith("ext-") == true) Extensions.serve(this@MainActivity, req.url)?.let { return it }
                if (prefs.getBoolean("adblock", true) && isAd(req.url.host)) return EMPTY
                val u = req.url.toString()
                if (Videos.looksLikeVideo(u) && tab.sniffed.size < 50 &&
                    tab.sniffed.none { Videos.key(it) == Videos.key(u) }
                ) tab.sniffed.add(u)
                return null
            }

            override fun onPageCommitVisible(view: WebView, url: String) {
                extBridge.url = url
                exts.inject(view, url, 0)
            }

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                extBridge.url = url
                exts.inject(view, url, 0)
                tab.loading = true
                tab.url = url
                tab.title = ""
                tab.sniffed.clear()
                tab.translatedTo = null
                tab.bridge?.enabled = false
                if (isCur(tab)) hideOffer()
                if (isCur(tab)) {
                    if (!urlBar.hasFocus()) urlBar.setText(displayUrl(url))
                    refreshSiteBtn()
                    progress.begin()
                    refreshActionIcon()
                }
            }

            override fun onPageFinished(view: WebView, url: String) {
                extBridge.url = url
                exts.inject(view, url, 0)
                exts.inject(view, url, 1)
                tab.loading = false
                tab.url = url
                val ttl = view.title
                if (!ttl.isNullOrEmpty() && !ttl.startsWith("about:")) tab.title = ttl
                recordVisit(view, url)
                if (url == SpecialPages.DOWNLOADS) pushDownloads(view)
                else if (url == SpecialPages.HISTORY) pushHistory(view, "", Long.MAX_VALUE, false)
                if (isCur(tab)) maybeOffer(view, tab, url)
                if (isCur(tab)) {
                    if (!urlBar.hasFocus()) urlBar.setText(displayUrl(url))
                    refreshSiteBtn()
                    progress.finish()
                    refreshActionIcon()
                }
            }

            @TargetApi(26)
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                // Low RAM killed the renderer: rebuild this tab instead of crashing.
                val idx = tabs.indexOf(tab)
                val wasCur = idx == curIdx
                destroyWeb(tab)
                if (wasCur && idx >= 0) {
                    webHost.removeAllViews()
                    selectTab(idx, false)
                }
                return true
            }
        }

        w.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, p: Int) {
                tab.prog = p
                if (isCur(tab)) progress.set(p)
            }

            override fun onReceivedTitle(view: WebView, title: String?) {
                if (!title.isNullOrEmpty() && !title.startsWith("about:")) {
                    tab.title = title
                    val u = view.url
                    if (!incognito && u != null && u.startsWith("http")) history?.add(u, title)
                }
            }

            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                if (customView != null) { callback.onCustomViewHidden(); return }
                customView = view
                customCallback = callback
                fullscreen.addView(view)
                fullscreen.visibility = View.VISIBLE
                mainUi.visibility = View.GONE
                @Suppress("DEPRECATION")
                window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_FULLSCREEN
                        or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY)
            }

            override fun onHideCustomView() = exitFullscreen()

            override fun onGeolocationPermissionsShowPrompt(
                origin: String, callback: GeolocationPermissions.Callback
            ) {
                val host = Uri.parse(origin).host ?: origin
                panels.permission(host, listOf("location"), listOf(Manifest.permission.ACCESS_FINE_LOCATION)) { ok ->
                    callback.invoke(origin, ok, false)
                }
            }

            override fun onPermissionRequest(request: PermissionRequest) {
                val host = request.origin.host ?: ""
                val kinds = ArrayList<String>()
                val os = ArrayList<String>()
                val grant = ArrayList<String>()
                for (r in request.resources) {
                    when (r) {
                        PermissionRequest.RESOURCE_VIDEO_CAPTURE -> {
                            kinds.add("camera"); os.add(Manifest.permission.CAMERA); grant.add(r)
                        }
                        PermissionRequest.RESOURCE_AUDIO_CAPTURE -> {
                            kinds.add("microphone"); os.add(Manifest.permission.RECORD_AUDIO); grant.add(r)
                        }
                        PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID -> grant.add(r)
                    }
                }
                if (grant.isEmpty()) { request.deny(); return }
                if (kinds.isEmpty()) { request.grant(grant.toTypedArray()); return }
                panels.permission(host, kinds, os) { ok ->
                    if (ok) request.grant(grant.toTypedArray()) else request.deny()
                }
            }

            override fun onShowFileChooser(
                view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams
            ): Boolean {
                fileCallback?.onReceiveValue(null)
                fileCallback = callback
                return try {
                    startActivityForResult(params.createIntent(), REQ_FILE); true
                } catch (e: ActivityNotFoundException) {
                    fileCallback = null; false
                }
            }
        }

        w.setDownloadListener { url, _, cd, mime, _ -> download(url, cd, mime) }
        return w
    }

    private fun isAd(host: String?): Boolean {
        var h = host ?: return false
        while (true) {
            if (h in AD_HOSTS) return true
            val i = h.indexOf('.')
            if (i < 0 || i == h.lastIndexOf('.')) return false
            h = h.substring(i + 1)
        }
    }

    private fun handleScheme(view: WebView, url: String): Boolean {
        if (url.startsWith("bro://")) { handleBro(view, url); return true }
        if (url.startsWith("http://") || url.startsWith("https://") || url.startsWith("about:")
            || url.startsWith("data:") || url.startsWith("blob:") || url.startsWith("javascript:")
        ) return false
        try {
            val i = Intent.parseUri(url, Intent.URI_INTENT_SCHEME)
            // A web page must not be able to target a specific component or inject a selector.
            i.addCategory(Intent.CATEGORY_BROWSABLE)
            i.component = null
            i.selector = null
            try {
                startActivity(i)
            } catch (e: ActivityNotFoundException) {
                i.getStringExtra("browser_fallback_url")?.let { web.loadUrl(it) }
            }
        } catch (e: Exception) { }
        return true
    }

    internal fun load(input: String) {
        val t = input.trim()
        if (t.isEmpty()) return
        urlBar.clearFocus()
        hideKeyboard()
        val w = web
        if (t == START_URL || SpecialPages.isSpecial(t)) { loadInto(w, t); return }
        val url = when {
            t.startsWith("http://") || t.startsWith("https://") || t.startsWith("about:") -> t
            !t.contains(' ') && t.contains('.') -> "https://$t"
            else -> engine().search + Uri.encode(t)
        }
        w.loadUrl(url)
        w.requestFocus()
    }

    // ---------- downloads ----------

    internal fun download(url: String, cd: String?, mime: String?, fname: String? = null) {
        if (!incognito && url.startsWith("http") && Uri.parse(url).path?.endsWith(".user.js") == true) {
            panels.confirm("Install userscript?", url, "Install") { installExtension { Extensions.download(url) } }
            return
        }
        if (Build.VERSION.SDK_INT >= 23 && Build.VERSION.SDK_INT <= 28 &&
            checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingDownload = arrayOf(url, cd, mime, fname)
            requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), REQ_STORAGE)
            return
        }
        val name = fname ?: URLUtil.guessFileName(url, cd, mime)
        if (url.startsWith("data:")) {
            blobBridge.saveData(url, name, mime)
            snack("Saving $name")
            return
        }
        if (url.startsWith("blob:")) {
            saveBlob(url, name, mime)
            return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF)
        }
        val ua = web.settings.userAgentString
        val cookie = CookieManager.getInstance().getCookie(url)
        val ref = web.url
        val begin = { n: Int ->
            DownloadService.start(this, url, name, mime, ua, cookie, ref, n)
            snack("Downloading $name")
        }
        val saved = prefs.getInt("dl_threads", 8)
        if (prefs.getBoolean("dl_ask", true)) panels.downloadOptions(name, saved) { n ->
            prefs.edit().putInt("dl_threads", n).apply()
            begin(n)
        } else begin(saved)
    }

    // ---------- built-in pages (downloads / history) ----------

    private val specialTick = Handler(Looper.getMainLooper())
    private val specialRun = object : Runnable {
        override fun run() {
            val w = curTab()?.web
            if (w != null && w.url == SpecialPages.DOWNLOADS && !grid.isOpen) pushDownloads(w)
            specialTick.postDelayed(this, 1000)
        }
    }

    internal fun openSpecial(url: String) {
        val i = tabs.indexOfFirst { (it.web?.url ?: it.url) == url }
        if (i >= 0) selectTab(i) else openNewTab(url)
    }

    private fun pushDownloads(view: WebView) {
        val a = JSONArray()
        for (t in DownloadService.tasks) {
            a.put(JSONObject().put("id", t.id).put("name", t.name).put("state", t.state)
                .put("paused", t.paused).put("canPause", t.canPause).put("done", t.done.get())
                .put("total", t.total).put("speed", t.speed).put("conns", t.conns))
        }
        view.evaluateJavascript("render(" + JSONObject.quote(a.toString()) + ")", null)
    }

    private fun pushHistory(view: WebView, q: String, before: Long, append: Boolean) {
        val h = history
        if (h == null) { view.evaluateJavascript("hist('{\"items\":[],\"more\":false}',false)", null); return }
        Thread {
            val items = h.list(q, 61, before)
            val arr = JSONArray()
            for (e in items.take(60)) arr.put(JSONObject().put("u", e.url).put("t", e.title).put("ts", e.ts))
            val o = JSONObject().put("items", arr).put("more", items.size > 60)
            runOnUiThread {
                if (!isFinishing) view.evaluateJavascript("hist(" + JSONObject.quote(o.toString()) + "," + append + ")", null)
            }
        }.start()
    }

    /** bro:// links are only honoured while the page is one of our own built-in pages. */
    private fun handleBro(view: WebView, url: String) {
        val cur = view.url ?: ""
        val u = Uri.parse(url)
        val op = u.getQueryParameter("op") ?: return
        if (u.host == "dl" && cur == SpecialPages.DOWNLOADS) {
            val ids = (u.getQueryParameter("ids") ?: "").split(",").mapNotNull { it.toIntOrNull() }
            when (op) {
                "pause" -> { ids.forEach { DownloadService.pause(it) }; pushDownloads(view) }
                "resume" -> { ids.forEach { DownloadService.resume(it) }; pushDownloads(view) }
                "cancel" -> { ids.forEach { DownloadService.cancel(it) }; pushDownloads(view) }
                "open" -> DownloadService.tasks.firstOrNull { it.id == ids.firstOrNull() }?.let { t ->
                    try { DownloadService.openIntent(t)?.let { startActivity(it) } }
                    catch (e: ActivityNotFoundException) { snack("No app to open this file") }
                }
                "delete" -> if (ids.isNotEmpty()) {
                    val n = ids.size
                    panels.confirm(
                        if (n == 1) "Delete this download?" else "Delete $n downloads?",
                        "Finished files are deleted from your device.", "Delete"
                    ) {
                        ids.forEach { DownloadService.remove(this, it) }
                        pushDownloads(view)
                        view.evaluateJavascript("exitSel()", null)
                    }
                }
            }
        } else if (u.host == "hist" && cur == SpecialPages.HISTORY) {
            when (op) {
                "load" -> pushHistory(
                    view, u.getQueryParameter("q") ?: "",
                    (u.getQueryParameter("before")?.toLongOrNull() ?: 0L).let { if (it <= 0L) Long.MAX_VALUE else it },
                    u.getQueryParameter("append") == "1"
                )
                "delete" -> {
                    val arr = try { JSONArray(u.getQueryParameter("d") ?: "[]") } catch (e: Exception) { JSONArray() }
                    val urls = (0 until arr.length()).map { arr.getString(it) }
                    val h = history
                    if (h != null) Thread { h.deleteMany(urls) }.start()
                }
                "clear" -> history?.let { h -> panels.clearHistory(h) { pushHistory(view, "", Long.MAX_VALUE, false) } }
            }
        }
    }

    /** A blob: URL only exists inside its page, so the page itself reads it and feeds BlobBridge. */
    private fun saveBlob(url: String, name: String, mime: String?) {
        val token = UUID.randomUUID().toString().replace("-", "")
        blobBridge.expect(token, name, mime)
        val js = "(function(){var T='$token',B=window.BroBlob;" +
                "fetch(${JSONObject.quote(url)}).then(function(r){return r.blob()}).then(function(b){" +
                "B.begin(T,b.size,b.type||'');var CH=1048576,pos=0;" +
                "(function next(){if(pos>=b.size){B.end(T);return;}" +
                "var rd=new FileReader();" +
                "rd.onload=function(){var s=rd.result;B.chunk(T,s.substring(s.indexOf(',')+1));pos+=CH;next();};" +
                "rd.onerror=function(){B.fail(T)};" +
                "rd.readAsDataURL(b.slice(pos,pos+CH));})();" +
                "}).catch(function(){B.fail(T)});})()"
        web.evaluateJavascript(js, null)
        snack("Saving $name")
    }

    // ---------- settings used by the sheets ----------

    internal fun setDesktop(on: Boolean) {
        prefs.edit().putBoolean("desktop", on).apply()
        for (t in tabs) t.web?.settings?.userAgentString = if (on) DESKTOP_UA else null
        web.reload()
    }

    internal fun setNoImages(on: Boolean) {
        prefs.edit().putBoolean("noimg", on).apply()
        for (t in tabs) t.web?.settings?.loadsImagesAutomatically = !on
        web.reload()
    }

    internal fun setAdblock(on: Boolean) {
        prefs.edit().putBoolean("adblock", on).apply()
        web.reload()
    }

    internal fun shareCurrent() {
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"; putExtra(Intent.EXTRA_TEXT, web.url)
        }, "Share"))
    }

    internal fun switchProfile(id: String) {
        saveTabs()
        Profiles.setActive(this, id)
        CookieManager.getInstance().flush()
        snack("Switching profile…")
        // Each profile has its own WebView data dir, which is fixed per process,
        // so the browser process restarts into the chosen profile (fresh, separate data).
        webHost.postDelayed({
            val next = Intent.makeRestartActivityTask(ComponentName(this, MainActivity::class.java))
            startActivity(
                Intent(this, RestartActivity::class.java)
                    .putExtra("next", next).putExtra("pid", Process.myPid())
            )
            Runtime.getRuntime().exit(0)
        }, 400)
    }

    internal fun ensureOs(perms: List<String>, cb: (Boolean) -> Unit) {
        if (Build.VERSION.SDK_INT < 23) { cb(true); return }
        val missing = perms.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) { cb(true); return }
        pendingWeb = cb
        requestPermissions(missing.toTypedArray(), REQ_WEBPERM)
    }

    internal fun clearSiteData(host: String) {
        val cm = CookieManager.getInstance()
        val names = HashSet<String>()
        for (u in listOf("https://$host", "http://$host")) {
            cm.getCookie(u)?.split(";")?.forEach {
                val n = it.substringBefore('=').trim()
                if (n.isNotEmpty()) names.add(n)
            }
        }
        val domains = ArrayList<String?>()
        domains.add(null)
        val parts = host.split('.')
        for (i in 0 until parts.size - 1) domains.add("." + parts.drop(i).joinToString("."))
        for (n in names) {
            for (d in domains) {
                cm.setCookie("https://$host", "$n=; Max-Age=0; Path=/; Secure" + (if (d != null) "; Domain=$d" else ""))
            }
        }
        cm.flush()
        WebStorage.getInstance().deleteOrigin("https://$host")
        WebStorage.getInstance().deleteOrigin("http://$host")
        web.evaluateJavascript(
            "try{localStorage.clear();sessionStorage.clear();" +
                    "if(indexedDB.databases)indexedDB.databases().then(function(a){a.forEach(function(d){indexedDB.deleteDatabase(d.name)})})}catch(e){}",
            null
        )
        web.postDelayed({ web.reload() }, 300)
        snack("Site data cleared")
    }

    private fun exitFullscreen() {
        customView?.let { fullscreen.removeView(it) }
        customView = null
        fullscreen.visibility = View.GONE
        mainUi.visibility = View.VISIBLE
        applySystemBars()
        customCallback?.onCustomViewHidden()
        customCallback = null
    }

    // ---------- lifecycle ----------

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.dataString?.let {
            if (grid.isOpen) grid.hideNow()
            openNewTab(it)
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        grid.hideNow()
        sheet.dismiss(false)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            sheet.isShowing -> sheet.dismiss()
            grid.isOpen -> grid.back()
            customView != null -> exitFullscreen()
            urlBar.hasFocus() -> { urlBar.clearFocus(); hideKeyboard(); curTab()?.web?.requestFocus() }
            curTab()?.web?.canGoBack() == true -> web.goBack()
            tabs.size > 1 -> closeCurrentAnimated()
            incognito -> endIncognito()
            else -> @Suppress("DEPRECATION") super.onBackPressed()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == REQ_FILE) {
            fileCallback?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(resultCode, data))
            fileCallback = null
        } else if (requestCode == REQ_EXT) {
            val u = data?.data
            if (resultCode == RESULT_OK && u != null) installExtension { contentResolver.openInputStream(u)?.use { it.readBytes() } ?: ByteArray(0) }
        } else @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
    }

    internal fun pickExtension() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply { addCategory(Intent.CATEGORY_OPENABLE); type = "*/*" }
        try { startActivityForResult(i, REQ_EXT) } catch (_: Exception) { snack("No file picker found") }
    }

    /** Reads an extension (.crx / .zip / .user.js) on a background thread and installs it. */
    internal fun installExtension(read: () -> ByteArray) {
        snack("Installing...")
        Thread {
            try {
                val e = Extensions.install(this, read())
                runOnUiThread {
                    snack("Installed " + e.name)
                    exts.startBackgrounds()
                    panels.extensions()
                }
            } catch (ex: Exception) {
                runOnUiThread { snack(ex.message ?: "Couldn't install") }
            }
        }.start()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, results: IntArray) {
        if (requestCode == REQ_WEBPERM) {
            val cb = pendingWeb
            pendingWeb = null
            cb?.invoke(results.isNotEmpty() && results.all { it == PackageManager.PERMISSION_GRANTED })
            return
        }
        if (requestCode == REQ_STORAGE) {
            val p = pendingDownload
            pendingDownload = null
            if (p != null && results.isNotEmpty() && results[0] == PackageManager.PERMISSION_GRANTED) {
                download(p[0]!!, p[1], p[2], p[3])
            } else snack("Storage permission needed to download")
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // Drop in-memory cache when Android is short on RAM.
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) curTab()?.web?.clearCache(false)
        // Under real pressure, free background tabs (they reload when selected).
        if (level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
            level >= ComponentCallbacks2.TRIM_MEMORY_MODERATE
        ) {
            val keep = curTab()
            tabs.filter { it !== keep }.forEach { destroyWeb(it) }
        }
    }

    override fun onPause() {
        super.onPause()
        specialTick.removeCallbacks(specialRun)
        CookieManager.getInstance().flush()
        saveTabs()
        curTab()?.web?.let {
            it.onPause()
            it.pauseTimers()
        }
    }

    override fun onResume() {
        super.onResume()
        specialTick.removeCallbacks(specialRun)
        specialTick.postDelayed(specialRun, 1000)
        curTab()?.web?.let {
            it.onResume()
            it.resumeTimers()
        }
    }

    override fun onDestroy() {
        ui.removeCallbacksAndMessages(null)
        if (!incognito) exts.destroyAll()
        for (t in tabs) destroyWeb(t)
        if (incognito) {
            wipeIncognito()
            // The whole incognito process goes away with the session.
            if (isFinishing) Handler(Looper.getMainLooper()).postDelayed({ Process.killProcess(Process.myPid()) }, 500)
        }
        super.onDestroy()
    }
}
