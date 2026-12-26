package net.wzmn.wrappli.webmanifest

import org.junit.Assert.assertEquals
import org.junit.Test

class LinkExceptionTest {
    private val list = listOf(
        LinkException("*.example.com", true), LinkException("*.int.example.com", false), LinkException("docs.int.example.com", true),
    )

    @Test fun closestDecides() {
        assertEquals(true, LinkException.outside(list, "mail.example.com"))
        assertEquals(false, LinkException.outside(list, "Mail.int.example.com"))
        assertEquals(true, LinkException.outside(list, "docs.int.example.com"))
        assertEquals(null, LinkException.outside(list, "example.org"))
        assertEquals(null, LinkException.outside(list, null))
        // A named host before any wildcard, also a longer one.
        assertEquals(false, LinkException.outside(listOf(LinkException("a.io", false), LinkException("*.a.io", true)), "a.io"))
    }

    @Test fun json() {
        assertEquals(list, LinkException.fromJson(Json.parseObject(Json.write(mapOf("x" to LinkException.toJson(list))))["x"]))
        assertEquals(emptyList<LinkException>(), LinkException.fromJson(listOf(mapOf("host" to "*.com", "outside" to true), "x", null)))
    }
}
