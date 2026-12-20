package net.wzmn.wrappli.webmanifest

import org.jsoup.Jsoup

/** Reads [PageInfo] from raw HTML. Used by the manager; the shell reads the live DOM instead. */
object HtmlPageReader {
    /** The `rel` given to the page's `og:image` among its links (also by the shell's page script). */
    const val SHARE_IMAGE_REL = "share-image"

    fun read(html: String, pageUrl: String): PageInfo {
        val doc = Jsoup.parse(html, pageUrl)
        val links = doc.select("link[rel][href]").map { e ->
            RawLink(e.absUrl("href"), e.attr("rel"), e.attr("sizes"), e.attr("type"))
        }.filter { it.href.isNotEmpty() } +
            // The link preview's picture: sometimes the only large square logo a site has (ynet: 200 px, its favicon 64).
            listOfNotNull(doc.selectFirst("meta[property=og:image][content]")?.absUrl("content")?.takeIf { it.isNotEmpty() }?.let { RawLink(it, SHARE_IMAGE_REL, "", "") })
        val manifest = links.firstOrNull { "manifest" in it.rel.lowercase().split(' ') }?.href
        return PageInfo(
            url = pageUrl,
            title = doc.title().trim().ifEmpty { null },
            themeColor = doc.selectFirst("meta[name=theme-color][content]")?.attr("content"),
            manifestUrl = manifest,
            links = links.filter { "manifest" !in it.rel.lowercase().split(' ') },
            siteName = PageMarks.SITE_NAME_SELECTORS.firstNotNullOfOrNull { doc.selectFirst(it)?.attr("content")?.trim()?.ifEmpty { null } },
            blocked = PageMarks.BOT_CHECK_SELECTORS.any { doc.selectFirst(it) != null } || PageMarks.isBotCheckTitle(doc.title()),
            signIn = PageMarks.SIGN_IN_SELECTORS.any { doc.selectFirst(it) != null },
        )
    }
}
