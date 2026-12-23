package io.github.raashid07.knotlocate

/** Small security rules, kept free of Android types so they can be unit tested. */
object WebPolicy {
    private fun authority(url: String): String =
        Regex("^https?://([^/?#]+)", RegexOption.IGNORE_CASE).find(url)?.groupValues?.get(1)?.substringAfterLast('@')?.lowercase() ?: ""

    /**
     * Which site is asking for the location. Only the page itself may ask: embedded frames (ads, widgets, other
     * sites) are refused. Returns null for a frame, and for a sender with no real web address.
     */
    fun requester(origin: String, isMainFrame: Boolean): String? =
        if (isMainFrame) authority(origin).ifEmpty { null } else null

    enum class Navigation { LOAD, UPGRADE, BLOCK }

    /**
     * What to do with a navigation the engine asks about. Only the page itself may be moved to https by loading it
     * again: doing that for a frame's http address would let the frame replace the whole tab.
     */
    fun navigation(scheme: String?, isMainFrame: Boolean): Navigation = when (scheme?.lowercase()) {
        "https" -> Navigation.LOAD
        "http" -> if (isMainFrame) Navigation.UPGRADE else Navigation.BLOCK
        else -> Navigation.BLOCK
    }

    /**
     * Whether a failed address is the page itself and not something it merely includes. [pageAddresses] are the
     * addresses the tab is currently loading or showing; anything after "#" is not sent to servers, so it is ignored.
     */
    fun isPageItself(failing: String?, pageAddresses: List<String?>): Boolean {
        val wanted = failing?.substringBefore('#')?.trimEnd('/') ?: return false
        return wanted.isNotEmpty() && pageAddresses.any { it?.substringBefore('#')?.trimEnd('/') == wanted }
    }

    /** Text safe to place in HTML, including inside a quoted attribute. */
    fun escapeHtml(text: String): String = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .replace("\"", "&quot;").replace("'", "&#39;")

    /** The start page draws whatever its address says, so only addresses made by this app may load it. */
    fun isForgedStartPage(path: String?, key: String?, expected: String): Boolean =
        path.orEmpty().trimEnd('/').substringAfterLast('/').equals("home.html", ignoreCase = true) && key != expected

    /** The host shown in the address bar, without any "name@" trick in front of it. */
    fun shownHost(authority: String): String = authority.substringAfterLast('@').removePrefix("www.")

    /** A link another app hands over: http is upgraded, the app's own internal address is refused. */
    fun incomingUrl(scheme: String?, host: String?, url: String, ownHost: String): String? {
        if (host.isNullOrEmpty() || host.equals(ownHost, ignoreCase = true)) return null
        return when (scheme?.lowercase()) {
            "https" -> url
            "http" -> "https" + url.substring(url.indexOf(':'))
            else -> null
        }
    }
}
