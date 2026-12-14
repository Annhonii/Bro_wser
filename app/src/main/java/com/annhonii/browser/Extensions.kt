package com.annhonii.browser

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.webkit.JavascriptInterface
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.MimeTypeMap
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.ZipInputStream

/** One content-script entry: where it runs, what it runs. */
class ContentScript(
    val matches: List<Regex>, val excludes: List<Regex>,
    val js: List<String>, val css: List<String>, val runAt: String
)

/** An installed extension (a WebExtension folder, or a userscript wrapped in a tiny manifest). */
class Ext(val id: String, val dir: File, val mf: JSONObject) {
    val name: String = mf.optString("name", "Extension")
    val version: String = mf.optString("version", "")
    val description: String = mf.optString("description", "")
    val userscript: Boolean = mf.optBoolean("_userscript", false)
    val host: String get() = "ext-$id.invalid"
    val origin: String get() = "https://$host"

    val scripts: List<ContentScript> = run {
        val out = ArrayList<ContentScript>()
        val arr = mf.optJSONArray("content_scripts") ?: JSONArray()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            out.add(ContentScript(
                strings(o.optJSONArray("matches")).map { Extensions.pattern(it) },
                (strings(o.optJSONArray("exclude_matches")) + strings(o.optJSONArray("exclude_globs"))).map { Extensions.pattern(it) },
                strings(o.optJSONArray("js")), strings(o.optJSONArray("css")), o.optString("run_at", "document_idle")
            ))
        }
        out
    }

    private val bgObj: JSONObject? = mf.optJSONObject("background")
    val bgScripts: List<String> = bgObj?.let { b ->
        strings(b.optJSONArray("scripts")).ifEmpty { b.optString("service_worker", "").let { if (it.isEmpty()) emptyList() else listOf(it) } }
    } ?: emptyList()
    val bgPage: String? = bgObj?.optString("page", "")?.ifEmpty { null }
    val bgModule: Boolean = bgObj?.optString("type", "") == "module"
    val hasBackground get() = bgScripts.isNotEmpty() || bgPage != null

    private val actionObj: JSONObject? =
        mf.optJSONObject("action") ?: mf.optJSONObject("browser_action") ?: mf.optJSONObject("page_action")
    val popup: String? = actionObj?.optString("default_popup", "")?.ifEmpty { null }
    val options: String? = mf.optString("options_page", "").ifEmpty { null }
        ?: mf.optJSONObject("options_ui")?.optString("page", "")?.ifEmpty { null }

    fun matchesUrl(url: String?): Boolean = url != null && scripts.any { s -> s.matches.any { it.matches(url) } } ||
        (url != null && hostPermitted(url))

    private fun hostPermitted(url: String): Boolean {
        val perms = strings(mf.optJSONArray("host_permissions")) + strings(mf.optJSONArray("permissions"))
        return perms.any { it.contains("://") || it == "<all_urls>" } && perms.any {
            (it.contains("://") || it == "<all_urls>") && Extensions.pattern(it).matches(url)
        }
    }

    companion object {
        fun strings(a: JSONArray?): List<String> {
            if (a == null) return emptyList()
            return (0 until a.length()).mapNotNull { a.optString(it, null) }
        }
    }
}

object Extensions {
    private const val MAX_BYTES = 40L * 1024 * 1024

    fun root(ctx: Context) = File(ctx.filesDir, "ext").apply { mkdirs() }
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("bro_ext", Context.MODE_PRIVATE)

    fun enabled(ctx: Context, id: String) = prefs(ctx).getBoolean("on_$id", true)
    fun setEnabled(ctx: Context, id: String, on: Boolean) { prefs(ctx).edit().putBoolean("on_$id", on).apply() }

    fun list(ctx: Context): List<Ext> {
        val out = ArrayList<Ext>()
        root(ctx).listFiles()?.sortedBy { it.name }?.forEach { d ->
            val mf = File(d, "manifest.json")
            if (d.isDirectory && mf.isFile) try {
                out.add(Ext(d.name, d, JSONObject(mf.readText())))
            } catch (_: Exception) { }
        }
        return out
    }

    fun remove(ctx: Context, id: String) {
        File(root(ctx), id).deleteRecursively()
        prefs(ctx).edit().remove("on_$id").apply()
        for (a in listOf("local", "sync")) ctx.getSharedPreferences("bro_ext_${id}_$a", Context.MODE_PRIVATE).edit().clear().apply()
    }

    // ---------- match patterns ----------

