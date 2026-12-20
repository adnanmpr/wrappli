package net.wzmn.wrappli.webmanifest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SiteMetadataResolverTest {
    private val html = """
        <html><head>
          <title>Inbox – Example Mail</title>
          <meta name="theme-color" content="#336699">
          <link rel="manifest" href="/manifest.json">
          <link rel="icon" href="/favicon-32.png" sizes="32x32">
          <link rel="icon" href="/logo.svg" type="image/svg+xml">
          <link rel="apple-touch-icon" href="/apple.png">
        </head><body></body></html>
    """.trimIndent()
    private val pageUrl = "https://www.example.com/inbox"

    @Test fun htmlReaderFindsLinks() {
        val page = HtmlPageReader.read(html, pageUrl)
        assertEquals("https://www.example.com/manifest.json", page.manifestUrl)
        assertEquals("Inbox – Example Mail", page.title)
        assertEquals("#336699", page.themeColor)
        assertEquals(3, page.links.size)
    }

    @Test fun withoutManifestUsesPage() {
        val meta = SiteMetadataResolver.resolve(HtmlPageReader.read(html, pageUrl), null)
        assertEquals("Example Mail", meta.label)
        assertEquals(pageUrl, meta.startUrl)
        assertEquals("https://www.example.com/", meta.scope)
        assertEquals(0xff336699.toInt(), meta.themeColor)
        assertFalse(meta.hasManifest)
        // a scalable SVG first, then apple-touch-icon (180 by convention), the 32px favicon, favicon.ico last
        assertEquals(
            listOf(
                "https://www.example.com/logo.svg", "https://www.example.com/apple.png",
                "https://www.example.com/favicon-32.png", "https://www.example.com/favicon.ico",
            ),
            meta.icons.map { it.url },
        )
        assertEquals(listOf(false, true, true, true), meta.icons.map { it.decodable })
    }

    @Test fun manifestWinsAndMaskableFirst() {
        val page = HtmlPageReader.read(html, pageUrl)
        val manifest = WebManifestParser.parse(
            """{"name":"Example Mail","short_name":"Mail","theme_color":"#000000",
               "icons":[{"src":"/i/512.png","sizes":"512x512"},{"src":"/i/m192.png","sizes":"192x192","purpose":"maskable"},
                        {"src":"/i/m48.png","sizes":"48x48","purpose":"maskable"}]}""",
            page.manifestUrl!!, page.url,
        )
        val meta = SiteMetadataResolver.resolve(page, manifest)
        assertEquals("Mail", meta.label)
        assertEquals(0xff000000.toInt(), meta.themeColor)
        assertTrue(meta.hasManifest)
        assertEquals("https://www.example.com/i/m192.png", meta.icons[0].url)
        assertEquals("https://www.example.com/i/512.png", meta.icons[1].url)
        assertEquals("https://www.example.com/logo.svg", meta.icons[2].url)
        assertEquals("https://www.example.com/apple.png", meta.icons[3].url)
    }

    @Test fun titleShortenedToTheSiteName() {
        assertEquals("LinkedIn", SiteMetadataResolver.shortenTitle("Feed | LinkedIn", "linkedin.com"))
        assertEquals("Stack Overflow", SiteMetadataResolver.shortenTitle("Newest Questions - Stack Overflow", "stackoverflow.com"))
        assertEquals("Gmail", SiteMetadataResolver.shortenTitle("Inbox (3) - me@example.org - Gmail", "mail.google.com"))
        assertEquals("Telegram Web", SiteMetadataResolver.shortenTitle("Telegram Web", "web.telegram.org"))
        assertEquals("Front page", SiteMetadataResolver.shortenTitle("Front page | Daily Paper", "news.example.com"))
    }

    @Test fun labelFallsBackToHost() {
        val meta = SiteMetadataResolver.resolve(PageInfo("https://www.example.org/", null, null, null, emptyList()), null)
        assertEquals("example.org", meta.label)
    }

    @Test fun pageInfoJsonRoundTrip() {
        val page = HtmlPageReader.read(html, pageUrl)
        assertEquals(page, PageInfo.fromJson(Json.parseObject(Json.write(page.toJson()))))
    }

    @Test fun metadataJsonRoundTrip() {
        val meta = SiteMetadataResolver.resolve(HtmlPageReader.read(html, pageUrl), null)
        // The icons' addresses travel too (for "Icons from the site"), without their declared type.
        assertEquals(meta.copy(icons = meta.icons.map { it.copy(type = null) }), SiteMetadata.fromJson(Json.parseObject(Json.write(meta.toJson()))))
    }
}
