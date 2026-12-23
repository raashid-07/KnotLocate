package io.github.raashid07.knotlocate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.SecureRandom
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/** Statistical and robustness checks of the noise mechanism. */
class NoiseSecurityTest {
    private val eps = 2.0 / 500.0 // medium level

    /** Theoretical CDF of the planar Laplace radius: 1 - (1 + eps*r) * exp(-eps*r). */
    private fun cdf(r: Double) = 1 - (1 + eps * r) * exp(-eps * r)

    @Test(timeout = 5000)
    fun extremeRandomValuesNeverHangOrProduceNaN() {
        val zs = doubleArrayOf(0.0, 1e-300, 1e-16, 1e-9, 0.5, 1 - 1e-9, 1 - 1e-12, 1 - 1e-15, Math.nextDown(1.0))
        for (z in zs) {
            val r = PlanarLaplace.inverseCumulativeGamma(eps, z)
            assertFalse("NaN for z=$z", r.isNaN())
            assertFalse("Infinite for z=$z", r.isInfinite())
            assertTrue("negative radius for z=$z", r >= 0.0)
            val (lat, lon) = PlanarLaplace.addNoiseWith(eps, 48.0, 2.0, 1.0, z)
            assertTrue(lat in -90.0..90.0)
            assertTrue(lon in -180.0..180.0)
        }
    }

    @Test(timeout = 20000)
    fun radiusDistributionMatchesTheoryKolmogorovSmirnov() {
        val rnd = SecureRandom()
        val n = 20000
        val rs = DoubleArray(n) { PlanarLaplace.inverseCumulativeGamma(eps, rnd.nextDouble()) }
        rs.sort()
        var d = 0.0
        for (i in 0 until n) {
            val f = cdf(rs[i])
            d = maxOf(d, abs(f - i.toDouble() / n), abs(f - (i + 1).toDouble() / n))
        }
        // 99.9% critical value for large n is about 1.95 / sqrt(n)
        assertTrue("KS statistic $d too large", d < 1.95 / sqrt(n.toDouble()))
    }

    @Test(timeout = 20000)
    fun noiseIsCenteredAndDirectionIsUniform() {
        val rnd = SecureRandom()
        val n = 20000
        var sx = 0.0
        var sy = 0.0
        val quadrants = IntArray(4)
        repeat(n) {
            val (lat, lon) = PlanarLaplace.addNoise(eps, 0.0, 0.0, rnd)
            val dy = Math.toRadians(lat) * PlanarLaplace.EARTH_RADIUS
            val dx = Math.toRadians(lon) * PlanarLaplace.EARTH_RADIUS
            sx += dx
            sy += dy
            quadrants[(if (dx >= 0) 0 else 1) + (if (dy >= 0) 0 else 2)]++
        }
        // std of one coordinate is sqrt(3)/eps ~ 433 m, so the mean's std is ~3 m; allow 5 sigma
        assertEquals(0.0, sx / n, 20.0)
        assertEquals(0.0, sy / n, 20.0)
        for (q in quadrants) assertEquals(n / 4.0, q.toDouble(), 5 * sqrt(n * 0.25 * 0.75))
    }

    @Test
    fun noisyPositionNeverEqualsRealAndStaysBounded() {
        val rnd = Random(7)
        repeat(2000) {
            val (lat, lon) = PlanarLaplace.addNoise(eps, 89.9, 179.9, rnd) // near the poles / date line
            assertTrue(lat in -90.0..90.0)
            assertTrue(lon in -180.0..180.0)
            assertFalse(lat == 89.9 && lon == 179.9)
        }
    }

    @Test
    fun higherLevelAddsMoreNoise() {
        val rnd = Random(3)
        fun mean(radius: Double): Double {
            val e = 2.0 / radius
            var s = 0.0
            repeat(3000) {
                val (lat, lon) = PlanarLaplace.addNoise(e, 0.0, 0.0, rnd)
                s += Math.hypot(Math.toRadians(lon), Math.toRadians(lat)) * PlanarLaplace.EARTH_RADIUS
            }
            return s / 3000
        }
        assertTrue(mean(200.0) < mean(500.0))
        assertTrue(mean(500.0) < mean(2000.0))
    }

    @Test
    fun twoRealPositionsInsideTheProtectionAreaAreStatisticallyIndistinguishable() {
        // Geo-indistinguishability sanity check: the distribution of the noisy output for two real points
        // 100 m apart should differ by a factor of at most exp(eps * 100) ~ 1.49 in any region.
        val rnd = SecureRandom()
        val n = 60000
        fun countEast(realEastOffset: Double): Int {
            var c = 0
            repeat(n) {
                val theta = rnd.nextDouble() * 2 * PI
                val r = PlanarLaplace.inverseCumulativeGamma(eps, rnd.nextDouble())
                val x = realEastOffset + r * cos(theta)
                val y = r * sin(theta)
                if (x in 300.0..600.0 && abs(y) < 300.0) c++
            }
            return c
        }
        val a = countEast(0.0).toDouble()
        val b = countEast(100.0).toDouble()
        val ratio = maxOf(a, b) / minOf(a, b)
        assertTrue("ratio $ratio exceeds the privacy bound", ratio <= exp(eps * 100.0) * 1.1)
    }
}
