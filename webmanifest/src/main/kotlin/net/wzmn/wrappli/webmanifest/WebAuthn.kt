package net.wzmn.wrappli.webmanifest

import java.io.ByteArrayOutputStream
import java.net.URI
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.interfaces.ECPublicKey

/**
 * The bytes of a passkey (WebAuthn Level 2/3), without any Android: which site may use one, the note
 * that is signed (client data) and the authenticator's answer. The keys and signing are the app's.
 *
 * Only ES256 (P-256), the one algorithm every site accepts and Android's secure hardware has.
 */
object WebAuthn {
    const val ES256 = -7

    /**
     * The rp id a page may use: its own host, or a parent domain of it that is one site's
     * ("login.example.com" → "example.com"), never a suffix many sites share ("co.uk", "github.io").
     * [origin] must be the browser engine's word, never the page's. Null: refused.
     */
    fun rpId(origin: String, asked: String?): String? {
        val uri = runCatching { URI(origin) }.getOrNull() ?: return null
        if (uri.scheme != "https") return null
        val host = uri.host?.lowercase() ?: return null
        // An address is not a domain: passkeys need a name.
        if (host.startsWith("[") || host.all { it.isDigit() || it == '.' } || '.' !in host) return null
        if (asked.isNullOrEmpty() || asked == host) return host
        if (!host.endsWith(".$asked") || asked.startsWith(".")) return null
        return asked.takeIf { !isShared(it) }
    }

    /** A suffix under which different owners have their sites. */
    private fun isShared(domain: String): Boolean {
        val parts = domain.split('.')
        if (parts.size < 2) return true
        if (domain in SHARED_HOSTS) return true
        // co.uk, com.au, ac.il, gov.br…: a known second level under a two-letter country.
        return parts.size == 2 && parts[1].length == 2 && parts[0] in SECOND_LEVELS
    }

    /** Only names no single site is known by: "web.de" and "id.me" are sites. */
    private val SECOND_LEVELS = setOf("co", "com", "net", "org", "edu", "gov", "mil", "gob", "gouv", "govt", "muni", "k12", "idf", "ltd", "plc", "nhs", "police", "sch", "asso", "nom", "ac", "or", "ne", "go", "gv")

    /** Where anyone gets a name of their own (the "private" part of the public suffix list, the common ones). */
    private val SHARED_HOSTS = setOf(
        "me.uk", "id.au", "asn.au", "firm.in", "gen.in", "ind.in", "gen.nz", "adv.br", "blog.br", "eu.org",
        "github.io", "gitlab.io", "codeberg.page", "pages.dev", "workers.dev", "netlify.app", "vercel.app", "now.sh", "web.app", "firebaseapp.com",
        "herokuapp.com", "appspot.com", "run.app", "blogspot.com", "azurewebsites.net", "cloudapp.net", "cloudfront.net", "amazonaws.com", "onrender.com", "fly.dev",
        "surge.sh", "glitch.me", "repl.co", "replit.app", "replit.dev", "ngrok.io", "ngrok.app", "ngrok-free.app", "trycloudflare.com", "myshopify.com",
        "duckdns.org", "ddns.net", "no-ip.org", "dyndns.org", "dynv6.net", "hopto.org", "zapto.org", "synology.me", "myqnapcloud.com", "ts.net", "nip.io", "sslip.io",
        "wixsite.com", "weebly.com", "neocities.org", "bitbucket.io", "readthedocs.io", "deno.dev", "lovable.app", "streamlit.app", "hf.space",
    )

    /** The note that is signed, as browsers write it. */
    fun clientData(create: Boolean, challenge: String, origin: String): ByteArray {
        require(challenge.isNotEmpty() && challenge.all { it.isLetterOrDigit() && it.code < 128 || it == '-' || it == '_' }) { "bad challenge" }
        require('"' !in origin && '\\' !in origin) { "bad origin" }
        val type = if (create) "webauthn.create" else "webauthn.get"
        return """{"type":"$type","challenge":"$challenge","origin":"$origin","crossOrigin":false}""".toByteArray()
    }

    fun sha256(b: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(b)

    private const val USER_PRESENT = 0x01
    private const val USER_VERIFIED = 0x04
    private const val HAS_KEY = 0x40
    /** The key can be exported and restored elsewhere. Said at creation, and must then never change. */
    private const val CAN_BE_COPIED = 0x08

    /** At sign-in. No counter (0), as synced passkeys: sites then skip the check. */
    fun authenticatorData(rpId: String): ByteArray = head(rpId, USER_PRESENT or USER_VERIFIED or CAN_BE_COPIED)

    /** At creation: with the new passkey's id and public key. */
    fun authenticatorData(rpId: String, credentialId: ByteArray, key: ECPublicKey): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(head(rpId, USER_PRESENT or USER_VERIFIED or CAN_BE_COPIED or HAS_KEY))
        out.write(ByteArray(16)) // Which make of authenticator: not said.
        out.write(ByteBuffer.allocate(2).putShort(credentialId.size.toShort()).array())
        out.write(credentialId)
        out.write(coseKey(key))
        return out.toByteArray()
    }

    private fun head(rpId: String, flags: Int) = sha256(rpId.toByteArray()) + byteArrayOf(flags.toByte(), 0, 0, 0, 0)

    /** {1: 2 (EC2), 3: -7 (ES256), -1: 1 (P-256), -2: x, -3: y} */
    private fun coseKey(key: ECPublicKey): ByteArray =
        byteArrayOf(0xa5.toByte(), 0x01, 0x02, 0x03, 0x26, 0x20, 0x01, 0x21, 0x58, 0x20) + fixed32(key.w.affineX.toByteArray()) +
            byteArrayOf(0x22, 0x58, 0x20) + fixed32(key.w.affineY.toByteArray())

    /** A number's bytes as exactly 32 (Java drops leading zeros, or adds one for the sign). */
    private fun fixed32(b: ByteArray): ByteArray = when {
        b.size == 32 -> b
        b.size > 32 -> b.copyOfRange(b.size - 32, b.size)
        else -> ByteArray(32 - b.size) + b
    }

    /** {"fmt": "none", "attStmt": {}, "authData": …}: no maker's statement, as browsers send by default. */
    fun attestationObject(authData: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(0xa3)
        text(out, "fmt"); text(out, "none")
        text(out, "attStmt"); out.write(0xa0)
        text(out, "authData")
        if (authData.size < 256) { out.write(0x58); out.write(authData.size) }
        else { out.write(0x59); out.write(authData.size shr 8); out.write(authData.size and 0xff) }
        out.write(authData)
        return out.toByteArray()
    }

    private fun text(out: ByteArrayOutputStream, s: String) { out.write(0x60 or s.length); out.write(s.toByteArray()) }

    /** What the key signs. */
    fun signed(authData: ByteArray, clientData: ByteArray): ByteArray = authData + sha256(clientData)
}
