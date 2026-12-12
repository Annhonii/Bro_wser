package com.annhonii.browser

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.util.concurrent.Executors

/** Browsing history of one profile (its own SQLite file). Never used in incognito. */
class History(ctx: Context, name: String) : SQLiteOpenHelper(ctx.applicationContext, "history_$name.db", null, 1) {

    class Entry(val url: String, val title: String, val ts: Long)

    private val io = Executors.newSingleThreadExecutor { r -> Thread(r).apply { isDaemon = true } }
    private var inserts = 0

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE h (url TEXT PRIMARY KEY, title TEXT NOT NULL, ts INTEGER NOT NULL)")
        db.execSQL("CREATE INDEX h_ts ON h(ts)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}

    /** Records a visit (or refreshes the time / title of a known page). */
    fun add(url: String, title: String?) {
        val t = (title ?: "").trim()
        val now = System.currentTimeMillis()
        io.execute {
            try {
                val db = writableDatabase
                val cv = ContentValues().apply {
                    put("ts", now)
                    if (t.isNotEmpty()) put("title", t)
                }
                if (db.update("h", cv, "url=?", arrayOf(url)) == 0) {
                    cv.put("url", url)
                    if (t.isEmpty()) cv.put("title", "")
                    db.insert("h", null, cv)
                    if (++inserts % 100 == 0) {
                        db.execSQL("DELETE FROM h WHERE url NOT IN (SELECT url FROM h ORDER BY ts DESC LIMIT 5000)")
                    }
                }
            } catch (_: Exception) { }
        }
    }

    /** Newest first, only entries older than [before]; [query] filters title and address. */
    fun list(query: String, limit: Int, before: Long): List<Entry> {
        val out = ArrayList<Entry>()
        try {
            val sel = StringBuilder("ts < ?")
            val args = ArrayList<String>()
            args.add(before.toString())
            val q = query.trim()
            if (q.isNotEmpty()) {
                sel.append(" AND (title LIKE ? ESCAPE '\\' OR url LIKE ? ESCAPE '\\')")
                val like = "%" + q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
                args.add(like)
                args.add(like)
            }
            readableDatabase.query(
                "h", arrayOf("url", "title", "ts"), sel.toString(), args.toTypedArray(),
                null, null, "ts DESC", limit.toString()
            ).use { c ->
                while (c.moveToNext()) out.add(Entry(c.getString(0), c.getString(1), c.getLong(2)))
            }
        } catch (_: Exception) { }
        return out
    }

    fun delete(url: String) {
        try { writableDatabase.delete("h", "url=?", arrayOf(url)) } catch (_: Exception) { }
    }

    fun deleteMany(urls: List<String>) {
        try {
            val db = writableDatabase
            db.beginTransaction()
            try {
                for (u in urls) db.delete("h", "url=?", arrayOf(u))
                db.setTransactionSuccessful()
            } finally { db.endTransaction() }
        } catch (_: Exception) { }
    }

    /** Removes everything visited at or after [since] (0 = all history). */
    fun clear(since: Long) {
        try { writableDatabase.delete("h", "ts>=?", arrayOf(since.toString())) } catch (_: Exception) { }
    }
}
