package io.github.raashid07.knotlocate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadUtilTest {
    @Test
    fun fileNamesCannotEscapeTheDownloadsFolder() {
        assertEquals("passwd", DownloadUtil.sanitizeFileName("../../etc/passwd"))
        assertEquals("y.apk", DownloadUtil.sanitizeFileName("C:\\x\\y.apk"))
        assertEquals("hidden", DownloadUtil.sanitizeFileName(".hidden"))
        assertEquals("a_b_.png", DownloadUtil.sanitizeFileName("a:b?.png"))
    }

    @Test
    fun emptyOrHugeNamesAreHandled() {
        assertEquals("download", DownloadUtil.sanitizeFileName(null))
        assertEquals("download", DownloadUtil.sanitizeFileName("   "))
        assertEquals("download", DownloadUtil.sanitizeFileName("..."))
        assertTrue(DownloadUtil.sanitizeFileName("a".repeat(500)).length <= 120)
    }

    @Test
    fun splitsBase64DataUrls() {
        val d = DownloadUtil.splitDataUrl("data:image/PNG;base64,AAAA")!!
        assertEquals("image/png", d.mime)
        assertTrue(d.base64)
        assertEquals("AAAA", d.payload)
    }

    @Test
    fun splitsPlainDataUrlsAndDefaultsTheType() {
        val d = DownloadUtil.splitDataUrl("data:,hello%20world")!!
        assertEquals("text/plain", d.mime)
        assertFalse(d.base64)
        assertEquals("hello%20world", d.payload)
        assertEquals("text/csv", DownloadUtil.splitDataUrl("data:text/csv;charset=utf-8,a,b")!!.mime)
    }

    @Test
    fun rejectsThingsThatAreNotDataUrls() {
        assertNull(DownloadUtil.splitDataUrl("https://example.com/a.png"))
        assertNull(DownloadUtil.splitDataUrl("data:no-comma-here"))
    }
}
