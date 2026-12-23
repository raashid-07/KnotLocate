package io.github.raashid07.knotlocate

import org.json.JSONObject
import kotlin.math.roundToLong

/** Logic of the extension's content.js (getNoisyPosition/addNoise) and background cachePosition, in one place. */
object Protector {
    data class Real(
        val latitude: Double,
        val longitude: Double,
        val accuracy: Double?,
        val altitude: Double?,
        val altitudeAccuracy: Double?,
        val heading: Double?,
        val speed: Double?,
        val timestamp: Long,
    )

    fun extractDomain(url: String?): String {
        if (url == null) return ""
        val m = Regex("//([^/]+)").find(url) ?: return ""
        return m.groupValues[1]
    }

    fun levelFor(st: JSONObject, domain: String): String {
        val perDomain = st.optJSONObject("domainLevel")?.optString(domain, "") ?: ""
        return if (perDomain.isNotEmpty()) perDomain else st.getString("defaultLevel")
    }

    fun isPrivate(st: JSONObject, domain: String): Boolean =
        !st.optBoolean("paused") && levelFor(st, domain) != "real"

    fun title(st: JSONObject, domain: String): String {
        if (st.optBoolean("paused")) return "Paused"
        return when (val level = levelFor(st, domain)) {
            "real" -> "Using your real location"
            "fixed" -> "Using a fixed location"
            else -> "Privacy level: $level"
        }
    }

    private fun num(v: Double?): Any = if (v == null || v.isNaN()) JSONObject.NULL else v

    private fun position(coords: JSONObject, timestamp: Long): JSONObject =
        JSONObject().put("coords", coords).put("timestamp", timestamp)

    private fun fixedCoords(st: JSONObject): JSONObject {
        val f = st.getJSONObject("fixedPos")
        return JSONObject()
            .put("latitude", f.getDouble("latitude"))
            .put("longitude", f.getDouble("longitude"))
            .put("accuracy", 10)
            .put("altitude", JSONObject.NULL)
            .put("altitudeAccuracy", JSONObject.NULL)
            .put("heading", JSONObject.NULL)
            .put("speed", JSONObject.NULL)
    }

    /** True if the fixed position can be returned without ever asking the OS for the real one. */
    fun usesFixedWithoutApi(st: JSONObject, domain: String): Boolean =
        !st.optBoolean("paused") && levelFor(st, domain) == "fixed" && st.optBoolean("fixedPosNoAPI")

    fun fixedNoApi(st: JSONObject, now: Long): JSONObject = position(fixedCoords(st), now)

    /** Returns the position to give to the website. May add the new noisy position to st.cachedPos. */
    fun protect(st: JSONObject, domain: String, real: Real, now: Long): JSONObject {
        val level = levelFor(st, domain)
        if (st.optBoolean("paused") || level == "real") {
            val coords = JSONObject()
                .put("latitude", real.latitude)
                .put("longitude", real.longitude)
                .put("accuracy", num(real.accuracy))
                .put("altitude", num(real.altitude))
                .put("altitudeAccuracy", num(real.altitudeAccuracy))
                .put("heading", num(real.heading))
                .put("speed", num(real.speed))
            return position(coords, real.timestamp)
        }
        if (level == "fixed") return position(fixedCoords(st), real.timestamp)

        val cfg = st.getJSONObject("levels").getJSONObject(level)
        val cacheTime = cfg.getDouble("cacheTime")
        val radius = cfg.getDouble("radius")
        val cachedPos = st.optJSONObject("cachedPos") ?: JSONObject().also { st.put("cachedPos", it) }

        val cached = cachedPos.optJSONObject(level)
        if (cached != null && (now - cached.getLong("epoch")) / 60000.0 < cacheTime) {
            return cached.getJSONObject("position")
        }

        val epsilon = st.getDouble("epsilon") / radius
        val (lat, lon) = PlanarLaplace.addNoise(epsilon, real.latitude, real.longitude)
        var accuracy: Double? = real.accuracy
        if (accuracy != null && accuracy != 0.0 && st.optBoolean("updateAccuracy")) {
            accuracy += PlanarLaplace.alphaDeltaAccuracy(epsilon, 0.9).roundToLong().toDouble()
        }
        // The noise model does not produce altitude, altitudeAccuracy, heading or speed.
        val coords = JSONObject()
            .put("latitude", lat)
            .put("longitude", lon)
            .put("accuracy", num(accuracy))
            .put("altitude", JSONObject.NULL)
            .put("altitudeAccuracy", JSONObject.NULL)
            .put("heading", JSONObject.NULL)
            .put("speed", JSONObject.NULL)
        val noisy = position(coords, real.timestamp)

        if (cacheTime > 0) {
            cachedPos.put(level, JSONObject().put("epoch", now).put("position", noisy))
        }
        return noisy
    }
}
