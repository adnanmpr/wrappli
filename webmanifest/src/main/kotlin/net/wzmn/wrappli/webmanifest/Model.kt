package net.wzmn.wrappli.webmanifest

import java.net.URI

/** A `<link>` element as the page has it, before interpretation. URLs are already absolute. */
data class RawLink(val href: String, val rel: String, val sizes: String = "", val type: String = "")

/**
 * Where a site's picture was named. Earlier means more trusted for a launcher icon. [SHARE_IMAGE]: the page's `og:image`
 * (a link preview), sometimes a square logo. [MONOCHROME]: a one-color silhouette of the manifest.
 */
enum class IconSource { MANIFEST, APPLE_TOUCH, LINK, FAVICON, SHARE_IMAGE, MONOCHROME }

data class IconRef(
    val url: String,
    /** Largest side among the declared sizes; 0 when unknown. */
    val size: Int,
    val type: String?,
    val maskable: Boolean,
    val source: IconSource,
) {
    val isSvg: Boolean
        get() = type?.contains("svg") == true || url.substringBefore('?').endsWith(".svg", ignoreCase = true)

    /** Android's image decoder cannot read SVG; only a browser engine can draw it. */
    val decodable: Boolean
        get() = !isSvg
}

/** What the HTML page itself says, read either by jsoup (manager) or by the WebView's DOM (shell). */
data class PageInfo(
    val url: String,
    val title: String?,
    val themeColor: String?,
    val manifestUrl: String?,
    val links: List<RawLink>,
    /** The name the page gives its site (`application-name`, `og:site_name`…), not the page's title. */
    val siteName: String? = null,
    /** A bot check in front of the site (Cloudflare "Just a moment…"): nothing on it is the site's. */
    val blocked: Boolean = false,
    /** A sign-in form ([PageMarks.SIGN_IN_SELECTORS]). */
    val signIn: Boolean = false,
) {
    fun toJson(): Map<String, Any?> = mapOf(
        "url" to url, "title" to title, "themeColor" to themeColor, "manifest" to manifestUrl,
        "siteName" to siteName, "blocked" to blocked,
        "links" to links.map { mapOf("href" to it.href, "rel" to it.rel, "sizes" to it.sizes, "type" to it.type) },
    )

    companion object {
        fun fromJson(m: Map<String, Any?>): PageInfo = PageInfo(
            url = m["url"] as? String ?: throw JsonException("page url missing"),
            title = (m["title"] as? String)?.trim()?.ifEmpty { null },
            themeColor = m["themeColor"] as? String,
            manifestUrl = (m["manifest"] as? String)?.ifEmpty { null },
            siteName = (m["siteName"] as? String)?.trim()?.ifEmpty { null },
            blocked = m["blocked"] == true,
            links = (m["links"] as? List<*>).orEmpty().mapNotNull { l ->
                val o = l as? Map<*, *> ?: return@mapNotNull null
                val href = o["href"] as? String ?: return@mapNotNull null
                RawLink(href, (o["rel"] as? String).orEmpty(), (o["sizes"] as? String).orEmpty(), (o["type"] as? String).orEmpty())
            },
        )
    }
}

/** A manifest `shortcuts` entry: a quick action on a long press on the app icon. */
data class ManifestShortcut(val name: String, val shortName: String?, val url: String, val icons: List<IconRef>)

/**
 * A manifest `share_target`: the site receives what is shared to it, as a GET or a form POST to
 * [action]. Each param is the form field name for that piece, or null when the site does not take it.
 */
data class ShareTarget(
    val action: String,
    val method: String,
    val enctype: String,
    val titleParam: String?,
    val textParam: String?,
    val urlParam: String?,
    /** The site also takes files; not supported here yet. */
    val takesFiles: Boolean,
) {
    /** Field name → value for a shared text, as Android hands it over. */
    fun fields(subject: String?, text: String?): List<Pair<String, String>> {
        val link = text?.let { Regex("""https?://\S+""").find(it)?.value }
        return buildList {
            if (titleParam != null && !subject.isNullOrEmpty()) add(titleParam to subject)
            if (textParam != null && !text.isNullOrEmpty()) add(textParam to text)
            if (urlParam != null && link != null) add(urlParam to link)
        }
    }

    fun query(subject: String?, text: String?): String = fields(subject, text).joinToString("&") { (k, v) ->
        java.net.URLEncoder.encode(k, "UTF-8") + "=" + java.net.URLEncoder.encode(v, "UTF-8")
    }

    /** The address to open for a GET share. */
    fun getUrl(subject: String?, text: String?): String {
        val q = query(subject, text)
        return if (q.isEmpty()) action else action + (if ('?' in action) "&" else "?") + q
    }
}

/** Fields of a Web App Manifest that matter here, with URLs resolved and validated. */
data class WebManifest(
    val name: String?,
    val shortName: String?,
    val startUrl: String,
    val scope: String,
    val display: String,
    val themeColor: Int?,
    val backgroundColor: Int?,
    val icons: List<IconRef>,
    val shortcuts: List<ManifestShortcut> = emptyList(),
    val shareTarget: ShareTarget? = null,
    val protocolHandlers: List<LinkHandler> = emptyList(),
    /** Other hosts the site says are part of its app (`scope_extensions`, [HostPatterns]). */
    val scopeExtensions: List<String> = emptyList(),
    /** Kinds of files the site opens (`file_handlers`). */
    val fileHandlers: List<FileHandler> = emptyList(),
    /** Icons made only as a one-color silhouette (`"purpose": "monochrome"`): never taken by themselves, only offered. */
    val monochrome: List<IconRef> = emptyList(),
    /** `orientation`, as [WebManifestParser.orientation] reads it; null: the site asks for nothing. */
    val orientation: String? = null,
)

