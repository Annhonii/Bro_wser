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

    private val prefs by lazy { getSharedPreferences("bro", MODE_PRIVATE) }

    companion object {
        private const val HOME = "https://www.google.com/"
        private const val SEARCH = "https://www.google.com/search?q="
        private const val REQ_FILE = 1
        private const val REQ_STORAGE = 2
        private const val REQ_NOTIF = 3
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
        m.menu.add(0, 5, 4, "Clear data")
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
                    web.clearCache(true); web.clearHistory()
                    CookieManager.getInstance().removeAllCookies(null)
                    WebStorage.getInstance().deleteAllData()
                    toast("Data cleared")
                }
                6 -> finish()
                7 -> showDownloads()
            }
            true
        }
        m.show()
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
