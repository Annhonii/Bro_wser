package com.annhonii.browser

import android.content.ActivityNotFoundException
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

private class Bar(c: Context) : View(c) {
    var frac = 0f
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(cv: Canvas) {
        val h = height.toFloat()
        p.color = M3.surfaceHighest
        cv.drawRoundRect(0f, 0f, width.toFloat(), h, h / 2, h / 2, p)
        if (frac > 0f) {
            p.color = M3.primary
            cv.drawRoundRect(0f, 0f, width * frac, h, h / 2, h / 2, p)
        }
    }
}

/** All bottom-sheet screens: menu, site settings, profiles, downloads, video list, prompts. */
class Panels(private val m: MainActivity) {

    private val sheet: Sheet get() = m.sheet

    private fun divider(): View = View(m).apply {
        setBackgroundColor(M3.outlineVariant)
        layoutParams = LinearLayout.LayoutParams(MATCH, m.dp(1)).apply {
            topMargin = m.dp(4); bottomMargin = m.dp(4); marginStart = m.dp(24); marginEnd = m.dp(24)
        }
    }

    fun confirm(title: String, msg: String, yes: String, onYes: () -> Unit) {
        val box = Ui.column(m)
        box.addView(Ui.title(m, title))
        box.addView(Ui.body(m, msg))
        box.addView(Ui.buttonRow(m,
            Ui.button(m, "Cancel", 2) { sheet.dismiss() },
            Ui.button(m, yes, 0) { sheet.dismiss(); onYes() }))
        sheet.show(box)
    }

    // ---------- main menu ----------

    fun menu() {
        val tab = m.curTab() ?: return
        val w = tab.web
        val box = Ui.column(m)
        val tiles = LinearLayout(m).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(m.dp(12), m.dp(4), m.dp(12), m.dp(8))
        }
        fun tile(icon: Int, label: String, enabled: Boolean = true, act: () -> Unit) {
            tiles.addView(Ui.tile(m, icon, label, enabled) { sheet.dismiss(); act() }, LinearLayout.LayoutParams(0, WRAP, 1f))
        }
        tile(R.drawable.ic_back, "Back", w?.canGoBack() == true) { w?.goBack() }
        tile(R.drawable.ic_forward, "Forward", w?.canGoForward() == true) { w?.goForward() }
        if (tab.loading) tile(R.drawable.ic_close, "Stop") { w?.stopLoading() }
        else tile(R.drawable.ic_refresh, "Reload") { w?.reload() }
        tile(R.drawable.ic_share, "Share") { m.shareCurrent() }
        box.addView(tiles)
        box.addView(divider())

        box.addView(Ui.row(m, R.drawable.ic_add, "New tab") { sheet.dismiss(); m.openNewTab() })
        if (!m.incognito) {
            box.addView(Ui.row(m, R.drawable.ic_incognito, "New incognito tab", "Nothing is saved") {
                sheet.dismiss()
                m.openIncognito()
            })
        }
        box.addView(Ui.row(m, R.drawable.ic_download, "Downloads") { sheet.dismiss(); downloads() })
        val nv = tab.sniffed.size
        box.addView(Ui.row(
            m, R.drawable.ic_download, "Download video",
            if (nv > 0) "$nv found on this page" else "Play the video first, then tap here"
        ) { sheet.dismiss(); videos() })
        box.addView(divider())

        box.addView(Ui.switchRow(m, R.drawable.ic_desktop, "Desktop site", null,
            m.prefs.getBoolean("desktop", false)) { m.setDesktop(it) })
        box.addView(Ui.switchRow(m, R.drawable.ic_image, "Data saver", "Don't load images",
            m.prefs.getBoolean("noimg", false)) { m.setNoImages(it) })
        box.addView(Ui.switchRow(m, R.drawable.ic_shield, "Ad blocker", null,
            m.prefs.getBoolean("adblock", true)) { m.setAdblock(it) })
        box.addView(divider())

