package io.github.raashid07.knotlocate

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** A tile on the start page. */
data class Shortcut(val title: String, val url: String)

/** Pure helpers (no Android types) so the rules can be unit tested. */
object ShortcutUtil {
    const val MAX = 24
    const val MAX_TITLE = 24

    /**
     * Turns what a person typed into a safe https address, or null if it is not a web address.
     * Plain http is upgraded; javascript:, data:, intent:, file: and anything else is refused.
     */
    fun normalizeUrl(input: String?): String? {
        var t = (input ?: "").trim()
        if (t.isEmpty() || t.length > 2000 || t.any { it.isWhitespace() }) return null
        if (t.startsWith("http://", ignoreCase = true)) {
            t = "https://" + t.substring(7)
        } else if (t.startsWith("https://", ignoreCase = true)) {
            t = "https://" + t.substring(8)
        } else {
            // "example.com" and "example.com:8080/x" are fine; "javascript:alert(1)" and "data:..." are not
            val beforePath = t.substringBefore('/')
            if (t.contains("://") || (beforePath.contains(':') && !beforePath.substringAfter(':').all { it.isDigit() })) return null
            t = "https://$t"
        }
        return try {
            val uri = java.net.URI(t)
            val host = uri.host
            if (uri.scheme != "https" || host.isNullOrEmpty() || !host.contains('.') || uri.userInfo != null) null else t
        } catch (_: Exception) {
            null
        }
    }

    fun hostOf(url: String): String = try {
        java.net.URI(url).host?.removePrefix("www.") ?: ""
    } catch (_: Exception) {
        ""
    }

    /** "en.wikipedia.org" -> "Wikipedia", "bbc.co.uk" -> "Bbc". */
    fun defaultTitle(url: String): String {
        val parts = hostOf(url).split('.').filter { it.isNotEmpty() }
        if (parts.isEmpty()) return "Site"
        var label = if (parts.size >= 2) parts[parts.size - 2] else parts[0]
        if (label.length <= 3 && parts.size >= 3) label = parts[parts.size - 3]
        return label.replaceFirstChar { it.uppercase() }
    }

    fun cleanTitle(raw: String?, url: String): String {
        val t = (raw ?: "").replace(Regex("\\s+"), " ").trim().take(MAX_TITLE).trim()
        return t.ifEmpty { defaultTitle(url) }
    }

    fun encode(list: List<Shortcut>): String {
        val arr = JSONArray()
        for (s in list) arr.put(JSONObject().put("t", s.title).put("u", s.url))
        return arr.toString()
    }

    /** Reads a saved list, silently dropping anything that is no longer a valid shortcut. */
    fun decode(json: String?): List<Shortcut> {
        if (json.isNullOrEmpty()) return emptyList()
        return try {
            val arr = JSONArray(json)
            val out = ArrayList<Shortcut>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val url = normalizeUrl(o.optString("u")) ?: continue
                out.add(Shortcut(cleanTitle(o.optString("t"), url), url))
                if (out.size >= MAX) break
            }
            out
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun sameSite(a: String, b: String): Boolean = a.trimEnd('/').equals(b.trimEnd('/'), ignoreCase = true)
}

/** The user's start-page shortcuts, kept on the phone. */
object Shortcuts {
    enum class Result { OK, DUPLICATE, FULL, INVALID }

    val DEFAULTS = listOf(
        Shortcut("Google", "https://www.google.com/"),
        Shortcut("Maps", "https://www.google.com/maps"),
        Shortcut("YouTube", "https://www.youtube.com/"),
        Shortcut("Gmail", "https://mail.google.com/"),
        Shortcut("Wikipedia", "https://www.wikipedia.org/"),
        Shortcut("Amazon", "https://www.amazon.com/"),
        Shortcut("Translate", "https://translate.google.com/"),
        Shortcut("News", "https://news.google.com/"),
    )

    private var appContext: Context? = null

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    private fun prefs() = appContext!!.getSharedPreferences("shortcuts", Context.MODE_PRIVATE)

    @Synchronized
    fun all(): List<Shortcut> {
        val raw = prefs().getString("list", null) ?: return DEFAULTS
        return ShortcutUtil.decode(raw)
    }

    @Synchronized
    private fun save(list: List<Shortcut>) {
        prefs().edit().putString("list", ShortcutUtil.encode(list)).apply()
    }

    @Synchronized
    fun add(title: String?, address: String?): Result {
        val url = ShortcutUtil.normalizeUrl(address) ?: return Result.INVALID
        val list = all().toMutableList()
        if (list.size >= ShortcutUtil.MAX) return Result.FULL
        if (list.any { ShortcutUtil.sameSite(it.url, url) }) return Result.DUPLICATE
        list.add(Shortcut(ShortcutUtil.cleanTitle(title, url), url))
        save(list)
        return Result.OK
    }

    @Synchronized
    fun update(index: Int, title: String?, address: String?): Result {
        val url = ShortcutUtil.normalizeUrl(address) ?: return Result.INVALID
        val list = all().toMutableList()
        if (index !in list.indices) return Result.INVALID
        if (list.withIndex().any { (i, s) -> i != index && ShortcutUtil.sameSite(s.url, url) }) return Result.DUPLICATE
        list[index] = Shortcut(ShortcutUtil.cleanTitle(title, url), url)
        save(list)
        return Result.OK
    }

    @Synchronized
    fun remove(index: Int): Shortcut? {
        val list = all().toMutableList()
        if (index !in list.indices) return null
        val gone = list.removeAt(index)
        save(list)
        return gone
    }

    @Synchronized
    fun removeUrl(url: String) {
        save(all().filterNot { ShortcutUtil.sameSite(it.url, url) })
    }

    fun contains(url: String): Boolean = all().any { ShortcutUtil.sameSite(it.url, url) }

    @Synchronized
    fun reset() {
        prefs().edit().remove("list").apply()
    }

    /** What the start page receives in its address. */
    fun forPage(): String = ShortcutUtil.encode(all())
}
