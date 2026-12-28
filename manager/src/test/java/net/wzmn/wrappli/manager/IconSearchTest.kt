package net.wzmn.wrappli.manager

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IconSearchTest {
    @Test fun namesMatchWhateverTheirSpelling() {
        assertEquals(0, IconSearch.rank(IconSearch.key("youtube-music"), IconSearch.key("YouTube Music")))
        assertTrue(IconSearch.rank("spotifydark", "spotify")!! < IconSearch.rank("yourspotify", "spotify")!!)
        assertNull(IconSearch.rank("github", "spotify"))
        assertNull(IconSearch.rank("max", "x"))
        assertNull(IconSearch.rank("anything", ""))
    }

    @Test fun readsBothLists() {
        val d = IconSearch.dashboard("""{"png":["spotify.png","notes.txt"],"svg":["spotify.svg"]}""")
        assertEquals(listOf("https://cdn.jsdelivr.net/gh/homarr-labs/dashboard-icons/png/spotify.png"), d.map { it.url })
        val s = IconSearch.simple("""[{"title":"Node.js","slug":"nodedotjs","hex":"5FA04E"},{"title":"Bad","slug":"../x","hex":"0"}]""")
        assertEquals(listOf(IconSearch.Found("Simple Icons", "Node.js", "https://cdn.jsdelivr.net/npm/simple-icons/icons/nodedotjs.svg", 0xff5FA04E.toInt())), s)
    }

    @Test fun firstNamesAreTheAppsAndItsSites() {
        assertEquals(listOf("My music", "spotify"), IconSearch.firstNames("My music", "https://open.spotify.com/"))
        assertEquals(listOf("Spotify"), IconSearch.firstNames("Spotify", "https://open.spotify.com/"))
        assertEquals(listOf("Home"), IconSearch.firstNames("Home", "https://192.168.1.5:8080/"))
    }

    @Test
    fun aMoveAfterAClosedShapeStartsFromThatShapesBeginning() {
        assertEquals("M 2.0 3.0 h 5 v 5 Z M 3.0 4.0 l 1 1 ", IconSearch.plainPath("M2 3h5v5zm1 1 1 1"))
        assertEquals("M 2.0 3.0 h 5 Z M 2.0 3.0 l 1 1 ", IconSearch.plainPath("M2,3h5zl1,1"))
    }

    @Test
    fun anArcsFlagsMayHaveNoSpaceAfterThem() {
        assertEquals("M 1.0 1.0 a .077 .077 0 0 0 -.0785 -.037 a 1 1 0 0 1 .5 .5 ", IconSearch.plainPath("M1 1a.077.077 0 00-.0785-.037 1 1 0 01.5.5"))
    }

    @Test
    fun aBrandsDrawingIsOfferedBothWaysAndGivesItsColorToOthers() {
        val m = IconSearch.material("""[{"name":"facebook","tags":[]},{"name":"home"},{"name":"../x"}]""")
        assertEquals(listOf("facebook", "home"), m.map { it.title })
        val s = IconSearch.simple("""[{"title":"Facebook","slug":"facebook","hex":"0866FF"}]""")
        assertEquals(listOf(true, false), IconSearch.variants(s, emptyMap()).map { it.filled })
        val blue = 0xff0866ff.toInt()
        assertEquals(listOf(true, false), IconSearch.variants(m, mapOf("facebook" to blue)).map { it.color == blue })
        assertEquals(1, IconSearch.selfhst("""[{"Name":"Spotify","Reference":"spotify","PNG":"Yes"},{"Name":"A","Reference":"a","PNG":"No"}]""").size)
    }
}
