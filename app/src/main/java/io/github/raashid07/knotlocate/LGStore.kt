package io.github.raashid07.knotlocate

import android.content.Context
import org.json.JSONObject

/** Persistent settings: one JSON object (same schema as the extension's storage 'global' key). */
object LGStore {
    private const val PREFS = "location_guard"
    private const val KEY = "global"
    private lateinit var appContext: Context
    private val lock = Any()

    const val DEFAULT_JSON = """{
      "paused": false,
      "hideIcon": false,
      "cachedPos": {},
      "fixedPos": {"latitude": -4.448784, "longitude": -171.24832},
      "savedFixedPositions": [],
      "fixedPosNoAPI": true,
      "updateAccuracy": true,
      "epsilon": 2,
      "levels": {
        "low": {"radius": 200, "cacheTime": 10},
        "medium": {"radius": 500, "cacheTime": 30},
        "high": {"radius": 2000, "cacheTime": 60}
      },
      "defaultLevel": "medium",
      "domainLevel": {}
    }"""

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    private fun prefs() = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun getRaw(): String? = synchronized(lock) { prefs().getString(KEY, null) }

    private val LEVELS = setOf("low", "medium", "high", "real", "fixed")

    /** Returns null if the settings object is well-formed, otherwise a description of the problem. */
    fun validate(st: JSONObject): String? {
        try {
            if (st.get("paused") !is Boolean) return "paused"
            if (st.get("fixedPosNoAPI") !is Boolean) return "fixedPosNoAPI"
            if (st.get("updateAccuracy") !is Boolean) return "updateAccuracy"
            val eps = st.getDouble("epsilon")
            if (!(eps > 0 && eps.isFinite())) return "epsilon"
            val fixed = st.getJSONObject("fixedPos")
            if (fixed.getDouble("latitude") !in -90.0..90.0) return "fixedPos.latitude"
            if (fixed.getDouble("longitude") !in -180.0..180.0) return "fixedPos.longitude"
            val levels = st.getJSONObject("levels")
            for (name in listOf("low", "medium", "high")) {
                val l = levels.getJSONObject(name)
                val radius = l.getDouble("radius")
                val cache = l.getDouble("cacheTime")
                if (!(radius > 0 && radius.isFinite())) return "levels.$name.radius"
                if (!(cache >= 0 && cache.isFinite())) return "levels.$name.cacheTime"
            }
            if (st.getString("defaultLevel") !in LEVELS) return "defaultLevel"
            val domains = st.getJSONObject("domainLevel")
            for (k in domains.keys()) if (domains.getString(k) !in LEVELS) return "domainLevel.$k"
            st.getJSONObject("cachedPos")
            st.getJSONArray("savedFixedPositions")
        } catch (e: Exception) {
            return e.message ?: "malformed"
        }
        return null
    }

    fun setRaw(json: String) = synchronized(lock) {
        require(json.length <= 1_000_000) { "settings too large" }
        val st = JSONObject(json)
        validate(st)?.let { throw IllegalArgumentException("invalid settings: $it") }
        prefs().edit().putString(KEY, json).apply()
    }

    fun clear() = synchronized(lock) { prefs().edit().remove(KEY).apply() }

    fun get(): JSONObject = synchronized(lock) {
        val raw = prefs().getString(KEY, null)
        if (raw != null) {
            try {
                return JSONObject(raw)
            } catch (_: Exception) {
                // corrupt value: fall through to defaults
            }
        }
        JSONObject(DEFAULT_JSON).also { prefs().edit().putString(KEY, it.toString()).apply() }
    }

    /** Read-modify-write under the lock. */
    fun <T> mutate(block: (JSONObject) -> T): T = synchronized(lock) {
        val st = get()
        val result = block(st)
        prefs().edit().putString(KEY, st.toString()).apply()
        result
    }
}
