package net.wzmn.wrappli.webmanifest

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64

class SecretsFileTest {
    private val pair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
    private val id = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32) { 7 })
    private fun entry(rpId: String = "example.com", key: ByteArray = pair.private.encoded, userId: String = "YWJj") = SecretsFile.Passkey(id, rpId, userId, "דנה \"x\"", 5, key)
    private val login = SecretsFile.Password("https://example.com:8443", "dana", "p\"1\\ש", 9)
    private val password = "correct horse".toCharArray()

    @Test fun comesBackAndStillSigns() {
        val file = SecretsFile.write(SecretsFile.Contents(listOf(login), listOf(entry())), password, 1000)
        val e = SecretsFile.read(file, password).also { c -> assertEquals(listOf(login.origin, login.user, login.password, 9L), c.passwords.single().let { listOf(it.origin, it.user, it.password, it.created) }) }.passkeys.single()
        assertEquals(listOf(id, "example.com", "YWJj", "דנה \"x\"", 5L), listOf(e.id, e.rpId, e.userId, e.userName, e.created))
        val sig = Signature.getInstance("SHA256withECDSA").run { initSign(SecretsFile.privateKey(e.key)); update(id.toByteArray()); sign() }
        assertTrue(Signature.getInstance("SHA256withECDSA").run { initVerify(pair.public); update(id.toByteArray()); verify(sig) })
        assertFalse("nothing readable in the file", String(file, Charsets.ISO_8859_1).contains("example.com"))
    }

    @Test fun wrongPasswordAndDamage() {
        val file = SecretsFile.write(SecretsFile.Contents(listOf(login), listOf(entry())), password, 1000)
        assertThrows(SecretsFile.WrongPassword::class.java) { SecretsFile.read(file, "other".toCharArray()) }
        for (at in listOf(15, 40, file.size - 1)) assertThrows(SecretsFile.WrongPassword::class.java) { SecretsFile.read(file.copyOf().also { it[at] = (it[at] + 1).toByte() }, password) }
        for (bad in listOf(ByteArray(0), "hello".toByteArray(), ByteArray(500), file.copyOf(40))) assertThrows(SecretsFile.NotSecrets::class.java) { SecretsFile.read(bad, password) }
    }

    @Test fun badEntriesAreLeftOutAndTheRestKept() {
        for (e in listOf(entry(rpId = "localhost"), entry(rpId = "a.com/x"), entry(key = ByteArray(40)), entry(userId = ""), entry(userId = "YW Jj"))) {
            val c = SecretsFile.read(SecretsFile.write(SecretsFile.Contents(listOf(login), listOf(e, entry())), password, 1000), password)
            assertEquals(listOf(1, 1, 1), listOf(c.passwords.size, c.passkeys.size, c.skipped))
        }
        for (o in listOf("example.com", "https://example.com/", "https://a@example.com", "javascript:1", "file:///x", ""))
            assertThrows(SecretsFile.NotSecrets::class.java) { SecretsFile.read(SecretsFile.write(SecretsFile.Contents(listOf(SecretsFile.Password(o, "u", "p", 0)), emptyList()), password, 1000), password) }
        assertTrue(SecretsFile.isOrigin("http://192.168.1.4:8080") && SecretsFile.isOrigin("https://[::1]:1"))
    }

    @Test fun oneKeyCannotStandInForAnother() {
        val k = ByteArray(32) { 1 }
        val sealed = SecretsFile.seal(k, pair.private.encoded, "a|example.com".toByteArray())
        assertArrayEquals(pair.private.encoded, SecretsFile.open(k, sealed, "a|example.com".toByteArray()))
        assertThrows(javax.crypto.AEADBadTagException::class.java) { SecretsFile.open(k, sealed, "a|evil.com".toByteArray()) }
    }

    @Test fun keePassForm() {
        val m = Json.parseObject(String(SecretsFile.forKeePass(entry())))
        assertEquals(setOf("relyingParty", "url", "username", "credentialId", "userHandle", "privateKey"), m.keys)
        val pem = m["privateKey"] as String
        assertTrue(pem.startsWith("-----BEGIN PRIVATE KEY-----\n") && pem.trim().endsWith("-----END PRIVATE KEY-----"))
        assertArrayEquals(pair.private.encoded, Base64.getMimeDecoder().decode(pem.lines().filter { !it.startsWith("-") }.joinToString("")))
    }
}