    /** Chrome match pattern (or a plain glob such as a userscript @include) to a Regex. */
    fun pattern(p: String): Regex {
        if (p == "<all_urls>") return Regex("^(https?|ftp)://.*")
        if (p.startsWith("/") && p.endsWith("/") && p.length > 2) return try { Regex(p.substring(1, p.length - 1)) } catch (_: Exception) { Regex("^\$a") }
        val m = Regex("^(\\*|https?|ftp)://([^/]*)(/.*)?$").find(p)
        val sb = StringBuilder("^")
        if (m != null) {
            val scheme = m.groupValues[1]
            val host = m.groupValues[2]
            val path = m.groupValues[3].ifEmpty { "/*" }
            sb.append(if (scheme == "*") "https?" else Regex.escape(scheme)).append("://")
            sb.append(when {
                host == "*" -> "[^/]*"
                host.startsWith("*.") -> "([^/]+\\.)?" + Regex.escape(host.substring(2))
                else -> Regex.escape(host)
            })
            sb.append(glob(path))
        } else sb.append(glob(p))
        sb.append("$")
        return try { Regex(sb.toString()) } catch (_: Exception) { Regex("^\$a") }
    }

    private fun glob(g: String): String {
        val sb = StringBuilder()
        for (ch in g) when (ch) {
            '*' -> sb.append(".*")
            '?' -> sb.append(".")
            else -> sb.append(Regex.escape(ch.toString()))
        }
        return sb.toString()
    }

    // ---------- install ----------

    fun hash(s: String): String =
        MessageDigest.getInstance("MD5").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    /** Installs a .crx, .zip or .user.js. Returns the extension, or throws with a readable message. */
    fun install(ctx: Context, data: ByteArray): Ext {
        if (data.size < 8) throw IllegalArgumentException("Empty file")
        val head = String(data, 0, 4, Charsets.ISO_8859_1)
        return when {
            head == "Cr24" || head.startsWith("PK") -> installZip(ctx, data)
            else -> installUserscript(ctx, String(data, Charsets.UTF_8))
        }
    }

