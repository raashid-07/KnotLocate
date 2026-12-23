package io.github.raashid07.knotlocate

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ManifestTest {
    @Test
    fun otherAppsCannotPlaceScreensIntoThisAppsTask() {
        val application = File("src/main/AndroidManifest.xml").readText().substringAfter("<application").substringBefore(">")
        assertTrue("android:taskAffinity=\"\"" in application)
    }
}
