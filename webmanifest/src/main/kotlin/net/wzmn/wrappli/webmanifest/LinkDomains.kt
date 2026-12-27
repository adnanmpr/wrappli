package net.wzmn.wrappli.webmanifest

import java.net.URI

/**
 * Other addresses of a site (t.me for Telegram, fb.me for Facebook), found and confirmed the way
 * the site itself declares them, so that the app can open their links too.
 *
 * Candidates are the other hosts its own pages link to. A candidate counts only when its Digital
 * Asset Links file (`/.well-known/assetlinks.json`, where a domain names the Android apps it
 * belongs to) names exactly the same apps as the site's own file, or says outright that it belongs
 * to the site (a web statement naming it). Redirects are never taken as proof (owner, 2026-12-01).
 * Pure JVM: the manager checks when an app is made, the app itself each time it opens.
 */
object LinkDomains {
    /** At most this many candidates are checked at a time (each is one request). */
    const val MAX_CANDIDATES = 20

    /** What one assetlinks.json says: the Android apps, and the web sites it delegates to. */
    data class Statements(val packages: Set<String>, val sites: Set<String>) {
        val isEmpty: Boolean get() = packages.isEmpty() && sites.isEmpty()
    }

    val NONE = Statements(emptySet(), emptySet())

    fun assetLinksUrl(host: String) = "https://$host/.well-known/assetlinks.json"

    /** Parses an assetlinks.json; anything unreadable says nothing. */
    fun parse(json: String): Statements = try {
        val list = Json.parse(json) as? List<*> ?: return NONE
        val packages = mutableSetOf<String>()
        val sites = mutableSetOf<String>()
        for (s in list) {
            val target = (s as? Map<*, *>)?.get("target") as? Map<*, *> ?: continue
            when (target["namespace"]) {
                "android_app" -> (target["package_name"] as? String)?.let { packages += it }
                "web" -> (target["site"] as? String)?.let { hostOf(it) }?.let { sites += it }
            }
        }
        Statements(packages, sites)
    } catch (_: Exception) {
        NONE
    }

    /**
     * The hosts whose file speaks for [siteHost]: itself, then its parent domains down to two labels
     * (web.telegram.org has no file, telegram.org has). The first one with a file is the site's.
     */
    fun siteFileHosts(siteHost: String): List<String> {
        val labels = siteHost.lowercase().removePrefix("www.").split('.')
        val out = mutableListOf(siteHost.lowercase())
        for (i in 1..labels.size - 2) out += labels.drop(i).joinToString(".")
        if (!siteHost.startsWith("www.") && labels.size == 2) out += "www.$siteHost"
        return out.distinct()
    }

    /**
     * Hosts linked from the site's pages that may be other addresses of it: https, not the site's
     * own domain, not an IP address, each once, at most [MAX_CANDIDATES], in page order.
     */
    fun candidates(siteHost: String, links: Iterable<String>, skip: Set<String> = emptySet()): List<String> {
        val own = registrable(siteHost)
        val out = LinkedHashSet<String>()
        for (link in links) {
            val u = runCatching { URI(link.trim()) }.getOrNull() ?: continue
            if (!u.scheme.equals("https", true)) continue
            val h = u.host?.lowercase()?.trimEnd('.') ?: continue
            if (h.none { it == '.' } || h.all { it.isDigit() || it == '.' } || ':' in h) continue
            if (registrable(h) == own || h in skip) continue
            out += h
            if (out.size >= MAX_CANDIDATES) break
        }
        return out.toList()
    }

    /**
     * True when [candidate]'s file confirms it belongs with the site: the same apps exactly (a
     * company's other sites name other apps too, so sharing one is not enough), or a statement
     * that names the site itself.
     */
    fun confirms(siteHost: String, site: Statements, candidate: Statements): Boolean {
        if (candidate.isEmpty) return false
        if (site.packages.isNotEmpty() && candidate.packages == site.packages) return true
        val bare = siteHost.lowercase().removePrefix("www.")
        return candidate.sites.any { it.removePrefix("www.") == bare || bare.endsWith(".${it.removePrefix("www.")}") }
    }

    /**
     * The whole check: [fetch] reads a file (null when there is none). Returns the confirmed hosts
     * among [candidates], in their order.
     *
     * [opensPage] says whether the host's front page (`https://host/`) answers with a page, after
     * any redirect. A site's file server carries the same file (LinkedIn's dms.licdn.com, of its
     * images and files) but has no front page ("not found"), and its links are never pages to
     * open in the app; another address of the site shows a page or sends to the site (t.me →
     * telegram.org, lnkd.in → linkedin.com).
     */
    fun confirmed(siteHost: String, candidates: List<String>, opensPage: (String) -> Boolean = { true }, fetch: (String) -> String?): List<String> {
        if (candidates.isEmpty()) return emptyList()
        val site = siteFileHosts(siteHost).asSequence().map { h -> fetch(assetLinksUrl(h))?.let(::parse) ?: NONE }.firstOrNull { !it.isEmpty } ?: NONE
        return candidates.filter { c -> confirms(siteHost, site, fetch(assetLinksUrl(c))?.let(::parse) ?: NONE) && opensPage(c) }
    }