    private fun installZip(ctx: Context, raw: ByteArray): Ext {
        var off = 0
        if (String(raw, 0, 4, Charsets.ISO_8859_1) == "Cr24") {
            // CRX: find the embedded zip
            var i = 8
            while (i + 4 < raw.size && !(raw[i] == 'P'.code.toByte() && raw[i + 1] == 'K'.code.toByte() &&
                        raw[i + 2].toInt() == 3 && raw[i + 3].toInt() == 4)) i++
            if (i + 4 >= raw.size) throw IllegalArgumentException("Not a valid extension file")
            off = i
        }
        val files = HashMap<String, ByteArray>()
        var total = 0L
        ZipInputStream(ByteArrayInputStream(raw, off, raw.size - off)).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (e.isDirectory) continue
                val n = e.name.replace('\\', '/')
                if (n.contains("..")) continue
                val bo = ByteArrayOutputStream()
                val buf = ByteArray(16384)
                while (true) {
                    val r = z.read(buf)
                    if (r < 0) break
                    total += r
                    if (total > MAX_BYTES) throw IllegalArgumentException("Extension is too large")
                    bo.write(buf, 0, r)
                }
                files[n] = bo.toByteArray()
            }
        }
        val mfPath = files.keys.filter { it == "manifest.json" || it.endsWith("/manifest.json") }.minByOrNull { it.length }
            ?: throw IllegalArgumentException("manifest.json not found")
        val prefix = mfPath.removeSuffix("manifest.json")
        val mf = try { JSONObject(String(files[mfPath]!!, Charsets.UTF_8).trimStart('﻿')) }
        catch (_: Exception) { throw IllegalArgumentException("manifest.json is not valid") }

        // resolve __MSG_x__ names
        val loc = mf.optString("default_locale", "en")
        fun msgs(l: String): JSONObject? = files[prefix + "_locales/" + l + "/messages.json"]?.let {
            try { JSONObject(String(it, Charsets.UTF_8).trimStart('﻿')) } catch (_: Exception) { null }
        }
        val m = msgs(loc) ?: msgs("en")
        for (k in listOf("name", "description")) {
            val v = mf.optString(k, "")
            if (v.startsWith("__MSG_") && v.endsWith("__") && m != null) {
                val key = v.substring(6, v.length - 2)
                val o = m.optJSONObject(key) ?: m.optJSONObject(key.lowercase())
                if (o != null) mf.put(k, o.optString("message", v))
            }
        }
        val id = hash(mf.optString("name", "ext"))
        val dir = File(root(ctx), id)
        dir.deleteRecursively()
        dir.mkdirs()
        for ((n, b) in files) {
            if (!n.startsWith(prefix) || n == mfPath) continue
            val f = File(dir, n.removePrefix(prefix))
            if (!f.canonicalPath.startsWith(dir.canonicalPath)) continue
            f.parentFile?.mkdirs()
            f.writeBytes(b)
        }
        File(dir, "manifest.json").writeText(mf.toString())
        return Ext(id, dir, mf)
    }

    private fun installUserscript(ctx: Context, src: String): Ext {
        val hs = src.indexOf("==UserScript==")
        val he = src.indexOf("==/UserScript==")
        if (hs < 0 || he < 0) throw IllegalArgumentException("Not an extension or userscript")
        val meta = HashMap<String, MutableList<String>>()
        for (line in src.substring(hs, he).lines()) {
            val m = Regex("^\\s*//\\s*@([\\w-]+)\\s*(.*)$").find(line) ?: continue
            meta.getOrPut(m.groupValues[1]) { ArrayList() }.add(m.groupValues[2].trim())
        }
        val name = meta["name"]?.firstOrNull() ?: "Userscript"
        val matches = JSONArray()
        (meta["match"].orEmpty() + meta["include"].orEmpty()).forEach { matches.put(if (it == "*") "<all_urls>" else it) }
        if (matches.length() == 0) matches.put("<all_urls>")
        val excl = JSONArray()
        (meta["exclude"].orEmpty() + meta["exclude-match"].orEmpty()).forEach { excl.put(it) }
        val runAt = when (meta["run-at"]?.firstOrNull()) { "document-start" -> "document_start"; "document-end" -> "document_end"; else -> "document_idle" }
        val cs = JSONObject().put("matches", matches).put("exclude_matches", excl)
            .put("js", JSONArray().put("script.user.js")).put("run_at", runAt)
        val mf = JSONObject().put("manifest_version", 2).put("name", name)
            .put("version", meta["version"]?.firstOrNull() ?: "").put("description", meta["description"]?.firstOrNull() ?: "")
            .put("content_scripts", JSONArray().put(cs)).put("_userscript", true)
        val id = hash(name)
        val dir = File(root(ctx), id)
        dir.deleteRecursively(); dir.mkdirs()
        File(dir, "script.user.js").writeText(src)
        File(dir, "manifest.json").writeText(mf.toString())
        return Ext(id, dir, mf)
    }

    fun download(url: String): ByteArray {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 30000
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) Bro_wser")
        if (c.responseCode !in 200..299) throw IllegalArgumentException("Download failed (${c.responseCode})")
        val bo = ByteArrayOutputStream()
        c.inputStream.use { s ->
            val buf = ByteArray(16384)
            while (true) {
                val r = s.read(buf)
                if (r < 0) break
                bo.write(buf, 0, r)
                if (bo.size() > MAX_BYTES) throw IllegalArgumentException("File is too large")
            }
        }
        return bo.toByteArray()
    }

    // ---------- the chrome.* / browser.* layer ----------

    fun shim(ext: Ext): String {
        val msgs = JSONObject()
        val loc = ext.mf.optString("default_locale", "en")
        for (l in listOf(loc, "en")) {
            val f = File(ext.dir, "_locales/$l/messages.json")
            if (f.isFile) try {
                val o = JSONObject(f.readText().trimStart('﻿'))
                val it = o.keys()
                while (it.hasNext()) { val k = it.next(); if (!msgs.has(k)) msgs.put(k, o.getJSONObject(k)) }
            } catch (_: Exception) { }
        }
        return SHIM.replace("@ID@", ext.id).replace("@MANIFEST@", ext.mf.toString())
            .replace("@MSGS@", msgs.toString()).replace("@HOST@", ext.origin)
    }

    private const val SHIM = """(function(){
var ID="@ID@";
if(window["__broShim_"+ID])return;
window["__broShim_"+ID]=1;
var B=window.__broExt;var ME=@MANIFEST@;var MSG=@MSGS@;var HOST="@HOST@";
function L(){var a=[];return{addListener:function(f){if(a.indexOf(f)<0)a.push(f)},removeListener:function(f){var i=a.indexOf(f);if(i>=0)a.splice(i,1)},hasListener:function(f){return a.indexOf(f)>=0},hasListeners:function(){return a.length>0},_a:a}}
function P(cb,fn){if(typeof cb==="function"){fn(cb);return}return new Promise(fn)}
function rid(){return ID.slice(0,4)+Math.random().toString(36).slice(2)+Date.now().toString(36)}
function J(x){return JSON.stringify(x===undefined?null:x)}
var pend={};
window["__broR_"+ID]=function(r,v){var f=pend[r];if(!f)return;delete pend[r];f(v===null?undefined:v)};
function send(kind,msg,cb){return P(cb,function(done){var r=rid();pend[r]=done;B.send(ID,J(msg),r,kind)})}
var onMsg=L();
window["__broD_"+ID]=function(m,s,r){var asy=false,done=false;
 function resp(v){if(done)return;done=true;B.reply(ID,r,J(v))}
 var a=onMsg._a.slice();
 for(var i=0;i<a.length;i++){try{var x=a[i](m,s,resp);if(x===true)asy=true;else if(x&&typeof x.then==="function"){asy=true;x.then(resp,function(){resp()})}}catch(e){}}
 if(!asy&&!done)resp(undefined)};
var sOn=L();
function fire(n,c){var a=sOn._a.slice();for(var i=0;i<a.length;i++)try{a[i](c,n)}catch(e){}}
function area(n){return{
 get:function(k,cb){if(typeof k==="function"){cb=k;k=null}return P(cb,function(d){d(JSON.parse(B.storage(ID,n,"get",J(k))))})},
 set:function(o,cb){return P(cb,function(d){B.storage(ID,n,"set",J(o));var c={};for(var k in o)c[k]={newValue:o[k]};fire(n,c);d()})},
 remove:function(k,cb){return P(cb,function(d){B.storage(ID,n,"remove",J(k));d()})},
 clear:function(cb){return P(cb,function(d){B.storage(ID,n,"clear","null");d()})},
 getBytesInUse:function(k,cb){if(typeof k==="function")cb=k;return P(cb,function(d){d(0)})},
 onChanged:L()}}
function url(p){return HOST+"/"+String(p||"").replace(/^\/+/,"")}
function exec(js,cb){return P(cb,function(d){var r=rid();pend[r]=function(v){d([v])};B.exec(ID,js,r)})}
var RT={id:ID,getURL:url,getManifest:function(){return ME},
 sendMessage:function(a,b,c,d){var cb=typeof d==="function"?d:typeof c==="function"?c:typeof b==="function"?b:undefined;return send("rt",a,cb)},
 onMessage:onMsg,onMessageExternal:L(),onConnect:L(),onInstalled:L(),onStartup:L(),onSuspend:L(),
 connect:function(){return{name:"",postMessage:function(){},disconnect:function(){},onMessage:L(),onDisconnect:L()}},
 openOptionsPage:function(cb){B.host(ID,"options","{}");return P(cb,function(d){d()})},
 getPlatformInfo:function(cb){return P(cb,function(d){d({os:"android",arch:"arm"})})},
 getBackgroundPage:function(cb){return P(cb,function(d){d(null)})},
 lastError:undefined};
var ACT={onClicked:L(),setBadgeText:function(){return Promise.resolve()},setBadgeBackgroundColor:function(){return Promise.resolve()},setIcon:function(){return Promise.resolve()},setTitle:function(){return Promise.resolve()},setPopup:function(){return Promise.resolve()},enable:function(){return Promise.resolve()},disable:function(){return Promise.resolve()}};
window["__broClick_"+ID]=function(){var a=ACT.onClicked._a.slice();for(var i=0;i<a.length;i++)try{a[i]({id:1,url:location.href})}catch(e){}};
var alOn=L(),alT={};
function alClear(n){clearTimeout(alT[n]);clearInterval(alT[n]);delete alT[n]}
var AL={onAlarm:alOn,create:function(n,i){if(typeof n==="object"){i=n;n=""}i=i||{};var dl=(i.delayInMinutes!=null?i.delayInMinutes:(i.periodInMinutes||0))*60000;var per=i.periodInMinutes?i.periodInMinutes*60000:0;alClear(n);
  function go(){var a=alOn._a.slice();for(var j=0;j<a.length;j++)try{a[j]({name:n,scheduledTime:Date.now()})}catch(e){}}
  alT[n]=setTimeout(function(){go();if(per)alT[n]=setInterval(go,per)},dl)},
 clear:function(n,cb){alClear(n);return P(cb,function(d){d(true)})},clearAll:function(cb){for(var k in alT)alClear(k);return P(cb,function(d){d(true)})},
 get:function(n,cb){return P(cb,function(d){d(undefined)})},getAll:function(cb){return P(cb,function(d){d([])})}};
function curTabs(cb){return P(cb,function(d){d(JSON.parse(B.host(ID,"tabs.query","{}")))})}
var TABS={query:function(q,cb){return curTabs(cb)},getCurrent:function(cb){return P(cb,function(d){d(JSON.parse(B.host(ID,"tabs.query","{}"))[0])})},
 get:function(i,cb){return P(cb,function(d){d(JSON.parse(B.host(ID,"tabs.query","{}"))[0])})},
 sendMessage:function(t,m,o,cb){if(typeof o==="function")cb=o;return send("tab",m,cb)},
 create:function(p,cb){B.host(ID,"tabs.create",J(p));return P(cb,function(d){d({id:2})})},
 update:function(a,b,c){var p=typeof a==="object"?a:b;var cb=typeof c==="function"?c:typeof b==="function"?b:undefined;B.host(ID,"tabs.update",J(p));return P(cb,function(d){d({id:1})})},
 reload:function(a,b,c){B.host(ID,"tabs.reload","{}");var cb=[a,b,c].filter(function(x){return typeof x==="function"})[0];return P(cb,function(d){d()})},
 executeScript:function(a,b,c){var det=typeof a==="object"?a:b;var cb=typeof c==="function"?c:typeof b==="function"?b:undefined;
  if(det.code)return exec(det.code,cb);
  return P(cb,function(d){fetch(url(det.file)).then(function(r){return r.text()}).then(function(t){exec(t,d)})})},
 insertCSS:function(a,b,c){var det=typeof a==="object"?a:b;var cb=typeof c==="function"?c:typeof b==="function"?b:undefined;
  return exec("(function(){var s=document.createElement('style');s.textContent="+J(det.code||"")+";document.documentElement.appendChild(s)})()",cb)},
 onUpdated:L(),onActivated:L(),onRemoved:L(),onCreated:L()};
var SC={executeScript:function(inj,cb){return P(cb,function(d){
  if(inj.func){var js="("+inj.func.toString()+").apply(null,"+J(inj.args||[])+")";exec(js,function(r){d([{result:r[0]}])})}
  else if(inj.files&&inj.files.length){fetch(url(inj.files[0])).then(function(r){return r.text()}).then(function(t){exec(t,function(r){d([{result:r[0]}])})})}
  else d([])})},
 insertCSS:function(inj,cb){return exec("(function(){var s=document.createElement('style');s.textContent="+J(inj.css||"")+";document.documentElement.appendChild(s)})()",cb)}};
var I18N={getMessage:function(n,s){var m=MSG[n]||MSG[String(n).toLowerCase()];if(!m)return "";var t=m.message||"";
  if(s!==undefined){s=[].concat(s);t=t.replace(new RegExp("\\x24([1-9])","g"),function(_,i){return s[i-1]!==undefined?s[i-1]:""})}return t},
 getUILanguage:function(){return "en"},getAcceptLanguages:function(cb){return P(cb,function(d){d(["en"])})},detectLanguage:function(t,cb){return P(cb,function(d){d({isReliable:false,languages:[]})})}};
function S(){var f=function(){var a=arguments;var cb=a[a.length-1];if(typeof cb==="function"){setTimeout(function(){try{cb()}catch(e){}},0);return undefined}return Promise.resolve()};
 return new Proxy(f,{get:function(t,k){if(k==="then")return undefined;if(k==="addListener"||k==="removeListener"||k==="hasListener")return function(){return false};return S()}})}
var C={runtime:RT,extension:{getURL:url,inIncognitoContext:false,getBackgroundPage:function(){return null}},
 storage:{local:area("local"),sync:area("sync"),session:area("session"),managed:area("managed"),onChanged:sOn},
 tabs:TABS,i18n:I18N,alarms:AL,scripting:SC,action:ACT,browserAction:ACT,pageAction:ACT,
 permissions:{contains:function(p,cb){return P(cb,function(d){d(true)})},getAll:function(cb){return P(cb,function(d){d({permissions:ME.permissions||[],origins:ME.host_permissions||[]})})},request:function(p,cb){return P(cb,function(d){d(true)})},onAdded:L(),onRemoved:L()}};
var Cp=new Proxy(C,{get:function(t,k){if(k in t)return t[k];if(typeof k!=="string")return undefined;return S()}});
window["__broC_"+ID]=Cp;
if(location.href.indexOf(HOST)===0){window.chrome=Cp;window.browser=Cp}
})();"""

    // ---------- injection ----------

    private fun q(s: String) = JSONObject.quote(s)

    /** JavaScript to evaluate in a page that just reached [phase] (0 = start, 1 = end/idle). Null when nothing applies. */
    fun injection(ctx: Context, url: String, phase: Int): String? {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return null
        val origin = Uri.parse(url).let { (it.scheme ?: "") + "://" + (it.encodedAuthority ?: "") }
        val sb = StringBuilder()
        for (ext in list(ctx)) {
            if (!enabled(ctx, ext.id)) continue
            for ((idx, cs) in ext.scripts.withIndex()) {
                val start = cs.runAt == "document_start"
                if ((phase == 0) != start) continue
                if (cs.matches.none { it.matches(url) } || cs.excludes.any { it.matches(url) }) continue
                val code = StringBuilder()
                for (f in cs.js) code.append(read(ext, f)).append("\n;\n")
                val css = StringBuilder()
                for (f in cs.css) css.append(read(ext, f)).append("\n")
                if (code.isEmpty() && css.isEmpty()) continue
                val gm = if (ext.userscript) USERSCRIPT_API else ""
                sb.append("(function(){try{if(location.protocol+'//'+location.host!==").append(q(origin))
                    .append(")return;var F='__broI_").append(ext.id).append('_').append(idx)
                    .append("';if(window[F])return;window[F]=1;")
                    .append(shim(ext)).append(";var chrome=window['__broC_").append(ext.id).append("'],browser=chrome;")
                if (css.isNotEmpty()) {
                    sb.append("try{var cs=new CSSStyleSheet();cs.replaceSync(").append(q(css.toString()))
                        .append(");document.adoptedStyleSheets=document.adoptedStyleSheets.concat([cs])}catch(e){var st=document.createElement('style');st.textContent=")
                        .append(q(css.toString())).append(";(document.head||document.documentElement).appendChild(st)}")
                }
                if (code.isNotEmpty()) {
                    sb.append("(function(chrome,browser,unsafeWindow){").append(gm.replace("@ID@", ext.id)).append(code)
                        .append("\n}).call(window,chrome,browser,window);")
                }
                sb.append("}catch(e){}})();\n")
            }
        }
        return if (sb.isEmpty()) null else sb.toString()
    }

    private val USERSCRIPT_API = """
var GM_info={script:{name:"userscript"}};
function GM_addStyle(c){var s=document.createElement('style');s.textContent=c;(document.head||document.documentElement).appendChild(s);return s}
function GM_getValue(k,d){var r=JSON.parse(window.__broExt.storage("@ID@","sync","get",JSON.stringify([k])));return r[k]===undefined?d:r[k]}
function GM_setValue(k,v){var o={};o[k]=v;window.__broExt.storage("@ID@","sync","set",JSON.stringify(o))}
function GM_deleteValue(k){window.__broExt.storage("@ID@","sync","remove",JSON.stringify(k))}
function GM_log(){console.log.apply(console,arguments)}
function GM_registerMenuCommand(){}
function GM_openInTab(u){window.open(u)}
function GM_xmlhttpRequest(d){fetch(d.url,{method:d.method||"GET",headers:d.headers,body:d.data}).then(function(r){return r.text().then(function(t){d.onload&&d.onload({status:r.status,responseText:t,finalUrl:r.url})})}).catch(function(e){d.onerror&&d.onerror(e)})}
"""

    private fun read(ext: Ext, rel: String): String = try {
        val f = File(ext.dir, rel.trimStart('/'))
        if (f.canonicalPath.startsWith(ext.dir.canonicalPath) && f.isFile) f.readText() else ""
    } catch (_: Exception) { "" }

    // ---------- serving extension files (https://ext-<id>.invalid/...) ----------

    fun serve(ctx: Context, uri: Uri): WebResourceResponse? {
        val h = uri.host ?: return null
        if (!h.startsWith("ext-") || !h.endsWith(".invalid")) return null
        val id = h.removePrefix("ext-").removeSuffix(".invalid")
        val ext = list(ctx).firstOrNull { it.id == id } ?: return null
        if (!enabled(ctx, id)) return null
        var path = (uri.path ?: "/").trimStart('/')
        val cors = mapOf("Access-Control-Allow-Origin" to "*")
        if (path == "__shim.js") return WebResourceResponse("application/javascript", "utf-8", 200, "OK", cors,
            ByteArrayInputStream(shim(ext).toByteArray()))
        if (path == "__bg.html") {
            val sb = StringBuilder("<!doctype html><html><head><meta charset=utf-8><script src=\"__shim.js\"></script></head><body>")
            for (s in ext.bgScripts) sb.append("<script").append(if (ext.bgModule) " type=module" else "").append(" src=\"").append(s).append("\"></script>")
            sb.append("</body></html>")
            return WebResourceResponse("text/html", "utf-8", 200, "OK", cors, ByteArrayInputStream(sb.toString().toByteArray()))
        }
        if (path.isEmpty()) path = "index.html"
        val f = File(ext.dir, path)
        if (!f.isFile || !f.canonicalPath.startsWith(ext.dir.canonicalPath)) {
            return WebResourceResponse("text/plain", "utf-8", 404, "Not Found", cors, ByteArrayInputStream(ByteArray(0)))
        }
        val e = f.extension.lowercase()
        val mime = when (e) {
            "js", "mjs" -> "application/javascript"
            "html", "htm" -> "text/html"
            "css" -> "text/css"
            "json" -> "application/json"
            "svg" -> "image/svg+xml"
            "wasm" -> "application/wasm"
            else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(e) ?: "application/octet-stream"
        }
        val stream: InputStream = if (mime == "text/html") {
            val t = f.readText()
            val tag = "<script src=\"/__shim.js\"></script>"
            val i = t.indexOf("<head", ignoreCase = true)
            val out = if (i >= 0) { val j = t.indexOf('>', i); t.substring(0, j + 1) + tag + t.substring(j + 1) } else tag + t
            ByteArrayInputStream(out.toByteArray())
        } else f.inputStream()
        return WebResourceResponse(mime, if (mime.startsWith("text/") || mime.contains("javascript") || mime.contains("json")) "utf-8" else null, 200, "OK", cors, stream)
    }
}

