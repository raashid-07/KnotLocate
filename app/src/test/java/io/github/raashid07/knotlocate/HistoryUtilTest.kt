package io.github.raashid07.knotlocate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class HistoryUtilTest {
    private val utc = TimeZone.getTimeZone("UTC")

    private fun at(year: Int, month: Int, day: Int, hour: Int = 12): Long {
        val c = Calendar.getInstance(utc)
        c.clear()
        c.set(year, month, day, hour, 0, 0)
        return c.timeInMillis
    }

    @Test
    fun onlyRealHttpsPagesAreRecorded() {
        assertTrue(HistoryUtil.shouldRecord("https://en.wikipedia.org/wiki/Srinagar", incognito = false))
        assertFalse("incognito is never recorded", HistoryUtil.shouldRecord("https://example.com/", incognito = true))
        assertFalse(HistoryUtil.shouldRecord("http://example.com/", incognito = false))
        assertFalse(HistoryUtil.shouldRecord("javascript:alert(1)", incognito = false))
        assertFalse(HistoryUtil.shouldRecord("data:text/html,x", incognito = false))
        assertFalse(HistoryUtil.shouldRecord(WEB_BASE + "home.html", incognito = false))
        assertFalse(HistoryUtil.shouldRecord("https://localhost/", incognito = false))
        assertFalse(HistoryUtil.shouldRecord(null, incognito = false))
        assertFalse(HistoryUtil.shouldRecord("https://example.com/" + "a".repeat(2100), incognito = false))
    }

    @Test
    fun fragmentsAreDroppedFromSavedAddresses() {
        assertEquals("https://a.com/x", HistoryUtil.cleanUrl("https://a.com/x#section"))
    }

    @Test
    fun aQuickReloadIsNotAnotherEntry() {
        assertTrue(HistoryUtil.isDuplicate("https://a.com/", 1000, "https://a.com/", 1000 + 10_000))
        assertFalse(HistoryUtil.isDuplicate("https://a.com/", 1000, "https://a.com/", 1000 + 31_000))
        assertFalse(HistoryUtil.isDuplicate("https://a.com/", 1000, "https://b.com/", 1000 + 1_000))
        assertFalse(HistoryUtil.isDuplicate(null, 0, "https://a.com/", 5))
    }

    @Test
    fun timeRangesStartAtTheRightMoment() {
        val now = 10_000_000_000L
        assertEquals(now - 3_600_000L, HistoryUtil.rangeStart(HistoryUtil.Range.HOUR, now))
        assertEquals(now - 86_400_000L, HistoryUtil.rangeStart(HistoryUtil.Range.DAY, now))
        assertEquals(now - 7 * 86_400_000L, HistoryUtil.rangeStart(HistoryUtil.Range.WEEK, now))
        assertEquals(0L, HistoryUtil.rangeStart(HistoryUtil.Range.ALL, now))
    }

    @Test
    fun daysAreLabelledLikeAPhone() {
        val now = at(2026, Calendar.NOVEMBER, 16, 15)
        assertEquals("Today", HistoryUtil.dayLabel(at(2026, Calendar.NOVEMBER, 16, 1), now, utc))
        assertEquals("Today", HistoryUtil.dayLabel(now, now, utc))
        assertEquals("Yesterday", HistoryUtil.dayLabel(at(2026, Calendar.NOVEMBER, 15, 23), now, utc))
        val older = HistoryUtil.dayLabel(at(2026, Calendar.NOVEMBER, 10), now, utc)
        assertTrue(older, older.contains("10") && older.contains("Nov"))
        assertFalse("same year: no year shown", older.contains("2026"))
        assertTrue(HistoryUtil.dayLabel(at(2025, Calendar.MARCH, 3), now, utc).contains("2025"))
    }

    @Test
    fun theOldestDayBoundaryIsCrossedAtMidnight() {
        val now = at(2026, Calendar.NOVEMBER, 16, 0) + 60_000 // 00:01
        assertEquals("Yesterday", HistoryUtil.dayLabel(at(2026, Calendar.NOVEMBER, 15, 23) + 59 * 60_000, now, utc))
    }
}
