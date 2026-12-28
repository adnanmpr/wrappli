package net.wzmn.wrappli.manager

import android.content.Context
import android.util.Log
import android.webkit.WebSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import net.wzmn.wrappli.webmanifest.HtmlPageReader
import net.wzmn.wrappli.webmanifest.LinkDomains
import net.wzmn.wrappli.webmanifest.SiteMetadata
import net.wzmn.wrappli.webmanifest.SiteMetadataResolver
import net.wzmn.wrappli.webmanifest.WebManifestParser
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class FetchedSite(
    val metadata: SiteMetadata,
    val iconPng: ByteArray?,
    val iconUrl: String?,
    val iconMaskable: Boolean,
    /**
     * The site sent the manager to another host (a sign-in page: Gmail → accounts.google.com).
     * What was read belongs to that page, not to the site: the app reads its site itself.
     */
    val redirectedAway: Boolean = false,
    /**
     * Where the sign-in page says it will go afterwards (`continue=`, `next=`…), when that is
     * another host than the address given: the site itself (gmail.com → mail.google.com).
     */
    val realStart: String? = null,
    /** Addresses in the page, for [SiteFetcher.otherAddresses]. */
    val links: List<String> = emptyList(),
    /** Every picture of the site that could be read, for "Icons from the site" ([IconRules]). */
    val choices: List<IconRules.Choice> = emptyList(),
)

/** Reads a site's page, manifest and best icon from the manager itself (no cookies, no VPN of the app). */
object SiteFetcher {
    private const val MAX_HTML = 2 * 1024 * 1024
    private const val MAX_MANIFEST = 256 * 1024
    private const val MAX_ICON = 2 * 1024 * 1024

    /** Where a site's own files were sent on to another address: asked → landed ([othersFavicon]). */
    private val landings = java.util.concurrent.ConcurrentHashMap<String, String>()

    private fun othersFavicon(icon: net.wzmn.wrappli.webmanifest.IconRef, all: List<net.wzmn.wrappli.webmanifest.IconRef>) =
        LinkDomains.isOthersFavicon(icon, all, landings[icon.url]).also { if (it) Log.i("Wrappli", "icon ${icon.url}: another site's (${landings[icon.url]})") }

    /** Where phones look for a site's icon when its page names none: often there, and larger than the ones named (rotter.net). */
    private const val TOUCH_ICON = "/apple-touch-icon.png"

    /** The icon at [TOUCH_ICON] of the site whose page is [page], unless [named] already; read by [read]. */
    private suspend fun touchIcon(page: String?, named: Collection<String>, read: suspend (String) -> ByteArray?): IconRules.Choice? {
        val u = page?.let(android.net.Uri::parse) ?: return null
        val url = "${u.scheme}://${u.encodedAuthority ?: return null}$TOUCH_ICON"
        if (url in named) return null
        val png = read(url)?.let { withContext(Dispatchers.Default) { Icons.normalize(it) } }
        // Sent on to another site: that one's logo.
        val landed = landings[url]?.let { android.net.Uri.parse(it).host } ?: u.host
        Log.i("Wrappli", "icon $url: ${iconSide(png)} px, from $landed")
        if (png == null || LinkDomains.registrable(landed.orEmpty()) != LinkDomains.registrable(u.host.orEmpty())) return null
        return IconRules.Choice(url, png, false, IconRules.Kind.APPLE)
    }

    /** How the page, the manifest and the icons are fetched: plainly, or by a hidden WebView. */
    private class Source(
        val page: suspend () -> Pair<String, ByteArray>?,
        val file: suspend (url: String, max: Int, manifest: Boolean) -> ByteArray?,
    )

    /** [manifestMissed]: the page names a manifest that could not be read (refused, like a browser check). */
    private class Read(val meta: SiteMetadata, val away: Boolean, val blocked: Boolean, val real: String?, val manifestMissed: Boolean = false, val signIn: Boolean = false, val links: List<String> = emptyList())

    /** What the reading is doing now, for the screen: [maxMs] when its longest wait is known. */
    class Step(val text: String, val maxMs: Long? = null)

