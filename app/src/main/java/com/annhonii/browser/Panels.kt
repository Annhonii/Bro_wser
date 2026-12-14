package com.annhonii.browser

import android.content.ActivityNotFoundException
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
private const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

private class Bar(c: Context) : View(c) {
    var frac = 0f
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(cv: Canvas) {
        val h = height.toFloat()
        p.color = Ds.fill2
        cv.drawRoundRect(0f, 0f, width.toFloat(), h, h / 2, h / 2, p)
        if (frac > 0f) {
            p.color = Ds.tint
            cv.drawRoundRect(0f, 0f, width * frac, h, h / 2, h / 2, p)
        }
    }
}

/** All bottom-sheet screens: menu, site settings, profiles, downloads, video list, prompts. */
class Panels(private val m: MainActivity) {

    private val sheet: Sheet get() = m.sheet

    private fun divider(): View = Ui.gap(m, 12)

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
        if (!m.incognito) {
            box.addView(Ui.row(m, R.drawable.ic_history, "History") { sheet.dismiss(); m.openSpecial(SpecialPages.HISTORY) })
        }
        box.addView(Ui.row(m, R.drawable.ic_download, "Downloads") { sheet.dismiss(); m.openSpecial(SpecialPages.DOWNLOADS) })
        box.addView(Ui.row(
            m, R.drawable.ic_translate, "Translate page",
            tab.translatedTo?.let { "Translated to $it" }
        ) { sheet.dismiss(); translate() })
        val videoAt = box.childCount   // the video row is slotted in here only while something is playing
        box.addView(divider())

        box.addView(Ui.switchRow(m, R.drawable.ic_desktop, "Desktop site", null,
            m.prefs.getBoolean("desktop", false)) { m.setDesktop(it) })
        box.addView(Ui.switchRow(m, R.drawable.ic_image, "Data saver", "Don't load images",
            m.prefs.getBoolean("noimg", false)) { m.setNoImages(it) })
        box.addView(Ui.switchRow(m, R.drawable.ic_shield, "Ad blocker", null,
            m.prefs.getBoolean("adblock", true)) { m.setAdblock(it) })
        box.addView(divider())

