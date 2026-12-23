package io.github.raashid07.knotlocate

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.FileProvider
import java.io.File

/** Gives a website copies of the chosen photos without their location. Other files are passed on as they are. */
object UploadCleaner {
    private const val MAX_PHOTO = 100L * 1024 * 1024

    const val INCOGNITO_PREFIX = "incognito-"

    /** Removes the copies made for incognito tabs; [captures] is the cache folder they are kept in. */
    fun deleteIncognitoCopies(captures: File) {
        captures.listFiles()?.filter { it.name.startsWith(INCOGNITO_PREFIX) }?.forEach { it.deleteRecursively() }
    }

    /** Returns the files the page may have, and how many photos were held back because they could not be cleaned. */
    fun clean(context: Context, chosen: Array<Uri>, incognito: Boolean): Pair<Array<Uri>, Int> {
        val out = ArrayList<Uri>()
        var held = 0
        for ((index, uri) in chosen.withIndex()) {
            try {
                out.add(cleanOne(context, uri, if (incognito) "$INCOGNITO_PREFIX$index" else "$index"))
            } catch (_: Throwable) { // includes running out of memory: never fall back to the original
                held++
            }
        }
        return out.toTypedArray() to held
    }

    private fun cleanOne(context: Context, uri: Uri, tag: String): Uri {
        val resolver = context.contentResolver
        val head = ByteArray(16)
        val read = resolver.openInputStream(uri)!!.use { it.read(head) }
        val saysImage = resolver.getType(uri)?.startsWith("image/") == true
        if (!saysImage && !PhotoLocation.looksLikePhoto(head.copyOf(read.coerceAtLeast(0)))) return uri

        val bytes = resolver.openInputStream(uri)!!.use { input ->
            val buffer = java.io.ByteArrayOutputStream()
            val chunk = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(chunk)
                if (n < 0) break
                require(buffer.size() + n <= MAX_PHOTO) { "photo too large" }
                buffer.write(chunk, 0, n)
            }
            buffer.toByteArray()
        }
        PhotoLocation.scrub(bytes)

        val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
        // Under "captures": the one folder the FileProvider may share, emptied at every start.
        val folder = (if (tag.startsWith(INCOGNITO_PREFIX)) INCOGNITO_PREFIX else "") + "clean-${System.nanoTime()}-${tag.removePrefix(INCOGNITO_PREFIX)}"
        val dir = File(context.cacheDir, "captures/$folder").apply { mkdirs() }
        val file = File(dir, DownloadUtil.sanitizeFileName(name ?: "photo.jpg"))
        file.writeBytes(bytes)
        return FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    }
}
