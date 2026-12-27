package net.wzmn.wrappli.webmanifest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinkDomainsTest {
    private fun file(vararg packages: String, sites: List<String> = emptyList()) = "[" + (
        packages.map { """{"relation":["delegate_permission/common.handle_all_urls"],"target":{"namespace":"android_app","package_name":"$it","sha256_cert_fingerprints":["AA"]}}""" } +
            sites.map { """{"relation":["delegate_permission/common.handle_all_urls"],"target":{"namespace":"web","site":"$it"}}""" }
        ).joinToString(",") + "]"

    private val telegram = file("org.telegram.messenger", "org.telegram.messenger.web")

    @Test fun sameAppsConfirm() {
        val files = mapOf(
            "https://telegram.org/.well-known/assetlinks.json" to telegram,
            "https://t.me/.well-known/assetlinks.json" to telegram,
            "https://telegram.me/.well-known/assetlinks.json" to telegram,
            "https://x.com/.well-known/assetlinks.json" to file("com.twitter.android"),
        )
        val c = LinkDomains.candidates("web.telegram.org", listOf("https://t.me/x", "https://telegram.me/", "https://x.com/telegram", "https://web.telegram.org/a/", "https://telegram.dog/"))
        assertEquals(listOf("t.me", "telegram.me", "x.com", "telegram.dog"), c)
        assertEquals(listOf("t.me", "telegram.me"), LinkDomains.confirmed("web.telegram.org", c) { files[it] })
    }

    @Test fun fileServerWithoutFrontPageIsNotAnAddress() {
        val linkedin = file("com.linkedin.android")
        val files = mapOf(
            "https://www.linkedin.com/.well-known/assetlinks.json" to linkedin,
            "https://dms.licdn.com/.well-known/assetlinks.json" to linkedin,
            "https://lnkd.in/.well-known/assetlinks.json" to linkedin,
        )
        val pages = setOf("lnkd.in")
        assertEquals(listOf("lnkd.in"), LinkDomains.confirmed("www.linkedin.com", listOf("dms.licdn.com", "lnkd.in"), { it in pages }) { files[it] })
    }

    @Test fun sharingOneAppIsNotEnough() {
        val site = LinkDomains.parse(file("a.app", "b.app"))
        assertFalse(LinkDomains.confirms("a.com", site, LinkDomains.parse(file("a.app"))))
        assertFalse(LinkDomains.confirms("a.com", LinkDomains.NONE, LinkDomains.NONE))
    }

    @Test fun webStatementNamingTheSiteConfirms() {
        val fbMe = LinkDomains.parse(file("com.other", sites = listOf("https://www.facebook.com.")))
        assertTrue(LinkDomains.confirms("m.facebook.com", LinkDomains.NONE, fbMe))
        assertTrue(LinkDomains.confirms("facebook.com", LinkDomains.NONE, fbMe))
        assertFalse(LinkDomains.confirms("notfacebook.com", LinkDomains.NONE, fbMe))
    }

    @Test fun siteFileHosts() {
        assertEquals(listOf("web.telegram.org", "telegram.org"), LinkDomains.siteFileHosts("web.telegram.org"))
        assertEquals(listOf("facebook.com", "www.facebook.com"), LinkDomains.siteFileHosts("facebook.com"))
    }

    @Test fun ownDomainAndJunkAreNotCandidates() {
        assertEquals(emptyList<String>(), LinkDomains.candidates("www.ynet.co.il", listOf("https://m.ynet.co.il/", "http://t.me/", "https://10.0.0.1/", "javascript:x", "https://localhost/")))
        assertEquals(listOf("t.me"), LinkDomains.candidates("a.com", listOf("https://t.me/", "https://b.com/"), skip = setOf("b.com")))
    }

    @Test fun declaredAppUrl() {
        assertEquals("tg://resolve?domain=telegram", LinkDomains.declaredAppUrl("""<meta property="al:android:url" content="tg://resolve?domain=telegram">"""))
        assertNull(LinkDomains.declaredAppUrl("<html></html>"))
    }

    @Test fun unreadableFileSaysNothing() {
        assertTrue(LinkDomains.parse("<html>").isEmpty)
    }
}

class LinksInTest {
    /** What the regular expressions found before the plain walk replaced them. */
    private fun old(html: String): List<String> {
        val anchors = Regex("""<a\s[^>]*href=["'](https://[^"'\s>]+)""", RegexOption.IGNORE_CASE).findAll(html).map { it.groupValues[1] }
        val any = Regex("""https://[A-Za-z0-9.-]+""").findAll(html).map { it.value }
        return (anchors + any).distinct().take(2000).toList()
    }

    @org.junit.Test fun sameAsBefore() {
        val html = """<html><body><a class="x" href="https://t.me/channel?x=1">t</a> <A HREF='https://fb.me/page'>f</A>
            text https://youtu.be/abc and <a
            href="https://example.com/a b">e</a> <a data-x="1">no</a> <link href="https://cdn.example.net/x.css">
            "https://json.example.org/path"</body></html>"""
        org.junit.Assert.assertEquals(old(html).toSet(), LinkDomains.linksIn(html).toSet())
    }

    @org.junit.Test fun realPageIsFast() {
        val path = System.getenv("WRAPPLI_PERF_HTML") ?: return
        val html = java.io.File(path).readText()
        val t = System.nanoTime()
        val found = LinkDomains.linksIn(html)
        println("PERF linksIn ${(System.nanoTime() - t) / 1_000_000} ms, ${found.size}")
        org.junit.Assert.assertEquals(old(html).toSet(), found.toSet())
    }

    @Test fun withAndWithoutWww() {
        assertEquals("www.youtube.com", LinkDomains.wwwTwin("youtube.com"))
        assertEquals("instagram.com", LinkDomains.wwwTwin("www.Instagram.com"))
        assertEquals("www.n12.co.il", LinkDomains.wwwTwin("n12.co.il"))
        assertEquals("n12.co.il", LinkDomains.wwwTwin("www.n12.co.il"))
        for (h in listOf("mail.google.com", "192.168.1.5", "nas.local", "router", "[fe80::1]", null)) assertEquals(null, LinkDomains.wwwTwin(h))
    }

    @Test fun guessedFaviconOfAnotherSite() {
        val own = IconRef("https://rcs.mako.co.il/n12.ico", 0, null, false, IconSource.LINK)
        val guess = IconRef("https://www.n12.co.il/favicon.ico", 0, null, false, IconSource.FAVICON)
        val all = listOf(own, guess)
        assertEquals(true, LinkDomains.isOthersFavicon(guess, all, "https://www.mako.co.il/favicon.ico"))
        assertEquals(false, LinkDomains.isOthersFavicon(guess, all, "https://static.n12.co.il/favicon.ico"))
        assertEquals(false, LinkDomains.isOthersFavicon(own, all, "https://www.mako.co.il/x.ico"))
        // The only picture there is: better than none.
        assertEquals(false, LinkDomains.isOthersFavicon(guess, listOf(guess), "https://www.mako.co.il/favicon.ico"))
    }
}
