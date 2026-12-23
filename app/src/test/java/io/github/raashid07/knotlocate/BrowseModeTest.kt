package io.github.raashid07.knotlocate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BrowseModeTest {
    private val phone =
        "Mozilla/5.0 (Linux; Android 14; Pixel 8a Build/AP2A.240805.005; wv) AppleWebKit/537.36 (KHTML, like Gecko) " +
            "Version/4.0 Chrome/159.0.8154.4 Mobile Safari/537.36"

    @Test
    fun desktopIdentityLooksLikeChromeOnLinux() {
        assertEquals(
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/159.0.8154.4 Safari/537.36",
            BrowseMode.desktopUserAgent(phone),
        )
    }

    @Test
    fun desktopIdentityKeepsTheChromeVersionAndDropsAllPhoneMarkers() {
        val ua = BrowseMode.desktopUserAgent(phone)
        assertTrue(ua.contains("Chrome/159.0.8154.4"))
        assertFalse(ua.contains("Android"))
        assertFalse(ua.contains("Mobile"))
        assertFalse(ua.contains("wv"))
        assertFalse(ua.contains("Pixel"))
    }

    @Test
    fun anIdentityWithoutPhoneMarkersIsLeftAlone() {
        val desktop = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/150.0.0.0 Safari/537.36"
        assertEquals(desktop, BrowseMode.desktopUserAgent(desktop))
    }

    @Test
    fun textSizesSnapToTheNearestStep() {
        assertEquals(100, BrowseMode.normalizeTextSize(100))
        assertEquals(115, BrowseMode.normalizeTextSize(112))
        assertEquals(150, BrowseMode.normalizeTextSize(500))
        assertEquals(85, BrowseMode.normalizeTextSize(0))
        assertEquals(85, BrowseMode.normalizeTextSize(-40))
    }

    @Test
    fun everyStepHasAReadableName() {
        assertEquals(listOf("Small", "Default", "Large", "Larger", "Largest"), BrowseMode.TEXT_SIZES.map { BrowseMode.textSizeName(it) })
        assertEquals("120%", BrowseMode.textSizeName(120))
    }

    @Test
    fun theDesktopScriptSkipsTheAppsOwnPagesAndSubframes() {
        val script = BrowseMode.desktopScript("appassets.androidplatform.net")
        assertTrue(script.contains("location.hostname === 'appassets.androidplatform.net'"))
        assertTrue(script.contains("window.top !== window"))
        assertTrue(script.contains("width=${BrowseMode.DESKTOP_VIEWPORT_WIDTH}"))
        assertFalse(script.contains("$"))
    }

    @Test
    fun theDesktopScriptPresentsAComputerScreenAndNoTouchOrOrientation() {
        val script = BrowseMode.desktopScript("appassets.androidplatform.net")
        assertTrue(script.contains("def(Screen.prototype, 'width', sw)"))
        assertTrue(script.contains("'orientation'"))
        assertTrue(script.contains("'ontouchstart'"))
        assertTrue(script.contains("def(Navigator.prototype, 'maxTouchPoints', 0)"))
    }

    @Test
    fun theZoomOutUsesTheRealScreenWidthReadBeforeItIsChanged() {
        val script = BrowseMode.desktopScript("appassets.androidplatform.net")
        assertTrue(script.indexOf("var realW = screen.width") in 0 until script.indexOf("def(Screen.prototype"))
        assertTrue(script.contains("Math.min(1, realW /"))
    }

    @Test
    fun theViewportTagIsWatchedForTheWholeLifeOfThePage() {
        val script = BrowseMode.desktopScript("appassets.androidplatform.net")
        assertFalse(script.contains("disconnect()") && script.contains("setTimeout(function () { mo.disconnect()"))
        assertTrue(script.contains("mo.observe(document.head"))
    }

    @Test
    fun theDesktopLayoutIs1280Wide() {
        assertEquals(1280, BrowseMode.DESKTOP_VIEWPORT_WIDTH)
    }

    @Test
    fun theCameraRequestIsAskedAsFourByThreeOnlyWhenThePhoneIsUpright() {
        val script = BrowseMode.desktopScript("appassets.androidplatform.net")
        assertTrue(script.contains("devices.getUserMedia = function"))
        assertTrue(script.contains("realScreenH.call(screen) > realScreenW.call(screen)"))
        assertTrue(script.contains("shortSide * 4 / 3"))
    }

    @Test
    fun theRealScreenSizeIsReadBeforeTheFakeOneReplacesIt() {
        val script = BrowseMode.desktopScript("appassets.androidplatform.net")
        val readReal = script.indexOf("var realScreenW = Object.getOwnPropertyDescriptor(Screen.prototype, 'width').get")
        val fake = script.indexOf("def(Screen.prototype, 'width', sw)")
        assertTrue(readReal in 0 until fake)
    }

    @Test
    fun theCameraFixRunsBeforeTheSubframeAndAppPageExit() {
        val script = BrowseMode.desktopScript("appassets.androidplatform.net")
        assertTrue(script.indexOf("devices.getUserMedia = function") < script.indexOf("window.top !== window"))
    }
}
