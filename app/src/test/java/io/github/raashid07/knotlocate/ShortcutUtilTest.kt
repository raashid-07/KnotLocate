package io.github.raashid07.knotlocate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortcutUtilTest {
    @Test
    fun plainDomainsBecomeHttpsAddresses() {
        assertEquals("https://example.com", ShortcutUtil.normalizeUrl("example.com"))
        assertEquals("https://www.example.com/a?b=1", ShortcutUtil.normalizeUrl("  www.example.com/a?b=1 "))
        assertEquals("https://example.com:8443/x", ShortcutUtil.normalizeUrl("example.com:8443/x"))
    }

    @Test
    fun httpIsUpgradedAndHttpsIsKept() {
        assertEquals("https://example.com/", ShortcutUtil.normalizeUrl("http://example.com/"))
        assertEquals("https://example.com/", ShortcutUtil.normalizeUrl("HTTPS://example.com/"))
    }

    @Test
    fun anythingThatIsNotAWebAddressIsRefused() {
        for (bad in listOf(
            "javascript:alert(1)",
            "javascript:window.location=1",
            "data:text/html,<b>x</b>",
            "file:///etc/hosts",
            "intent://scan/#Intent;scheme=zxing;end",
            "content://media/x",
            "ftp://example.com/file",
            "market://details?id=x",
            "localhost",
            "not a url",
            "",
            "   ",
            "https://user:pass@example.com/",
            "https:///nohost",
        )) {
            assertNull("should be refused: $bad", ShortcutUtil.normalizeUrl(bad))
        }
        assertNull(ShortcutUtil.normalizeUrl(null))
        assertNull(ShortcutUtil.normalizeUrl("https://example.com/" + "a".repeat(2100)))
    }

    @Test
    fun titlesAreDerivedAndCleaned() {
        assertEquals("Wikipedia", ShortcutUtil.defaultTitle("https://en.wikipedia.org/wiki/Srinagar"))
        assertEquals("Bbc", ShortcutUtil.defaultTitle("https://www.bbc.co.uk/news"))
        assertEquals("Example", ShortcutUtil.defaultTitle("https://example.com"))
        assertEquals("Mail", ShortcutUtil.cleanTitle("   Mail    \n box  ".replace("box", "").trim(), "https://x.com"))
        assertEquals("Example", ShortcutUtil.cleanTitle("   ", "https://example.com"))
        assertTrue(ShortcutUtil.cleanTitle("x".repeat(100), "https://example.com").length <= ShortcutUtil.MAX_TITLE)
    }

    @Test
    fun savedListsRoundTripAndDropBrokenEntries() {
        val list = listOf(Shortcut("A", "https://a.com"), Shortcut("B", "https://b.org/x"))
        assertEquals(list, ShortcutUtil.decode(ShortcutUtil.encode(list)))

        val tampered = """[{"t":"Evil","u":"javascript:alert(1)"},{"t":"Ok","u":"https://ok.com"},{"u":"nonsense"},"str",null]"""
        assertEquals(listOf(Shortcut("Ok", "https://ok.com")), ShortcutUtil.decode(tampered))
        assertEquals(emptyList<Shortcut>(), ShortcutUtil.decode("not json"))
        assertEquals(emptyList<Shortcut>(), ShortcutUtil.decode(null))
    }

    @Test
    fun theListIsCapped() {
        val many = (1..60).map { Shortcut("S$it", "https://site$it.com") }
        assertEquals(ShortcutUtil.MAX, ShortcutUtil.decode(ShortcutUtil.encode(many)).size)
    }

    @Test
    fun sameSiteIgnoresCaseAndTrailingSlash() {
        assertTrue(ShortcutUtil.sameSite("https://Example.com/", "https://example.com"))
        assertNotNull(ShortcutUtil.normalizeUrl("example.com"))
    }
}
