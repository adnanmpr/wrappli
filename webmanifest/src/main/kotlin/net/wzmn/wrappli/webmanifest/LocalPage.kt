package net.wzmn.wrappli.webmanifest

import org.jsoup.Jsoup

/** What an HTML file says about itself, for an app made from it: name, color and icons inside the file. */
data class LocalPage(val title: String?, val themeColor: Int?, val iconDataUrls: List<String>) {
    companion object {
        fun read(html: String): LocalPage {
            val doc = Jsoup.parse(html)
            val title = doc.title().trim().ifEmpty { null }
                ?: PageMarks.SITE_NAME_SELECTORS.firstNotNullOfOrNull { doc.selectFirst(it)?.attr("content")?.trim()?.ifEmpty { null } }
            val theme = CssColor.parse(doc.selectFirst("meta[name=theme-color]")?.attr("content"))
            // Only pictures inside the file itself: a file has no site to fetch the others from.
            val icons = doc.select("link[rel~=(?i)(icon|apple-touch-icon)]").map { it.attr("href").trim() }
                .filter { it.startsWith("data:image/", ignoreCase = true) }
            return LocalPage(title, theme, icons)
        }
    }
}
