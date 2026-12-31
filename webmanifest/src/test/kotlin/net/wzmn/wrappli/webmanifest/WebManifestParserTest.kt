package net.wzmn.wrappli.webmanifest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebManifestParserTest {
    private val doc = "https://mail.example.com/inbox/today"
    private val manifestUrl = "https://mail.example.com/static/app.webmanifest"

    private fun parse(json: String) = WebManifestParser.parse(json, manifestUrl, doc)

    @Test fun fullManifest() {
        val m = parse(
            """{"name":"Example Mail","short_name":"Mail","start_url":"/inbox/?src=pwa","scope":"/inbox/",
               "display":"standalone","theme_color":"#1a73e8","background_color":"white",
               "icons":[{"src":"icons/192.png","sizes":"192x192","type":"image/png"},
                        {"src":"icons/m512.png","sizes":"512x512","purpose":"any maskable"}]}""",
        )
        assertEquals("Example Mail", m.name)
        assertEquals("Mail", m.shortName)
        assertEquals("https://mail.example.com/inbox/?src=pwa", m.startUrl)
        assertEquals("https://mail.example.com/inbox/", m.scope)
        assertEquals("standalone", m.display)
        assertEquals(0xff1a73e8.toInt(), m.themeColor)
        assertEquals(0xffffffff.toInt(), m.backgroundColor)
        // icon URLs resolve against the manifest URL, not the document
        assertEquals("https://mail.example.com/static/icons/192.png", m.icons[0].url)
        assertTrue(m.icons[1].maskable)
        assertEquals(512, m.icons[1].size)
    }

    @Test fun startUrlFromOtherOriginFallsBackToDocument() {
        assertEquals(doc, parse("""{"start_url":"https://evil.example.net/"}""").startUrl)
    }

    @Test fun defaultsWhenEmpty() {
        val m = parse("{}")
        assertEquals(doc, m.startUrl)
        assertEquals("https://mail.example.com/inbox/", m.scope)
        assertEquals("browser", m.display)
        assertNull(m.name)
        assertTrue(m.icons.isEmpty())
    }

    @Test fun scopeThatDoesNotContainStartUrlIsIgnored() {
        val m = parse("""{"start_url":"/app/","scope":"/other/"}""")
        assertEquals("https://mail.example.com/app/", m.scope)
    }

    @Test fun invalidMembersAreIgnored() {
        val m = parse("""{"name":5,"display":"weird","theme_color":"nope","icons":"x"}""")
        assertNull(m.name)
        assertEquals("browser", m.display)
        assertNull(m.themeColor)
        assertTrue(m.icons.isEmpty())
    }

    @Test fun monochromeOnlyIconsAreKeptApart() {
        val m = parse("""{"icons":[{"src":"a.png","purpose":"monochrome"},{"src":"b.png"},{"src":"c.png","purpose":"any monochrome"}]}""")
        assertEquals(listOf("https://mail.example.com/static/b.png", "https://mail.example.com/static/c.png"), m.icons.map { it.url })
        assertFalse(m.icons[0].maskable)
        assertEquals(listOf("https://mail.example.com/static/a.png"), m.monochrome.map { it.url })
        assertEquals(IconSource.MONOCHROME, m.monochrome[0].source)
    }

    @Test(expected = JsonException::class) fun notJson() { parse("<html>") }
}

class ManifestActionsTest {
    private val doc = "https://app.example.com/"
    private val manifestUrl = "https://app.example.com/manifest.json"

    @Test fun shortcutsInScopeOnly() {
        val m = WebManifestParser.parse(
            """{"start_url":"/","scope":"/","shortcuts":[
                 {"name":"New message","short_name":"New","url":"/compose","icons":[{"src":"/i/new.png","sizes":"96x96"}]},
                 {"name":"Elsewhere","url":"https://other.example.net/"},
                 {"url":"/no-name"}]}""",
            manifestUrl, doc,
        )
        assertEquals(1, m.shortcuts.size)
        val s = m.shortcuts[0]
        assertEquals("New message", s.name)
        assertEquals("New", s.shortName)
        assertEquals("https://app.example.com/compose", s.url)
        assertEquals("https://app.example.com/i/new.png", s.icons.single().url)
    }

    @Test fun shareTargetGet() {
        val t = WebManifestParser.parse(
            """{"share_target":{"action":"/share?x=1","params":{"title":"t","text":"body","url":"link"}}}""",
            manifestUrl, doc,
        ).shareTarget!!
        assertEquals("GET", t.method)
        assertEquals(
            "https://app.example.com/share?x=1&t=Hi&body=look+https%3A%2F%2Fa.example%2Fp&link=https%3A%2F%2Fa.example%2Fp",
            t.getUrl("Hi", "look https://a.example/p"),
        )
    }

    @Test fun shareTargetPostAndFiles() {
        val t = WebManifestParser.parse(
            """{"share_target":{"action":"share","method":"post","enctype":"multipart/form-data",
                "params":{"text":"text","files":[{"name":"f","accept":["image/*"]}]}}}""",
            manifestUrl, doc,
        ).shareTarget!!
        assertEquals("POST", t.method)
        assertEquals("multipart/form-data", t.enctype)
        assertTrue(t.takesFiles)
        assertEquals("text=a+b", t.query(null, "a b"))
    }

    @Test fun shareTargetOutsideScopeIgnored() {
        assertNull(WebManifestParser.parse("""{"share_target":{"action":"https://evil.example.net/s"}}""", manifestUrl, doc).shareTarget)
    }

    @Test fun protocolHandlers() {
        val m = WebManifestParser.parse(
            """{"protocol_handlers":[
                 {"protocol":"web+mail","url":"/compose?to=%s"},
                 {"protocol":"MAILTO","url":"https://app.example.com/compose?to=%s"},
                 {"protocol":"https","url":"/x?u=%s"},
                 {"protocol":"web+evil","url":"https://evil.example.net/?u=%s"},
                 {"protocol":"web+none","url":"/no-placeholder"}]}""",
            manifestUrl, doc,
        )
        assertEquals(
            listOf(
                LinkHandler("web+mail", "https://app.example.com/compose?to=%s"),
                LinkHandler("mailto", "https://app.example.com/compose?to=%s"),
            ),
            m.protocolHandlers,
        )
        assertEquals(
            "https://app.example.com/compose?to=mailto%3Aa%40b.c%3Fsubject%3Dhi%20there",
            m.protocolHandlers[1].target("mailto:a@b.c?subject=hi there"),
        )
    }

    @Test fun orientation() {
        fun of(json: String) = WebManifestParser.parse(json, manifestUrl, doc).orientation
        assertEquals("landscape", of("""{"orientation":" Landscape "}"""))
        assertEquals("portrait-primary", of("""{"orientation":"portrait-primary"}"""))
        // Asking for any is asking for nothing; so is a value no browser knows.
        for (none in listOf("""{}""", """{"orientation":"any"}""", """{"orientation":"sideways"}""", """{"orientation":1}""")) assertEquals(null, of(none))
    }
}
