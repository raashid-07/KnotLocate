package io.github.raashid07.knotlocate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class BundledPagesTest {
    private val web = File("src/main/assets/web")

    @Test
    fun noThirdPartySearchServiceOrKeyIsBundled() {
        assertTrue("assets not found", web.isDirectory)
        val found = web.walk().filter { it.isFile && it.extension in setOf("js", "html", "css") }
            .filter { f -> f.readText().let { "openrouteservice" in it || "geocoderKey" in it } }
            .map { it.name }.toList()
        assertEquals(emptyList<String>(), found)
    }

    @Test
    fun theInjectedScriptRefusesEmbeddedFrames() {
        val script = File("src/main/assets/inject/geolocation.js").readText()
        assertTrue("var use = frame ? refused : methods;" in script)
    }
}
