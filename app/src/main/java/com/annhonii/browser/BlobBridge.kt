package com.annhonii.browser

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.webkit.JavascriptInterface
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap

/**
 * Saves blob: and data: downloads. A blob only exists inside the page, so the page's own JS reads it
 * in 1 MB pieces and hands them to this bridge, which writes them straight into Downloads.
 * Only calls carrying a one-time token created by the app are accepted, so web pages can't use it.
 */
class BlobBridge(private val ctx: Context, private val say: (String) -> Unit) {

    private class Job(val name: String, var mime: String?) {
        var out: OutputStream? = null
        var uri: Uri? = null
    }

    private val jobs = ConcurrentHashMap<String, Job>()

    fun expect(token: String, name: String, mime: String?) {
        jobs[token] = Job(name, mime)
    }

    private fun open(j: Job) {
        if (Build.VERSION.SDK_INT >= 29) {
            val v = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, j.name)
                j.mime?.let { put(MediaStore.MediaColumns.MIME_TYPE, it) }
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val u = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v)
                ?: throw IOException("Cannot create file")
            j.uri = u
            j.out = ctx.contentResolver.openOutputStream(u) ?: throw IOException("Cannot open file")
            return
        }
        @Suppress("DEPRECATION")
        val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        dir.mkdirs()
        val base = j.name.substringBeforeLast('.')
        val ext = j.name.substringAfterLast('.', "")
        var f = File(dir, j.name)
        var i = 1
        while (f.exists()) {
            f = File(dir, if (ext.isEmpty()) "$base ($i)" else "$base ($i).$ext")
            i++
        }
        j.uri = Uri.fromFile(f)
        j.out = FileOutputStream(f)
    }

    private fun complete(j: Job) {
        j.out?.close()
        j.out = null
        val u = j.uri ?: return
        if (Build.VERSION.SDK_INT >= 29) {
            ctx.contentResolver.update(u, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } else {
            u.path?.let { MediaScannerConnection.scanFile(ctx, arrayOf(it), null, null) }
        }
    }

    private fun abort(j: Job) {
        try { j.out?.close() } catch (_: Exception) { }
        j.out = null
        val u = j.uri ?: return
        try {
            if (u.scheme == "content") ctx.contentResolver.delete(u, null, null) else u.path?.let { File(it).delete() }
        } catch (_: Exception) { }
    }

    @JavascriptInterface
    fun begin(token: String, size: Double, mime: String?) {
        val j = jobs[token] ?: return
        try {
            if (j.mime.isNullOrBlank() && !mime.isNullOrBlank()) j.mime = mime
            open(j)
        } catch (e: Exception) {
            fail(token)
        }
    }

    @JavascriptInterface
    fun chunk(token: String, b64: String) {
        val j = jobs[token] ?: return
        try {
            j.out?.write(Base64.decode(b64, Base64.DEFAULT))
        } catch (e: Exception) {
            fail(token)
        }
    }

    @JavascriptInterface
    fun end(token: String) {
        val j = jobs.remove(token) ?: return
        try {
            complete(j)
            say("Saved ${j.name} to Downloads")
        } catch (e: Exception) {
            abort(j)
            say("Couldn't save ${j.name}")
        }
    }

    @JavascriptInterface
    fun fail(token: String) {
        val j = jobs.remove(token) ?: return
        abort(j)
        say("Couldn't read this file (protected or streaming)")
    }

    /** data: URLs carry their content inside the URL itself, so no page JS is needed. */
    fun saveData(url: String, name: String, mime: String?) {
        Thread {
            val j = Job(name, mime ?: url.substringAfter("data:").substringBefore(';').substringBefore(',').ifBlank { null })
            try {
                val head = url.substringBefore(',')
                val payload = url.substringAfter(',')
                val bytes = if (head.endsWith(";base64")) Base64.decode(payload, Base64.DEFAULT)
                else Uri.decode(payload).toByteArray()
                open(j)
                j.out?.write(bytes)
                complete(j)
                say("Saved $name to Downloads")
            } catch (e: Exception) {
                abort(j)
                say("Couldn't save $name")
            }
        }.start()
    }
}
