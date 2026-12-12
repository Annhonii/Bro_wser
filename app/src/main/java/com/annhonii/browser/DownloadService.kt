package com.annhonii.browser

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.os.PowerManager
import android.os.StrictMode
import android.provider.MediaStore
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Built-in multi-connection downloader (IDM/ADM style).
 * - File is split into many small chunks; 16 parallel HTTP/1.1 connections pull chunks
 *   from a shared queue, so a slow connection never holds up the finish.
 * - Each connection writes straight to its position in the file (no merge step).
 * - Failed chunks retry with backoff and resume from the exact byte.
 * - Wake lock + high-performance Wi-Fi lock keep full speed with the screen off.
 */
open class DownloadService : Service() {

    class Task(
        val id: Int, val url: String, val name: String, val mime: String?,
        val ua: String, val cookie: String?, val referer: String?
    ) {
        @Volatile var total = -1L
        val done = AtomicLong()
        @Volatile var last = 0L
        @Volatile var speed = 0L
        @Volatile var state = STATE_RUNNING
        @Volatile var cancelled = false
        @Volatile var uri: Uri? = null
        @Volatile var conns = 1
        @Volatile var threads = 8
        @Volatile var paused = false
        @Volatile var canPause = false
    }

    companion object {
        const val STATE_RUNNING = 0
        const val STATE_DONE = 1
        const val STATE_FAILED = 2
        const val STATE_CANCELLED = 3
        private const val CH = "downloads"
        private const val ACTION_CANCEL = "cancel"
        private const val MAX_CONN = 16
        private const val BUF = 256 * 1024
        val tasks = CopyOnWriteArrayList<Task>()
        // The incognito process gets its own id range so its notifications never collide with the normal ones.
        private val ids = AtomicInteger(if (Incognito.inProcess()) 5000 else 100)

        fun start(ctx: Context, url: String, name: String, mime: String?, ua: String, cookie: String?, referer: String?, threads: Int = 8) {
            val i = Intent(ctx, if (Incognito.inProcess()) IncognitoDownloadService::class.java else DownloadService::class.java)
                .putExtra("url", url).putExtra("name", name).putExtra("mime", mime)
                .putExtra("ua", ua).putExtra("cookie", cookie).putExtra("referer", referer)
                .putExtra("threads", threads)
            if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
        }

        fun cancel(id: Int) {
            tasks.firstOrNull { it.id == id }?.let { it.cancelled = true; it.paused = false }
        }

        fun pause(id: Int) {
            tasks.firstOrNull { it.id == id }?.let { if (it.state == STATE_RUNNING && it.canPause) it.paused = true }
        }

        fun resume(id: Int) {
            tasks.firstOrNull { it.id == id }?.paused = false
        }

        /** Takes the download off the list; a running one is cancelled, a finished one loses its file. */
        fun remove(ctx: Context, id: Int) {
            val t = tasks.firstOrNull { it.id == id } ?: return
            if (t.state == STATE_RUNNING) { t.cancelled = true; t.paused = false }
            else if (t.state == STATE_DONE) {
                t.uri?.let { u ->
                    try {
                        if (u.scheme == "content") ctx.contentResolver.delete(u, null, null)
                        else u.path?.let { File(it).delete() }
                    } catch (_: Exception) { }
                }
            }
            tasks.remove(t)
        }

        fun openIntent(t: Task): Intent? = t.uri?.let {
            Intent(Intent.ACTION_VIEW).setDataAndType(it, t.mime ?: "*/*")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        fun fmt(b: Long): String = when {
            b >= 1L shl 30 -> String.format("%.2f GB", b / 1073741824.0)
            b >= 1L shl 20 -> String.format("%.1f MB", b / 1048576.0)
            b >= 1L shl 10 -> String.format("%.0f KB", b / 1024.0)
            else -> "$b B"
        }
    }

    private val pool = Executors.newCachedThreadPool()
    private val ticker = Executors.newSingleThreadScheduledExecutor()
    private val active = AtomicInteger()
    private val fgId = if (Incognito.inProcess()) 2 else 1
    @Volatile private var lastStartId = 0
    private lateinit var nm: NotificationManager
    private var wake: PowerManager.WakeLock? = null
    private var wifi: WifiManager.WifiLock? = null

    private val piFlags = PendingIntent.FLAG_UPDATE_CURRENT or
            (if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        StrictMode.setVmPolicy(StrictMode.VmPolicy.Builder().build())
        nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(NotificationChannel(CH, "Downloads", NotificationManager.IMPORTANCE_LOW))
        }
        ticker.scheduleAtFixedRate({
            try {
                for (t in tasks) {
                    if (t.state != STATE_RUNNING) continue
                    val d = t.done.get()
                    t.speed = d - t.last
                    t.last = d
                    notifyTask(t, true)
                }
            } catch (_: Exception) { }
        }, 1, 1, TimeUnit.SECONDS)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        startForeground(fgId, builder().setContentTitle("Bro_wser downloads")
            .setSmallIcon(android.R.drawable.stat_sys_download).build())
        if (intent?.action == ACTION_CANCEL) {
            cancel(intent.getIntExtra("id", -1))
            if (active.get() == 0) stopAll()
            return START_NOT_STICKY
        }
        val url = intent?.getStringExtra("url")
        if (intent == null || url == null) {
            if (active.get() == 0) stopAll()
            return START_NOT_STICKY
        }
        val t = Task(
            ids.incrementAndGet(), url, intent.getStringExtra("name") ?: "download",
            intent.getStringExtra("mime"), intent.getStringExtra("ua") ?: "Mozilla/5.0",
            intent.getStringExtra("cookie"), intent.getStringExtra("referer")
        )
        t.threads = intent.getIntExtra("threads", 8).coerceIn(1, MAX_CONN)
        tasks.add(0, t)
        if (active.getAndIncrement() == 0) acquireLocks()
        pool.execute { run(t) }
        return START_NOT_STICKY
    }

