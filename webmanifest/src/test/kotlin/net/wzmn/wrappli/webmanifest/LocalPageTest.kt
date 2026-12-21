package net.wzmn.wrappli.webmanifest

import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull

class LocalPageTest {
    @Test fun titleColorAndInlineIcons() {
        val p = LocalPage.read("""<html><head><title> Budget </title><meta name="theme-color" content="#336699">
            <link rel="icon" href="data:image/png;base64,AAAA"><link rel="icon" href="/favicon.ico"></head></html>""")
        assertEquals("Budget", p.title)
        assertEquals(0xff336699.toInt(), p.themeColor)
        assertEquals(listOf("data:image/png;base64,AAAA"), p.iconDataUrls)
    }

    @Test fun nothingInIt() {
        val p = LocalPage.read("<p>hi</p>")
        assertNull(p.title)
        assertNull(p.themeColor)
        assertEquals(emptyList<String>(), p.iconDataUrls)
    }
}