    /** @throws IOException when the page cannot be loaded at all. */
    suspend fun fetch(context: Context, url: String, onStep: (Step) -> Unit = {}, onStage: (Int) -> Unit = {}): FetchedSite {
        val t0 = android.os.SystemClock.elapsedRealtime()
        fun ms() = android.os.SystemClock.elapsedRealtime() - t0
        Log.i("Wrappli", "$url: reading the site")
        val site = fetchAsPhone(context, url, onStep, onStage)
        val side = iconSide(site.iconPng)
        Log.i("Wrappli", "$url: site read in ${ms()} ms, icon ${side}px")
        if (site.redirectedAway || side >= SMALL_ICON) return site
        val larger = largerIcon(context, site.metadata.startUrl, side).also { Log.i("Wrappli", "$url: larger icon looked for, ${ms()} ms in all") } ?: return site
        val choices = site.choices + IconRules.Choice(larger.url, larger.png, larger.maskable, IconRules.Kind.LINK)
        return FetchedSite(site.metadata, larger.png, larger.url, larger.maskable, site.redirectedAway, site.realStart, site.links, choices)
    }

    private suspend fun fetchAsPhone(context: Context, url: String, onStep: (Step) -> Unit, onStage: (Int) -> Unit = {}): FetchedSite {
        val ua = net.wzmn.wrappli.webmanifest.UserAgents.chromeLike(WebSettings.getDefaultUserAgent(context))
        val plain = Source(
            page = { withContext(Dispatchers.IO) { get(context, url, ua, MAX_HTML, page = true) } },
            file = { u, max, manifest -> withContext(Dispatchers.IO) { get(context, u, ua, max, manifest = manifest)?.second } },
        )
        val first = runCatching { readSite(context, url, plain, onStage) }
        // No answer at all (nothing listens, no route, a refused secure connection): a browser
        // engine would not get one either, so do not wait for it.
        (first.exceptionOrNull() as? NoAnswer)?.let { throw it }
        // Generic signs that a bot check stood in the way, whoever runs it: an error answer (the
        // read failed), a page on another host than asked (Radware sends to its own), or a
        // manifest that was refused. Named check pages (`blocked`) are only a backup.
        first.getOrNull()?.takeIf { !it.blocked && !it.manifestMissed && !it.away }?.let { return withIcon(context, it, plain) }
        // Sent to a sign-in page on another site: a browser engine is not signed in either and would
        // land on the same page (Yahoo Mail waited 25 s for nothing). The app reads its site itself.
        first.getOrNull()?.takeIf { it.away && it.signIn && !it.blocked }?.let { return withIcon(context, it, plain) }
        // Refused or a browser check (Cloudflare's "Just a moment..."): a real browser engine
        // usually gets through where the manager's plain request does not. Also when only the
        // manifest was refused: the app would read it later and offer its icon as "new".
        Log.i("Wrappli", "$url: reading it with a hidden WebView")
        onStep(Step(context.getString(R.string.core_site_browser_check), WebPageReader.TIMEOUT_MS))
        val reader = WebPageReader.open(context, url, ua)
            ?: return first.getOrThrow().let { withIcon(context, it, plain) }
        try {
            val web = Source(
                page = { reader.url to reader.html.encodeToByteArray() },
                file = { u, max, _ -> reader.get(u, max) },
            )
            val read = readSite(context, url, web, onStage)
            // The WebView got no further (still elsewhere, as a sign-in page is): keep the plain
            // reading, which knows where a sign-in page returns to.
            if (read.manifestMissed || read.away) first.getOrNull()?.let { return withIcon(context, it, plain) }
            return withIcon(context, read, web)
        } finally {
            reader.close()
        }
    }

    fun kindOf(s: net.wzmn.wrappli.webmanifest.IconSource) = when (s) {
        net.wzmn.wrappli.webmanifest.IconSource.MANIFEST -> IconRules.Kind.MANIFEST
        net.wzmn.wrappli.webmanifest.IconSource.APPLE_TOUCH -> IconRules.Kind.APPLE
        net.wzmn.wrappli.webmanifest.IconSource.SHARE_IMAGE -> IconRules.Kind.SHARE
        net.wzmn.wrappli.webmanifest.IconSource.MONOCHROME -> IconRules.Kind.MONO
        else -> IconRules.Kind.LINK
    }

