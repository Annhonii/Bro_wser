package com.annhonii.browser

import android.Manifest
import android.annotation.SuppressLint
import android.annotation.TargetApi
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.ComponentCallbacks2
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.os.StrictMode
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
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
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream

class MainActivity : Activity() {

    /** One browser tab. The WebView is created lazily and can be dropped under memory pressure. */
    private class Tab(var url: String?) {
        var web: WebView? = null
        var title: String = ""
        var thumb: Bitmap? = null
        var loading = false
        var prog = 0
        var lastUse = 0L
        /** Video-looking URLs seen in this tab's network traffic (filled from a background thread). */
        val sniffed = java.util.concurrent.CopyOnWriteArrayList<String>()
    }

    private val tabs = ArrayList<Tab>()
    private var curIdx = -1

    private lateinit var urlBar: EditText
    private lateinit var progress: ProgressBar
    private lateinit var btnTabs: TextView
    private lateinit var container: FrameLayout
    private lateinit var fullscreen: FrameLayout
    private lateinit var tabsOverlay: FrameLayout
    private lateinit var mainUi: View

    private var customView: View? = null
    private var customCallback: WebChromeClient.CustomViewCallback? = null
    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private var pendingDownload: Array<String?>? = null
    private var pendingWeb: ((Boolean) -> Unit)? = null
    private val profile by lazy { Profiles.active(this) }
    private val permPrefs by lazy { getSharedPreferences("perm_${profile.id}", MODE_PRIVATE) }
    private val tabPrefs by lazy { getSharedPreferences("tabs_${profile.id}", MODE_PRIVATE) }

    private val prefs by lazy { getSharedPreferences("bro", MODE_PRIVATE) }

    private val web: WebView get() = tabs[curIdx].web!!

    companion object {
        private const val HOME = "https://www.google.com/"
        private const val SEARCH = "https://www.google.com/search?q="
        private const val REQ_FILE = 1
        private const val REQ_STORAGE = 2
        private const val REQ_NOTIF = 3
        private const val REQ_WEBPERM = 4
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
        StrictMode.setVmPolicy(StrictMode.VmPolicy.Builder().build())
        setContentView(R.layout.activity_main)
        urlBar = findViewById(R.id.urlBar)
        progress = findViewById(R.id.progress)
        btnTabs = findViewById(R.id.btnTabs)
        container = findViewById(R.id.webContainer)
        fullscreen = findViewById(R.id.fullscreen)
        tabsOverlay = findViewById(R.id.tabsOverlay)
        mainUi = findViewById(R.id.mainUi)

        urlBar.setOnEditorActionListener { _, id, ev ->
            if (id == EditorInfo.IME_ACTION_GO || ev?.keyCode == KeyEvent.KEYCODE_ENTER) {
                load(urlBar.text.toString()); true
            } else false
        }
        findViewById<View>(R.id.btnMenu).setOnClickListener { showMenu(it) }
        findViewById<View>(R.id.btnSite).setOnClickListener { showSiteSettings() }
        setupTabsButton()
        initTabs(savedInstanceState == null)
    }

    // ---------- Tabs ----------

    private fun curTab(): Tab? = tabs.getOrNull(curIdx)

    private fun isCur(t: Tab) = tabs.getOrNull(curIdx) === t

    private fun updateTabCount() {
        btnTabs.text = tabs.size.toString()
    }

    private fun initTabs(fresh: Boolean) {
        try {
            val a = JSONArray(tabPrefs.getString("list", "[]"))
            for (k in 0 until a.length()) {
                val o = a.getJSONObject(k)
                val t = Tab(o.optString("u", HOME).ifEmpty { HOME })
                t.title = o.optString("t", "")
                tabs.add(t)
            }
        } catch (_: Exception) {
            tabs.clear()
        }
        var idx = tabPrefs.getInt("cur", 0).coerceIn(0, maxOf(tabs.size - 1, 0))
        if (tabs.isEmpty()) {
            tabs.add(Tab(HOME))
            idx = 0
        }
        val data = if (fresh) intent?.dataString else null
        if (data != null) {
            tabs.add(Tab(data))
            idx = tabs.lastIndex
        }
        selectTab(idx)
    }