/** The final answer for one site: everything needed to build its app. */
data class SiteMetadata(
    /** Launcher label. */
    val label: String,
    val startUrl: String,
    val scope: String,
    val display: String,
    val themeColor: Int?,
    val backgroundColor: Int?,
    /** Best first. */
    val icons: List<IconRef>,
    val hasManifest: Boolean,
    /** Link schemes the site takes (manifest `protocol_handlers`). */
    val linkHandlers: List<LinkHandler> = emptyList(),
    /** Other hosts the site says are part of its app (manifest `scope_extensions`, [HostPatterns]). */
    val scopeHosts: List<String> = emptyList(),
    /** Kinds of files the site opens (manifest `file_handlers`); null from an app that does not report them. */
    val fileHandlers: List<FileHandler>? = null,
    /** One-color silhouettes ([IconSource.MONOCHROME]), for the user to choose; not among [icons]. */
    val monochrome: List<IconRef> = emptyList(),
    /** The screen orientation the site asks for (manifest `orientation`); null: none. */
    val orientation: String? = null,
) {
    fun toJson(): Map<String, Any?> = mapOf(
        "label" to label, "startUrl" to startUrl, "scope" to scope, "display" to display,
        "themeColor" to themeColor?.let(CssColor::toHex), "backgroundColor" to backgroundColor?.let(CssColor::toHex),
        "hasManifest" to hasManifest, "scopeHosts" to scopeHosts, "orientation" to orientation,
        "fileHandlers" to fileHandlers?.let(FileHandler::toJson),
        // Every picture the site names (addresses only), for "Icons from the site".
        "icons" to iconsJson(icons.take(24)), "monochrome" to iconsJson(monochrome.take(4)),
    )

    private fun iconsJson(l: List<IconRef>) = l.map { mapOf("url" to it.url, "size" to it.size, "maskable" to it.maskable, "source" to it.source.name) }

    companion object {
        /** Reads what [toJson] wrote. The chosen icon travels as image bytes; [icons] are the addresses of all of them. */
        fun fromJson(m: Map<String, Any?>): SiteMetadata = SiteMetadata(
            label = m["label"] as? String ?: throw JsonException("label missing"),
            startUrl = m["startUrl"] as? String ?: throw JsonException("startUrl missing"),
            scope = m["scope"] as? String ?: throw JsonException("scope missing"),
            display = m["display"] as? String ?: "standalone",
            themeColor = CssColor.parse(m["themeColor"] as? String),
            backgroundColor = CssColor.parse(m["backgroundColor"] as? String),
            icons = iconRefs(m["icons"], 24),
            monochrome = iconRefs(m["monochrome"], 4).map { it.copy(source = IconSource.MONOCHROME, maskable = false) },
            hasManifest = m["hasManifest"] == true,
            scopeHosts = (m["scopeHosts"] as? List<*>).orEmpty().filterIsInstance<String>().mapNotNull(HostPatterns::normalize).distinct().take(HostPatterns.MAX),
            fileHandlers = m["fileHandlers"]?.let(FileHandler::fromJson),
            orientation = WebManifestParser.orientation(m["orientation"]),
        )

        private fun iconRefs(v: Any?, max: Int): List<IconRef> = (v as? List<*>).orEmpty().take(max).mapNotNull { i ->
            val o = i as? Map<*, *> ?: return@mapNotNull null
            val url = (o["url"] as? String)?.takeIf { it.startsWith("https://") || it.startsWith("http://") } ?: return@mapNotNull null
            IconRef(url, (o["size"] as? Number)?.toInt() ?: 0, null, o["maskable"] == true,
                runCatching { IconSource.valueOf(o["source"] as? String ?: "") }.getOrDefault(IconSource.LINK))
        }
    }
}

internal object Urls {
    fun resolve(base: String, ref: String?): String? {
        val r = ref?.trim()?.ifEmpty { null } ?: return null
        return try {
            URI(base).resolve(URI(r.replace(" ", "%20"))).normalize().toString()
        } catch (_: Exception) {
            null
        }
    }

    fun origin(url: String): String? = try {
        val u = URI(url)
        val port = if (u.port == -1 || u.port == defaultPort(u.scheme)) "" else ":${u.port}"
        "${u.scheme?.lowercase()}://${u.host?.lowercase()}$port"
    } catch (_: Exception) {
        null
    }

    private fun defaultPort(scheme: String?) = if (scheme.equals("http", true)) 80 else 443

    fun sameOrigin(a: String, b: String) = origin(a) != null && origin(a) == origin(b)

    /** Same origin, and the path of [url] starts with the path of [scope]. */
    fun within(url: String, scope: String): Boolean {
        if (!sameOrigin(url, scope)) return false
        val p = path(url) ?: return false
        val s = path(scope) ?: return false
        return p.startsWith(s)
    }

    fun path(url: String): String? = try { URI(url).rawPath?.ifEmpty { "/" } ?: "/" } catch (_: Exception) { null }

    /** The URL with path cut after its last '/', no query or fragment — the spec's default scope. */
    fun directoryOf(url: String): String? = try {
        val u = URI(url)
        val p = (u.rawPath ?: "/").ifEmpty { "/" }
        origin(url) + p.substring(0, p.lastIndexOf('/') + 1)
    } catch (_: Exception) {
        null
    }

    fun host(url: String): String? = try { URI(url).host } catch (_: Exception) { null }
}