    /**
     * The site's pictures as Wrappli sees them, as a phone and as a computer (for "Icons from the site"), plus [also]
     * (addresses the app reported, seen signed in). Each read once; those that cannot be read are left out. [onFirst] gets
     * the pictures Android reads itself, before the SVG ones, which a hidden WebView draws one after another.
     */
    suspend fun iconChoices(context: Context, url: String, also: List<net.wzmn.wrappli.webmanifest.IconRef> = emptyList(), onFirst: (List<IconRules.Choice>) -> Unit = {}): List<IconRules.Choice> {
        val engine = WebSettings.getDefaultUserAgent(context)
        val refs = LinkedHashMap<String, net.wzmn.wrappli.webmanifest.IconRef>()
        val pages = LinkedHashSet<String>()
        also.forEach { refs[it.url] = it }
        for (ua in listOf(net.wzmn.wrappli.webmanifest.UserAgents.chromeLike(engine), net.wzmn.wrappli.webmanifest.UserAgents.desktopLike(engine))) {
            var landed: String? = null
            val source = Source(
                page = { withContext(Dispatchers.IO) { runCatching { get(context, url, ua, MAX_HTML, page = true) }.getOrNull() }?.also { landed = it.first } },
                file = { u, max, manifest -> withContext(Dispatchers.IO) { runCatching { get(context, u, ua, max, manifest = manifest)?.second }.getOrNull() } },
            )
            runCatching { readSite(context, url, source) }.getOrNull()?.takeIf { !it.away && !it.blocked }?.meta?.let { m -> landed?.let(pages::add); m.icons + m.monochrome }?.forEach { refs.putIfAbsent(it.url, it) }
        }
        val ua = net.wzmn.wrappli.webmanifest.UserAgents.desktopLike(engine)
        fun mono(i: net.wzmn.wrappli.webmanifest.IconRef) = i.source == net.wzmn.wrappli.webmanifest.IconSource.MONOCHROME
        val (plain, svg) = refs.values.partition { it.decodable }
        val first = kotlinx.coroutines.coroutineScope {
            (plain.filterNot(::mono).take(16) + plain.filter(::mono).take(2)).map { icon ->
                async(Dispatchers.IO) {
                    runCatching { get(context, icon.url, ua, MAX_ICON)?.second }.getOrNull()?.let(Icons::normalize)
                        ?.let { IconRules.Choice(icon.url, it, icon.maskable, kindOf(icon.source)) }
                }
            }.mapNotNull { it.await() }
        }
        // Also when the page itself was refused (a bot check: rotter.net): the picture often is not.
        val touch = (pages + url).distinctBy { android.net.Uri.parse(it).encodedAuthority }.mapNotNull { p ->
            touchIcon(p, refs.keys) { u -> withContext(Dispatchers.IO) { runCatching { get(context, u, ua, MAX_ICON)?.second }.getOrNull() } }
        }
        if (svg.isNotEmpty()) onFirst(first + touch)
        val drawn = (svg.filterNot(::mono).take(3) + svg.filter(::mono).take(1)).mapNotNull { icon ->
            runCatching { WebIconRasterizer.rasterize(context, icon.url) }.getOrNull()?.let { withContext(Dispatchers.Default) { Icons.normalize(it) } }
                ?.let { IconRules.Choice(icon.url, it, icon.maskable, kindOf(icon.source)) }
        }
        return (first + touch + drawn)
            // The same picture at two addresses once; the best first.
            .distinctBy { java.util.Arrays.hashCode(it.png) }
            .sortedByDescending { it.score }
    }

    /** Narrower than this, an icon is blurred on Android's opening screen (about 750 pixels there) and in large launchers. */
    const val SMALL_ICON = 128

    /** The width of a picture, 0 when it cannot be read. */
    /**
     * Shaped like an icon: about square. A larger icon is looked for among all the site's pictures, and its share
     * picture (og:image, a wide banner) is larger than its favicon: rotter.net was offered its banner as "a new icon".
     */
    fun iconShaped(png: ByteArray?): Boolean {
        if (png == null) return false
        val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeByteArray(png, 0, png.size, o)
        val small = minOf(o.outWidth, o.outHeight)
        return small > 0 && maxOf(o.outWidth, o.outHeight) <= small * 6 / 5
    }