    private fun saveTabs() {
        if (tabs.isEmpty()) return
        val a = JSONArray()
        for (t in tabs) {
            a.put(JSONObject().put("u", t.web?.url ?: t.url ?: HOME).put("t", t.title))
        }
        tabPrefs.edit().putString("list", a.toString()).putInt("cur", maxOf(curIdx, 0)).apply()
    }

    private fun newTab(url: String = HOME) {
        tabs.add(Tab(url))
        selectTab(tabs.lastIndex)
    }

    /** dir: +1 = moved to a newer tab, -1 = moved to an older tab (used for the slide animation). */
    private fun selectTab(i: Int, dir: Int = 0) {
        if (i !in tabs.indices) return
        val old = tabs.getOrNull(curIdx)
        if (old != null && old.web != null && curIdx != i) {
            captureThumb(old)
            old.web!!.onPause()
        }
        curIdx = i
        val t = tabs[i]
        t.lastUse = System.currentTimeMillis()
        var w = t.web
        if (w == null) {
            w = createWebView(t)
            t.web = w
            w.loadUrl(t.url ?: HOME)
        }
        container.removeAllViews()
        container.addView(w, FrameLayout.LayoutParams(MATCH, MATCH))
        w.onResume()
        urlBar.clearFocus()
        urlBar.setText(w.url ?: t.url ?: "")
        progress.progress = t.prog
        progress.visibility = if (t.loading) View.VISIBLE else View.GONE
        updateTabCount()

        container.animate().cancel()
        if (dir != 0) {
            container.translationX = -dir * dp(60).toFloat()
            container.alpha = 0.4f
            container.animate().translationX(0f).alpha(1f).setDuration(150).start()
        } else {
            container.translationX = 0f
            container.alpha = 1f
        }
        w.requestFocus()
        trimLive()
    }

    private fun switchRel(d: Int) {
        val n = curIdx + d
        if (n in tabs.indices) selectTab(n, d)
    }

    private fun closeTab(i: Int) {
        if (i !in tabs.indices) return
        val t = tabs[i]
        val wasCur = i == curIdx
        destroyWeb(t)
        t.thumb = null
        tabs.removeAt(i)
        if (tabs.isEmpty()) {
            tabs.add(Tab(HOME))
            curIdx = -1
            selectTab(0)
        } else if (wasCur) {
            curIdx = -1
            selectTab(minOf(i, tabs.size - 1))
        } else if (i < curIdx) {
            curIdx--
        }
        updateTabCount()
        if (tabsOverlay.visibility == View.VISIBLE) buildTabsUi()
    }

