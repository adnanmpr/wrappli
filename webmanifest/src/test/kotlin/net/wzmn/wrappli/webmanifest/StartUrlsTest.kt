package net.wzmn.wrappli.webmanifest

import org.junit.Assert.assertEquals
import org.junit.Test

class StartUrlsTest {
    @Test fun mainPageLosesEveryParameter() {
        assertEquals("https://www.pinterest.com/", StartUrls.clean("https://www.pinterest.com/?utm_source=homescreen_icon"))
        assertEquals("https://example.com/", StartUrls.clean("https://example.com/?source=pwa&lang=en"))
        assertEquals("https://example.com/#/home", StartUrls.clean("https://example.com/?a=1#/home"))
    }

    @Test fun otherPagesLoseOnlyTracking() {
        assertEquals("https://example.com/app?mode=pwa", StartUrls.clean("https://example.com/app?utm_source=pwa&mode=pwa&fbclid=x"))
        assertEquals("https://example.com/app", StartUrls.clean("https://example.com/app?utm_medium=a&UTM_campaign=b"))
        assertEquals("https://example.com/app?x=1#top", StartUrls.clean("https://example.com/app?x=1&gclid=2#top"))
    }

    @Test fun nothingToClean() {
        assertEquals("https://example.com/", StartUrls.clean("https://example.com/"))
        assertEquals("https://example.com/mail/u/0", StartUrls.clean("https://example.com/mail/u/0"))
    }

    @Test fun manifestStartIsCleaned() {
        val page = PageInfo(url = "https://www.pinterest.com/", title = "Pinterest", siteName = null, themeColor = null, links = emptyList(), manifestUrl = null)
        val m = WebManifestParser.parse("""{"start_url":"/?utm_source=homescreen_icon"}""", "https://www.pinterest.com/manifest.json", "https://www.pinterest.com/")
        assertEquals("https://www.pinterest.com/", SiteMetadataResolver.resolve(page, m).startUrl)
    }
}
