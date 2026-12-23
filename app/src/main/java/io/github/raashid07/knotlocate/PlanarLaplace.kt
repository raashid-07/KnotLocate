package io.github.raashid07.knotlocate

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToLong
import kotlin.math.sin

/**
 * Planar Laplace mechanism, a direct port of PlanarLaplace in the extension's js/common.js.
 * It only implements the mechanism: no budget management, no choice of epsilon.
 */
object PlanarLaplace {
    const val EARTH_RADIUS = 6378137.0

    private fun radOfDeg(a: Double) = a * PI / 180.0
    private fun degOfRad(a: Double) = a * 180.0 / PI

    /** Lambert W function, branch -1 (same iteration and rounding as the JS original). */
    fun lambertW(x: Double): Double {
        val minDiff = 1e-10
        if (x == -1.0 / Math.E) return -1.0
        if (x < 0 && x > -1.0 / Math.E) {
            var q = ln(-x)
            var p = 1.0
            var iterations = 0
            while (abs(p - q) > minDiff && iterations++ < 200) {
                p = (q * q + x / exp(q)) / (q + 1)
                q = (p * p + x / exp(p)) / (p + 1)
            }
            // Never propagate NaN/Infinity (the JS original would silently hand NaN coordinates to the page).
            if (q.isNaN() || q.isInfinite()) return ln(-x)
            return (1000000.0 * q).roundToLong() / 1000000.0
        }
        return 0.0
    }

    /** Inverse cumulative polar Laplacian distribution function. */
    fun inverseCumulativeGamma(epsilon: Double, z: Double): Double {
        // Clamp: z within 1e-12 of 1 would be a ~30/epsilon-metre outlier with probability 1e-12.
        val x = (z.coerceIn(0.0, 1.0 - 1e-12) - 1) / Math.E
        return -(lambertW(x) + 1) / epsilon
    }

    /** alpha such that the noisy position is within alpha of the real one with probability >= delta. */
    fun alphaDeltaAccuracy(epsilon: Double, delta: Double): Double = inverseCumulativeGamma(epsilon, delta)

    fun addVectorToPos(lat: Double, lon: Double, distance: Double, angle: Double): Pair<Double, Double> {
        val angDistance = distance / EARTH_RADIUS
        val lat1 = radOfDeg(lat)
        val lon1 = radOfDeg(lon)
        val lat2 = asin(sin(lat1) * cos(angDistance) + cos(lat1) * sin(angDistance) * cos(angle))
        var lon2 = lon1 + atan2(sin(angle) * sin(angDistance) * cos(lat1), cos(angDistance) - sin(lat1) * sin(lat2))
        lon2 = ((lon2 + 3 * PI) % (2 * PI)) - PI // normalise to -180..+180
        return Pair(degOfRad(lat2), degOfRad(lon2))
    }

    /** Deterministic core, exposed for tests: theta in [0, 2pi), z in [0, 1). */
    fun addNoiseWith(epsilon: Double, lat: Double, lon: Double, theta: Double, z: Double): Pair<Double, Double> {
        val r = inverseCumulativeGamma(epsilon, z)
        return addVectorToPos(lat, lon, r, theta)
    }

    fun addNoise(
        epsilon: Double,
        lat: Double,
        lon: Double,
        random: java.util.Random = java.security.SecureRandom(),
    ): Pair<Double, Double> {
        val theta = random.nextDouble() * PI * 2
        val z = random.nextDouble()
        return addNoiseWith(epsilon, lat, lon, theta, z)
    }
}
