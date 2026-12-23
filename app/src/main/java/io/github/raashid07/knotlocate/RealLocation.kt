package io.github.raashid07.knotlocate

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper

/** Reads the device's real position. The result never leaves native code unprotected. */
class RealLocation(context: Context) {
    private val appContext = context.applicationContext
    private val lm = appContext.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private val main = Handler(Looper.getMainLooper())

    /** Must be called on the main thread; the callback also runs on it. */
    @SuppressLint("MissingPermission")
    fun get(timeoutMs: Long, callback: (Location?) -> Unit) {
        var done = false
        val cancel = CancellationSignal()
        val listeners = mutableListOf<LocationListener>()
        var timeout: Runnable? = null

        fun finish(loc: Location?) {
            if (done) return
            done = true
            timeout?.let { main.removeCallbacks(it) }
            cancel.cancel()
            for (l in listeners) {
                try {
                    lm.removeUpdates(l)
                } catch (_: Exception) {
                }
            }
            callback(loc)
        }

        val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).filter {
            try {
                lm.isProviderEnabled(it)
            } catch (_: Exception) {
                false
            }
        }
        if (providers.isEmpty()) {
            finish(lastKnown())
            return
        }

        for (provider in providers) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    lm.getCurrentLocation(provider, cancel, appContext.mainExecutor) { loc ->
                        if (loc != null) finish(loc)
                    }
                } else {
                    val l = object : LocationListener {
                        override fun onLocationChanged(location: Location) = finish(location)

                        @Deprecated("Deprecated in Java")
                        override fun onStatusChanged(p: String?, s: Int, e: Bundle?) {
                        }

                        override fun onProviderEnabled(p: String) {}
                        override fun onProviderDisabled(p: String) {}
                    }
                    listeners.add(l)
                    @Suppress("DEPRECATION")
                    lm.requestSingleUpdate(provider, l, Looper.getMainLooper())
                }
            } catch (_: SecurityException) {
                // e.g. GPS needs the fine permission and only coarse was granted: try the next provider
            } catch (_: Exception) {
            }
        }

        val t = Runnable { finish(lastKnown()) }
        timeout = t
        main.postDelayed(t, timeoutMs)
    }

    @SuppressLint("MissingPermission")
    private fun lastKnown(): Location? {
        var best: Location? = null
        for (p in lm.allProviders) {
            val l = try {
                lm.getLastKnownLocation(p)
            } catch (_: Exception) {
                null
            } ?: continue
            if (best == null || l.time > best.time) best = l
        }
        return best
    }

    companion object {
        fun toReal(l: Location): Protector.Real = Protector.Real(
            latitude = l.latitude,
            longitude = l.longitude,
            accuracy = if (l.hasAccuracy()) l.accuracy.toDouble() else null,
            altitude = if (l.hasAltitude()) l.altitude else null,
            altitudeAccuracy = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && l.hasVerticalAccuracy()) l.verticalAccuracyMeters.toDouble() else null,
            heading = if (l.hasBearing()) l.bearing.toDouble() else null,
            speed = if (l.hasSpeed()) l.speed.toDouble() else null,
            timestamp = System.currentTimeMillis(),
        )
    }
}