    fun iconSide(png: ByteArray?): Int {
        if (png == null) return 0
        val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeByteArray(png, 0, png.size, o)
        return minOf(o.outWidth, o.outHeight).coerceAtLeast(0)
    }

    class LargerIcon(val url: String, val png: ByteArray, val maskable: Boolean)

    /**
     * A larger icon of the same site than [than] pixels, from the page it shows a computer: many sites send phones to a
     * lighter mobile site with only a small icon (m.youtube.com: 32 pixels), while their full site names large ones.
     * Blocking for a few seconds at most; null when there is none.
     */
    suspend fun largerIcon(context: Context, url: String, than: Int, alsoPhone: Boolean = false): LargerIcon? {
        val engine = WebSettings.getDefaultUserAgent(context)
        // Asked for by the user: also the icons further down the phone page's list, past the first one taken.
        return largerIcon(context, url, than, net.wzmn.wrappli.webmanifest.UserAgents.desktopLike(engine))
            ?: (if (alsoPhone) largerIcon(context, url, than, net.wzmn.wrappli.webmanifest.UserAgents.chromeLike(engine)) else null)
            // The page refused Wrappli (a bot check), which the picture itself may not.
            ?: touchIcon(url, emptyList()) { file(context, it, MAX_ICON) }?.takeIf { iconShaped(it.png) && iconSide(it.png) > than }?.let { LargerIcon(it.url, it.png, false) }
    }

    private suspend fun largerIcon(context: Context, url: String, than: Int, ua: String): LargerIcon? {
        val asked = android.net.Uri.parse(url).host ?: return null
        var landed: String? = null
        val desktop = Source(
            page = { withContext(Dispatchers.IO) { runCatching { get(context, url, ua, MAX_HTML, page = true) }.getOrNull()?.also { landed = it.first } } },
            file = { u, max, manifest -> withContext(Dispatchers.IO) { runCatching { get(context, u, ua, max, manifest = manifest)?.second }.getOrNull() } },
        )
        val read = runCatching { readSite(context, url, desktop) }.onFailure { Log.i("Wrappli", "larger icon, $url: not read: $it") }.getOrNull() ?: return null
        // Only the same site (m.youtube.com → www.youtube.com), never a sign-in page or a check elsewhere.
        val host = landed?.let { android.net.Uri.parse(it).host } ?: return null
        if (read.blocked || read.signIn || LinkDomains.registrable(host) != LinkDomains.registrable(asked)) {
            Log.i("Wrappli", "larger icon, $url: landed on $host, blocked=${read.blocked} signIn=${read.signIn}: not used"); return null
        }
        Log.i("Wrappli", "larger icon, $url: ${read.meta.icons.size} icons on $host")
        for (icon in read.meta.icons.take(10)) {
            if (!icon.decodable || icon.source == net.wzmn.wrappli.webmanifest.IconSource.SHARE_IMAGE) continue
            val png = desktop.file(icon.url, MAX_ICON, false)?.let { withContext(Dispatchers.Default) { Icons.normalize(it) } }
            Log.i("Wrappli", "larger icon? ${icon.url}: ${iconSide(png)} px (more than $than wanted)")
            if (othersFavicon(icon, read.meta.icons)) continue
            if (png != null && iconShaped(png) && iconSide(png) > than) return LargerIcon(icon.url, png, icon.maskable)
        }
        return touchIcon(landed, read.meta.icons.map { it.url }) { desktop.file(it, MAX_ICON, false) }
            ?.takeIf { iconShaped(it.png) && iconSide(it.png) > than }?.let { LargerIcon(it.url, it.png, false) }
    }

    /** The file at [url], at most [max] bytes, asked for as the phone's browser would; null when it cannot be had. */
    suspend fun file(context: Context, url: String, max: Int): ByteArray? = withContext(Dispatchers.IO) {
        runCatching { get(context, url, net.wzmn.wrappli.webmanifest.UserAgents.chromeLike(WebSettings.getDefaultUserAgent(context)), max)?.second }.getOrNull()
    }