    /**
     * Addresses in a page's HTML, links (`<a href>`) first, then any other https address in it
     * (a script's own list: Telegram Web names t.me, telegram.me and telegram.dog there).
     */
    fun linksIn(html: String): List<String> {
        // A plain walk through the text, no regular expressions: on Android's engine the patterns this replaced took
        // 23 s on Pinterest's main page (1.1 MB), against a fifth of a second on a computer.
        val anchors = LinkedHashSet<String>()
        val any = LinkedHashSet<String>()
        var i = 0
        val n = html.length
        while (i < n && anchors.size + any.size < 4000) {
            val lt = html.indexOf('<', i)
            val hs = html.indexOf("https://", i)
            if (lt < 0 && hs < 0) break
            if (lt >= 0 && (hs < 0 || lt < hs)) {
                i = lt + 1
                // <a followed by a space: the tag runs to its '>', within a sane length.
                if (lt + 2 < n && (html[lt + 1] == 'a' || html[lt + 1] == 'A') && html[lt + 2].isWhitespace()) {
                    val end = html.indexOf('>', lt).let { if (it < 0 || it - lt > 4096) minOf(n, lt + 4096) else it }
                    val h = html.indexOf("href=", lt, ignoreCase = true).takeIf { it in 0 until end }
                    if (h != null && h + 5 < end && (html[h + 5] == '"' || html[h + 5] == '\'')) {
                        val start = h + 6
                        if (html.startsWith("https://", start, ignoreCase = true)) {
                            var e = start
                            while (e < end && html[e] != '"' && html[e] != '\'' && !html[e].isWhitespace() && html[e] != '>') e++
                            anchors += html.substring(start, e)
                        }
                    }
                }
            } else {
                var e = hs + 8
                while (e < n && (html[e].isLetterOrDigit() && html[e].code < 128 || html[e] == '.' || html[e] == '-')) e++
                if (e > hs + 8) any += html.substring(hs, e)
                i = e
            }
        }
        return (anchors + any).distinct().take(2000)
    }

    /** The app link a page of such an address declares (App Links: `al:android:url`), e.g. tg://resolve?domain=x. */
    fun declaredAppUrl(html: String): String? =
        Regex("""<meta[^>]+property=["']al:android:url["'][^>]*>""", RegexOption.IGNORE_CASE).find(html)?.value
            ?.let { Regex("""content=["']([^"']+)["']""", RegexOption.IGNORE_CASE).find(it)?.groupValues?.get(1) }
            ?.replace("&amp;", "&")

    /** Up to [max] bytes of [input] (InputStream.readNBytes is Android 13+ only). */
    fun readAtMost(input: java.io.InputStream, max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        while (out.size() < max) {
            val n = input.read(buf, 0, minOf(buf.size, max - out.size()))
            if (n < 0) break
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    private fun hostOf(site: String): String? = runCatching { URI(site).host?.lowercase()?.trimEnd('.') }.getOrNull()

    /**
     * The same site's address with or without `www.`: "example.com" ↔ "www.example.com"; null where there is none to
     * expect (a subdomain without it, an IP address, a name of the home network).
     */
    fun wwwTwin(host: String?): String? {
        val h = host?.lowercase()?.trimEnd('.') ?: return null
        if ('.' !in h || ':' in h || h.last().isDigit() || LOCAL.any { h.endsWith(it) }) return null
        if (h.startsWith("www.")) return h.removePrefix("www.").takeIf { '.' in it }
        return if (registrable(h) == h) "www.$h" else null
    }

    private val LOCAL = listOf(".local", ".lan", ".home", ".internal", ".invalid", ".arpa", ".localhost")

    /**
     * A site's `/favicon.ico` that nobody named, only guessed, sends to another site's ([landed]): that one's logo, not
     * this site's (www.n12.co.il's leads to mako.co.il's, 2026-12-26). Only where the page names icons of its own.
     */
    fun isOthersFavicon(icon: IconRef, all: List<IconRef>, landed: String?): Boolean {
        if (icon.source != IconSource.FAVICON || landed == null) return false
        if (all.none { it.source != IconSource.FAVICON && it.source != IconSource.SHARE_IMAGE }) return false
        val from = hostOf(icon.url) ?: return false
        return registrable(hostOf(landed) ?: return false) != registrable(from)
    }

    /** The last two labels, or three for a two-letter country code under a short second level (co.il, co.uk). */
    fun registrable(host: String): String {
        val l = host.lowercase().trimEnd('.').split('.')
        if (l.size <= 2) return l.joinToString(".")
        val second = l[l.size - 2]
        val takeThree = l.last().length == 2 && (second.length <= 3 && second in SECOND_LEVELS)
        return l.takeLast(if (takeThree) 3 else 2).joinToString(".")
    }

    private val SECOND_LEVELS = setOf("co", "com", "net", "org", "ac", "gov", "edu", "or", "ne", "go", "muni")
}
