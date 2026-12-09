package com.annhonii.browser

import android.webkit.JavascriptInterface
import android.webkit.WebView
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.Executors

/**
 * In-page translation: a script swaps every visible text node for its translation (originals are
 * kept so "Show original" restores them, and a MutationObserver translates content added later).
 * The text goes to Google's free translate endpoint from native code (no CORS, no API key).
 */
object Translator {
    val languages = listOf(
        "en" to "English", "hi" to "Hindi", "bn" to "Bengali", "mr" to "Marathi", "ta" to "Tamil",
        "te" to "Telugu", "gu" to "Gujarati", "kn" to "Kannada", "ml" to "Malayalam", "pa" to "Punjabi",
        "ur" to "Urdu", "ne" to "Nepali", "es" to "Spanish", "fr" to "French", "de" to "German",
        "pt" to "Portuguese", "it" to "Italian", "nl" to "Dutch", "pl" to "Polish", "ru" to "Russian",
        "uk" to "Ukrainian", "tr" to "Turkish", "ar" to "Arabic", "fa" to "Persian",
        "zh-CN" to "Chinese (Simplified)", "zh-TW" to "Chinese (Traditional)", "ja" to "Japanese",
        "ko" to "Korean", "id" to "Indonesian", "vi" to "Vietnamese", "th" to "Thai", "sw" to "Swahili"
    )

    fun name(code: String): String = languages.firstOrNull { it.first == code }?.second ?: code

    /** The phone's language if we support it, else English. */
    fun defaultCode(): String {
        val l = Locale.getDefault().language
        return languages.firstOrNull { it.first == l }?.first ?: "en"
    }

    private val JS = """
(function(){
  var TL = "__TL__";
  if (window.__bro) { try { window.__broRestore(true); } catch (e) {} }
  var B = window.__bro = { tl: TL, seq: 0, cbs: {}, items: [], q: [], timer: 0, obs: null, on: true };
  var SKIP = {SCRIPT:1,STYLE:1,NOSCRIPT:1,TEXTAREA:1,CODE:1,PRE:1,IFRAME:1,SVG:1,CANVAS:1,TEMPLATE:1,KBD:1,SAMP:1};
  var LETTER = /[A-Za-z\u00AA-\uFFFF]/;
  function skipEl(p) {
    for (var i = 0; p && i < 8 && p.nodeType === 1; i++, p = p.parentNode) {
      if (SKIP[p.nodeName.toUpperCase()]) return true;
      if (p.isContentEditable) return true;
      if (p.getAttribute && p.getAttribute('translate') === 'no') return true;
      if (p.classList && p.classList.contains('notranslate')) return true;
    }
    return false;
  }
  function ok(n) {
    if (n.__bro) return false;
    var v = n.nodeValue;
    if (!v || v.length > 5000 || !LETTER.test(v)) return false;
    return !skipEl(n.parentNode);
  }
  function collect(root, out) {
    if (!root) return;
    if (root.nodeType === 3) { if (ok(root)) out.push(root); return; }
    if (root.nodeType !== 1) return;
    var w = document.createTreeWalker(root, NodeFilter.SHOW_TEXT, null, false), n;
    while ((n = w.nextNode())) { if (ok(n)) out.push(n); }
  }
  function clean(s) { return s.replace(/\s+/g, ' ').trim(); }
  function run(batch) {
    var texts = [];
    for (var i = 0; i < batch.length; i++) texts.push(clean(batch[i].nodeValue));
    var id = ++B.seq;
    B.cbs[id] = function (res) {
      if (!B.on || !res) return;
      for (var k = 0; k < batch.length; k++) {
        var n = batch[k], tr = res[k];
        if (tr == null || n.__bro) continue;
        var o = n.nodeValue;
        if (clean(o) !== texts[k]) continue;
        var t = o.match(/^\s*/)[0] + tr + o.match(/\s*${'$'}/)[0];
        n.__bro = { o: o, t: t };
        n.nodeValue = t;
        B.items.push(n);
      }
    };
    BroTr.translate(id, B.tl, JSON.stringify(texts));
  }
  function flush() {
    B.timer = 0;
    var nodes = B.q; B.q = [];
    var i = 0;
    while (i < nodes.length) {
      var batch = [], len = 0;
      while (i < nodes.length && batch.length < 25 && len < 3000) {
        var n = nodes[i++];
        batch.push(n);
        len += n.nodeValue.length;
      }
      run(batch);
    }
  }
  function enqueue(nodes) {
    for (var i = 0; i < nodes.length; i++) B.q.push(nodes[i]);
    if (!B.timer) B.timer = setTimeout(flush, 50);
  }
  window.__broTrDone = function (id, res) {
    var cb = B.cbs[id]; delete B.cbs[id];
    if (cb) cb(res);
  };
  window.__broRestore = function (silent) {
    var b = window.__bro;
    if (!b) return;
    b.on = false;
    try { if (b.obs) b.obs.disconnect(); } catch (e) {}
    if (b.timer) clearTimeout(b.timer);
    for (var i = 0; i < b.items.length; i++) {
      var n = b.items[i];
      if (n.__bro) { if (n.nodeValue === n.__bro.t) n.nodeValue = n.__bro.o; delete n.__bro; }
    }
    window.__bro = null;
  };
  B.obs = new MutationObserver(function (muts) {
    var nodes = [];
    for (var i = 0; i < muts.length; i++) {
      var m = muts[i];
      if (m.type === 'characterData') {
        var n = m.target;
        if (n.__bro) { if (n.nodeValue === n.__bro.t) continue; delete n.__bro; }
        if (ok(n)) nodes.push(n);
      } else {
        for (var j = 0; j < m.addedNodes.length; j++) collect(m.addedNodes[j], nodes);
      }
    }
    if (nodes.length) enqueue(nodes);
  });
  B.obs.observe(document.documentElement, { childList: true, subtree: true, characterData: true });
  var first = [];
  collect(document.body || document.documentElement, first);
  enqueue(first);
})();
"""