    /** The picture at [url] as an app's icon, or null when it cannot be had. */
    suspend fun icon(context: Context, url: String): ByteArray? {
        val ua = net.wzmn.wrappli.webmanifest.UserAgents.chromeLike(WebSettings.getDefaultUserAgent(context))
        return if (android.net.Uri.parse(url).path.orEmpty().endsWith(".svg", ignoreCase = true)) {
            WebIconRasterizer.rasterize(context, url)?.let { withContext(Dispatchers.Default) { Icons.normalize(it) } }
        } else withContext(Dispatchers.IO) { runCatching { get(context, url, ua, MAX_ICON)?.second?.let(Icons::normalize) }.getOrNull() }
    }

    private suspend fun withIcon(context: Context, r: Read, source: Source): FetchedSite {
        val meta = r.meta
        val away = r.away || r.blocked
        // All the site's readable pictures at once, then the best by [IconRules] (not simply the first of the list).
        val refs = meta.icons.filter { it.decodable }.take(10)
        val choices = kotlinx.coroutines.coroutineScope {
            refs.map { icon ->
                async {
                    val png = source.file(icon.url, MAX_ICON, false)?.let { withContext(Dispatchers.Default) { Icons.normalize(it) } }
                    Log.i("Wrappli", "icon ${icon.url}: ${if (png != null) "${iconSide(png)} px" else "failed"}")
                    png?.takeUnless { othersFavicon(icon, meta.icons) }?.let { IconRules.Choice(icon.url, it, icon.maskable, kindOf(icon.source)) }
                }
            }.mapNotNull { it.await() }
        }
        withContext(Dispatchers.Default) { IconRules.best(choices) }?.let { b ->
            Log.i("Wrappli", "icon chosen: ${b.url} (${b.side} px, ${b.kind}${if (b.maskable) ", maskable" else ""}) of ${choices.size}")
            return FetchedSite(meta, b.png, b.url, b.maskable, away, r.real, r.links, choices)
        }
        for (icon in meta.icons.filter { !it.decodable }.take(2)) {
            // Android decodes PNG, JPEG, WebP, ICO; an SVG is drawn by a hidden WebView.
            val png = if (icon.decodable) {
                source.file(icon.url, MAX_ICON, false)?.let { withContext(Dispatchers.Default) { Icons.normalize(it) } }
            } else {
                WebIconRasterizer.rasterize(context, icon.url)?.let { withContext(Dispatchers.Default) { Icons.normalize(it) } }
            }
            Log.i("Wrappli", "icon ${icon.url}: ${if (png != null) "ok" else "failed"}")
            if (png != null) return FetchedSite(meta, png, icon.url, icon.maskable, away, r.real, r.links, choices)
        }
        // Only pictures that are not square: the first of them.
        choices.firstOrNull()?.let { return FetchedSite(meta, it.png, it.url, it.maskable, away, r.real, r.links, choices) }
        return FetchedSite(meta, null, null, false, away, r.real, r.links)
    }

    /** The site's details, and whether the page came from another host than [url]'s. */
    private suspend fun readSite(context: Context, url: String, source: Source, onStage: (Int) -> Unit = {}): Read {
        val (finalUrl, html) = source.page() ?: throw IOException(context.getString(R.string.core_page_not_loaded))
        onStage(1)
        val finalHost = android.net.Uri.parse(finalUrl).host
        val askedHost = android.net.Uri.parse(url).host
        // yad2.co.il → www.yad2.co.il is the same site: the app's address must be where the site
        // really is, or the app never reads it (it reads only pages on its own host).
        val sameSite = sameSite(finalHost, askedHost)
        val away = !sameSite
        val real = if (away) returnAddress(finalUrl, url)
            else if (!finalHost.equals(askedHost, ignoreCase = true)) android.net.Uri.parse(url).buildUpon().authority(finalHost).build().toString() else null
        if (away) Log.i("Wrappli", "$url sent the manager to $finalUrl (back to: $real): the app will read its site itself")
        var t = android.os.SystemClock.elapsedRealtime()
        fun lap(what: String) { val n = android.os.SystemClock.elapsedRealtime(); Log.i("Wrappli", "$url: $what in ${n - t} ms"); t = n }
        val text = html.decodeToString()
        lap("page decoded (${text.length} chars)")
        val page = withContext(Dispatchers.Default) { HtmlPageReader.read(text, finalUrl) }
        lap("page parsed")
        val links = if (away) emptyList() else withContext(Dispatchers.Default) { LinkDomains.linksIn(text) }
        lap("links found (${links.size})")
        if (page.blocked) Log.i("Wrappli", "$url showed the manager a bot check")
        val manifest = page.manifestUrl?.let { mUrl ->
            source.file(mUrl, MAX_MANIFEST, true)?.let { bytes ->
                runCatching { WebManifestParser.parse(bytes.decodeToString(), mUrl, page.url) }.getOrNull()
            }
        }
        val missed = page.manifestUrl != null && manifest == null
        if (missed) Log.i("Wrappli", "$url: its manifest could not be read")
        val meta = SiteMetadataResolver.resolve(page, manifest)
        onStage(2)
        // Without a start_url the page's own address is used; after a redirect that is often a
        // one-time URL (Facebook's login hand-off with tracking codes). Keep what the user gave.
        if (manifest?.startUrl == null && finalUrl != url) {
            return Read(meta.copy(startUrl = url, scope = UrlInput.siteRoot(android.net.Uri.parse(url))), away, page.blocked, real, missed, page.signIn, links)
        }
        return Read(meta, away, page.blocked, real, missed, page.signIn, links)
    }