/** Per-WebView bridge. Content pages may only talk to extensions that match their address. */
class ExtBridge(private val rt: ExtRuntime, val view: WebView, private val trusted: Boolean) {
    @Volatile var url: String? = null

    private fun ok(id: String): Ext? {
        val e = rt.ext(id) ?: return null
        if (!Extensions.enabled(rt.m, id)) return null
        return if (trusted || e.matchesUrl(url)) e else null
    }

    @JavascriptInterface fun storage(id: String, area: String, op: String, json: String): String {
        if (ok(id) == null) return "{}"
        return rt.storage(id, area, op, json)
    }

    @JavascriptInterface fun send(id: String, json: String, rid: String, kind: String) {
        if (ok(id) == null) return
        rt.route(id, json, rid, kind, view, url)
    }

    @JavascriptInterface fun reply(id: String, rid: String, json: String) {
        if (ok(id) == null) return
        rt.reply(id, rid, json)
    }

    @JavascriptInterface fun exec(id: String, js: String, rid: String) {
        if (ok(id) == null) return
        rt.exec(id, js, rid, view)
    }

    @JavascriptInterface fun host(id: String, op: String, json: String): String {
        if (ok(id) == null) return "[]"
        return rt.host(id, op, json)
    }
}

/** Runs background pages, routes messages and shows popups. Disabled in incognito. */
class ExtRuntime(val m: MainActivity) {
    private val bg = HashMap<String, WebView>()
    private val pending = HashMap<String, Pair<WebView, String>>()
    private val mem = HashMap<String, JSONObject>()   // session storage

