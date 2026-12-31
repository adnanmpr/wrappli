package net.wzmn.wrappli.webmanifest

/**
 * Parses a Web App Manifest following the W3C processing rules for the fields used here.
 * Invalid members are ignored rather than failing the whole manifest, as browsers do.
 */
object WebManifestParser {
    private val DISPLAY = setOf("fullscreen", "standalone", "minimal-ui", "browser")

    /** "any" is the same as asking for nothing. */
    private val ORIENTATIONS = setOf("natural", "portrait", "portrait-primary", "portrait-secondary", "landscape", "landscape-primary", "landscape-secondary")

    internal fun orientation(v: Any?): String? = (v as? String)?.trim()?.lowercase()?.takeIf { it in ORIENTATIONS }

    /**
     * @param manifestUrl absolute URL the manifest was fetched from (relative URLs resolve against it).
     * @param documentUrl absolute URL of the page that linked it.
     */
    fun parse(json: String, manifestUrl: String, documentUrl: String): WebManifest {
        val m = Json.parseObject(json)

        // start_url: must be same-origin as the document, otherwise the document URL is used.
        val start = Urls.resolve(manifestUrl, m["start_url"] as? String)
            ?.takeIf { Urls.sameOrigin(it, documentUrl) }
            ?: documentUrl

        // scope: must be same-origin with start_url and contain it; default is start_url's directory.
        val defaultScope = Urls.directoryOf(start) ?: start
        val scope = Urls.resolve(manifestUrl, m["scope"] as? String)
            ?.substringBefore('#')?.substringBefore('?')
            ?.takeIf { Urls.within(start, it) }
            ?: defaultScope

        val display = (m["display"] as? String)?.trim()?.lowercase()?.takeIf { it in DISPLAY } ?: "browser"

        return WebManifest(
            name = text(m["name"]),
            shortName = text(m["short_name"]),
            startUrl = start,
            scope = scope,
            display = display,
            orientation = orientation(m["orientation"]),
            themeColor = CssColor.parse(m["theme_color"] as? String),
            backgroundColor = CssColor.parse(m["background_color"] as? String),
            icons = icons(m["icons"], manifestUrl),
            monochrome = icons(m["icons"], manifestUrl, monochrome = true),
            shortcuts = shortcuts(m["shortcuts"], manifestUrl, scope),
            shareTarget = shareTarget(m["share_target"], manifestUrl, scope),
            protocolHandlers = protocolHandlers(m["protocol_handlers"], manifestUrl),
            scopeExtensions = HostPatterns.fromManifest(m["scope_extensions"]),
            fileHandlers = FileHandler.fromManifest(m["file_handlers"], m["launch_handler"], manifestUrl, scope),
        )
    }

    /**
     * `protocol_handlers`: the scheme (a `web+` prefix is kept as written) and the address that
     * takes the link, with `%s` where the link goes; it must be on the manifest's own site.
     */
    private fun protocolHandlers(v: Any?, base: String): List<LinkHandler> =
        (v as? List<*>).orEmpty().mapNotNull { i ->
            val o = i as? Map<*, *> ?: return@mapNotNull null
            val scheme = text(o["protocol"])?.lowercase()?.takeIf(LinkHandler::validScheme) ?: return@mapNotNull null
            // "%s" is not a valid escape in a URI: swap it out while resolving.
            val raw = text(o["url"])?.takeIf { LinkHandler.PLACEHOLDER in it } ?: return@mapNotNull null
            val url = Urls.resolve(base, raw.replace(LinkHandler.PLACEHOLDER, TOKEN))?.replace(TOKEN, LinkHandler.PLACEHOLDER)
                ?.takeIf { LinkHandler.validUrl(it, Urls.origin(base)) } ?: return@mapNotNull null
            LinkHandler(scheme, url)
        }.distinctBy { it.scheme }.take(LinkHandler.MAX)

    private const val TOKEN = "WRAPPLI-LINK-PLACEHOLDER"

    /** Valid entries only: a name and a URL inside the app's scope (the spec's rule). */
    private fun shortcuts(v: Any?, base: String, scope: String): List<ManifestShortcut> =
        (v as? List<*>).orEmpty().mapNotNull { i ->
            val o = i as? Map<*, *> ?: return@mapNotNull null
            val name = text(o["name"]) ?: return@mapNotNull null
            val url = Urls.resolve(base, o["url"] as? String)?.takeIf { Urls.within(it, scope) } ?: return@mapNotNull null
            ManifestShortcut(name, text(o["short_name"]), url, icons(o["icons"], base))
        }

    /** Per the Web Share Target spec: the action must be inside the scope; GET or POST only. */
    private fun shareTarget(v: Any?, base: String, scope: String): ShareTarget? {
        val o = v as? Map<*, *> ?: return null
        val action = Urls.resolve(base, o["action"] as? String)?.takeIf { Urls.within(it, scope) } ?: return null
        val method = (o["method"] as? String)?.uppercase()?.takeIf { it == "GET" || it == "POST" } ?: "GET"
        val enctype = (o["enctype"] as? String)?.lowercase() ?: "application/x-www-form-urlencoded"
        val params = o["params"] as? Map<*, *> ?: emptyMap<String, Any?>()
        return ShareTarget(
            action = action,
            method = method,
            enctype = enctype,
            titleParam = text(params["title"]),
            textParam = text(params["text"]),
            urlParam = text(params["url"]),
            takesFiles = params["files"] != null,
        )
    }

    private fun text(v: Any?): String? = (v as? String)?.trim()?.ifEmpty { null }

    /** The icons to show as they are, or with [monochrome] only those made as a one-color silhouette and nothing else. */
    private fun icons(v: Any?, base: String, monochrome: Boolean = false): List<IconRef> = (v as? List<*>).orEmpty().mapNotNull { i ->
        val o = i as? Map<*, *> ?: return@mapNotNull null
        val url = Urls.resolve(base, o["src"] as? String) ?: return@mapNotNull null
        val purposes = (o["purpose"] as? String ?: "any").lowercase().split(' ', '\t', '\n').filter { it.isNotEmpty() }
        val asIs = "any" in purposes || "maskable" in purposes || purposes.isEmpty()
        IconRef(
            url = url,
            size = Sizes.largest(o["sizes"] as? String),
            type = (o["type"] as? String)?.lowercase(),
            maskable = "maskable" in purposes,
            source = if (monochrome) IconSource.MONOCHROME else IconSource.MANIFEST,
        ).takeIf { if (monochrome) !asIs && "monochrome" in purposes else asIs }
    }
}

internal object Sizes {
    /** "48x48 192x192" → 192; "any" or garbage → 0. */
    fun largest(sizes: String?): Int = sizes.orEmpty().lowercase().split(' ', '\t', '\n')
        .mapNotNull { s ->
            val parts = s.split('x')
            if (parts.size != 2) return@mapNotNull null
            val w = parts[0].toIntOrNull() ?: return@mapNotNull null
            val h = parts[1].toIntOrNull() ?: return@mapNotNull null
            maxOf(w, h)
        }
        .maxOrNull() ?: 0
}