    private fun destroyWeb(t: Tab) {
        val w = t.web ?: return
        val u = w.url
        if (u != null && u.startsWith("http")) t.url = u
        t.web = null
        try {
            container.removeView(w)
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
            val s = 320f / w.width
            val bmp = Bitmap.createBitmap(320, (w.height * s).toInt().coerceAtLeast(1), Bitmap.Config.RGB_565)
            val c = Canvas(bmp)
            c.drawColor(Color.WHITE)
            c.scale(s, s)
            w.draw(c)
            t.thumb = bmp
        } catch (_: Throwable) { }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupTabsButton() {
        var downX = 0f
        btnTabs.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> downX = ev.rawX
                MotionEvent.ACTION_UP -> {
                    val dx = ev.rawX - downX
                    when {
                        // Swipe left = older tab, swipe right = newer tab.
                        dx <= -dp(40) -> switchRel(-1)
                        dx >= dp(40) -> switchRel(1)
                        else -> showTabs()
                    }
                }
            }
            true
        }
    }

    private fun showTabs() {
        curTab()?.let { captureThumb(it) }
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(urlBar.windowToken, 0)
        urlBar.clearFocus()
        buildTabsUi()
        tabsOverlay.visibility = View.VISIBLE
    }

    private fun hideTabs() {
        tabsOverlay.visibility = View.GONE
        tabsOverlay.removeAllViews()
    }

    private fun buildTabsUi() {
        tabsOverlay.removeAllViews()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF1B1B1B.toInt())
        }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0xFF111111.toInt())
            setPadding(dp(16), 0, dp(4), 0)
        }
        bar.addView(
            TextView(this).apply {
                text = if (tabs.size == 1) "1 tab" else "${tabs.size} tabs"
                textSize = 18f
                setTextColor(Color.WHITE)
            },
            LinearLayout.LayoutParams(0, MATCH, 1f)
        )
        val plus = TextView(this).apply {
            text = "+"
            textSize = 28f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(dp(18), 0, dp(18), 0)
        }
        selectable(plus)
        plus.setOnClickListener { hideTabs(); newTab() }
        bar.addView(plus, LinearLayout.LayoutParams(WRAP, MATCH))
        root.addView(bar, LinearLayout.LayoutParams(MATCH, dp(52)))

        val grid = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(6), dp(6), dp(6), dp(6))
        }
        var i = 0
        while (i < tabs.size) {
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(tabCard(i), cellParams())
            if (i + 1 < tabs.size) row.addView(tabCard(i + 1), cellParams())
            else row.addView(View(this), cellParams())
            grid.addView(row, LinearLayout.LayoutParams(MATCH, WRAP))
            i += 2
        }
        val sv = ScrollView(this)
        sv.addView(grid)
        root.addView(sv, LinearLayout.LayoutParams(MATCH, 0, 1f))
        tabsOverlay.addView(root, FrameLayout.LayoutParams(MATCH, MATCH))
    }

    private fun cellParams() = LinearLayout.LayoutParams(0, WRAP, 1f).apply {
        setMargins(dp(6), dp(6), dp(6), dp(6))
    }

    private fun tabLabel(t: Tab): String =
        t.title.ifEmpty { Uri.parse(t.url ?: "").host ?: t.url ?: "New tab" }

    private fun tabCard(i: Int): View {
        val t = tabs[i]
        val sel = i == curIdx
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(0xFF2B2B2B.toInt())
                setStroke(dp(2), if (sel) 0xFFE53935.toInt() else 0xFF3A3A3A.toInt())
            }
            outlineProvider = ViewOutlineProvider.BACKGROUND
            clipToOutline = true
        }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(2), dp(2), dp(2))
        }
        head.addView(
            TextView(this).apply {
                text = tabLabel(t)
                textSize = 13f
                setTextColor(Color.WHITE)
                setSingleLine()
                ellipsize = TextUtils.TruncateAt.END
            },
            LinearLayout.LayoutParams(0, WRAP, 1f)
        )
        head.addView(TextView(this).apply {
            text = "✕"
            textSize = 16f
            setTextColor(0xFFCCCCCC.toInt())
            setPadding(dp(10), dp(8), dp(10), dp(8))
            setOnClickListener { closeTab(tabs.indexOf(t)) }
        })
        card.addView(head)

        val box = FrameLayout(this).apply { setBackgroundColor(0xFF1B1B1B.toInt()) }
        val bmp = t.thumb
        if (bmp != null) {
            val iv = ImageView(this).apply {
                scaleType = ImageView.ScaleType.MATRIX
                setImageBitmap(bmp)
            }
            // Show the top of the page, scaled to the card width.
            iv.addOnLayoutChangeListener { v, l, _, r, _, _, _, _, _ ->
                val s = (r - l).toFloat() / bmp.width
                (v as ImageView).imageMatrix = Matrix().apply { setScale(s, s) }
            }
            box.addView(iv, FrameLayout.LayoutParams(MATCH, MATCH))
        } else {
            box.addView(TextView(this).apply {
                text = Uri.parse(t.url ?: "").host ?: ""
                textSize = 13f
                gravity = Gravity.CENTER
                setTextColor(0xFF888888.toInt())
            }, FrameLayout.LayoutParams(MATCH, MATCH))
        }
        card.addView(box, LinearLayout.LayoutParams(MATCH, dp(160)))
        card.setOnClickListener { hideTabs(); selectTab(tabs.indexOf(t)) }
        return card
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

    private fun createWebView(tab: Tab): WebView {
        val w = WebView(this)
        applySettings(w)

        w.webViewClient = object : WebViewClient() {
            @Deprecated("Deprecated in Java")
            override fun shouldOverrideUrlLoading(view: WebView, url: String) = handleScheme(url)

            @TargetApi(24)
            override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest) =
                handleScheme(req.url.toString())

            override fun shouldInterceptRequest(view: WebView, req: WebResourceRequest): WebResourceResponse? {
                if (prefs.getBoolean("adblock", true) && isAd(req.url.host)) return EMPTY
                val u = req.url.toString()
                if (Videos.looksLikeVideo(u) && tab.sniffed.size < 50 &&
                    tab.sniffed.none { Videos.key(it) == Videos.key(u) }
                ) tab.sniffed.add(u)
                return null
            }

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                tab.loading = true
                tab.url = url
                tab.title = ""
                tab.sniffed.clear()
                if (isCur(tab)) {
                    if (!urlBar.hasFocus()) urlBar.setText(url)
                    progress.visibility = View.VISIBLE
                }
            }

            override fun onPageFinished(view: WebView, url: String) {
                tab.loading = false
                tab.url = url
                val ttl = view.title
                if (!ttl.isNullOrEmpty()) tab.title = ttl
                if (isCur(tab)) {
                    if (!urlBar.hasFocus()) urlBar.setText(url)
                    progress.visibility = View.GONE
                }
            }

            @TargetApi(26)
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                // Low RAM killed the renderer: rebuild this tab instead of crashing.
                val idx = tabs.indexOf(tab)
                val wasCur = idx == curIdx
                destroyWeb(tab)
                if (wasCur && idx >= 0) {
                    curIdx = -1
                    selectTab(idx)
                }
                return true
            }
        }

        w.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, p: Int) {
                tab.prog = p
                if (isCur(tab)) progress.progress = p
            }

            override fun onReceivedTitle(view: WebView, title: String?) {
                tab.title = title ?: ""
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
                sitePermFlow(host, listOf("location"), listOf(Manifest.permission.ACCESS_FINE_LOCATION)) { ok ->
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
                sitePermFlow(host, kinds, os) { ok ->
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

    private fun handleScheme(url: String): Boolean {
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

    private fun load(input: String) {
        val t = input.trim()
        if (t.isEmpty()) return
        val url = when {
            t.startsWith("http://") || t.startsWith("https://") || t.startsWith("about:") -> t
            !t.contains(' ') && t.contains('.') -> "https://$t"
            else -> SEARCH + Uri.encode(t)
        }
        web.loadUrl(url)
        urlBar.clearFocus()
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager)
            .hideSoftInputFromWindow(urlBar.windowToken, 0)
        web.requestFocus()
    }

    private fun download(url: String, cd: String?, mime: String?, fname: String? = null) {
        if (Build.VERSION.SDK_INT >= 23 && Build.VERSION.SDK_INT <= 28 &&
            checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingDownload = arrayOf(url, cd, mime, fname)
            requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE), REQ_STORAGE)
            return
        }
        if (url.startsWith("blob:") || url.startsWith("data:")) {
            toast("This download type isn't supported yet")
            return
        }
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF)
        }
        val name = fname ?: URLUtil.guessFileName(url, cd, mime)
        DownloadService.start(
            this, url, name, mime, web.settings.userAgentString,
            CookieManager.getInstance().getCookie(url), web.url
        )
        toast("Downloading $name")
    }

    private fun showDownloads() {
        val list = DownloadService.tasks.toList()
        if (list.isEmpty()) { toast("No downloads yet"); return }
        val labels = list.map { t ->
            val st = when (t.state) {
                DownloadService.STATE_RUNNING -> {
                    val d = t.done.get()
                    (if (t.total > 0) "${d * 100 / t.total}%" else DownloadService.fmt(d)) +
                            " · ${DownloadService.fmt(t.speed)}/s"
                }
                DownloadService.STATE_DONE -> "Done · ${DownloadService.fmt(t.done.get())}"
                DownloadService.STATE_FAILED -> "Failed"
                else -> "Cancelled"
            }
            "${t.name}\n$st"
        }.toTypedArray()
        AlertDialog.Builder(this).setTitle("Downloads").setItems(labels) { _, i ->
            val t = list[i]
            when (t.state) {
                DownloadService.STATE_RUNNING -> AlertDialog.Builder(this)
                    .setMessage("Cancel ${t.name}?")
                    .setPositiveButton("Cancel download") { _, _ -> DownloadService.cancel(t.id) }
                    .setNegativeButton("Keep", null).show()
                DownloadService.STATE_DONE -> try {
                    DownloadService.openIntent(t)?.let { startActivity(it) }
                } catch (e: ActivityNotFoundException) {
                    toast("No app to open this file")
                }
                else -> {}
            }
        }.setNegativeButton("Close", null).show()
    }

    private fun showMenu(anchor: View) {
        val m = PopupMenu(this, anchor)
        m.menu.add(0, 8, 0, "New tab")
        m.menu.add(0, 9, 0, "Forward")
        m.menu.add(0, 10, 0, if (curTab()?.loading == true) "Stop" else "Reload")
        m.menu.add(0, 11, 0, "Home")
        m.menu.add(0, 7, 0, "Downloads")
        val nv = curTab()?.sniffed?.size ?: 0
        m.menu.add(0, 12, 0, if (nv > 0) "Download video ($nv)" else "Download video")
        m.menu.add(0, 1, 0, "Desktop site").setCheckable(true).isChecked = prefs.getBoolean("desktop", false)
        m.menu.add(0, 2, 1, "Data saver (no images)").setCheckable(true).isChecked = prefs.getBoolean("noimg", false)
        m.menu.add(0, 3, 2, "Ad blocker").setCheckable(true).isChecked = prefs.getBoolean("adblock", true)
        m.menu.add(0, 4, 3, "Share page")
        m.menu.add(0, 5, 4, "Clear cache")
        m.menu.add(0, 6, 5, "Exit")
        m.setOnMenuItemClickListener {
            when (it.itemId) {
                1 -> {
                    val on = !prefs.getBoolean("desktop", false)
                    prefs.edit().putBoolean("desktop", on).apply()
                    for (t in tabs) t.web?.settings?.userAgentString = if (on) DESKTOP_UA else null
                    web.reload()
                }
                2 -> {
                    val on = !prefs.getBoolean("noimg", false)
                    prefs.edit().putBoolean("noimg", on).apply()
                    for (t in tabs) t.web?.settings?.loadsImagesAutomatically = !on
                    web.reload()
                }
                3 -> {
                    prefs.edit().putBoolean("adblock", !prefs.getBoolean("adblock", true)).apply()
                    web.reload()
                }
                4 -> startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"; putExtra(Intent.EXTRA_TEXT, web.url)
                }, "Share"))
                5 -> {
                    // Cache only: cookies/logins are NOT touched.
                    web.clearCache(true)
                    toast("Cache cleared (logins kept)")
                }
                6 -> finish()
                7 -> showDownloads()
                12 -> showVideos()
                8 -> newTab()
                9 -> if (web.canGoForward()) web.goForward()
                10 -> if (curTab()?.loading == true) web.stopLoading() else web.reload()
                11 -> load(HOME)
            }
            true
        }
        m.show()
    }


    // ---------- Video downloader ----------

    /** Scans the page for <video> elements, merges them with videos seen on the network, shows the list. */
    private fun showVideos() {
        val tab = curTab() ?: return
        web.evaluateJavascript(Videos.SCAN_JS) { raw ->
            if (isFinishing || curTab() !== tab) return@evaluateJavascript
            val map = LinkedHashMap<String, Videos.Item>()
            var blobOnly = false
            for (v in Videos.parseScan(raw)) {
                if (v.url.startsWith("blob:")) { blobOnly = true; continue }
                if (!v.url.startsWith("http")) continue
                map[Videos.key(v.url)] = v
            }
            for (u in tab.sniffed) {
                val k = Videos.key(u)
                if (k !in map) map[k] = Videos.Item(u)
            }
            presentVideos(map.values.sortedByDescending { it.playing }, blobOnly)
        }
    }

    private fun presentVideos(items: List<Videos.Item>, blobOnly: Boolean) {
        if (items.isEmpty()) {
            AlertDialog.Builder(this).setTitle("Download video")
                .setMessage(
                    if (blobOnly) "A video was found, but it is a protected/streaming type that can't be saved directly."
                    else "No video found yet. Press play on the video for a few seconds, then try again."
                )
                .setPositiveButton("OK", null).show()
            return
        }
        val ua = web.settings.userAgentString
        val ref = web.url
        var dlg: AlertDialog? = null
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        for (v in items) box.addView(videoRow(v, ua, ref) { dlg })
        val sv = ScrollView(this)
        sv.addView(box)
        val d = AlertDialog.Builder(this)
            .setTitle("Videos on this page (${items.size})")
            .setView(sv)
            .setNegativeButton("Close", null)
            .create()
        dlg = d
        d.show()
    }

    private fun videoInfo(v: Videos.Item): String {
        val p = ArrayList<String>()
        if (v.playing) p.add("▶ Playing now")
        if (v.duration > 0) p.add(Videos.fmtDur(v.duration))
        if (v.h > 0) p.add("${v.w}x${v.h}")
        val e = Videos.ext(v.url)
        p.add(if (e.isNotEmpty()) e.uppercase() else (v.mime ?: "video").substringAfter('/').uppercase())
        if (v.size > 0) p.add(DownloadService.fmt(v.size))
        return p.joinToString(" · ")
    }

    private fun videoName(v: Videos.Item): String =
        v.title.ifEmpty { URLUtil.guessFileName(v.url, null, null) }

    /** File name for the saved video: the video's own title if it has one, else the name from the URL. */
    private fun videoFileName(v: Videos.Item): String {
        val base = URLUtil.guessFileName(v.url, null, v.mime)
        val e = base.substringAfterLast('.', "").lowercase().let { if (it in Videos.EXT) it else "mp4" }
        val t = v.title.trim()
        if (t.isEmpty()) return base
        val safe = t.replace(Regex("[\\\\/:*?\"<>|\\n\\r]"), "_").take(80)
        return if (safe.endsWith(".$e", true)) safe else "$safe.$e"
    }

    private fun videoRow(v: Videos.Item, ua: String, ref: String?, dlg: () -> AlertDialog?): View {
        val stream = Videos.isStream(v.url)
        val cookie = CookieManager.getInstance().getCookie(v.url)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(10), dp(12), dp(10))
        }
        val thumb = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(0xFF222222.toInt())
        }
        row.addView(thumb, LinearLayout.LayoutParams(dp(96), dp(64)))

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, dp(8), 0)
        }
        col.addView(TextView(this).apply {
            text = videoName(v)
            textSize = 14f
            setTextColor(0xFF111111.toInt())
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })
        val info = TextView(this).apply {
            text = videoInfo(v)
            textSize = 12f
            setTextColor(if (v.playing) 0xFFE53935.toInt() else 0xFF666666.toInt())
        }
        col.addView(info)
        row.addView(col, LinearLayout.LayoutParams(0, WRAP, 1f))

        val btn = TextView(this).apply {
            text = if (stream) "Stream" else "Download"
            textSize = 12f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(if (stream) 0xFF9E9E9E.toInt() else 0xFFE53935.toInt())
            }
        }
        btn.setOnClickListener {
            if (stream) {
                toast("Streaming (HLS/DASH) videos can't be downloaded yet")
            } else {
                download(v.url, null, v.mime?.takeIf { it.startsWith("video/") }, videoFileName(v))
                btn.text = "✓ Started"
                btn.isEnabled = false
                btn.alpha = 0.6f
            }
        }
        row.addView(btn)

        // Tap the row to see which video on the page this is (it gets a red outline).
        row.setOnClickListener {
            if (v.domIndex >= 0) {
                dlg()?.dismiss()
                web.evaluateJavascript(Videos.highlightJs(v.domIndex), null)
            } else toast("Found on: " + (Uri.parse(v.url).host ?: v.url))
        }

        // Size/type and thumbnail load in the background so the list opens instantly.
        Thread {
            if (!stream) {
                Videos.fetchMeta(v, ua, cookie, ref)
                runOnUiThread { if (!isFinishing) info.text = videoInfo(v) }
            }
            val bmp = Videos.fetchThumb(v, ua, cookie, ref)
            runOnUiThread {
                if (!isFinishing) {
                    info.text = videoInfo(v)
                    if (bmp != null) thumb.setImageBitmap(bmp)
                }
            }
        }.start()
        return row
    }

    // ---------- Site settings / permissions / profiles ----------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun selectable(v: View) {
        val tv = TypedValue()
        if (theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true)) {
            v.setBackgroundResource(tv.resourceId)
        }
    }

    private fun header(label: String) = TextView(this).apply {
        text = label
        textSize = 12f
        setTextColor(0xFFE53935.toInt())
        setPadding(dp(20), dp(16), dp(20), dp(4))
    }

    private fun row(title: String, sub: String?, onClick: () -> Unit): View {
        val r = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(12))
        }
        r.addView(TextView(this).apply { text = title; textSize = 16f; setTextColor(0xFF111111.toInt()) })
        if (sub != null) {
            r.addView(TextView(this).apply { text = sub; textSize = 13f; setTextColor(0xFF666666.toInt()) })
        }
        selectable(r)
        r.setOnClickListener { onClick() }
        return r
    }

    private fun permLabel(s: Int) = when (s) {
        1 -> "Allowed"
        0 -> "Blocked"
        else -> "Ask every time"
    }

    private fun switchRow(title: String, host: String, kind: String): View {
        val state = permPrefs.getInt("$host|$kind", -1)
        val r = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(10), dp(20), dp(10))
        }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(TextView(this).apply { text = title; textSize = 16f; setTextColor(0xFF111111.toInt()) })
        val subTv = TextView(this).apply { text = permLabel(state); textSize = 13f; setTextColor(0xFF666666.toInt()) }
        col.addView(subTv)
        r.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val sw = Switch(this)
        sw.isChecked = state == 1
        sw.setOnCheckedChangeListener { _, on ->
            permPrefs.edit().putInt("$host|$kind", if (on) 1 else 0).apply()
            subTv.text = permLabel(if (on) 1 else 0)
        }
        r.addView(sw)
        return r
    }

    private fun showSiteSettings() {
        val url = web.url
        val host: String? = try {
            if (url != null && (url.startsWith("http://") || url.startsWith("https://"))) Uri.parse(url).host else null
        } catch (e: Exception) { null }
        var dlg: AlertDialog? = null
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val prow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(14))
        }
        prow.addView(
            TextView(this).apply { text = "Profile"; textSize = 16f; setTextColor(0xFF111111.toInt()) },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        prow.addView(TextView(this).apply {
            text = profile.name + "  ›"; textSize = 15f; setTextColor(0xFFE53935.toInt())
        })
        selectable(prow)
        prow.setOnClickListener { dlg?.dismiss(); showProfiles() }
        box.addView(prow)

        if (host != null) {
            box.addView(header("PERMISSIONS"))
            box.addView(switchRow("Location", host, "location"))
            box.addView(switchRow("Camera", host, "camera"))
            box.addView(switchRow("Microphone", host, "microphone"))
            box.addView(row("Reset permissions", "Back to \"Ask every time\"") {
                permPrefs.edit().apply {
                    remove("$host|location"); remove("$host|camera"); remove("$host|microphone")
                }.apply()
                dlg?.dismiss()
                toast("Permissions reset")
            })
        }

        box.addView(header("DATA"))
        box.addView(row("Clear cache", "Frees space. Logins stay signed in") {
            web.clearCache(true)
            toast("Cache cleared (logins kept)")
        })
        if (host != null) {
            box.addView(row("Clear site data", "Cookies & storage of $host. You will be signed out of this site") {
                dlg?.dismiss()
                AlertDialog.Builder(this)
                    .setMessage("Clear cookies and storage for $host? You will be logged out of this site.")
                    .setPositiveButton("Clear") { _, _ -> clearSiteData(host) }
                    .setNegativeButton("Cancel", null).show()
            })
        }

        val sv = ScrollView(this)
        sv.addView(box)
        val d = AlertDialog.Builder(this)
            .setTitle(host ?: "Site settings")
            .setView(sv)
            .setNegativeButton("Close", null)
            .create()
        dlg = d
        d.show()
    }

    private fun showProfiles() {
        val list = Profiles.all(this)
        val cur = profile.id
        val items = ArrayList<String>()
        for (p in list) items.add((if (p.id == cur) "✓  " else "      ") + p.name)
        items.add("+  Create new profile")
        AlertDialog.Builder(this).setTitle("Profiles")
            .setItems(items.toTypedArray()) { _, i ->
                if (i < list.size) {
                    if (list[i].id != cur) confirmSwitch(list[i].id)
                } else {
                    showCreateProfile(list.size)
                }
            }
            .setNegativeButton("Close", null).show()
    }

    private fun showCreateProfile(count: Int) {
        if (Build.VERSION.SDK_INT < 28) {
            toast("Profiles need Android 9 or newer")
            return
        }
        val input = EditText(this).apply {
            setText("Profile ${count + 1}")
            setSingleLine()
            selectAll()
        }
        val wrap = LinearLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0) }
        wrap.addView(input, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        AlertDialog.Builder(this).setTitle("New profile").setView(wrap)
            .setPositiveButton("Create") { _, _ ->
                val name = input.text.toString().trim().ifEmpty { "Profile ${count + 1}" }
                val p = Profiles.create(this, name)
                confirmSwitch(p.id)
            }
            .setNegativeButton("Cancel", null).show()
    }

    private fun confirmSwitch(id: String) {
        if (Build.VERSION.SDK_INT < 28) {
            toast("Profiles need Android 9 or newer")
            return
        }
        if (DownloadService.tasks.any { it.state == DownloadService.STATE_RUNNING }) {
            AlertDialog.Builder(this)
                .setMessage("Downloads in progress will stop if you switch profile. Switch anyway?")
                .setPositiveButton("Switch") { _, _ -> switchProfile(id) }
                .setNegativeButton("Cancel", null).show()
        } else {
            switchProfile(id)
        }
    }

    private fun switchProfile(id: String) {
        saveTabs()
        Profiles.setActive(this, id)
        CookieManager.getInstance().flush()
        toast("Switching profile…")
        // Each profile has its own WebView data dir, which is fixed per process,
        // so the browser process restarts into the chosen profile (fresh, separate data).
        container.postDelayed({
            val next = Intent.makeRestartActivityTask(ComponentName(this, MainActivity::class.java))
            startActivity(
                Intent(this, RestartActivity::class.java)
                    .putExtra("next", next).putExtra("pid", Process.myPid())
            )
            Runtime.getRuntime().exit(0)
        }, 400)
    }

    private fun ensureOs(perms: List<String>, cb: (Boolean) -> Unit) {
        if (Build.VERSION.SDK_INT < 23) { cb(true); return }
        val missing = perms.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) { cb(true); return }
        pendingWeb = cb
        requestPermissions(missing.toTypedArray(), REQ_WEBPERM)
    }

    private fun sitePermFlow(host: String, kinds: List<String>, osPerms: List<String>, result: (Boolean) -> Unit) {
        val states = kinds.map { permPrefs.getInt("$host|$it", -1) }
        if (states.any { it == 0 }) { result(false); return }
        if (states.all { it == 1 }) { ensureOs(osPerms, result); return }
        AlertDialog.Builder(this).setTitle(host)
            .setMessage("wants to use your " + kinds.joinToString(" and "))
            .setPositiveButton("Allow") { _, _ ->
                for (k in kinds) permPrefs.edit().putInt("$host|$k", 1).apply()
                ensureOs(osPerms, result)
            }
            .setNegativeButton("Block") { _, _ ->
                for (k in kinds) permPrefs.edit().putInt("$host|$k", 0).apply()
                result(false)
            }
            .setOnCancelListener { result(false) }
            .show()
    }

    private fun clearSiteData(host: String) {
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
        toast("Site data cleared")
    }

    private fun exitFullscreen() {
        customView?.let { fullscreen.removeView(it) }
        customView = null
        fullscreen.visibility = View.GONE
        mainUi.visibility = View.VISIBLE
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_VISIBLE
        customCallback?.onCustomViewHidden()
        customCallback = null
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.dataString?.let {
            hideTabs()
            newTab(it)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            customView != null -> exitFullscreen()
            tabsOverlay.visibility == View.VISIBLE -> hideTabs()
            curTab()?.web?.canGoBack() == true -> web.goBack()
            tabs.size > 1 -> closeTab(curIdx)
            else -> @Suppress("DEPRECATION") super.onBackPressed()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == REQ_FILE) {
            fileCallback?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(resultCode, data))
            fileCallback = null
        } else @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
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
            } else toast("Storage permission needed to download")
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
        CookieManager.getInstance().flush()
        saveTabs()
        curTab()?.web?.let {
            it.onPause()
            it.pauseTimers()
        }
    }

    override fun onResume() {
        super.onResume()
        curTab()?.web?.let {
            it.onResume()
            it.resumeTimers()
        }
    }

    override fun onDestroy() {
        for (t in tabs) destroyWeb(t)
        super.onDestroy()
    }
}
