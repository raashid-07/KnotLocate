package io.github.raashid07.knotlocate

/**
 * The user's Allow or Deny answers about location, for this run of the app only. A site allowed to have a protected
 * location has not been allowed to have the real one: that is asked about separately. Normal and incognito answers
 * are kept apart.
 */
class LocationConsent {
    private val answers = HashMap<String, Boolean>()

    private fun key(domain: String, incognito: Boolean, real: Boolean) =
        (if (incognito) "incognito|" else "normal|") + (if (real) "real|" else "protected|") + domain

    /** true or false if the question is already settled, null if the user has to be asked. */
    fun answer(domain: String, incognito: Boolean, real: Boolean): Boolean? {
        answers[key(domain, incognito, real)]?.let { return it }
        // Allowing the real location covers a protected one; refusing a protected one covers the real one.
        val other = answers[key(domain, incognito, !real)]
        return if (real) other?.takeIf { !it } else other?.takeIf { it }
    }

    fun record(domain: String, incognito: Boolean, real: Boolean, allowed: Boolean) {
        answers[key(domain, incognito, real)] = allowed
    }

    fun clearIncognito() {
        answers.keys.removeAll { it.startsWith("incognito|") }
    }

    fun clear() = answers.clear()
}
