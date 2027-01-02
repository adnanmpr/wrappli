package net.wzmn.wrappli.webmanifest

/**
 * The user name and password written in an app's address (`http://user:password@host/`).
 *
 * The page must not be opened with them in its address: the addresses its scripts build from it
 * carry them too, and the engine's `fetch()` refuses those. So the address is opened without them,
 * and they are given when the site asks (HTTP authentication).
 */
class SiteLogin private constructor(private val origin: String, val user: String, val password: String) {
    /** [url] is on the very site (scheme, host and port) the login was written for. */
    fun isFor(url: String): Boolean = parts(url)?.let { originOf(it) } == origin

    /** [host], as the engine names it (an IPv6 address with or without its brackets), is the site's. */
    fun isHost(host: String): Boolean = hostOf(origin) == host.lowercase().removeSurrounding("[", "]")

    // By value: the app compares its settings to notice a change. No toString: it would show the password.
    override fun equals(other: Any?) = other is SiteLogin && other.origin == origin && other.user == user && other.password == password
    override fun hashCode() = listOf(origin, user, password).hashCode()

    companion object {
        private val URL = Regex("^(https?)://([^/?#]*)(.*)$", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))

        /** [url] without its login, and the login if it has one. */
        fun split(url: String): Pair<String, SiteLogin?> {
            val m = parts(url) ?: return url to null
            val (scheme, authority, rest) = m.destructured
            // The last @, as browsers do: a password may have one that was not encoded.
            val at = authority.lastIndexOf('@')
            if (at < 0) return url to null
            val clean = "$scheme://${authority.substring(at + 1)}$rest"
            val info = authority.substring(0, at)
            val user = decode(info.substringBefore(':'))
            val password = decode(info.substringAfter(':', ""))
            if (user.isEmpty() && password.isEmpty()) return clean to null
            return clean to SiteLogin(originOf(m), user, password)
        }

        /** Scheme, host and port of an http(s) address; null for any other. */
        fun originOf(url: String): String? = parts(url)?.let { originOf(it) }

        /** The host of an origin ([originOf]) or an http(s) address, without brackets or port. */
        fun hostOf(url: String): String? = originOf(url)?.substringAfter("://")?.replace(Regex(":\\d*$"), "")?.removeSurrounding("[", "]")

        private fun parts(url: String) = URL.find(url)

        private fun originOf(m: MatchResult): String {
            val scheme = m.groupValues[1].lowercase()
            val host = m.groupValues[2].substringAfterLast('@').lowercase()
            return "$scheme://" + host.removeSuffix(if (scheme == "https") ":443" else ":80")
        }

        /** Percent-decoded; as written when it is not valid encoding. A plus is a plus here. */
        private fun decode(s: String): String =
            runCatching { java.net.URLDecoder.decode(s.replace("+", "%2B"), "UTF-8") }.getOrDefault(s)
    }
}
