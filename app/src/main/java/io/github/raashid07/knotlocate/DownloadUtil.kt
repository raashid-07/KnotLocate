package io.github.raashid07.knotlocate

/** Pure helpers for saving files a page offers, kept free of Android types so they can be unit tested. */
object DownloadUtil {
    private val UNSAFE = Regex("[\\u0000-\\u001f\"*:<>?|]")

    /** A file name that is safe to create: no folders, no special characters, never empty, never hidden. */
    fun sanitizeFileName(raw: String?): String {
        var name = (raw ?: "").substringAfterLast('/').substringAfterLast('\\')
        name = UNSAFE.replace(name, "_").trim().trimStart('.')
        if (name.length > 120) name = name.take(120)
        return name.ifEmpty { "download" }
    }

    data class DataUrl(val mime: String, val base64: Boolean, val payload: String)

    /** Splits `data:[<mime>][;base64],<payload>`. Returns null if it is not a data URL. */
    fun splitDataUrl(url: String): DataUrl? {
        if (!url.startsWith("data:", ignoreCase = true)) return null
        val comma = url.indexOf(',')
        if (comma < 0) return null
        val meta = url.substring(5, comma)
        val base64 = meta.endsWith(";base64", ignoreCase = true)
        val mime = (if (base64) meta.dropLast(7) else meta).substringBefore(';').trim().lowercase()
        return DataUrl(mime.ifEmpty { "text/plain" }, base64, url.substring(comma + 1))
    }
}
