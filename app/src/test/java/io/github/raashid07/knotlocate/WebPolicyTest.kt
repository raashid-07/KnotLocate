package io.github.raashid07.knotlocate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebPolicyTest {
    private val page = "https://shop.example/cart?x=1"

    @Test
    fun onlyThePageItselfMayAskForTheLocation() {
        assertEquals("shop.example", WebPolicy.requester("https://shop.example", true))
        assertNull(WebPolicy.requester("https://shop.example", false)) // its own frame
        assertNull(WebPolicy.requester("https://ads.example", false))
        assertNull(WebPolicy.requester("null", true))
        assertNull(WebPolicy.requester("", true))
    }

    @Test
    fun onlyTheAppCanMakeAStartPage() {
        assertFalse(WebPolicy.isForgedStartPage("/assets/web/home.html", "secret", "secret"))
        assertTrue(WebPolicy.isForgedStartPage("/assets/web/home.html", null, "secret"))
        assertTrue(WebPolicy.isForgedStartPage("/assets/web/home.html/", "guess", "secret"))
        assertTrue(WebPolicy.isForgedStartPage("/assets/web%2Fhome.html".replace("%2F", "/"), null, "secret"))
        assertFalse(WebPolicy.isForgedStartPage("/assets/web/incognito.html", null, "secret"))
    }

    @Test
    fun theShownNameDropsTheUserPartTrick() {
        assertEquals("evil.example", WebPolicy.shownHost("google.com@evil.example"))
        assertEquals("example.com", WebPolicy.shownHost("www.example.com"))
    }

    @Test
    fun incomingLinksAreUpgradedAndTheAppsOwnAddressIsRefused() {
        assertEquals("https://a.example/x", WebPolicy.incomingUrl("http", "a.example", "http://a.example/x", "own.host"))
        assertEquals("https://a.example/x", WebPolicy.incomingUrl("https", "a.example", "https://a.example/x", "own.host"))
        assertNull(WebPolicy.incomingUrl("https", "own.host", "https://own.host/assets/web/home.html", "own.host"))
        assertNull(WebPolicy.incomingUrl("file", "a.example", "file://a.example/x", "own.host"))
    }

    @Test
    fun aFrameCannotMoveTheWholeTab() {
        assertEquals(WebPolicy.Navigation.UPGRADE, WebPolicy.navigation("http", isMainFrame = true))
        assertEquals(WebPolicy.Navigation.BLOCK, WebPolicy.navigation("http", isMainFrame = false))
        assertEquals(WebPolicy.Navigation.LOAD, WebPolicy.navigation("https", isMainFrame = false))
        assertEquals(WebPolicy.Navigation.BLOCK, WebPolicy.navigation("intent", isMainFrame = true))
    }

    @Test
    fun onlyThePageItselfCountsForACertificateError() {
        val page = listOf("https://shop.example/a#top", "https://shop.example/a")
        assertTrue(WebPolicy.isPageItself("https://shop.example/a", page))
        assertFalse(WebPolicy.isPageItself("https://ads.example/pixel.gif", page))
        assertFalse(WebPolicy.isPageItself(null, page))
        assertFalse(WebPolicy.isPageItself("", listOf("", null)))
    }

    @Test
    fun anAddressCannotBreakOutOfTheErrorPageLink() {
        assertEquals("a&quot; onclick=&#39;x&#39; &lt;b&gt;&amp;", WebPolicy.escapeHtml("a\" onclick='x' <b>&"))
    }
}