    /**
     * The site's other addresses among [links] (t.me for Telegram): each confirmed by its own
     * assetlinks.json ([LinkDomains]), never by a redirect. Several requests at once, a few
     * seconds at most; blocking, off the main thread.
     */
    fun otherAddresses(context: Context, siteHost: String, links: List<String>): List<String> {
        val candidates = LinkDomains.candidates(siteHost, links)
        if (candidates.isEmpty()) return emptyList()
        val ua = net.wzmn.wrappli.webmanifest.UserAgents.chromeLike(WebSettings.getDefaultUserAgent(context))
        val pool = java.util.concurrent.Executors.newFixedThreadPool(6)
        try {
            val files = (LinkDomains.siteFileHosts(siteHost) + candidates).associateWith { h ->
                pool.submit<String?> { assetLinks(LinkDomains.assetLinksUrl(h), ua) }
            }
            val found = LinkDomains.confirmed(siteHost, candidates, { opensPage(it, ua) }) { url ->
                val host = android.net.Uri.parse(url).host
                runCatching { files[host]?.get(6, java.util.concurrent.TimeUnit.SECONDS) }.getOrNull()
            }
            Log.i("Wrappli", "$siteHost: other addresses $found (of ${candidates.size} checked)")
            return found
        } finally {
            pool.shutdownNow()
        }
    }

    /** The host's front page answers with a page (2xx after redirects, still https): not a bare file server. */
    private fun opensPage(host: String, userAgent: String): Boolean = try {
        val conn = URL("https://$host/").openConnection() as HttpURLConnection
        conn.connectTimeout = 5_000
        conn.readTimeout = 5_000
        conn.setRequestProperty("User-Agent", userAgent)
        conn.setRequestProperty("Accept", "text/html")
        conn.setRequestProperty("Sec-Fetch-Mode", "navigate")
        conn.setRequestProperty("Sec-Fetch-Dest", "document")
        conn.setRequestProperty("Sec-Fetch-Site", "none")
        try { conn.responseCode in 200..299 && conn.url.protocol.equals("https", true) } finally { conn.disconnect() }
    } catch (_: Exception) {
        false
    }

    /** A domain's assetlinks.json as a browser asks for it; no redirects (Android's own check follows none). */
    fun assetLinks(url: String, userAgent: String): String? = try {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.instanceFollowRedirects = false
        conn.connectTimeout = 5_000
        conn.readTimeout = 5_000
        conn.setRequestProperty("User-Agent", userAgent)
        conn.setRequestProperty("Accept", "application/json")
        // Facebook answers "400 Bad Request" without what a browser sends.
        conn.setRequestProperty("Sec-Fetch-Mode", "navigate")
        conn.setRequestProperty("Sec-Fetch-Dest", "document")
        conn.setRequestProperty("Sec-Fetch-Site", "none")
        try {
            if (conn.responseCode != 200) null
            else conn.inputStream.use { LinkDomains.readAtMost(it, 256 * 1024) }.decodeToString()
        } finally {
            conn.disconnect()
        }
    } catch (_: Exception) {
        null
    }