    fun ext(id: String): Ext? = Extensions.list(m).firstOrNull { it.id == id }

    // ---- storage
    fun storage(id: String, area: String, op: String, json: String): String {
        if (area == "session") {
            val o = mem.getOrPut(id) { JSONObject() }
            return apply(o, op, json, null)
        }
        val sp = m.getSharedPreferences("bro_ext_${id}_$area", android.content.Context.MODE_PRIVATE)
        val o = JSONObject()
        for ((k, v) in sp.all) try { o.put(k, JSONObject("{\"v\":$v}").get("v")) } catch (_: Exception) { }
        return apply(o, op, json, sp)
    }

    private fun apply(o: JSONObject, op: String, json: String, sp: android.content.SharedPreferences?): String {
        val arg: Any? = try { JSONArray("[$json]").get(0) } catch (_: Exception) { null }
        when (op) {
            "get" -> {
                if (arg == null || arg == JSONObject.NULL) return o.toString()
                val out = JSONObject()
                when (arg) {
                    is String -> if (o.has(arg)) out.put(arg, o.get(arg))
                    is JSONArray -> for (i in 0 until arg.length()) { val k = arg.optString(i); if (o.has(k)) out.put(k, o.get(k)) }
                    is JSONObject -> { val it = arg.keys(); while (it.hasNext()) { val k = it.next(); out.put(k, if (o.has(k)) o.get(k) else arg.get(k)) } }
                }
                return out.toString()
            }
            "set" -> if (arg is JSONObject) {
                val ed = sp?.edit()
                val it = arg.keys()
                while (it.hasNext()) { val k = it.next(); o.put(k, arg.get(k)); ed?.putString(k, arg.get(k).let { v -> if (v is String) JSONObject.quote(v) else v.toString() }) }
                ed?.apply()
            }
            "remove" -> {
                val ed = sp?.edit()
                val ks = when (arg) { is String -> listOf(arg); is JSONArray -> (0 until arg.length()).map { arg.optString(it) }; else -> emptyList() }
                for (k in ks) { o.remove(k); ed?.remove(k) }
                ed?.apply()
            }
            "clear" -> { val ks = o.keys().asSequence().toList(); ks.forEach { o.remove(it) }; sp?.edit()?.clear()?.apply() }
        }
        return "{}"
    }

