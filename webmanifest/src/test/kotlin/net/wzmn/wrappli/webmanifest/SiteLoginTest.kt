package net.wzmn.wrappli.webmanifest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SiteLoginTest {
    private fun check(url: String, clean: String, user: String, password: String) {
        val (address, login) = SiteLogin.split(url)
        assertEquals(clean, address)
        assertEquals(user, login?.user)
        assertEquals(password, login?.password)
    }

    @Test fun takesTheLoginOut() {
        check("http://me:secret@192.168.1.5:8080/a?b=c#d", "http://192.168.1.5:8080/a?b=c#d", "me", "secret")
        check("http://:secret@192.168.1.5:8080/", "http://192.168.1.5:8080/", "", "secret")
        check("https://me@example.org", "https://example.org", "me", "")
        check("http://me:secret@[fe80::1]:8080/", "http://[fe80::1]:8080/", "me", "secret")
    }

    @Test fun decodesTheLogin() {
        check("http://a%40b:x%3Ay%2Fz@example.org/", "http://example.org/", "a@b", "x:y/z")
        check("http://me:a+b:c@example.org/", "http://example.org/", "me", "a+b:c")
        check("http://me:p@ss@example.org/", "http://example.org/", "me", "p@ss")
        check("http://me:100%@example.org/", "http://example.org/", "me", "100%")
    }

    @Test fun leavesOtherAddressesAlone() {
        for (url in listOf("https://example.org/@me", "https://example.org?to=a@b.c", "https://example.org/#a@b", "https://example.org/", "about:blank")) {
            val (address, login) = SiteLogin.split(url)
            assertEquals(url, address)
            assertNull(login)
        }
        assertEquals("http://example.org/" to null, SiteLogin.split("http://@example.org/"))
    }

    @Test fun onlyForItsOwnSite() {
        val login = SiteLogin.split("http://me:secret@192.168.1.5:8080/").second!!
        assertTrue(login.isFor("http://192.168.1.5:8080/requests/status.json"))
        assertFalse(login.isFor("http://192.168.1.5:9000/"))
        assertFalse(login.isFor("https://192.168.1.5:8080/"))
        assertFalse(login.isFor("http://192.168.1.6:8080/"))
        assertFalse(login.isFor("http://192.168.1.5:8080@evil.example/"))
        assertTrue(SiteLogin.split("https://me:x@Example.org/").second!!.isFor("https://example.org:443/a"))
    }

    @Test fun comparesByValueAndHidesThePassword() {
        fun login(url: String) = SiteLogin.split(url).second
        assertEquals(login("http://me:secret@example.org/a"), login("http://me:secret@example.org/b"))
        assertNotEquals(login("http://me:secret@example.org/"), login("http://me:other@example.org/"))
        assertFalse("secret" in login("http://me:secret@example.org/").toString())
    }
}
