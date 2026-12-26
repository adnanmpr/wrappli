package net.wzmn.wrappli.webmanifest

/**
 * An address the user set apart in an app's "Link handling": tapped links to [pattern] (a host, or
 * `*.domain`, [HostPatterns]) always open [outside] the app, or always inside it, whatever the
 * app's general choice for links is.
 */
data class LinkException(val pattern: String, val outside: Boolean) {
    companion object {
        const val MAX = 50

        /** What the exceptions say of [host]: true outside, false inside, null nothing. The closest one decides: a host before a wildcard, a longer wildcard before a shorter. */
        fun outside(list: List<LinkException>, host: String?): Boolean? =
            list.filter { HostPatterns.matches(it.pattern, host) }
                .maxWithOrNull(compareBy({ !it.pattern.startsWith("*.") }, { it.pattern.length }))?.outside

        fun toJson(list: List<LinkException>): List<Map<String, Any?>> = list.map { mapOf("host" to it.pattern, "outside" to it.outside) }

        fun fromJson(v: Any?): List<LinkException> = (v as? List<*>).orEmpty().mapNotNull { i ->
            val o = i as? Map<*, *> ?: return@mapNotNull null
            LinkException(HostPatterns.normalize(o["host"] as? String ?: return@mapNotNull null) ?: return@mapNotNull null, o["outside"] == true)
        }.distinctBy { it.pattern }.take(MAX)
    }
}