    /**
     * The same host, or the same host with and without `www.`, or its mobile version (`m.`, `mobile.`): YouTube sends a
     * phone from www.youtube.com to m.youtube.com, which had counted as another site (like a sign-in page), so no larger
     * icon was looked for and the app got the 32 px favicon.
     */
    fun sameSite(a: String?, b: String?): Boolean {
        if (a == null || b == null) return false
        fun cut(h: String, p: String) = if (h.startsWith(p) && '.' in h.substring(p.length)) h.substring(p.length) else h
        fun bare(h: String) = listOf("www.", "m.", "mobile.").fold(h.lowercase()) { x, p -> cut(x, p) }
        return bare(a) == bare(b)
    }

    /**
     * The address a sign-in page returns to, from its usual parameters; only https, and only
     * when it is on another host than [asked] (otherwise nothing changes).
     */
    private fun returnAddress(signIn: String, asked: String): String? {
        val u = android.net.Uri.parse(signIn)
        val askedHost = android.net.Uri.parse(asked).host ?: return null
        for (name in listOf("continue", "next", "returnTo", "return_to", "returnUrl", "redirect", "redirect_url", "followup", "destination")) {
            val v = runCatching { u.getQueryParameter(name) }.getOrNull() ?: continue
            val r = android.net.Uri.parse(v)
            if (r.scheme == "https" && r.host != null && !r.host.equals(askedHost, true) && !r.host.equals(u.host, true)) return v
        }
        return null
    }

    /** The server did not answer the page's request at all. */
    class NoAnswer(context: Context, cause: IOException) : IOException(context.getString(R.string.core_site_no_answer, cause.message), cause)

    /**
     * GET over https; returns the final URL after redirects and the body, or null.
     * @throws NoAnswer for the page ([page]) when the server does not answer at all.
     */
    private fun get(context: Context, url: String, userAgent: String, max: Int, page: Boolean = false, manifest: Boolean = false): Pair<String, ByteArray>? {
        if (!url.startsWith("https://", ignoreCase = true)) return null
        return try {
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 8_000
            conn.readTimeout = 15_000
            conn.setRequestProperty("User-Agent", userAgent)
            if (page) {
                // What a browser sends when the user opens a page. Some sites (Facebook) answer
                // "400 Bad Request" without these.
                conn.setRequestProperty("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                conn.setRequestProperty("Sec-Fetch-Mode", "navigate")
                conn.setRequestProperty("Sec-Fetch-Dest", "document")
                conn.setRequestProperty("Sec-Fetch-Site", "none")
                conn.setRequestProperty("Sec-Fetch-User", "?1")
                conn.setRequestProperty("Upgrade-Insecure-Requests", "1")
            }
            if (manifest) {
                conn.setRequestProperty("Sec-Fetch-Mode", "cors")
                conn.setRequestProperty("Sec-Fetch-Dest", "manifest")
                conn.setRequestProperty("Sec-Fetch-Site", "same-origin")
            }
            val t0 = android.os.SystemClock.elapsedRealtime()
            try {
                val code = try { conn.responseCode } catch (e: IOException) { if (page) throw NoAnswer(context, e) else throw e }
                Log.i("Wrappli", "GET $url: HTTP $code after ${android.os.SystemClock.elapsedRealtime() - t0} ms")
                if (code !in 200..299) { Log.w("Wrappli", "GET $url: HTTP $code"); return null }
                if (!conn.url.protocol.equals("https", true)) return null
                if (url.endsWith("/favicon.ico") || url.endsWith(TOUCH_ICON)) landings[url] = conn.url.toString()
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                conn.inputStream.use { input ->
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        if (out.size() + n > max) { Log.w("Wrappli", "GET $url: larger than $max bytes"); return null }
                        out.write(buf, 0, n)
                    }
                }
                Log.i("Wrappli", "GET $url: ${out.size()} bytes in ${android.os.SystemClock.elapsedRealtime() - t0} ms")
                conn.url.toString() to out.toByteArray()
            } finally {
                conn.disconnect()
            }
        } catch (e: NoAnswer) {
            Log.w("Wrappli", "GET $url: $e")
            throw e
        } catch (e: IOException) {
            Log.w("Wrappli", "GET $url: $e")
            null
        }
    }
}
