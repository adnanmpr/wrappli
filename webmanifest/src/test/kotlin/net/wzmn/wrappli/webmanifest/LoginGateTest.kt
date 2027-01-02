package net.wzmn.wrappli.webmanifest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LoginGateTest {
    private val login = SiteLogin.split("http://me:secret@192.168.1.5:8080/").second!!
    private val host = "192.168.1.5"
    private val gate = LoginGate()

    @Test fun givenWhileAPageOfTheSiteIsOpened() {
        assertNull(gate.answer(login, host))
        gate.request("http://192.168.1.5:8080/a", mainFrame = true)
        assertEquals(login, gate.answer(login, host))
        assertNull(gate.answer(login, "192.168.1.6"))
        assertNull(gate.answer(null, host))
    }

    @Test fun anIpv6Address() {
        val six = SiteLogin.split("http://me:secret@[fe80::1]:8080/").second!!
        gate.request("http://[fe80::1]:8080/", mainFrame = true)
        assertEquals(six, gate.answer(six, "fe80::1"))
        assertEquals(six, gate.answer(six, "[fe80::1]"))
    }

    @Test fun notToWhatAShownPageAsksFor() {
        gate.request("http://192.168.1.5:8080/", mainFrame = true)
        gate.shown()
        gate.request("http://192.168.1.5:9000/picture", mainFrame = false)
        assertNull(gate.answer(login, host))
    }

    @Test fun notToAnotherPortOrScheme() {
        for (url in listOf("http://192.168.1.5:9000/", "https://192.168.1.5:8080/", "http://192.168.1.5/")) {
            gate.request(url, mainFrame = true)
            assertNull(gate.answer(login, host))
        }
    }

    @Test fun notAfterARedirectToAnotherPort() {
        gate.request("http://192.168.1.5:8080/go", mainFrame = true)
        gate.redirect("http://192.168.1.5:9000/")
        assertNull(gate.answer(login, host))
    }

    @Test fun givenAfterARedirectWithinTheSite() {
        gate.request("http://192.168.1.5:8080/go", mainFrame = true)
        gate.redirect("http://192.168.1.5:8080/there")
        assertEquals(login, gate.answer(login, host))
    }

    @Test fun notWhileThePageBeforeWaitsForAnotherPort() {
        gate.request("http://192.168.1.5:9000/picture", mainFrame = false)
        gate.request("http://192.168.1.5:8080/next", mainFrame = true)
        assertNull(gate.answer(login, host))
        gate.shown()
        gate.request("http://192.168.1.5:8080/next", mainFrame = true)
        assertEquals(login, gate.answer(login, host))
    }

    @Test fun otherHostsAndTheSiteItselfDoNotStopIt() {
        gate.request("http://192.168.1.5:8080/picture", mainFrame = false)
        gate.request("https://example.org/picture", mainFrame = false)
        gate.request("http://192.168.1.5:8080/next", mainFrame = true)
        assertEquals(login, gate.answer(login, host))
    }

    @Test fun notForASentForm() {
        gate.request("http://192.168.1.5:8080/send", mainFrame = true, method = "POST")
        gate.redirect("http://192.168.1.5:8080/there")
        assertNull(gate.answer(login, host))
    }
}
