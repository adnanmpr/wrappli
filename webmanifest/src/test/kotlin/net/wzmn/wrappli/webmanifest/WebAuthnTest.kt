package net.wzmn.wrappli.webmanifest

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec

class WebAuthnTest {
    @Test fun ownHostAndParentsOfTheSameSite() {
        assertEquals("example.com", WebAuthn.rpId("https://example.com", null))
        assertEquals("example.com", WebAuthn.rpId("https://example.com", ""))
        assertEquals("login.example.com", WebAuthn.rpId("https://login.example.com:8443", null))
        assertEquals("example.com", WebAuthn.rpId("https://login.example.com", "example.com"))
        assertEquals("example.co.uk", WebAuthn.rpId("https://a.b.example.co.uk", "example.co.uk"))
        assertEquals("web.de", WebAuthn.rpId("https://login.web.de", "web.de"))
        assertEquals("id.me", WebAuthn.rpId("https://api.id.me", "id.me"))
        assertEquals("me.github.io", WebAuthn.rpId("https://me.github.io", "me.github.io"))
    }

    @Test fun anotherSiteIsRefused() {
        for ((origin, asked) in listOf(
            "https://evil.com" to "bank.com",
            "https://evilbank.com" to "bank.com",
            "https://bank.com.evil.com" to "bank.com",
            "https://bank.com" to "login.bank.com",
            "https://evil.co.uk" to "co.uk",
            "https://evil.co.il" to "co.il",
            "https://evil.com" to "com",
            "https://evil.github.io" to "github.io",
            "https://evil.pages.dev" to "pages.dev",
            "https://evil.com" to ".com",
            "https://evil.com" to "evil.com.",
            "https://bank.com@evil.com" to "bank.com",
        )) assertNull("$origin asks for $asked", WebAuthn.rpId(origin, asked))
    }

    @Test fun onlySecureNamedSites() {
        for (o in listOf("http://example.com", "https://192.168.1.4", "https://[::1]", "https://localhost", "null", "", "file://", "data:text/html,x"))
            assertNull(o, WebAuthn.rpId(o, null))
    }

    @Test fun clientDataCannotBeWrittenByThePage() {
        assertEquals("""{"type":"webauthn.get","challenge":"ab-_1","origin":"https://a.com","crossOrigin":false}""",
            String(WebAuthn.clientData(false, "ab-_1", "https://a.com")))
        assertThrows(IllegalArgumentException::class.java) { WebAuthn.clientData(false, """x","origin":"https://bank.com""", "https://evil.com") }
        assertThrows(IllegalArgumentException::class.java) { WebAuthn.clientData(false, "", "https://evil.com") }
    }

    /** Reads the answer back as a site's server does, for many keys (coordinates with leading zeros included). */
    @Test fun bytesAsTheSiteReadsThem() {
        val gen = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }
        val id = ByteArray(32) { it.toByte() }
        repeat(600) {
            val key = gen.generateKeyPair().public as ECPublicKey
            val a = WebAuthn.authenticatorData("example.com", id, key)
            assertEquals(37 + 16 + 2 + 32 + 77, a.size)
            assertArrayEquals(WebAuthn.sha256("example.com".toByteArray()), a.copyOfRange(0, 32))
            assertEquals(0x4d, a[32].toInt())
            assertEquals(32, a[54].toInt())
            assertArrayEquals(id, a.copyOfRange(55, 87))
            assertEquals(key.w.affineX, java.math.BigInteger(1, a.copyOfRange(97, 129)))
            assertEquals(key.w.affineY, java.math.BigInteger(1, a.copyOfRange(132, 164)))
            val o = WebAuthn.attestationObject(a)
            assertArrayEquals(a, o.copyOfRange(o.size - a.size, o.size))
            assertEquals("fmt", String(o, 2, 3))
            assertEquals(a.size, o[o.size - a.size - 1].toInt() and 0xff)
        }
    }

    @Test fun signInVerifies() {
        val pair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        val auth = WebAuthn.authenticatorData("example.com")
        assertEquals(37, auth.size)
        assertEquals(0x0d, auth[32].toInt())
        val client = WebAuthn.clientData(false, "abc", "https://example.com")
        val sig = Signature.getInstance("SHA256withECDSA").run { initSign(pair.private); update(WebAuthn.signed(auth, client)); sign() }
        assertTrue(Signature.getInstance("SHA256withECDSA").run { initVerify(pair.public); update(auth + WebAuthn.sha256(client)); verify(sig) })
    }
}