        box.addView(Ui.row(m, R.drawable.ic_home, "Home") { sheet.dismiss(); m.load(START_URL) })
        box.addView(Ui.row(m, R.drawable.ic_delete, "Clear cache", "Logins stay signed in") {
            sheet.dismiss()
            m.web.clearCache(true)
            m.snack("Cache cleared")
        })
        if (m.incognito) {
            box.addView(Ui.row(m, R.drawable.ic_person, "Normal browser", "Incognito tabs stay open") {
                sheet.dismiss()
                m.openNormal()
            })
            box.addView(Ui.row(m, R.drawable.ic_exit, "Close incognito", "Deletes this session's data") {
                sheet.dismiss()
                m.endIncognito()
            })
        } else {
            box.addView(Ui.row(m, R.drawable.ic_exit, "Exit") { m.finish() })
        }
        sheet.show(box)
    }

    // ---------- site settings ----------

    private fun permLabel(s: Int) = when (s) {
        1 -> "Allowed"
        0 -> "Blocked"
        else -> "Ask every time"
    }

    private fun permRow(icon: Int, title: String, host: String, kind: String): View {
        val state = m.permPrefs.getInt("$host|$kind", -1)
        val holder = arrayOfNulls<View>(1)
        val row = Ui.switchRow(m, icon, title, permLabel(state), state == 1) { on ->
            m.permPrefs.edit().putInt("$host|$kind", if (on) 1 else 0).apply()
            (holder[0]?.tag as? TextView)?.text = permLabel(if (on) 1 else 0)
        }
        holder[0] = row
        return row
    }

    fun siteSettings() {
        val url = m.web.url
        val host: String? = try {
            if (url != null && (url.startsWith("http://") || url.startsWith("https://"))) Uri.parse(url).host else null
        } catch (e: Exception) { null }

        val box = Ui.column(m)
        box.addView(Ui.title(m, host ?: "Site settings"))
        if (!m.incognito) box.addView(Ui.row(m, R.drawable.ic_person, "Profile", null,
            TextView(m).apply {
                text = m.profile.name
                textSize = 14f
                setTextColor(M3.primary)
            }) { sheet.dismiss(); profiles() })

        if (host != null) {
            box.addView(Ui.section(m, "Permissions"))
            box.addView(permRow(R.drawable.ic_location, "Location", host, "location"))
            box.addView(permRow(R.drawable.ic_camera, "Camera", host, "camera"))
            box.addView(permRow(R.drawable.ic_mic, "Microphone", host, "microphone"))
            box.addView(Ui.row(m, R.drawable.ic_refresh, "Reset permissions", "Back to \"Ask every time\"") {
                m.permPrefs.edit().apply {
                    remove("$host|location"); remove("$host|camera"); remove("$host|microphone")
                }.apply()
                sheet.dismiss()
                m.snack("Permissions reset")
            })
        }
        box.addView(Ui.section(m, "Data"))
        box.addView(Ui.row(m, R.drawable.ic_delete, "Clear cache", "Frees space. Logins stay signed in") {
            m.web.clearCache(true)
            m.snack("Cache cleared")
        })
        if (host != null) {
            box.addView(Ui.row(m, R.drawable.ic_close, "Clear site data", "Cookies and storage of $host. You will be signed out") {
                confirm("Clear site data?", "Cookies and storage for $host will be removed and you will be logged out of this site.", "Clear") {
                    m.clearSiteData(host)
                }
            })
        }
        sheet.show(box)
    }

    // ---------- profiles ----------

    fun profiles() {
        val list = Profiles.all(m)
        val cur = m.profile.id
        val box = Ui.column(m)
        box.addView(Ui.title(m, "Profiles"))
        for (p in list) {
            val check = if (p.id == cur) m.icon(R.drawable.ic_check, M3.primary) else null
            box.addView(Ui.row(m, R.drawable.ic_person, p.name, null, check) {
                sheet.dismiss()
                if (p.id != cur) confirmSwitch(p.id)
            })
        }
        box.addView(Ui.row(m, R.drawable.ic_add, "Create new profile") {
            sheet.dismiss()
            createProfile(list.size)
        })
        sheet.show(box)
    }

    private fun createProfile(count: Int) {
        if (Build.VERSION.SDK_INT < 28) {
            m.snack("Profiles need Android 9 or newer")
            return
        }
        val box = Ui.column(m)
        box.addView(Ui.title(m, "New profile"))
        val et = EditText(m).apply {
            setText("Profile ${count + 1}")
            setSingleLine()
            textSize = 16f
            setTextColor(M3.onSurface)
            background = rr(M3.surfaceHigh, m.dpf(16f))
            setPadding(m.dp(16), m.dp(14), m.dp(16), m.dp(14))
            selectAll()
        }
        box.addView(et, LinearLayout.LayoutParams(MATCH, WRAP).apply {
            marginStart = m.dp(24); marginEnd = m.dp(24); bottomMargin = m.dp(8)
        })
        box.addView(Ui.buttonRow(m,
            Ui.button(m, "Cancel", 2) { sheet.dismiss() },
            Ui.button(m, "Create", 0) {
                val name = et.text.toString().trim().ifEmpty { "Profile ${count + 1}" }
                val p = Profiles.create(m, name)
                sheet.dismiss()
                confirmSwitch(p.id)
            }))
        sheet.show(box)
        et.postDelayed({
            et.requestFocus()
            (m.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).showSoftInput(et, 0)
        }, 350)
    }

    private fun confirmSwitch(id: String) {
        if (Build.VERSION.SDK_INT < 28) {
            m.snack("Profiles need Android 9 or newer")
            return
        }
        if (DownloadService.tasks.any { it.state == DownloadService.STATE_RUNNING }) {
            confirm("Switch profile?", "Downloads in progress will stop if you switch profile.", "Switch") { m.switchProfile(id) }
        } else {
            m.switchProfile(id)
        }
    }

    // ---------- site permission prompt ----------

    fun permission(host: String, kinds: List<String>, osPerms: List<String>, result: (Boolean) -> Unit) {
        val states = kinds.map { m.permPrefs.getInt("$host|$it", -1) }
        if (states.any { it == 0 }) { result(false); return }
        if (states.all { it == 1 }) { m.ensureOs(osPerms, result); return }
        var decided = false
        val box = Ui.column(m)
        box.addView(Ui.title(m, host))
        box.addView(Ui.body(m, "wants to use your " + kinds.joinToString(" and ")))
        box.addView(Ui.buttonRow(m,
            Ui.button(m, "Block", 2) {
                decided = true
                for (k in kinds) m.permPrefs.edit().putInt("$host|$k", 0).apply()
                sheet.dismiss()
                result(false)
            },
            Ui.button(m, "Allow", 0) {
                decided = true
                for (k in kinds) m.permPrefs.edit().putInt("$host|$k", 1).apply()
                sheet.dismiss()
                m.ensureOs(osPerms, result)
            }))
        sheet.show(box) { if (!decided) result(false) }
    }

    // ---------- downloads ----------

    fun downloads() {
        val list = DownloadService.tasks.toList()
        if (list.isEmpty()) { m.snack("No downloads yet"); return }
        val box = Ui.column(m)
        box.addView(Ui.title(m, "Downloads"))
        val updaters = ArrayList<() -> Unit>()
        for (t in list) {
            val status = {
                when (t.state) {
                    DownloadService.STATE_RUNNING -> {
                        val d = t.done.get()
                        (if (t.total > 0) "${d * 100 / t.total}%" else DownloadService.fmt(d)) +
                                " · ${DownloadService.fmt(t.speed)}/s"
                    }
                    DownloadService.STATE_DONE -> "Done · ${DownloadService.fmt(t.done.get())}"
                    DownloadService.STATE_FAILED -> "Failed"
                    else -> "Cancelled"
                }
            }
            val frac = {
                if (t.total > 0) (t.done.get().toFloat() / t.total).coerceIn(0f, 1f)
                else if (t.state == DownloadService.STATE_DONE) 1f else 0f
            }
            val bar = Bar(m)
            val row = Ui.row(m, R.drawable.ic_download, t.name, status()) {
                when (t.state) {
                    DownloadService.STATE_RUNNING ->
                        confirm("Cancel download?", t.name, "Cancel download") { DownloadService.cancel(t.id) }
                    DownloadService.STATE_DONE -> try {
                        DownloadService.openIntent(t)?.let { m.startActivity(it) }
                    } catch (e: ActivityNotFoundException) {
                        m.snack("No app to open this file")
                    }
                    else -> {}
                }
            }
            bar.frac = frac()
            box.addView(row)
            box.addView(bar, LinearLayout.LayoutParams(MATCH, m.dp(4)).apply {
                marginStart = m.dp(68); marginEnd = m.dp(24); bottomMargin = m.dp(8)
            })
            updaters.add {
                (row.tag as? TextView)?.text = status()
                bar.frac = frac()
                bar.invalidate()
            }
        }
        val h = Handler(Looper.getMainLooper())
        var open = true
        val tick = object : Runnable {
            override fun run() {
                if (!open) return
                updaters.forEach { it() }
                h.postDelayed(this, 600)
            }
        }
        sheet.show(box) { open = false; h.removeCallbacks(tick) }
        h.postDelayed(tick, 600)
    }

    // ---------- video downloader ----------

    /** Scans the page for <video> elements, merges them with videos seen on the network, shows the list. */
    fun videos() {
        val tab = m.curTab() ?: return
        val w = tab.web ?: return
        w.evaluateJavascript(Videos.SCAN_JS) { raw ->
            if (m.isFinishing || m.curTab() !== tab) return@evaluateJavascript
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
        val box = Ui.column(m)
        if (items.isEmpty()) {
            box.addView(Ui.title(m, "Download video"))
            box.addView(Ui.body(m,
                if (blobOnly) "A video was found, but it is a protected/streaming type that can't be saved directly."
                else "No video found yet. Press play on the video for a few seconds, then try again."))
            box.addView(Ui.buttonRow(m, Ui.button(m, "OK", 1) { sheet.dismiss() }))
            sheet.show(box)
            return
        }
        box.addView(Ui.title(m, "Videos on this page (${items.size})"))
        val ua = m.web.settings.userAgentString
        val ref = m.web.url
        for (v in items) box.addView(videoRow(v, ua, ref))
        sheet.show(box)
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

    private fun videoRow(v: Videos.Item, ua: String, ref: String?): View {
        val stream = Videos.isStream(v.url)
        val cookie = CookieManager.getInstance().getCookie(v.url)
        val row = LinearLayout(m).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(m.dp(24), m.dp(10), m.dp(16), m.dp(10))
        }
        val thumb = ImageView(m).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(M3.surfaceHighest)
            clipRound(m.dpf(12f))
        }
        row.addView(thumb, LinearLayout.LayoutParams(m.dp(96), m.dp(64)))

        val col = Ui.column(m).apply { setPadding(m.dp(14), 0, m.dp(8), 0) }
        col.addView(TextView(m).apply {
            text = videoName(v)
            textSize = 14f
            setTextColor(M3.onSurface)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })
        val info = TextView(m).apply {
            text = videoInfo(v)
            textSize = 12f
            setTextColor(if (v.playing) M3.primary else M3.onSurfaceVariant)
        }
        col.addView(info)
        row.addView(col, LinearLayout.LayoutParams(0, WRAP, 1f))

        val holder = arrayOfNulls<TextView>(1)
        val btn = Ui.button(m, if (stream) "Stream" else "Save", if (stream) 1 else 0) {
            if (stream) {
                m.snack("Streaming (HLS/DASH) videos can't be downloaded yet")
            } else {
                m.download(v.url, null, v.mime?.takeIf { it.startsWith("video/") }, videoFileName(v))
                holder[0]?.text = "Started"
                holder[0]?.isEnabled = false
                holder[0]?.alpha = 0.6f
            }
        }
        holder[0] = btn
        row.addView(btn, LinearLayout.LayoutParams(WRAP, m.dp(36)))

        // Tap the row to see which video on the page this is (it gets an outline).
        Ui.ripple(m, row)
        row.setOnClickListener {
            if (v.domIndex >= 0) {
                sheet.dismiss()
                m.web.evaluateJavascript(Videos.highlightJs(v.domIndex), null)
            } else m.snack("Found on: " + (Uri.parse(v.url).host ?: v.url))
        }

        // Size/type and thumbnail load in the background so the list opens instantly.
        Thread {
            if (!stream) {
                Videos.fetchMeta(v, ua, cookie, ref)
                m.runOnUiThread { if (!m.isFinishing) info.text = videoInfo(v) }
            }
            val bmp = Videos.fetchThumb(v, ua, cookie, ref)
            m.runOnUiThread {
                if (!m.isFinishing) {
                    info.text = videoInfo(v)
                    if (bmp != null) thumb.setImageBitmap(bmp)
                }
            }
        }.start()
        return row
    }
}
