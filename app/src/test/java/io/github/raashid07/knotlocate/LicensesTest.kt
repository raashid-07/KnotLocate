package io.github.raashid07.knotlocate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LicensesTest {
    private val assets = File("src/main/assets/licenses")

    @Test
    fun theNoticesInTheAppMatchTheOnesInTheRepository() {
        assertEquals(File("../THIRD_PARTY_LICENSES.md").readText(), File(assets, "THIRD_PARTY_LICENSES.md").readText())
        assertEquals(File("../LICENSE").readText(), File(assets, "GPL-3.0.txt").readText())
    }

    @Test
    fun everyFileTheScreenShowsIsBundled() {
        for (name in LicensesActivity.FILES) assertTrue(name, File(assets, name).length() > 0)
    }

    @Test
    fun markdownMarkersAreNotShown() {
        assertEquals("Title\nsee LICENSE here\ncode", LicensesActivity.plain("## Title\nsee [LICENSE](LICENSE) here\n```\ncode\n```\n"))
    }
}
