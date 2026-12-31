package net.wzmn.wrappli.webmanifest

/** Combines the page and its manifest (if any) into one [SiteMetadata]. */
object SiteMetadataResolver {
    /** Icons at least this large look sharp enough as a launcher icon. */
    private const val GOOD_SIZE = 144

    fun resolve(page: PageInfo, manifest: WebManifest?): SiteMetadata {
        val host = Urls.host(page.url)?.removePrefix("www.") ?: page.url
        // The site's own name before the title of whatever page was open ("Newest Questions").
        val label = manifest?.shortName ?: manifest?.name ?: page.siteName ?: page.title?.let { shortenTitle(it, host) } ?: host

        val start = StartUrls.clean(manifest?.startUrl ?: page.url)
        val scope = manifest?.scope ?: (Urls.origin(page.url)?.plus("/") ?: page.url)

        return SiteMetadata(
            label = label,
            startUrl = start,
            scope = scope,
            display = manifest?.display?.takeIf { it != "browser" } ?: "standalone",
            themeColor = manifest?.themeColor ?: CssColor.parse(page.themeColor),
            backgroundColor = manifest?.backgroundColor,
            icons = rankIcons(manifest?.icons.orEmpty() + pageIcons(page)),
            monochrome = manifest?.monochrome.orEmpty().sortedByDescending { it.size }.distinctBy { it.url },
            hasManifest = manifest != null,
            linkHandlers = manifest?.protocolHandlers.orEmpty(),
            scopeHosts = manifest?.scopeExtensions.orEmpty(),
            fileHandlers = manifest?.fileHandlers.orEmpty(),
            orientation = manifest?.orientation,
        )
    }

    /** `<link rel=apple-touch-icon>`, `<link rel=icon>`, then `/favicon.ico` as last resort. */
    fun pageIcons(page: PageInfo): List<IconRef> {
        val out = mutableListOf<IconRef>()
        for (l in page.links) {
            val rels = l.rel.lowercase().split(' ', '\t', '\n').toSet()
            val source = when {
                HtmlPageReader.SHARE_IMAGE_REL in rels -> IconSource.SHARE_IMAGE
                "apple-touch-icon" in rels || "apple-touch-icon-precomposed" in rels -> IconSource.APPLE_TOUCH
                "icon" in rels -> IconSource.LINK
                else -> continue
            }
            // apple-touch-icon without sizes is 180x180 by convention.
            val size = Sizes.largest(l.sizes).takeIf { it > 0 } ?: if (source == IconSource.APPLE_TOUCH) 180 else 0
            out += IconRef(l.href, size, l.type.lowercase().ifEmpty { null }, maskable = false, source = source)
        }
        Urls.origin(page.url)?.let { out += IconRef("$it/favicon.ico", 0, null, false, IconSource.FAVICON) }
        return out
    }

    /**
     * Best first: large maskable icons (made for adaptive launcher icons), then other large icons,
     * then everything else by size. An SVG without declared size scales to any size, so it counts
     * as large. SVGs stay in the list: the shell can draw them in the WebView; the manager skips
     * them ([IconRef.decodable]). Duplicates by URL are removed.
     */
    fun rankIcons(icons: List<IconRef>): List<IconRef> {
        fun size(i: IconRef) = if (i.isSvg && i.size == 0) SVG_SIZE else i.size
        fun tier(i: IconRef) = when {
            i.maskable && size(i) >= GOOD_SIZE -> 0
            i.source == IconSource.SHARE_IMAGE -> 3
            size(i) >= GOOD_SIZE -> 1
            else -> 2
        }
        return icons
            .sortedWith(compareBy<IconRef>({ tier(it) }, { -size(it) }, { it.source.ordinal }))
            .distinctBy { it.url }
    }

    private const val SVG_SIZE = 512

    /**
     * A page title shortened to the site's name, since launcher labels have little room. Titles
     * join the page's name and the site's ("Feed | LinkedIn", "Newest Questions - Stack Overflow"),
     * in either order: the part that matches the site's address wins ("LinkedIn"); with none, the
     * first part. Taking the first part always named LinkedIn's app after its "Feed".
     */
    internal fun shortenTitle(title: String, host: String): String {
        val parts = title.split(" | ", " – ", " — ", " - ", " · ").map { it.trim() }.filter { it.isNotEmpty() }
        if (parts.isEmpty()) return title.trim()
        fun bare(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
        val labels = host.lowercase().split('.').map(::bare).filter { it.length >= 4 }
        return parts.firstOrNull { p -> val b = bare(p); b.isNotEmpty() && labels.any { b.contains(it) || it.contains(b) && b.length >= 4 } }
            ?: parts.first()
    }
}
