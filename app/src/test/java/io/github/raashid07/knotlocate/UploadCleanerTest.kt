package io.github.raashid07.knotlocate

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class UploadCleanerTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun onlyIncognitoCopiesAreDeleted() {
        val captures = temp.newFolder("captures")
        val private = File(captures, "incognito-clean-1-0").apply { mkdirs() }
        File(private, "a.jpg").writeText("x")
        val normal = File(captures, "clean-2-0").apply { mkdirs() }

        UploadCleaner.deleteIncognitoCopies(captures)

        assertFalse(private.exists())
        assertTrue(normal.exists())
    }
}
