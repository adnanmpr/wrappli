package net.wzmn.wrappli.webmanifest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdFiltersTest {
    private val f = AdFilters.parse(
        """
        [Adblock Plus 2.0]
        ! a comment
        ||doubleclick.net^
        ||tracker.example^${'$'}third-party
        ||news.example/ads/*
        @@||doubleclick.net/allowed^
        /banner-ad.
        ||popups.example^${'$'}popup
        ||onlyon.example^${'$'}domain=site.co.il|~sub.site.co.il
        @@||trusted.example^${'$'}document
        ##.ad-box
        ###sidebar-ad
        site.co.il##.local-ad
        site.co.il#@#.ad-box
        ~other.com##.not-there
        example.org##div:-abp-has(.x)
        example.org#?#.y
        """.trimIndent(),
    )

    @Test fun hosts() {
        assertTrue(f.blocks("https://ad.doubleclick.net/x.js", "news.example"))
        assertTrue(f.blocks("https://doubleclick.net/", "news.example"))
        assertFalse(f.blocks("https://notdoubleclick.net/", "news.example"))
        assertFalse(f.blocks("https://ad.doubleclick.net/allowed/x", "news.example"))
    }

    @Test fun thirdParty() {
        assertTrue(f.blocks("https://cdn.tracker.example/t.js", "news.example"))
        assertFalse(f.blocks("https://cdn.tracker.example/t.js", "www.tracker.example"))
    }

    @Test fun paths() {
        assertTrue(f.blocks("https://news.example/ads/1.png", "news.example"))
        assertFalse(f.blocks("https://news.example/article", "news.example"))
        assertTrue(f.blocks("https://cdn.example/img/banner-ad.png", "news.example"))
        assertFalse(f.blocks("https://cdn.example/img/mybanner-ad.png", "news.example"))
    }

    @Test fun optionsAndPages() {
        assertFalse(f.blocks("https://popups.example/x", "news.example")) // pop-up rules are left out
        assertTrue(f.blocks("https://onlyon.example/x", "www.site.co.il"))
        assertFalse(f.blocks("https://onlyon.example/x", "sub.site.co.il"))
        assertFalse(f.blocks("https://onlyon.example/x", "news.example"))
        assertFalse(f.blocks("https://ad.doubleclick.net/x.js", "www.trusted.example"))
        assertTrue(f.pageAllowed("trusted.example"))
    }

    @Test fun styles() {
        val s = AdFilters.parse(
            """
            app.example##body:style(overflow: auto !important;)
            app.example##.sheet:has(a[href*="play.google.com"])
            app.example##.x:style(background: url(https://t.example/p.png))
            app.example##.y:style(color: red} body{display:none)
            app.example##.z:upward(2):style(top: 0)
            """.trimIndent(),
        )
        assertEquals(listOf("body{overflow: auto !important;}", ".sheet:has(a[href*=\"play.google.com\"])"), s.hiding("www.app.example"))
    }

    @Test fun hiding() {
        assertEquals(listOf(".ad-box", "#sidebar-ad", ".not-there"), f.hiding("news.example"))
        assertEquals(listOf("#sidebar-ad", ".not-there", ".local-ad"), f.hiding("www.site.co.il"))
        assertEquals(listOf(".ad-box", "#sidebar-ad"), f.hiding("other.com"))
        assertTrue(f.hiding("trusted.example").isEmpty())
    }

    @Test fun registrable() {
        assertEquals("site.co.il", AdFilters.registrable("www.site.co.il"))
        assertEquals("example.com", AdFilters.registrable("a.b.example.com"))
    }

    /** The real lists, when downloaded to WRAPPLI_ADLISTS (a folder of .txt files). */
    @Test fun realLists() {
        val dir = System.getenv("WRAPPLI_ADLISTS")?.let { java.io.File(it) } ?: return
        val text = dir.listFiles { x: java.io.File -> x.name.endsWith(".txt") }!!.joinToString("\n") { it.readText() }
        val t0 = System.nanoTime()
        val real = AdFilters.parse(text)
        val parseMs = (System.nanoTime() - t0) / 1_000_000
        val t1 = System.nanoTime()
        val urls = listOf(
            "https://securepubads.g.doubleclick.net/tag/js/gpt.js", "https://www.news-site.co.il/news/x.htm",
            "https://www.googletagmanager.com/gtm.js?id=1", "https://img.news-site.co.il/2026/11/30/a.jpg",
            "https://cdn.taboola.com/libtrc/site/loader.js", "https://www.news-site.co.il/static/app.js",
        )
        val results = urls.map { real.blocks(it, "www.news-site.co.il") }
        repeat(1000) { urls.forEach { u -> real.blocks(u, "www.news-site.co.il") } }
        val matchUs = (System.nanoTime() - t1) / 1000 / 6000
        println(urls.map { real.blockingRule(it, "www.news-site.co.il") }); println("rules=${real.size} parse=${parseMs}ms match≈${matchUs}µs/request hide(site)=${real.hiding("www.news-site.co.il").size} $results")
        assertTrue(results[0]); assertFalse(results[1]); assertFalse(results[3]); assertFalse(results[5])
    }
}
