package io.github.raashid07.knotlocate

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class ProtectorTest {
    private fun settings(): JSONObject = JSONObject(LGStore.DEFAULT_JSON)

    private val paris = Protector.Real(48.8566, 2.3522, 20.0, 35.0, 5.0, 90.0, 1.5, 1000L)

    // Reference values computed by running the extension's original js/common.js in Node.
    @Test
    fun matchesOriginalJsInverseCumulativeGamma() {
        assertEquals(132.953, PlanarLaplace.inverseCumulativeGamma(0.004, 0.1), 1e-6)
        assertEquals(419.58675, PlanarLaplace.inverseCumulativeGamma(0.004, 0.5), 1e-6)
        assertEquals(972.43, PlanarLaplace.inverseCumulativeGamma(0.004, 0.9), 1e-6)
        assertEquals(1659.588, PlanarLaplace.inverseCumulativeGamma(0.004, 0.99), 1e-6)
        assertEquals(972.43, PlanarLaplace.alphaDeltaAccuracy(0.004, 0.9), 1e-6)
    }

    @Test
    fun matchesOriginalJsVectorAddition() {
        val (lat, lon) = PlanarLaplace.addVectorToPos(48.8566, 2.3522, 500.0, 1.0)
        assertEquals(48.85902666640751, lat, 1e-9)
        assertEquals(2.3579447195744603, lon, 1e-9)
    }

    @Test
    fun meanNoiseDistanceIsAboutTwoOverEpsilon() {
        val rnd = Random(42)
        val epsilon = 0.004 // 2 / 500 m
        var sum = 0.0
        val n = 4000
        repeat(n) {
            val (lat, lon) = PlanarLaplace.addNoise(epsilon, 0.0, 0.0, rnd)
            // small distances near the equator: equirectangular approximation is fine
            val dy = Math.toRadians(lat) * PlanarLaplace.EARTH_RADIUS
            val dx = Math.toRadians(lon) * PlanarLaplace.EARTH_RADIUS
            sum += Math.hypot(dx, dy)
        }
        assertEquals(500.0, sum / n, 40.0)
    }

    @Test
    fun noisyLevelHidesRealPositionAndDropsExtraFields() {
        val st = settings()
        val pos = Protector.protect(st, "example.com", paris, 5000L)
        val c = pos.getJSONObject("coords")
        assertTrue(c.getDouble("latitude") != paris.latitude)
        assertTrue(c.isNull("altitude"))
        assertTrue(c.isNull("heading"))
        assertTrue(c.isNull("speed"))
        assertTrue(c.getDouble("accuracy") > 20.0) // updateAccuracy widens it
    }

    @Test
    fun noisyPositionIsCachedThenReused() {
        val st = settings()
        val first = Protector.protect(st, "example.com", paris, 5000L)
        val second = Protector.protect(st, "example.com", paris, 5000L + 60_000L) // within 30 min
        assertEquals(first.toString(), second.toString())
        val later = Protector.protect(st, "example.com", paris, 5000L + 31 * 60_000L)
        assertFalse(first.toString() == later.toString())
    }

    @Test
    fun domainLevelOverridesDefault() {
        val st = settings()
        st.getJSONObject("domainLevel").put("maps.example.com", "real")
        val real = Protector.protect(st, "maps.example.com", paris, 5000L).getJSONObject("coords")
        assertEquals(paris.latitude, real.getDouble("latitude"), 0.0)
        assertEquals(35.0, real.getDouble("altitude"), 0.0)
        assertEquals("Using your real location", Protector.title(st, "maps.example.com"))
    }

    @Test
    fun pausedReturnsRealPosition() {
        val st = settings().put("paused", true)
        val c = Protector.protect(st, "example.com", paris, 5000L).getJSONObject("coords")
        assertEquals(paris.latitude, c.getDouble("latitude"), 0.0)
        assertFalse(Protector.isPrivate(st, "example.com"))
    }

    @Test
    fun fixedLevelReturnsFixedPositionWithoutRealOne() {
        val st = settings()
        st.put("defaultLevel", "fixed")
        st.put("fixedPos", JSONObject().put("latitude", 10.5).put("longitude", 20.5))
        assertTrue(Protector.usesFixedWithoutApi(st, "example.com"))
        val c = Protector.fixedNoApi(st, 1L).getJSONObject("coords")
        assertEquals(10.5, c.getDouble("latitude"), 0.0)
        assertEquals(20.5, c.getDouble("longitude"), 0.0)
        assertEquals(10, c.getInt("accuracy"))

        st.put("fixedPosNoAPI", false)
        assertFalse(Protector.usesFixedWithoutApi(st, "example.com"))
        val c2 = Protector.protect(st, "example.com", paris, 2L).getJSONObject("coords")
        assertEquals(10.5, c2.getDouble("latitude"), 0.0)
    }

    @Test
    fun extractDomainMatchesExtension() {
        assertEquals("example.com:8080", Protector.extractDomain("https://example.com:8080/a/b?x=1"))
        assertEquals("", Protector.extractDomain(""))
    }
}
