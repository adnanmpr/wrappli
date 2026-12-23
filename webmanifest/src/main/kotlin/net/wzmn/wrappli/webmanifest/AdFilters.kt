package net.wzmn.wrappli.webmanifest

/**
 * Ad blocking from Adblock Plus filter lists (EasyList and the like): the parts that work in a
 * WebView app. Requests to ad servers are refused ([blocks]) and ad boxes on the page are hidden
 * ([hiding], CSS selectors).
 *
 * Understood: address rules (`||host^`, `||host/path*`, plain patterns such as `/ads/banner.`),
 * exceptions (`@@`), the options `third-party`, `domain=` and the request types (taken as "any":
 * the WebView does not say what a request is for), page exceptions (`@@…$document`, `$elemhide`,
 * `$generichide`), and element hiding (`##`, `domain##`, `#@#`). Rules with anything else (pop-ups,
 * rewrites, scriptlets, extended selectors) are left out: better to miss an ad than to break a page.
 */
class AdFilters private constructor(
    private val hostRules: Map<String, List<NetRule>>,
    private val hostExceptions: Map<String, List<NetRule>>,
    private val tokenRules: Map<String, List<NetRule>>,
    private val looseRules: List<NetRule>,
    private val tokenExceptions: Map<String, List<NetRule>>,
    private val looseExceptions: List<NetRule>,
    private val pageExceptions: Map<String, List<PageException>>,
    private val generic: List<String>,
    private val siteHides: Map<String, List<Hide>>,
    private val hideExceptions: Map<String, Set<String>>,
    private val genericExceptions: Set<String>,
    /** Rules taken from the lists. */
    val size: Int,
) {
    /** Whether a request for [url], made by a page on [pageHost], should be refused. */
    fun blocks(url: String, pageHost: String?): Boolean {
        val u = Address.of(url) ?: return false
        val page = pageHost?.lowercase()
        if (page != null && pageExempt(page, PAGE_DOCUMENT)) return false
        val third = page != null && registrable(u.host) != registrable(page)
        if (matching(u, page, third, hostRules, tokenRules, looseRules) == null) return false
        return matching(u, page, third, hostExceptions, tokenExceptions, looseExceptions) == null
    }

    /** An exception rule (`@@`) lets [url] through on [pageHost], whatever blocks it. */
    fun excepted(url: String, pageHost: String?): Boolean {
        val u = Address.of(url) ?: return false
        val page = pageHost?.lowercase()
        if (page != null && pageExempt(page, PAGE_DOCUMENT)) return true
        val third = page != null && registrable(u.host) != registrable(page)
        return matching(u, page, third, hostExceptions, tokenExceptions, looseExceptions) != null
    }

    /** The rule that blocks [url] on [pageHost], for checking a list. */
    fun blockingRule(url: String, pageHost: String?): String? {
        val u = Address.of(url) ?: return null
        val page = pageHost?.lowercase()
        val third = page != null && registrable(u.host) != registrable(page)
        return matching(u, page, third, hostRules, tokenRules, looseRules)?.source
    }

    /** No ad blocking at all on this page (`@@||site^$document`). */
    fun pageAllowed(pageHost: String): Boolean = pageExempt(pageHost.lowercase(), PAGE_DOCUMENT)

    /** CSS selectors of what to hide on a page of [pageHost]; an entry with `{` is a whole CSS rule (from `:style(…)`). */
    fun hiding(pageHost: String): List<String> {
        val host = pageHost.lowercase()
        if (pageExempt(host, PAGE_DOCUMENT) || pageExempt(host, PAGE_ELEMHIDE)) return emptyList()
        val except = HashSet<String>(genericExceptions)
        suffixes(host).forEach { d -> hideExceptions[d]?.let(except::addAll) }
        val out = ArrayList<String>()
        if (!pageExempt(host, PAGE_GENERICHIDE)) generic.filterTo(out) { it !in except }
        val seen = HashSet<String>()
        for (d in suffixes(host)) for (h in siteHides[d].orEmpty()) {
            if (h.selector in except || !seen.add(h.selector)) continue
            if (h.notOn.any { host == it || host.endsWith(".$it") }) continue
            out += h.selector
        }
        return out
    }

    private fun pageExempt(host: String, kind: Int): Boolean =
        suffixes(host).any { d -> pageExceptions[d].orEmpty().any { it.kinds and kind != 0 && it.rule.appliesOn(host, false) } }

    private fun matching(
        u: Address, page: String?, third: Boolean,
        byHost: Map<String, List<NetRule>>, byToken: Map<String, List<NetRule>>, loose: List<NetRule>,
    ): NetRule? {
        for (d in suffixes(u.host)) for (r in byHost[d].orEmpty()) {
            if (r.appliesOn(page, third) && r.matchesRest(u.rest)) return r
        }
        for (t in tokens(u.full)) for (r in byToken[t].orEmpty()) {
            if (r.appliesOn(page, third) && r.matchesWhole(u.full)) return r
        }
        return loose.firstOrNull { it.appliesOn(page, third) && it.matchesWhole(u.full) }
    }

    private class Address(val full: String, val host: String, val rest: String) {
        companion object {
            fun of(url: String): Address? {
                val s = url.indexOf("://").takeIf { it > 0 } ?: return null
                val start = s + 3
                var end = start
                while (end < url.length && url[end] != '/' && url[end] != '?' && url[end] != '#') end++
                val authority = url.substring(start, end).substringAfterLast('@')
                val port = if (authority.startsWith("[")) authority.substringAfter("]", "") else authority.substringAfter(':', "").let { if (it.isEmpty()) "" else ":$it" }
                val host = authority.removeSuffix(port).lowercase()
                if (host.isEmpty()) return null
                return Address(url.lowercase(), host, port + url.substring(end).lowercase())
            }
        }
    }

    internal class NetRule(
        /** For `||host…` rules: what follows the host, as a pattern; null = the whole host. */
        private val pattern: String?,
        private val anchoredAfterHost: Boolean,
        private val thirdParty: Boolean?,
        private val onDomains: Set<String>,
        private val notOnDomains: Set<String>,
        /** The list line, to tell which rule matched. */
        val source: String = "",
    ) {
        private val regex: Regex? by lazy { pattern?.let { toRegex(it, anchoredAfterHost) } }

        fun appliesOn(page: String?, third: Boolean): Boolean {
            if (thirdParty != null && thirdParty != third) return false
            if (onDomains.isEmpty() && notOnDomains.isEmpty()) return true
            if (page == null) return onDomains.isEmpty()
            if (notOnDomains.any { page == it || page.endsWith(".$it") }) return false
            return onDomains.isEmpty() || onDomains.any { page == it || page.endsWith(".$it") }
        }

        fun matchesRest(rest: String): Boolean = regex?.let { it.find(rest)?.range?.first == 0 } ?: true

        fun matchesWhole(url: String): Boolean = regex?.containsMatchIn(url) ?: true
    }

    private class Hide(val selector: String, val notOn: List<String>)

    private class PageException(val rule: NetRule, val kinds: Int)

    companion object {
        private const val PAGE_DOCUMENT = 1
        private const val PAGE_ELEMHIDE = 2
        private const val PAGE_GENERICHIDE = 4

        private val TYPES = setOf(
            "script", "image", "stylesheet", "object", "xmlhttprequest", "xhr", "subdocument", "frame", "ping",
            "websocket", "webrtc", "media", "font", "other", "object-subrequest", "beacon", "fetch",
        )

        /** Request kinds the app sees (in `shouldInterceptRequest`). */
        private val SEEN_TYPES = TYPES - setOf("websocket", "webrtc", "ping", "beacon")

        /** Selectors only some blockers understand; the page would reject the whole rule. */
        private val EXTENDED = listOf(":-abp-", ":has-text(", ":contains(", ":xpath(", ":matches-css", ":upward(", ":remove(", ":style(", ":min-text-length(", ":watch-attr(", ":matches-path(", ":others(", ":if(", ":if-not(", ":nth-ancestor(", ":matches-attr(", ":matches-prop(")

        /**
         * `sel:style(decl)` as the CSS rule `sel{decl}`; null when [s] is not one, or its declarations could reach
         * outside the rule (braces, comments) or the network (`url(`, `@import`).
         */
        internal fun styleRule(s: String): String? {
            val at = s.lastIndexOf(":style(")
            if (at <= 0 || !s.endsWith(")")) return null
            val sel = s.substring(0, at)
            val decl = s.substring(at + 7, s.length - 1).trim()
            if (decl.isEmpty() || sel.contains(":style(")) return null
            if (listOf("{", "}", "/*", "\\", "url(", "@import", "image-set(").any { decl.lowercase().contains(it) }) return null
            return "$sel{$decl}"
        }

        fun parse(text: String): AdFilters {
            val hostRules = HashMap<String, MutableList<NetRule>>()
            val hostExceptions = HashMap<String, MutableList<NetRule>>()
            val tokenRules = HashMap<String, MutableList<NetRule>>()
            val tokenExceptions = HashMap<String, MutableList<NetRule>>()
            val looseRules = ArrayList<NetRule>()
            val looseExceptions = ArrayList<NetRule>()
            val pageExceptions = HashMap<String, MutableList<PageException>>()
            val generic = LinkedHashSet<String>()
            val siteHides = HashMap<String, MutableList<Hide>>()
            val hideExceptions = HashMap<String, MutableSet<String>>()
            val genericExceptions = HashSet<String>()
            var size = 0

            for (raw in text.lineSequence()) {
                val line = raw.trim()
                if (line.isEmpty() || line.startsWith("!") || line.startsWith("[")) continue
                val cosmetic = COSMETIC.find(line)
                if (cosmetic != null) {
                    val (domainsPart, sep, rawSelector) = cosmetic.destructured
                    if (sep != "##" && sep != "#@#") continue
                    if (rawSelector.isBlank() || rawSelector.startsWith("+js(")) continue
                    // "selector:style(declarations)": a style for it rather than hiding it, kept as a CSS rule.
                    val selector = styleRule(rawSelector) ?: if (rawSelector.contains(":style(")) continue else rawSelector
                    if (EXTENDED.any { selector.substringBefore('{').contains(it) }) continue
                    val domains = domainsPart.split(',').map { it.trim().lowercase() }.filter { it.isNotEmpty() }
                    val on = domains.filterNot { it.startsWith("~") }
                    val notOn = domains.filter { it.startsWith("~") }.map { it.substring(1) }
                    if (sep == "#@#") {
                        if (on.isEmpty()) genericExceptions += selector else on.forEach { hideExceptions.getOrPut(it) { HashSet() } += selector }
                    } else if (on.isEmpty()) {
                        generic += selector
                        notOn.forEach { hideExceptions.getOrPut(it) { HashSet() } += selector }
                    } else {
                        on.forEach { siteHides.getOrPut(it) { ArrayList() } += Hide(selector, notOn) }
                    }
                    size++
                    continue
                }
                val exception = line.startsWith("@@")
                var body = if (exception) line.substring(2) else line
                // A regular expression rule (/…/): left out.
                if (body.startsWith("/") && body.endsWith("/") && body.length > 2) continue
                var options = emptyList<String>()
                val dollar = body.lastIndexOf('$')
                if (dollar >= 0 && !(body.startsWith("/") && body.indexOf('/', 1) > dollar)) {
                    options = body.substring(dollar + 1).split(',').map { it.trim().lowercase() }
                    body = body.substring(0, dollar)
                }
                var third: Boolean? = null
                val on = HashSet<String>()
                val notOn = HashSet<String>()
                var page = 0
                var skip = false
                val types = HashSet<String>()
                for (o in options) {
                    when {
                        o.isEmpty() -> Unit
                        o == "third-party" || o == "3p" -> third = true
                        o == "~third-party" || o == "~3p" || o == "first-party" || o == "1p" -> third = false
                        o.startsWith("domain=") -> o.substringAfter('=').split('|').forEach { d ->
                            if (d.startsWith("~")) notOn += d.substring(1) else if (d.isNotEmpty()) on += d
                        }
                        o == "match-case" -> Unit
                        o.startsWith("~") && o.substring(1) in TYPES -> Unit
                        o in TYPES -> types += o
                        exception && (o == "document" || o == "doc") -> page = page or PAGE_DOCUMENT
                        exception && (o == "elemhide" || o == "ehide") -> page = page or PAGE_ELEMHIDE
                        exception && (o == "generichide" || o == "ghide") -> page = page or PAGE_GENERICHIDE
                        else -> skip = true
                    }
                }
                // Only for kinds of requests that never pass through the app (WebSockets, pings): left out.
                if (types.isNotEmpty() && types.none { it in SEEN_TYPES }) skip = true
                if (skip || body.isEmpty()) continue
                // Most rules have no domains: one shared empty set, not two new ones each.
                val onSet: Set<String> = if (on.isEmpty()) emptySet() else on
                val notOnSet: Set<String> = if (notOn.isEmpty()) emptySet() else notOn
                if (page != 0) {
                    val host = hostOf(body) ?: continue
                    pageExceptions.getOrPut(host.first) { ArrayList() } += PageException(NetRule(null, true, third, onSet, notOnSet), page)
                    size++
                    continue
                }
                val anchored = hostOf(body)
                if (anchored != null) {
                    val (host, rest) = anchored
                    val r = NetRule(rest.takeUnless { it.isEmpty() || it == "^" || it == "^|" }, true, third, onSet, notOnSet, line)
                    (if (exception) hostExceptions else hostRules).getOrPut(host) { ArrayList() } += r
                } else {
                    if (body.length < 4 && !body.startsWith("|")) continue // too short to mean anything ("ad", "*")
                    val r = NetRule(body, false, third, onSet, notOnSet, line)
                    val token = bestToken(body)
                    if (token == null) (if (exception) looseExceptions else looseRules) += r
                    else (if (exception) tokenExceptions else tokenRules).getOrPut(token) { ArrayList() } += r
                }
                size++
            }
            return AdFilters(
                hostRules, hostExceptions, tokenRules, looseRules, tokenExceptions, looseExceptions, pageExceptions,
                generic.toList(), siteHides, hideExceptions, genericExceptions, size,
            )
        }

        private val COSMETIC = Regex("""^([^#/|$@]*)(##|#@#|#\?#|#@\?#|#\$#|#@\$#|#%#|#@%#)(.+)$""")

        /** `||host^…` → host and what follows it; null for any other rule, or a host with wildcards. */
        private fun hostOf(body: String): Pair<String, String>? {
            if (!body.startsWith("||")) return null
            val s = body.substring(2)
            val end = s.indexOfFirst { it == '^' || it == '/' || it == '*' || it == '|' || it == '?' || it == ':' }.let { if (it < 0) s.length else it }
            val host = s.substring(0, end).lowercase().trimEnd('.')
            // "||ads*" and the like: not a whole host.
            if (host.isEmpty() || (end < s.length && s[end] == '*')) return null
            return host to s.substring(end)
        }

        /**
         * A word of the pattern that every matching address contains whole (letters and digits,
         * with a separator on both sides), so a request only checks the rules whose word it has.
         */
        private fun bestToken(pattern: String): String? {
            val p = pattern.lowercase()
            var best: String? = null
            val re = Regex("[a-z0-9%]+")
            for (m in re.findAll(p)) {
                val before = if (m.range.first == 0) null else p[m.range.first - 1]
                val after = if (m.range.last + 1 >= p.length) null else p[m.range.last + 1]
                // At the pattern's edge (or next to *), the address may have more letters there.
                if (before == null && !p.startsWith("|")) continue
                if (after == null && !p.endsWith("|")) continue
                if (before == '*' || after == '*') continue
                if (m.value.length < 3) continue
                if (best == null || m.value.length > best.length) best = m.value
            }
            return best
        }

        internal fun tokens(url: String): Set<String> {
            val out = HashSet<String>()
            var start = -1
            for (i in 0..url.length) {
                val c = if (i < url.length) url[i] else ' '
                val word = c in 'a'..'z' || c in '0'..'9' || c == '%'
                if (word && start < 0) start = i
                if (!word && start >= 0) { if (i - start >= 3) out += url.substring(start, i); start = -1 }
            }
            return out
        }

        private fun toRegex(pattern: String, anchoredAfterHost: Boolean): Regex {
            val p = pattern.lowercase()
            val sb = StringBuilder()
            var i = 0
            var end = p.length
            if (!anchoredAfterHost && p.startsWith("|")) { sb.append('^'); i = 1 }
            val anchoredEnd = p.endsWith("|") && end > i
            if (anchoredEnd) end--
            while (i < end) {
                when (val c = p[i]) {
                    '*' -> sb.append(".*")
                    '^' -> sb.append("(?:[^a-z0-9_\\-.%]|$)")
                    else -> sb.append(Regex.escape(c.toString()).let { if (c.isLetterOrDigit()) c.toString() else it })
                }
                i++
            }
            if (anchoredEnd) sb.append('$')
            return Regex(sb.toString())
        }

        /** The part of a host that one owner controls: "a.b.example.co.il" → "example.co.il". */
        fun registrable(host: String): String {
            val labels = host.lowercase().trimEnd('.').split('.')
            if (labels.size <= 2) return labels.joinToString(".")
            val tld = labels.last()
            val second = labels[labels.size - 2]
            val three = tld.length == 2 && second in SECOND_LEVEL
            return labels.takeLast(if (three) 3 else 2).joinToString(".")
        }

        private val SECOND_LEVEL = setOf("co", "com", "org", "net", "gov", "ac", "edu", "muni", "idf", "k12", "ltd", "plc", "or", "ne", "go", "gob", "nic", "mil")

        /** "a.b.c" → a.b.c, b.c, c */
        internal fun suffixes(host: String): Sequence<String> = generateSequence(host) { h -> h.indexOf('.').takeIf { it >= 0 }?.let { h.substring(it + 1) } }
    }
}