    // ---- messaging
    fun route(id: String, json: String, rid: String, kind: String, from: WebView, fromUrl: String?) {
        m.runOnUiThread {
            pending[rid] = Pair(from, id)
            val sender = JSONObject().put("id", id).put("url", fromUrl ?: "")
                .put("tab", JSONObject().put("id", 1).put("url", fromUrl ?: ""))
            val target: WebView? = if (kind == "tab") m.curTab()?.web else bg[id]
            if (target == null || target === from) { answer(rid, "null"); return@runOnUiThread }
            target.evaluateJavascript("window.__broD_$id&&window.__broD_$id($json,$sender,${JSONObject.quote(rid)})", null)
        }
    }

    fun reply(id: String, rid: String, json: String) { m.runOnUiThread { answer(rid, json) } }

    private fun answer(rid: String, json: String) {
        val (v, id) = pending.remove(rid) ?: return
        v.evaluateJavascript("window.__broR_$id&&window.__broR_$id(${JSONObject.quote(rid)},$json)", null)
    }

    fun exec(id: String, js: String, rid: String, from: WebView) {
        m.runOnUiThread {
            val t = m.curTab()?.web
            if (t == null) { from.evaluateJavascript("window.__broR_$id&&window.__broR_$id(${JSONObject.quote(rid)},null)", null); return@runOnUiThread }
            t.evaluateJavascript(js) { res ->
                from.evaluateJavascript("window.__broR_$id&&window.__broR_$id(${JSONObject.quote(rid)},${res ?: "null"})", null)
            }
        }
    }