    private fun run(t: Task) {
        var closer: Closeable? = null
        try {
            val probe = open(t.url, t, "bytes=0-")
            val code = probe.responseCode
            if (code !in 200..299) throw IOException("HTTP $code")
            val ranged = code == 206
            val finalUrl = probe.url.toString()
            t.total = if (ranged) {
                probe.getHeaderField("Content-Range")?.substringAfterLast('/')?.toLongOrNull() ?: -1L
            } else {
                probe.getHeaderField("Content-Length")?.toLongOrNull() ?: -1L
            }
            val out = openOut(t)
            closer = out.second
            if (ranged && t.total > 2L * 1024 * 1024) {
                probe.disconnect()
                t.canPause = true
                segmented(t, finalUrl, out.first)
            } else {
                stream(t, probe, out.first)
            }
            if (t.cancelled) throw IOException("cancelled")
            if (t.total > 0 && t.done.get() < t.total) throw IOException("incomplete")
            closer.close()
            closer = null
            finish(t)
            t.state = STATE_DONE
        } catch (e: Exception) {
            try { closer?.close() } catch (_: Exception) { }
            t.uri?.let { u ->
                try {
                    if (u.scheme == "content") contentResolver.delete(u, null, null)
                    else u.path?.let { File(it).delete() }
                } catch (_: Exception) { }
            }
            t.uri = null
            t.state = if (t.cancelled) STATE_CANCELLED else STATE_FAILED
        }
        notifyTask(t, false)
        if (active.decrementAndGet() == 0) stopAll()
    }

