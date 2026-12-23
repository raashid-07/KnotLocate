package io.github.raashid07.knotlocate

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

data class HistoryEntry(val id: Long, val url: String, val title: String, val time: Long)

/** Pure rules (no Android storage), kept apart so they can be unit tested. */
object HistoryUtil {
    enum class Range(val label: String) {
        HOUR("Last hour"), DAY("Last 24 hours"), WEEK("Last 7 days"), ALL("All time")
    }

    const val MAX_ENTRIES = 3000
    const val DUPLICATE_WINDOW_MS = 30_000L

    fun rangeStart(range: Range, now: Long): Long = when (range) {
        Range.HOUR -> now - 3_600_000L
        Range.DAY -> now - 86_400_000L
        Range.WEEK -> now - 7 * 86_400_000L
        Range.ALL -> 0L
    }

    /** Only real https pages are remembered: never the app's own pages, never incognito, never other schemes. */
    fun shouldRecord(url: String?, incognito: Boolean): Boolean {
        if (incognito || url == null || url.length > 2000) return false
        if (!url.startsWith("https://") || url.startsWith(WEB_BASE)) return false
        val host = url.removePrefix("https://").substringBefore('/').substringBefore('?').substringBefore('#')
        return host.contains('.')
    }

    fun cleanUrl(url: String): String = url.substringBefore('#')

    /** A reload (same address within a short time) updates the last entry instead of adding another. */
    fun isDuplicate(lastUrl: String?, lastTime: Long, url: String, now: Long): Boolean =
        lastUrl != null && lastUrl == url && now - lastTime < DUPLICATE_WINDOW_MS

    fun dayLabel(time: Long, now: Long, zone: TimeZone = TimeZone.getDefault()): String {
        fun startOfDay(t: Long): Long {
            val c = Calendar.getInstance(zone)
            c.timeInMillis = t
            c.set(Calendar.HOUR_OF_DAY, 0)
            c.set(Calendar.MINUTE, 0)
            c.set(Calendar.SECOND, 0)
            c.set(Calendar.MILLISECOND, 0)
            return c.timeInMillis
        }
        val days = Math.round((startOfDay(now) - startOfDay(time)) / 86_400_000.0).toInt()
        if (days <= 0) return "Today"
        if (days == 1) return "Yesterday"
        val c = Calendar.getInstance(zone)
        c.timeInMillis = time
        val sameYear = c.get(Calendar.YEAR) == Calendar.getInstance(zone).apply { timeInMillis = now }.get(Calendar.YEAR)
        val f = java.text.SimpleDateFormat(if (sameYear) "EEE, d MMM" else "EEE, d MMM yyyy", Locale.getDefault())
        f.timeZone = zone
        return f.format(java.util.Date(time))
    }

    fun timeOfDay(time: Long, zone: TimeZone = TimeZone.getDefault()): String {
        val f = java.text.SimpleDateFormat("HH:mm", Locale.getDefault())
        f.timeZone = zone
        return f.format(java.util.Date(time))
    }

    fun hostOf(url: String): String = ShortcutUtil.hostOf(url).ifEmpty { url }
}

private class HistoryDb(context: Context) : SQLiteOpenHelper(context, "history.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE history (id INTEGER PRIMARY KEY AUTOINCREMENT, url TEXT NOT NULL, title TEXT NOT NULL, time INTEGER NOT NULL)")
        db.execSQL("CREATE INDEX history_time ON history(time DESC)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}
}

/** The browsing history, kept on the phone only. */
object History {
    private var db: HistoryDb? = null
    private var prefs: android.content.SharedPreferences? = null

    fun init(context: Context) {
        if (db == null) db = HistoryDb(context.applicationContext)
        if (prefs == null) prefs = context.applicationContext.getSharedPreferences("history", Context.MODE_PRIVATE)
    }

    /** Saving can be turned off completely; nothing is recorded while it is off. */
    var enabled: Boolean
        get() = prefs?.getBoolean("enabled", true) ?: true
        set(value) {
            prefs?.edit()?.putBoolean("enabled", value)?.apply()
        }

    @Synchronized
    fun record(url: String, title: String, now: Long) {
        val d = db?.writableDatabase ?: return
        try {
            val clean = HistoryUtil.cleanUrl(url)
            val cleanTitle = title.trim().take(200)
            d.rawQuery("SELECT id, url, time FROM history ORDER BY time DESC LIMIT 1", null).use { c ->
                if (c.moveToFirst() && HistoryUtil.isDuplicate(c.getString(1), c.getLong(2), clean, now)) {
                    val v = ContentValues().apply {
                        put("time", now)
                        if (cleanTitle.isNotEmpty()) put("title", cleanTitle)
                    }
                    d.update("history", v, "id = ?", arrayOf(c.getLong(0).toString()))
                    return
                }
            }
            val v = ContentValues().apply {
                put("url", clean)
                put("title", cleanTitle)
                put("time", now)
            }
            d.insert("history", null, v)
            d.execSQL("DELETE FROM history WHERE id NOT IN (SELECT id FROM history ORDER BY time DESC LIMIT ${HistoryUtil.MAX_ENTRIES})")
        } catch (_: Exception) {
            // history is a convenience: never let it break browsing
        }
    }

    /** The page title often arrives after the page is recorded: fill it in on the newest entry for that address. */
    @Synchronized
    fun updateTitle(url: String, title: String) {
        val d = db?.writableDatabase ?: return
        val t = title.trim().take(200)
        if (t.isEmpty()) return
        try {
            d.execSQL(
                "UPDATE history SET title = ? WHERE id = (SELECT id FROM history WHERE url = ? ORDER BY time DESC LIMIT 1)",
                arrayOf(t, HistoryUtil.cleanUrl(url)),
            )
        } catch (_: Exception) {
        }
    }

    @Synchronized
    fun list(query: String, limit: Int = 600): List<HistoryEntry> {
        val d = db?.readableDatabase ?: return emptyList()
        val out = ArrayList<HistoryEntry>()
        try {
            val q = query.trim()
            val cursor = if (q.isEmpty()) {
                d.rawQuery("SELECT id, url, title, time FROM history ORDER BY time DESC LIMIT $limit", null)
            } else {
                val like = "%" + q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
                d.rawQuery(
                    "SELECT id, url, title, time FROM history WHERE title LIKE ? ESCAPE '\\' OR url LIKE ? ESCAPE '\\' ORDER BY time DESC LIMIT $limit",
                    arrayOf(like, like),
                )
            }
            cursor.use { c ->
                while (c.moveToNext()) out.add(HistoryEntry(c.getLong(0), c.getString(1), c.getString(2), c.getLong(3)))
            }
        } catch (_: Exception) {
        }
        return out
    }

    @Synchronized
    fun delete(id: Long) {
        try {
            db?.writableDatabase?.delete("history", "id = ?", arrayOf(id.toString()))
        } catch (_: Exception) {
        }
    }

    /** Removes everything newer than [since] (0 = everything). Returns how many entries went. */
    @Synchronized
    fun clear(since: Long): Int = try {
        db?.writableDatabase?.delete("history", "time >= ?", arrayOf(since.toString())) ?: 0
    } catch (_: Exception) {
        0
    }

    @Synchronized
    fun count(since: Long = 0): Int = try {
        db?.readableDatabase?.rawQuery("SELECT COUNT(*) FROM history WHERE time >= ?", arrayOf(since.toString()))?.use { c ->
            if (c.moveToFirst()) c.getInt(0) else 0
        } ?: 0
    } catch (_: Exception) {
        0
    }
}