    fun host(id: String, op: String, json: String): String {
        val o = try { JSONObject(json) } catch (_: Exception) { JSONObject() }
        when (op) {
            "tabs.query" -> {
                val t = m.curTab()
                var r = "[]"
                val latch = java.util.concurrent.CountDownLatch(1)
                m.runOnUiThread {
                    if (t != null) r = JSONArray().put(JSONObject().put("id", 1).put("active", true).put("windowId", 1)
                        .put("url", t.web?.url ?: t.url ?: "").put("title", t.title ?: "")).toString()
                    latch.countDown()
                }
                latch.await(500, java.util.concurrent.TimeUnit.MILLISECONDS)
                return r
            }
            "tabs.create" -> m.runOnUiThread { val u = o.optString("url", ""); if (u.startsWith("http")) m.openNewTab(u) else m.openNewTab() }
            "tabs.update" -> m.runOnUiThread { val u = o.optString("url", ""); if (u.startsWith("http")) m.load(u) }
            "tabs.reload" -> m.runOnUiThread { m.curTab()?.web?.reload() }
            "options" -> m.runOnUiThread { ext(id)?.let { e -> e.options?.let { showPage(e, it) } } }
        }
        return "[]"
    }

    // ---- lifecycle
    @SuppressLint("SetJavaScriptEnabled")
    private fun newView(ext: Ext, trusted: Boolean): WebView {
        val w = WebView(m)
        w.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        }
        val b = ExtBridge(this, w, trusted)
        w.addJavascriptInterface(b, "__broExt")
        w.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView, req: android.webkit.WebResourceRequest): WebResourceResponse? =
                Extensions.serve(m, req.url)
            override fun shouldOverrideUrlLoading(view: WebView, req: android.webkit.WebResourceRequest): Boolean {
                val u = req.url.toString()
                if (u.startsWith("http") && req.url.host?.startsWith("ext-") != true) { m.openNewTab(u); return true }
                return false
            }
        }
        return w
    }

    fun startBackgrounds() {
        if (m.incognito) return
        val live = HashSet<String>()
        for (e in Extensions.list(m)) {
            if (!Extensions.enabled(m, e.id) || !e.hasBackground) continue
            live.add(e.id)
            if (bg.containsKey(e.id)) continue
            if (bg.size >= 4) break
            val w = newView(e, true)
            bg[e.id] = w
            w.loadUrl(e.origin + "/" + (e.bgPage ?: "__bg.html"))
        }
        for (id in bg.keys.toList()) if (id !in live) { bg.remove(id)?.let { destroy(it) } }
    }

    private fun destroy(w: WebView) { try { w.stopLoading(); w.destroy() } catch (_: Exception) { } }

    fun destroyAll() { bg.values.forEach { destroy(it) }; bg.clear(); pending.clear() }

    /** Page(s) of a tab have loaded: inject what matches. */
    fun inject(view: WebView, url: String, phase: Int) {
        if (m.incognito) return
        val js = Extensions.injection(m, url, phase) ?: return
        view.evaluateJavascript(js, null)
    }

    /** Toolbar-icon behaviour: popup if any, otherwise onClicked, otherwise the options page. */
    fun open(e: Ext) {
        val p = e.popup
        if (p != null) { showPage(e, p); return }
        val w = bg[e.id]
        if (w != null) { w.evaluateJavascript("window.__broClick_${e.id}&&window.__broClick_${e.id}()", null); return }
        val o = e.options
        if (o != null) showPage(e, o) else m.snack("${e.name} has nothing to open")
    }

    @SuppressLint("ClickableViewAccessibility")
    fun showPage(e: Ext, path: String) {
        val w = newView(e, true)
        val box = android.widget.FrameLayout(m)
        box.addView(w, android.widget.FrameLayout.LayoutParams(-1, m.dp(460)))
        w.loadUrl(e.origin + "/" + path.trimStart('/'))
        m.sheet.show(box) { destroy(w) }
    }
}
