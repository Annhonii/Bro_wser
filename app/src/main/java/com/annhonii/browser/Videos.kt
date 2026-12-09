package com.annhonii.browser

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import org.json.JSONArray
import org.json.JSONTokener
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

/** Finds videos on the current page (network sniffing + <video> scan) and loads preview info. */
object Videos {

    class Item(val url: String) {
        var title = ""
        var poster = ""
        var duration = 0      // seconds, 0 = unknown
        var w = 0
        var h = 0
        var playing = false
        var domIndex = -1     // index of the <video> element on the page, -1 = found via network only
        @Volatile var mime: String? = null
        @Volatile var size = -1L
    }

    val EXT = setOf("mp4", "webm", "mkv", "mov", "m4v", "3gp", "flv", "avi", "ogv", "m3u8", "mpd")

    fun ext(url: String): String =
        url.substringBefore('#').substringBefore('?').substringAfterLast('/').substringAfterLast('.', "").lowercase()

    fun looksLikeVideo(url: String) = url.startsWith("http") && ext(url) in EXT

    /** HLS / DASH playlists: many small pieces, can't be saved as one file by the simple downloader. */
    fun isStream(url: String) = ext(url).let { it == "m3u8" || it == "mpd" }

    fun key(url: String) = url.substringBefore('#')

    fun fmtDur(s: Int): String {
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        return if (h > 0) String.format("%d:%02d:%02d", h, m, sec) else String.format("%d:%02d", m, sec)
    }

    const val SCAN_JS =
        "(function(){var r=[];var vs=document.querySelectorAll('video');" +
        "for(var i=0;i<vs.length;i++){var v=vs[i];var seen={};" +
        "var add=function(s){if(s&&!seen[s]){seen[s]=1;r.push({u:s,p:v.poster||''," +
        "d:isFinite(v.duration)?Math.round(v.duration):0,w:v.videoWidth||0,h:v.videoHeight||0," +
        "pl:!v.paused&&!v.ended,i:i,t:(v.getAttribute('title')||v.getAttribute('aria-label')||'')});}};" +
        "add(v.currentSrc);add(v.src);var ss=v.querySelectorAll('source');" +
        "for(var j=0;j<ss.length;j++)add(ss[j].src);}return JSON.stringify(r);})()"

    fun highlightJs(index: Int) =
        "(function(){var v=document.querySelectorAll('video')[$index];if(v){" +
        "v.scrollIntoView({block:'center'});var o=v.style.outline;v.style.outline='4px solid #E53935';" +
        "setTimeout(function(){v.style.outline=o},2500)}})()"

    fun parseScan(raw: String?): List<Item> {
        val out = ArrayList<Item>()
        if (raw == null || raw == "null") return out
        try {
            val s = JSONTokener(raw).nextValue() as? String ?: return out
            val a = JSONArray(s)
            for (k in 0 until a.length()) {
                val o = a.getJSONObject(k)
                val item = Item(o.optString("u"))
                item.poster = o.optString("p")
                item.duration = o.optInt("d")
                item.w = o.optInt("w")
                item.h = o.optInt("h")
                item.playing = o.optBoolean("pl")
                item.domIndex = o.optInt("i", -1)
                item.title = o.optString("t").trim()
                out.add(item)
            }
        } catch (_: Exception) { }
        return out
    }

    private fun conn(url: String, ua: String, cookie: String?, referer: String?): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8000
        c.readTimeout = 8000
        c.setRequestProperty("User-Agent", ua)
        c.setRequestProperty("Accept-Encoding", "identity")
        cookie?.let { c.setRequestProperty("Cookie", it) }
        referer?.let { c.setRequestProperty("Referer", it) }
        return c
    }

    /** Blocking: reads file size and type with a 1-byte ranged request. Call off the UI thread. */
    fun fetchMeta(v: Item, ua: String, cookie: String?, referer: String?) {
        var c: HttpURLConnection? = null
        try {
            c = conn(v.url, ua, cookie, referer)
            c.setRequestProperty("Range", "bytes=0-0")
            val code = c.responseCode
            if (code == 206) {
                v.size = c.getHeaderField("Content-Range")?.substringAfterLast('/')?.toLongOrNull() ?: -1L
            } else if (code in 200..299) {
                v.size = c.getHeaderField("Content-Length")?.toLongOrNull() ?: -1L
            }
            v.mime = c.contentType?.substringBefore(';')?.trim()
        } catch (_: Exception) {
        } finally {
            try { c?.disconnect() } catch (_: Exception) { }
        }
    }

    private fun decodeSmall(b: ByteArray): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(b, 0, b.size, o)
        var s = 1
        while (o.outWidth / (s * 2) >= 240) s *= 2
        val o2 = BitmapFactory.Options().apply {
            inSampleSize = s
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        return BitmapFactory.decodeByteArray(b, 0, b.size, o2)
    }

    /** Blocking: poster image if the page gives one, otherwise a frame grabbed from the video. */
    fun fetchThumb(v: Item, ua: String, cookie: String?, referer: String?): Bitmap? {
        if (v.poster.startsWith("http")) {
            var c: HttpURLConnection? = null
            try {
                c = conn(v.poster, ua, cookie, referer)
                val bos = ByteArrayOutputStream()
                c.inputStream.use { ins ->
                    val buf = ByteArray(8192)
                    while (true) {
                        val n = ins.read(buf)
                        if (n < 0) break
                        bos.write(buf, 0, n)
                        if (bos.size() > 3_000_000) throw java.io.IOException("too big")
                    }
                }
                decodeSmall(bos.toByteArray())?.let { return it }
            } catch (_: Exception) {
            } finally {
                try { c?.disconnect() } catch (_: Exception) { }
            }
        }
        if (isStream(v.url)) return null
        val m = MediaMetadataRetriever()
        try {
            val h = HashMap<String, String>()
            h["User-Agent"] = ua
            cookie?.let { h["Cookie"] = it }
            referer?.let { h["Referer"] = it }
            m.setDataSource(v.url, h)
            if (v.duration == 0) {
                m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                    ?.let { v.duration = (it / 1000).toInt() }
            }
            if (v.w == 0) {
                v.w = m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                v.h = m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
            }
            val f = m.getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: return null
            val sc = 240f / f.width
            if (sc >= 1f) return f
            val b = Bitmap.createScaledBitmap(f, 240, (f.height * sc).toInt().coerceAtLeast(1), true)
            if (b !== f) f.recycle()
            return b
        } catch (_: Throwable) {
            return null
        } finally {
            try { m.release() } catch (_: Throwable) { }
        }
    }
}
