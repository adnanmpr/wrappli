package net.wzmn.wrappli.webmanifest

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The rules file must decide exactly as the list's text does. */
class AdRulesFileTest {
    private val list = """
        [Adblock Plus 2.0]
        ! a comment
        ||doubleclick.net^
        ||tracker.example^${'$'}third-party
        ||news.example/ads/*
        ||news.example/promo/
        @@||doubleclick.net/allowed^
        @@/banner-ad.good
        /banner-ad.
        -ad-300x250-
        ||popups.example^${'$'}popup
        ||onlyon.example^${'$'}domain=site.co.il|~sub.site.co.il
        @@||trusted.example^${'$'}document
        @@||plain.example^${'$'}generichide
        ##.ad-box
        ##.ad-box
        ###sidebar-ad
        ##.פרסומת
        #@##never-this
        ###never-this
        site.co.il,other.example##.local-ad
        site.co.il#@#.ad-box
        ~other.com##.not-there
        app.example##body:style(overflow: auto !important;)
        example.org##div:-abp-has(.x)
    """.trimIndent()

    private fun bytes(text: String) = ByteArrayOutputStream().also { AdRulesFile.write(text, it) }.toByteArray()

    private fun compare(text: String, urls: Collection<String>, pages: Collection<String?>, sites: Collection<String>) {
        val a = AdFilters.parse(text)
        val b = AdRulesFile.read(ByteBuffer.wrap(bytes(text)))!!
        assertEquals(a.size, b.size)
        for (u in urls) for (p in pages) {
            assertEquals("$u on $p", a.blockingRule(u, p), b.blockingRule(u, p))
            assertEquals("$u on $p", a.blocks(u, p), b.blocks(u, p))
            assertEquals("$u on $p", a.excepted(u, p), b.excepted(u, p))
        }
        for (s in sites) { assertEquals(s, a.hiding(s), b.hiding(s)); assertEquals(s, a.pageAllowed(s), b.pageAllowed(s)) }
    }

    @Test fun sameAsTheText() = compare(
        list,
        listOf(
            "https://ad.doubleclick.net/x.js", "https://ad.doubleclick.net/allowed/x", "https://cdn.tracker.example/t.js",
            "https://news.example/ads/1.png", "https://news.example/promo/x", "https://news.example/a", "https://c.example/banner-ad.png",
            "https://c.example/banner-ad.good", "https://c.example/x-ad-300x250-y", "https://popups.example/", "https://onlyon.example/x", "nothing",
        ),
        listOf(null, "news.example", "www.tracker.example", "www.site.co.il", "sub.site.co.il", "www.trusted.example"),
        listOf("news.example", "www.site.co.il", "other.com", "x.other.example", "trusted.example", "plain.example", "app.example", "example.org"),
    )

    @Test fun answers() {
        val f = AdRulesFile.read(ByteBuffer.wrap(bytes(list)))!!
        assertTrue(f.blocks("https://ad.doubleclick.net/x.js", "news.example"))
        assertFalse(f.blocks("https://ad.doubleclick.net/allowed/x", "news.example"))
        assertEquals(listOf(".ad-box", "#sidebar-ad", ".פרסומת", ".not-there"), f.hiding("news.example"))
    }

    @Test fun notWhole() {
        val b = bytes(list)
        assertNotNull(AdRulesFile.read(ByteBuffer.wrap(b)))
        assertNull(AdRulesFile.read(ByteBuffer.wrap(b.copyOf(b.size - 1))))
        assertNull(AdRulesFile.read(ByteBuffer.wrap(b.copyOf(20))))
        assertNull(AdRulesFile.read(ByteBuffer.wrap(ByteArray(0))))
        assertNull(AdRulesFile.read(ByteBuffer.wrap(list.toByteArray())))
        assertEquals(0, AdRulesFile.read(ByteBuffer.wrap(bytes("")))!!.size)
    }

    @Test fun manyThreads() {
        val f = AdRulesFile.read(ByteBuffer.wrap(bytes(list)))!!
        val wrong = java.util.concurrent.atomic.AtomicInteger()
        (1..8).map { Thread { repeat(3000) { i ->
            if (!f.blocks("https://a$i.doubleclick.net/x", "n$i.example") || f.blocks("https://news.example/a$i", "news.example") || f.hiding("x$i.other.example").size != 5) wrong.incrementAndGet()
        } }.apply { start() } }.forEach { it.join() }
        assertEquals(0, wrong.get())
    }

    /** The real lists (WRAPPLI_ADLISTS, a folder of .txt files): an address made of every rule, and every site named in them. */
    @Test fun realLists() {
        val dir = System.getenv("WRAPPLI_ADLISTS")?.let { java.io.File(it) } ?: return
        val text = dir.listFiles { x: java.io.File -> x.name.endsWith(".txt") }!!.joinToString("\n") { it.readText() }
        val urls = LinkedHashSet<String>()
        val sites = LinkedHashSet<String>()
        for (raw in text.lineSequence()) when (val l = AdFilters.line(raw)) {
            is AdFilters.Line.Cosmetic -> { sites += l.on; sites += l.notOn }
            is AdFilters.Line.Page -> sites += l.host
            is AdFilters.Line.Net -> {
                val body = raw.trim().removePrefix("@@").substringBeforeLast('$').replace("*", "x").replace('^', '/')
                urls += if (l.host != null) "https://" + body.removePrefix("||").trimEnd('|') else "https://cdn.example/a" + body.trim('|') + "b"
            }
            null -> Unit
        }
        var t = System.nanoTime()
        fun ms() = ((System.nanoTime() - t) / 1_000_000).also { t = System.nanoTime() }
        val made = bytes(text)
        println("file ${made.size} bytes, made in ${ms()} ms; ${urls.size} addresses, ${sites.size} sites")
        val few = sites.filterIndexed { i, _ -> i % (sites.size / 1500 + 1) == 0 }
        compare(text, urls, listOf(null, "www.news-site.co.il", "youtube.com"), few)
        println("compared in ${ms()} ms")
        val f = AdRulesFile.read(ByteBuffer.wrap(made))!!
        val some = urls.take(3000)
        ms(); repeat(5) { some.forEach { f.blocks(it, "www.news-site.co.il") } }
        println("${ms() * 1000 / 15000} µs a request; blocked ${some.count { f.blocks(it, "www.news-site.co.il") }} of ${some.size}")
    }
}