    fun script(code: String): String = JS.replace("__TL__", code)
}

/** Exposed to pages as "BroTr"; only answers while a translation was started from the browser UI. */
class TranslateBridge(private val w: WebView, private val onFail: () -> Unit) {

    @Volatile var enabled = false
    @Volatile var failed = false

    companion object {
        private val pool = Executors.newFixedThreadPool(4) { r -> Thread(r).apply { isDaemon = true } }
        private const val UA =
            "Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"
    }

    @JavascriptInterface
    fun translate(id: Int, tl: String, json: String) {
        if (!enabled) return
        pool.execute {
            val res = try { translateAll(tl, JSONArray(json)) } catch (e: Exception) { null }
            if (res == null && !failed) {
                failed = true
                onFail()
            }
            val lit = (res?.toString() ?: "null").replace("\u2028", "\\u2028").replace("\u2029", "\\u2029")
            w.post {
                if (enabled) w.evaluateJavascript("window.__broTrDone&&window.__broTrDone($id,$lit)", null)
            }
        }
    }

    private fun translateAll(tl: String, arr: JSONArray): JSONArray {
        val n = arr.length()
        if (n == 0) return JSONArray()
        val texts = Array(n) { arr.getString(it) }
        // One request for the whole batch: lines go in, the same number of lines come out.
        val lines = post(tl, texts.joinToString("\n")).split("\n")
        if (lines.size == n || (lines.size == n + 1 && lines.last().isEmpty())) {
            val out = JSONArray()
            for (i in 0 until n) out.put(lines[i].trim())
            return out
        }
        // Line count didn't match (rare): translate one by one.
        val out = JSONArray()
        for (t in texts) {
            try { out.put(post(tl, t).trim()) } catch (e: IOException) { out.put(JSONObject.NULL) }
        }
        return out
    }

    private fun post(tl: String, text: String): String {
        val url = URL(
            "https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl=" +
                    URLEncoder.encode(tl, "UTF-8") + "&dt=t&ie=UTF-8&oe=UTF-8"
        )
        val c = url.openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.doOutput = true
            c.connectTimeout = 10000
            c.readTimeout = 15000
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded;charset=UTF-8")
            c.setRequestProperty("User-Agent", UA)
            c.outputStream.use { it.write(("q=" + URLEncoder.encode(text, "UTF-8")).toByteArray()) }
            if (c.responseCode !in 200..299) throw IOException("HTTP " + c.responseCode)
            val body = c.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val segs = JSONArray(body).getJSONArray(0)
            val sb = StringBuilder()
            for (i in 0 until segs.length()) {
                val s = segs.optJSONArray(i) ?: continue
                if (!s.isNull(0)) sb.append(s.getString(0))
            }
            return sb.toString()
        } catch (e: org.json.JSONException) {
            throw IOException("bad response")
        } finally {
            c.disconnect()
        }
    }
}
