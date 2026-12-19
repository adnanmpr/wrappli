package net.wzmn.wrappli.webmanifest

/**
 * The address an app starts on, as the site gives it (its manifest, or where its page landed), without what only counts
 * visits: a site's manifest often adds `?utm_source=homescreen` to its start. On the site's main page every parameter goes
 * (the main page does not need them); elsewhere only the known tracking ones, since a page may need the rest. Not used on
 * an address the user typed.
 */
object StartUrls {
    private val TRACKING = setOf(
        "fbclid", "gclid", "gclsrc", "dclid", "gbraid", "wbraid", "msclkid", "yclid", "twclid", "ttclid", "igshid",
        "mc_cid", "mc_eid", "_ga", "_gl", "li_fat_id", "ref_src", "s_cid",
    )

    fun isTracking(name: String): Boolean {
        val n = name.lowercase()
        return n.startsWith("utm_") || n in TRACKING
    }

    fun clean(url: String): String {
        val q = url.indexOf('?')
        if (q < 0) return url
        val hash = url.indexOf('#', q).let { if (it < 0) url.length else it }
        val before = url.substring(0, q)
        val fragment = url.substring(hash)
        val path = Urls.path(before) ?: return url
        val kept = if (path == "/") emptyList() else url.substring(q + 1, hash).split('&')
            .filter { it.isNotEmpty() && !isTracking(it.substringBefore('=')) }
        return before + (if (kept.isEmpty()) "" else "?" + kept.joinToString("&")) + fragment
    }
}
