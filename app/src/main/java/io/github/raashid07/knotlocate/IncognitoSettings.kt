package io.github.raashid07.knotlocate

import org.json.JSONObject

/**
 * What belongs to the incognito session only: the per-site privacy levels chosen there and the blurred positions given
 * out there. Both are kept in memory and laid over a copy of the saved settings, so incognito writes nothing to the
 * phone and never receives the same blurred position as a normal tab.
 */
object IncognitoSettings {
    private val levels = HashMap<String, String>()
    private var positions = JSONObject()

    @Synchronized
    fun setLevel(domain: String, level: String) {
        levels[domain] = level
    }

    /** [saved] as an incognito tab sees it. Always a copy: changing it never changes what is stored. */
    @Synchronized
    fun view(saved: JSONObject): JSONObject {
        val copy = JSONObject(saved.toString())
        val perSite = copy.optJSONObject("domainLevel") ?: JSONObject().also { copy.put("domainLevel", it) }
        for ((domain, level) in levels) perSite.put(domain, level)
        copy.put("cachedPos", JSONObject(positions.toString()))
        return copy
    }

    /** [Protector.protect] for an incognito tab: same rules, with the incognito session's own position cache. */
    @Synchronized
    fun protect(saved: JSONObject, domain: String, real: Protector.Real, now: Long): JSONObject {
        val view = view(saved)
        val position = Protector.protect(view, domain, real, now)
        positions = view.getJSONObject("cachedPos")
        return position
    }

    @Synchronized
    fun clear() {
        levels.clear()
        positions = JSONObject()
    }
}