        if (!m.incognito) {
            val nt = m.prefs.getString("newtab_url", "") ?: ""
            box.addView(Ui.row(
                m, R.drawable.ic_add, "New tab opens",
                if (nt.isEmpty()) "Home page" else (try { Uri.parse(nt).host } catch (e: Exception) { null } ?: nt)
            ) { sheet.dismiss(); newTabPage() })
        }
        if (!m.incognito) {
            val n = Extensions.list(m).size
            box.addView(Ui.row(m, R.drawable.ic_shield, "Extensions", if (n == 0) "Add extensions and userscripts" else "$n installed") {
                sheet.dismiss(); extensions()
            })
        }
        box.addView(Ui.row(m, R.drawable.ic_home, "Home") { sheet.dismiss(); m.load(START_URL) })
        box.addView(Ui.row(m, R.drawable.ic_delete, "Clear cache", "Logins stay signed in") {
            sheet.dismiss()
            m.web.clearCache(true)
            m.snack("Cache cleared")
        })
        if (m.incognito) {
            box.addView(Ui.row(m, R.drawable.ic_exit, "Close incognito", "Deletes this session's data") {
                sheet.dismiss()
                m.endIncognito()
            })
        } else {
            box.addView(Ui.row(m, R.drawable.ic_exit, "Exit") { m.finish() })
        }
        sheet.show(box)
        // "Download video" only appears while a video on the page is actually playing.
        w?.evaluateJavascript(
            "(function(){var v=document.getElementsByTagName('video');" +
                "for(var i=0;i<v.length;i++){if(!v[i].paused&&!v[i].ended)return true}return false})()"
        ) { res ->
            if (res == "true" && !m.isFinishing && box.isAttachedToWindow) {
                val nv = tab.sniffed.size
                val row = Ui.row(
                    m, R.drawable.ic_download, "Download video",
                    if (nv > 0) "$nv found on this page" else "Playing on this page"
                ) { sheet.dismiss(); videos() }
                box.addView(row, minOf(videoAt, box.childCount))
                Ui.group(box)
            }
        }
    }

    // ---------- extensions ----------

    fun extensions() {
        val list = Extensions.list(m)
        val box = Ui.column(m)
        box.addView(Ui.title(m, "Extensions"))
        if (list.isEmpty()) box.addView(Ui.body(m, "Install a Chrome extension (.crx or .zip) or a userscript (.user.js). Content scripts, popups, options pages, background scripts, storage and messaging work. Network-blocking APIs (ad blockers) and extension-only permissions do not."))
        for (e in list) {
            val sw = IosSwitch(m)
            sw.set(Extensions.enabled(m, e.id), false)
            sw.onChange = { on ->
                Extensions.setEnabled(m, e.id, on)
                m.exts.startBackgrounds()
                m.snack(if (on) "${e.name} on - reload pages" else "${e.name} off")
            }
            box.addView(Ui.row(m, R.drawable.ic_shield, e.name,
                (if (e.version.isEmpty()) "" else "v${e.version}  ") + (if (e.userscript) "Userscript" else e.description.take(60)), sw) {
                sheet.dismiss(); extensionDetail(e)
            })
        }
        box.addView(Ui.section(m, "Add"))
        box.addView(Ui.row(m, R.drawable.ic_add, "From file", ".crx, .zip or .user.js") { sheet.dismiss(); m.pickExtension() })
        box.addView(Ui.row(m, R.drawable.ic_search, "From link", "Address of a .crx, .zip or .user.js") { sheet.dismiss(); extensionLink() })
        sheet.show(box)
    }

    private fun extensionDetail(e: Ext) {
        val box = Ui.column(m)
        box.addView(Ui.title(m, e.name))
        if (e.description.isNotEmpty()) box.addView(Ui.body(m, e.description))
        if (e.popup != null || e.options != null || e.hasBackground) {
            box.addView(Ui.row(m, R.drawable.ic_tune, if (e.popup != null) "Open" else "Open options") {
                sheet.dismiss(); m.exts.open(e)
            })
        }
        if (e.options != null && e.popup != null) box.addView(Ui.row(m, R.drawable.ic_tune, "Options") {
            sheet.dismiss(); m.exts.showPage(e, e.options!!)
        })
        box.addView(Ui.row(m, R.drawable.ic_delete, "Remove", null, null) {
            confirm("Remove ${e.name}?", "Its files and saved data will be deleted.", "Remove") {
                Extensions.remove(m, e.id)
                m.exts.startBackgrounds()
                m.snack("Removed")
            }
        })
        sheet.show(box)
    }

    private fun extensionLink() {
        val box = Ui.column(m)
        box.addView(Ui.title(m, "Install from link"))
        val et = EditText(m).apply {
            hint = "https://example.com/extension.crx"
            setHintTextColor(Ds.label2); setTextColor(Ds.label); textSize = 16f; setSingleLine()
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
            imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI
            background = rr(Ds.fill, m.dpf(16f))
            setPadding(m.dp(20), m.dp(14), m.dp(20), m.dp(14))
        }
        box.addView(et, LinearLayout.LayoutParams(MATCH, WRAP).apply { marginStart = m.dp(24); marginEnd = m.dp(24); bottomMargin = m.dp(8) })
        box.addView(Ui.buttonRow(m,
            Ui.button(m, "Cancel", 1) { sheet.dismiss() },
            Ui.button(m, "Install", 0) {
                val u = et.text.toString().trim()
                if (!u.startsWith("http://") && !u.startsWith("https://")) { m.snack("Enter a full https:// address"); return@button }
                sheet.dismiss()
                m.installExtension { Extensions.download(u) }
            }
        ))
        sheet.show(box)
    }

    // ---------- search engine ----------

    fun enginePicker() {
        val cur = m.engine().id
        val box = Ui.column(m)
        box.addView(Ui.title(m, "Search engine"))
        for (e in Engines.all) {
            val badge = TextView(m).apply {
                text = e.letter; gravity = Gravity.CENTER; textSize = 15f
                setTextColor(0xFFFFFFFF.toInt()); typeface = android.graphics.Typeface.DEFAULT_BOLD
                background = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(e.color)
                }
            }
            val r = Ui.row(m, 0, e.name, null,
                if (e.id == cur) m.icon(R.drawable.ic_check, Ds.primary) else null) {
                sheet.dismiss(); m.setEngine(e.id); m.snack("Search with ${e.name}")
            }
            r.addView(badge, 0, LinearLayout.LayoutParams(m.dp(36), m.dp(36)).apply { marginEnd = m.dp(16) })
            box.addView(r)
        }
        sheet.show(box)
    }

    // ---------- new tab page ----------

    fun newTabPage() {
        val cur = m.prefs.getString("newtab_url", "") ?: ""
        val box = Ui.column(m)
        box.addView(Ui.title(m, "New tab opens"))
        box.addView(Ui.row(m, R.drawable.ic_home, "Home page", "Search box and shortcuts",
            if (cur.isEmpty()) m.icon(R.drawable.ic_check, Ds.primary) else null) {
            m.prefs.edit().putString("newtab_url", "").apply()
            sheet.dismiss()
            m.snack("New tabs open the home page")
        })
        box.addView(Ui.section(m, "A specific site"))
        val et = EditText(m).apply {
            hint = "https://example.com"
            setHintTextColor(Ds.label2)
            setTextColor(Ds.label)
            textSize = 16f
            setSingleLine()
            setText(cur)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
            imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_ACTION_DONE
            background = rr(Ds.fill, m.dpf(16f))
            setPadding(m.dp(20), m.dp(14), m.dp(20), m.dp(14))
        }
        box.addView(et, LinearLayout.LayoutParams(MATCH, WRAP).apply {
            marginStart = m.dp(24); marginEnd = m.dp(24); bottomMargin = m.dp(8)
        })
        box.addView(Ui.buttonRow(m,
            Ui.button(m, "Cancel", 1) { sheet.dismiss() },
            Ui.button(m, "Save", 0) {
                var t = et.text.toString().trim()
                if (t.isEmpty()) {
                    m.prefs.edit().putString("newtab_url", "").apply()
                    sheet.dismiss(); m.snack("New tabs open the home page"); return@button
                }
                if (t.contains(' ') || !t.contains('.')) { m.snack("Enter a website address"); return@button }
                if (!t.startsWith("http://") && !t.startsWith("https://")) t = "https://$t"
                m.prefs.edit().putString("newtab_url", t).apply()
                sheet.dismiss()
                m.snack("New tabs open " + (Uri.parse(t).host ?: t))
            }
        ))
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
        if (!m.incognito && host != null) box.addView(Ui.row(m, R.drawable.ic_person, "Profile", null,
            TextView(m).apply {
                text = m.profile.name
                textSize = 14f
                setTextColor(Ds.tint)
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
        if (host != null && !m.incognito) {
            val prev = m.prefs.getLong("visit|$host|prev", 0L)
            box.addView(Ui.row(m, R.drawable.ic_history, "Last visited",
                if (prev == 0L) "First visit" else lastVisitText(prev)))
        }
        box.addView(Ui.section(m, "Data"))
        box.addView(Ui.row(m, R.drawable.ic_delete, "Clear cache", "Frees space. Logins stay signed in") {
            m.web.clearCache(true)
            m.snack("Cache cleared")
        })
        if (host != null) {
            box.addView(Ui.row(m, R.drawable.ic_close, "Clear data", "All cookies, storage and cache of $host. You will be signed out") {
                confirm("Clear data?", "Everything stored by $host will be removed and you will be logged out of this site.", "Clear") {
                    m.clearSiteData(host)
                    m.web.clearCache(true)
                }
            })
        }
        sheet.show(box)
    }

    private fun lastVisitText(ts: Long): String {
        val diff = System.currentTimeMillis() - ts
        val min = diff / 60000
        val rel = when {
            min < 1 -> "Just now"
            min < 60 -> "$min min ago"
            min < 24 * 60 -> "${min / 60} hr ago"
            min < 48 * 60 -> "Yesterday"
            min < 30 * 24 * 60 -> "${min / (24 * 60)} days ago"
            else -> ""
        }
        val abs = SimpleDateFormat("d MMM yyyy, h:mm a", Locale.getDefault()).format(Date(ts))
        return if (rel.isEmpty()) abs else "$rel \u00B7 $abs"
    }

    // ---------- profiles ----------

    fun profiles() {
        val list = Profiles.all(m)
        val cur = m.profile.id
        val box = Ui.column(m)
        box.addView(Ui.title(m, "Profiles"))
        for (p in list) {
            val check = if (p.id == cur) m.icon(R.drawable.ic_check, Ds.tint) else null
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
            setTextColor(Ds.label)
            background = rr(Ds.cell, m.dpf(Ds.R_FIELD))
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

    // ---------- translate ----------

    private fun tick(): View = ImageView(m).apply {
        setImageResource(R.drawable.ic_check)
        setColorFilter(Ds.tint)
    }

    fun translate() {
        val tab = m.curTab() ?: return
        val box = Ui.column(m)
        box.addView(Ui.title(m, "Translate page"))
        if (!(tab.web?.url ?: "").startsWith("http")) {
            box.addView(Ui.body(m, "Open a web page first, then translate it."))
            sheet.show(box)
            return
        }
        val done = tab.translatedTo
        if (done != null) {
            box.addView(Ui.row(m, R.drawable.ic_refresh, "Show original", "Translated to $done") {
                sheet.dismiss()
                m.showOriginal()
            })
        }
        box.addView(Ui.switchRow(m, 0, "Offer to translate", "Suggest it when a page is in another language",
            m.prefs.getBoolean("tl_offer", true)) { m.prefs.edit().putBoolean("tl_offer", it).apply() })
        box.addView(Ui.section(m, "Translate to"))
        val cur = m.prefs.getString("tl_target", null) ?: Translator.defaultCode()
        for ((code, name) in Translator.languages) {
            box.addView(Ui.row(m, 0, name, null, if (code == cur) tick() else null) {
                sheet.dismiss()
                m.translatePage(code, name)
            })
        }
        sheet.show(box)
    }

    // ---------- history ----------

    private fun startOfToday(): Long = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    private fun dayLabel(ts: Long): String {
        val today = startOfToday()
        return when {
            ts >= today -> "Today"
            ts >= today - 86_400_000L -> "Yesterday"
            else -> SimpleDateFormat("EEE, d MMM yyyy", Locale.getDefault()).format(Date(ts))
        }
    }

    fun history() {
        val h = m.history ?: return
        val box = Ui.column(m)
        box.addView(Ui.title(m, "History"))
        val search = EditText(m).apply {
            hint = "Search history"
            setHintTextColor(Ds.label2)
            setTextColor(Ds.label)
            textSize = 16f
            setSingleLine()
            imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_ACTION_SEARCH
            background = rr(Ds.cell, m.dpf(Ds.R_FIELD))
            setPadding(m.dp(20), m.dp(12), m.dp(20), m.dp(12))
        }
        box.addView(search, LinearLayout.LayoutParams(MATCH, WRAP).apply {
            marginStart = m.dp(24); marginEnd = m.dp(24); bottomMargin = m.dp(8)
        })
        box.addView(Ui.row(m, R.drawable.ic_delete, "Clear browsing history") { clearHistory(h) })
        val list = Ui.column(m)
        box.addView(list)

        var before = Long.MAX_VALUE
        var lastDay = ""
        var more: View? = null
        val pageSize = 60
        val timeFmt = android.text.format.DateFormat.getTimeFormat(m)

        fun load() {
            more?.let { list.removeView(it) }
            more = null
            val items = h.list(search.text.toString(), pageSize, before)
            if (items.isEmpty() && before == Long.MAX_VALUE) {
                list.addView(Ui.body(m, if (search.text.isEmpty()) "No history yet" else "No matches").apply {
                    setPadding(m.dp(24), m.dp(16), m.dp(24), m.dp(16))
                })
                return
            }
            for (e in items) {
                val day = dayLabel(e.ts)
                if (day != lastDay) {
                    list.addView(Ui.section(m, day))
                    lastDay = day
                }
                val host = try { Uri.parse(e.url).host?.removePrefix("www.") } catch (x: Exception) { null } ?: e.url
                val del = ImageView(m).apply {
                    setImageResource(R.drawable.ic_close)
                    setColorFilter(Ds.label2)
                    setPadding(m.dp(8), m.dp(8), m.dp(8), m.dp(8))
                }
                val row = Ui.row(
                    m, R.drawable.ic_history, e.title.ifEmpty { host },
                    host + " \u00B7 " + timeFmt.format(Date(e.ts)), del
                ) { sheet.dismiss(); m.load(e.url) }
                del.setOnClickListener { h.delete(e.url); list.removeView(row) }
                list.addView(row)
            }
            if (items.size == pageSize) {
                before = items.last().ts
                val r = Ui.row(m, 0, "Show more") { load() }
                more = r
                list.addView(r)
            }
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                list.removeAllViews()
                before = Long.MAX_VALUE
                lastDay = ""
                more = null
                load()
            }
        })
        load()
        sheet.show(box)
    }

    fun clearHistory(h: History, onDone: () -> Unit = {}) {
        val box = Ui.column(m)
        box.addView(Ui.title(m, "Clear history"))
        val now = System.currentTimeMillis()
        fun opt(label: String, since: Long) {
            box.addView(Ui.row(m, R.drawable.ic_delete, label) {
                h.clear(since)
                sheet.dismiss()
                m.snack("History cleared")
                onDone()
            })
        }
        opt("Last hour", now - 3_600_000L)
        opt("Today", startOfToday())
        opt("Last 7 days", now - 7 * 86_400_000L)
        opt("All time", 0L)
        sheet.show(box)
    }

    // ---------- downloads ----------

    /** Asks how many parallel connections to use for this download. */
    fun downloadOptions(name: String, saved: Int, onStart: (Int) -> Unit) {
        val opts = intArrayOf(1, 2, 4, 8, 16)
        var pick = opts.indexOf(saved).let { if (it < 0) 3 else it }
        val box = Ui.column(m)
        box.addView(Ui.title(m, "Download"))
        box.addView(Ui.row(m, R.drawable.ic_download, name))
        box.addView(Ui.section(m, "Connections"))
        val row = LinearLayout(m).apply {
            orientation = LinearLayout.HORIZONTAL
            background = rr(0, m.dpf(100f), Ds.outline, m.dp(1))
            setPadding(m.dp(4), m.dp(4), m.dp(4), m.dp(4))
        }
        val tvs = ArrayList<TextView>()
        fun paint() {
            tvs.forEachIndexed { i, tv ->
                val on = i == pick
                tv.typeface = Ds.semibold
                tv.setTextColor(if (on) Ds.onSecondaryContainer else Ds.onSurfaceVariant)
                tv.background = rippled(m, if (on) Ds.secondaryContainer else 0, radii(m.dpf(100f)))
            }
        }
        opts.forEachIndexed { i, n ->
            val tv = TextView(m).apply {
                text = n.toString()
                textSize = 15f
                gravity = Gravity.CENTER
                setOnClickListener { pick = i; paint() }
            }
            tvs.add(tv)
            row.addView(tv, LinearLayout.LayoutParams(0, MATCH, 1f))
        }
        paint()
        box.addView(row, LinearLayout.LayoutParams(MATCH, m.dp(48)).apply {
            marginStart = m.dp(16); marginEnd = m.dp(16); bottomMargin = m.dp(8)
        })
        box.addView(TextView(m).apply {
            text = "More connections are usually faster. Some servers limit how many they allow."
            textSize = 13f
            setTextColor(Ds.label2)
            setPadding(m.dp(32), 0, m.dp(32), m.dp(8))
        })
        box.addView(Ui.switchRow(m, 0, "Ask every time", null, m.prefs.getBoolean("dl_ask", true)) {
            m.prefs.edit().putBoolean("dl_ask", it).apply()
        })
        box.addView(Ui.gap(m, 8))
        box.addView(Ui.buttonRow(m,
            Ui.button(m, "Cancel", 1) { sheet.dismiss() },
            Ui.button(m, "Download", 0) { sheet.dismiss(); onStart(opts[pick]) }
        ))
        sheet.show(box)
    }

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
            setBackgroundColor(Ds.fill2)
            clipRound(m.dpf(12f))
        }
        row.addView(thumb, LinearLayout.LayoutParams(m.dp(96), m.dp(64)))

        val col = Ui.column(m).apply { setPadding(m.dp(14), 0, m.dp(8), 0) }
        col.addView(TextView(m).apply {
            text = videoName(v)
            textSize = 14f
            setTextColor(Ds.label)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })
        val info = TextView(m).apply {
            text = videoInfo(v)
            textSize = 12f
            setTextColor(if (v.playing) Ds.tint else Ds.label2)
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
