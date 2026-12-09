package com.annhonii.browser

import android.Manifest
import android.annotation.SuppressLint
import android.annotation.TargetApi
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.ComponentCallbacks2
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.StrictMode
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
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
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import java.io.ByteArrayInputStream
import android.content.ComponentName
import android.os.Process
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch

class MainActivity : Activity() {

    private lateinit var web: WebView
    private lateinit var urlBar: EditText
    private lateinit var progress: ProgressBar
    private lateinit var btnReload: TextView
    private lateinit var fullscreen: FrameLayout
    private lateinit var mainUi: View

    private var customView: View? = null
    private var customCallback: WebChromeClient.CustomViewCallback? = null
    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private var pendingDownload: Array<String?>? = null
    private var loading = false
    private var pendingWeb: ((Boolean) -> Unit)? = null
    private val profile by lazy { Profiles.active(this) }
    private val permPrefs by lazy { getSharedPreferences("perm_${profile.id}", MODE_PRIVATE) }

    private val prefs by lazy { getSharedPreferences("bro", MODE_PRIVATE) }

    companion object {
        private const val HOME = "https://www.google.com/"
        private const val SEARCH = "https://www.google.com/search?q="
        private const val REQ_FILE = 1
        private const val REQ_STORAGE = 2
        private const val REQ_NOTIF = 3
        private const val REQ_WEBPERM = 4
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
        web = findViewById(R.id.web)
        urlBar = findViewById(R.id.urlBar)
        progress = findViewById(R.id.progress)
        btnReload = findViewById(R.id.btnReload)
        fullscreen = findViewById(R.id.fullscreen)
        mainUi = findViewById(R.id.mainUi)

        setupWeb()

        urlBar.setOnEditorActionListener { _, id, ev ->
            if (id == EditorInfo.IME_ACTION_GO || ev?.keyCode == KeyEvent.KEYCODE_ENTER) {
                load(urlBar.text.toString()); true
            } else false
        }
        findViewById<View>(R.id.btnBack).setOnClickListener { if (web.canGoBack()) web.goBack() }
        findViewById<View>(R.id.btnFwd).setOnClickListener { if (web.canGoForward()) web.goForward() }
        findViewById<View>(R.id.btnHome).setOnClickListener { load(HOME) }
        btnReload.setOnClickListener { if (loading) web.stopLoading() else web.reload() }
        findViewById<View>(R.id.btnMenu).setOnClickListener { showMenu(it) }
        findViewById<View>(R.id.btnSite).setOnClickListener { showSiteSettings() }

        if (savedInstanceState == null || web.restoreState(savedInstanceState) == null) {
            load(intent?.dataString ?: HOME)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWeb() {
        web.settings.apply {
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

        web.webViewClient = object : WebViewClient() {
            @Deprecated("Deprecated in Java")
            override fun shouldOverrideUrlLoading(view: WebView, url: String) = handleScheme(url)

            @TargetApi(24)
            override fun shouldOverrideUrlLoading(view: WebView, req: WebResourceRequest) =
                handleScheme(req.url.toString())

            override fun shouldInterceptRequest(view: WebView, req: WebResourceRequest): WebResourceResponse? {
                if (!prefs.getBoolean("adblock", true)) return null
                return if (isAd(req.url.host)) EMPTY else null
            }

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                loading = true
                if (!urlBar.hasFocus()) urlBar.setText(url)
                progress.visibility = View.VISIBLE
                btnReload.text = "✕"
            }

            override fun onPageFinished(view: WebView, url: String) {
                loading = false
                if (!urlBar.hasFocus()) urlBar.setText(url)
                progress.visibility = View.GONE
                btnReload.text = "⟳"
            }

            @TargetApi(26)
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                // Low RAM killed the renderer: rebuild instead of crashing.
                recreate()
                return true
            }
        }

        web.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, p: Int) { progress.progress = p }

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

        web.setDownloadListener { url, _, cd, mime, _ -> download(url, cd, mime) }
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

    private fun download(url: String, cd: String?, mime: String?) {
        if (Build.VERSION.SDK_INT >= 23 && Build.VERSION.SDK_INT <= 28 &&
            checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingDownload = arrayOf(url, cd, mime)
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
        val name = URLUtil.guessFileName(url, cd, mime)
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
        m.menu.add(0, 7, 0, "Downloads")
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
                    web.settings.userAgentString = if (on) DESKTOP_UA else null
                    web.reload()
                }
                2 -> {
                    val on = !prefs.getBoolean("noimg", false)
                    prefs.edit().putBoolean("noimg", on).apply()
                    web.settings.loadsImagesAutomatically = !on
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
            }
            true
        }
        m.show()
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
            text = profile.name + "  \u203A"; textSize = 15f; setTextColor(0xFFE53935.toInt())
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
        for (p in list) items.add((if (p.id == cur) "\u2713  " else "      ") + p.name)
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
        Profiles.setActive(this, id)
        CookieManager.getInstance().flush()
        toast("Switching profile…")
        // Each profile has its own WebView data dir, which is fixed per process,
        // so the browser process restarts into the chosen profile (fresh, separate data).
        web.postDelayed({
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
        intent.dataString?.let { load(it) }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            customView != null -> exitFullscreen()
            web.canGoBack() -> web.goBack()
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
                download(p[0]!!, p[1], p[2])
            } else toast("Storage permission needed to download")
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // Drop in-memory cache when Android is short on RAM.
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) web.clearCache(false)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        web.saveState(outState)
    }

    override fun onPause() {
        super.onPause()
        CookieManager.getInstance().flush()
        web.onPause()
        web.pauseTimers()
    }

    override fun onResume() {
        super.onResume()
        web.onResume()
        web.resumeTimers()
    }

    override fun onDestroy() {
        web.destroy()
        super.onDestroy()
    }
}
