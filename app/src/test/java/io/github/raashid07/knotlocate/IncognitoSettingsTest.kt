package io.github.raashid07.knotlocate

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Test

class IncognitoSettingsTest {
    private val saved = JSONObject("""{"defaultLevel":"medium","domainLevel":{"kept.example":"high"}}""")

    @Before
    fun reset() = IncognitoSettings.clear()

    @Test
    fun anIncognitoChoiceAppliesThereButIsNeverPutInTheSavedSettings() {
        val before = saved.toString()
        IncognitoSettings.setLevel("secret.example", "real")
        IncognitoSettings.setLevel("kept.example", "medium")
        val view = IncognitoSettings.view(saved)
        assertEquals("real", Protector.levelFor(view, "secret.example"))
        assertEquals("medium", Protector.levelFor(view, "kept.example"))
        assertEquals(before, saved.toString())
    }

    @Test
    fun clearingForgetsIncognitoChoicesAndKeepsNormalOnes() {
        IncognitoSettings.setLevel("secret.example", "real")
        IncognitoSettings.clear()
        val view = IncognitoSettings.view(saved)
        assertEquals("medium", Protector.levelFor(view, "secret.example"))
        assertEquals("high", Protector.levelFor(view, "kept.example"))
    }

    @Test
    fun incognitoHasItsOwnBlurredPositionAndSavesNothing() {
        val settings = JSONObject(
            """{"paused":false,"defaultLevel":"medium","domainLevel":{},"epsilon":2,"updateAccuracy":true,
               "levels":{"medium":{"radius":500,"cacheTime":30}},"cachedPos":{}}""",
        )
        val real = Protector.Real(10.0, 20.0, 5.0, null, null, null, null, 1L)
        fun latitude(p: JSONObject) = p.getJSONObject("coords").getDouble("latitude")

        val normal = latitude(Protector.protect(settings, "site.example", real, 1_000))
        val before = settings.toString()
        val private = latitude(IncognitoSettings.protect(settings, "site.example", real, 2_000))

        assertNotEquals(normal, private, 0.0)
        assertEquals(private, latitude(IncognitoSettings.protect(settings, "site.example", real, 3_000)), 0.0) // cached
        assertEquals(before, settings.toString())
        IncognitoSettings.clear()
        assertNotEquals(private, latitude(IncognitoSettings.protect(settings, "site.example", real, 4_000)), 0.0)
    }
}