    private fun open(url: String, t: Task, range: String?): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000
        c.readTimeout = 20000
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", t.ua)
        c.setRequestProperty("Accept-Encoding", "identity")
        t.cookie?.let { c.setRequestProperty("Cookie", it) }
        t.referer?.let { c.setRequestProperty("Referer", it) }
        range?.let { c.setRequestProperty("Range", it) }
        return c
    }

    private fun writeFully(ch: FileChannel, buf: ByteArray, n: Int, pos: Long) {
        val bb = ByteBuffer.wrap(buf, 0, n)
        var p = pos
        while (bb.hasRemaining()) p += ch.write(bb, p)
    }

    private fun stream(t: Task, c: HttpURLConnection, ch: FileChannel) {
        var pos = 0L
        try {
            c.inputStream.use { ins ->
                val buf = ByteArray(BUF)
                while (!t.cancelled) {
                    val n = ins.read(buf)
                    if (n < 0) break
                    writeFully(ch, buf, n, pos)
                    pos += n
                    t.done.addAndGet(n.toLong())
                }
            }
        } finally {
            c.disconnect()
        }
    }

    private fun segmented(t: Task, url: String, ch: FileChannel) {
        val total = t.total
        val chunk = (total / (t.threads * 4)).coerceIn(1L shl 20, 8L shl 20)
        val q = ConcurrentLinkedQueue<LongArray>()
        var s = 0L
        while (s < total) {
            val e = minOf(s + chunk, total) - 1
            q.add(longArrayOf(s, e))
            s = e + 1
        }
        val n = minOf(t.threads, q.size)
        t.conns = n
        val latch = CountDownLatch(n)
        val failed = AtomicBoolean()
        repeat(n) {
            pool.execute {
                try {
                    while (!t.cancelled && !failed.get()) {
                        val seg = q.poll() ?: break
                        fetch(t, url, ch, seg)
                    }
                } catch (e: Exception) {
                    failed.set(true)
                } finally {
                    latch.countDown()
                }
            }
        }
        latch.await()
        if (failed.get()) throw IOException("segment failed")
    }

    private fun fetch(t: Task, url: String, ch: FileChannel, seg: LongArray) {
        var pos = seg[0]
        val end = seg[1]
        var tries = 0
        while (pos <= end && !t.cancelled) {
            while (t.paused && !t.cancelled) Thread.sleep(200)
            if (t.cancelled) break
            var c: HttpURLConnection? = null
            try {
                c = open(url, t, "bytes=$pos-$end")
                if (c.responseCode != 206) throw IOException("HTTP ${c.responseCode}")
                c.inputStream.use { ins ->
                    val buf = ByteArray(BUF)
                    while (pos <= end && !t.cancelled && !t.paused) {
                        val r = ins.read(buf)
                        if (r < 0) break
                        val w = minOf(r.toLong(), end - pos + 1).toInt()
                        writeFully(ch, buf, w, pos)
                        pos += w
                        t.done.addAndGet(w.toLong())
                    }
                }
            } catch (e: IOException) {
                if (++tries > 8) throw e
                Thread.sleep(500L * tries)
            } finally {
                c?.disconnect()
            }
        }
    }

    private fun openOut(t: Task): Pair<FileChannel, Closeable> {
        if (Build.VERSION.SDK_INT >= 29) {
            val v = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, t.name)
                t.mime?.let { put(MediaStore.MediaColumns.MIME_TYPE, it) }
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v)
                ?: throw IOException("Cannot create file")
            t.uri = uri
            val pfd = contentResolver.openFileDescriptor(uri, "rw") ?: throw IOException("Cannot open file")
            val fos = FileOutputStream(pfd.fileDescriptor)
            return fos.channel to Closeable { fos.close(); pfd.close() }
        }
        @Suppress("DEPRECATION")
        val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        dir.mkdirs()
        val base = t.name.substringBeforeLast('.')
        val ext = t.name.substringAfterLast('.', "")
        var f = File(dir, t.name)
        var i = 1
        while (f.exists()) {
            f = File(dir, if (ext.isEmpty()) "$base ($i)" else "$base ($i).$ext")
            i++
        }
        t.uri = Uri.fromFile(f)
        val raf = RandomAccessFile(f, "rw")
        return raf.channel to Closeable { raf.close() }
    }

    private fun finish(t: Task) {
        val u = t.uri ?: return
        if (Build.VERSION.SDK_INT >= 29) {
            contentResolver.update(u, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } else {
            u.path?.let { MediaScannerConnection.scanFile(this, arrayOf(it), null, null) }
        }
    }

    @Suppress("DEPRECATION")
    private fun builder(): Notification.Builder =
        if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CH) else Notification.Builder(this)

    @Synchronized
    @Suppress("DEPRECATION")
    private fun notifyTask(t: Task, fromTicker: Boolean) {
        if (fromTicker && t.state != STATE_RUNNING) return
        val b = builder().setContentTitle(t.name).setOnlyAlertOnce(true)
        when (t.state) {
            STATE_RUNNING -> {
                val d = t.done.get()
                val pct = if (t.total > 0) (d * 100 / t.total).toInt() else 0
                val size = if (t.total > 0) " / " + fmt(t.total) else ""
                val cancelIntent = Intent(this, javaClass)
                    .setAction(ACTION_CANCEL).putExtra("id", t.id)
                val cancelPi = if (Build.VERSION.SDK_INT >= 26)
                    PendingIntent.getForegroundService(this, t.id, cancelIntent, piFlags)
                else PendingIntent.getService(this, t.id, cancelIntent, piFlags)
                b.setSmallIcon(android.R.drawable.stat_sys_download).setOngoing(true)
                    .setContentText(if (t.paused) "Paused · ${fmt(d)}$size" else "${fmt(t.speed)}/s · ${fmt(d)}$size · ${t.conns}x")
                    .setProgress(100, pct, t.total <= 0)
                    .addAction(0, "Cancel", cancelPi)
            }
            STATE_DONE -> {
                b.setSmallIcon(android.R.drawable.stat_sys_download_done).setAutoCancel(true)
                    .setContentText("Download complete · ${fmt(t.done.get())}")
                openIntent(t)?.let { b.setContentIntent(PendingIntent.getActivity(this, t.id, it, piFlags)) }
            }
            STATE_FAILED -> b.setSmallIcon(android.R.drawable.stat_notify_error).setAutoCancel(true)
                .setContentText("Download failed")
            else -> {
                nm.cancel(t.id)
                return
            }
        }
        nm.notify(t.id, b.build())
    }

    private fun acquireLocks() {
        try {
            wake = (getSystemService(POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "bro:dl").apply {
                    setReferenceCounted(false); acquire(6 * 60 * 60 * 1000L)
                }
            @Suppress("DEPRECATION")
            wifi = (applicationContext.getSystemService(WIFI_SERVICE) as WifiManager)
                .createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "bro:dl").apply {
                    setReferenceCounted(false); acquire()
                }
        } catch (_: Exception) { }
    }

    private fun releaseLocks() {
        try { wake?.release() } catch (_: Exception) { }
        try { wifi?.release() } catch (_: Exception) { }
        wake = null
        wifi = null
    }

    @Suppress("DEPRECATION")
    private fun stopAll() {
        releaseLocks()
        stopForeground(true)
        stopSelf(lastStartId)
    }

    override fun onDestroy() {
        ticker.shutdownNow()
        releaseLocks()
        super.onDestroy()
    }
}

/** Same downloader, but running inside the incognito process so incognito downloads stay in that session. */
class IncognitoDownloadService : DownloadService()
