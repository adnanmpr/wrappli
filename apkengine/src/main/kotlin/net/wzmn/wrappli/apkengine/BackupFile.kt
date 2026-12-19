package net.wzmn.wrappli.apkengine

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.security.SecureRandom
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * A password-protected backup: the signing key plus the manager's files about each app.
 *
 * Layout: `WRAPPLI1` magic, iteration count (int), salt (16 bytes), IV (12 bytes), then a zip
 * encrypted with AES-256-GCM under a PBKDF2-HMAC-SHA256 key from the password. The magic and the
 * parameters are authenticated as associated data. Inside the zip: `key.p12` (the signing key,
 * PKCS#12 under the same password) and `apps/<name>` for each file the manager keeps.
 */
object BackupFile {
    class Contents(val key: SigningKey, val files: Map<String, ByteArray>)

    class WrongPassword : Exception("wrong password or damaged file")
    class NotABackup(message: String) : Exception(message)

    private val MAGIC = "WRAPPLI1".toByteArray()
    private const val KEY_ENTRY = "key.p12"
    private const val FILES_PREFIX = "apps/"
    const val DEFAULT_ITERATIONS = 310_000
    private const val MAX_ITERATIONS = 5_000_000
    private const val MAX_SIZE = 64 * 1024 * 1024

    fun write(contents: Contents, password: CharArray, iterations: Int = DEFAULT_ITERATIONS): ByteArray {
        val zip = ByteArrayOutputStream()
        ZipOutputStream(zip).use { z ->
            fun put(name: String, data: ByteArray) {
                z.putNextEntry(ZipEntry(name).apply { time = 0 })
                z.write(data)
                z.closeEntry()
            }
            put(KEY_ENTRY, contents.key.toPkcs12(password))
            for ((name, data) in contents.files.toSortedMap()) {
                require(validName(name)) { "bad file name $name" }
                put(FILES_PREFIX + name, data)
            }
        }
        val random = SecureRandom()
        val salt = ByteArray(16).also(random::nextBytes)
        val iv = ByteArray(12).also(random::nextBytes)
        val header = ByteArrayOutputStream().also { b ->
            DataOutputStream(b).apply { write(MAGIC); writeInt(iterations); write(salt); write(iv) }
        }.toByteArray()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, derive(password, salt, iterations), GCMParameterSpec(128, iv))
        cipher.updateAAD(header)
        return header + cipher.doFinal(zip.toByteArray())
    }

    fun read(bytes: ByteArray, password: CharArray): Contents {
        if (bytes.size > MAX_SIZE) throw NotABackup("file too large")
        if (bytes.size < MAGIC.size + 4 + 16 + 12 + 16 || !bytes.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)) {
            throw NotABackup("not a Wrappli backup")
        }
        val input = DataInputStream(ByteArrayInputStream(bytes, MAGIC.size, bytes.size))
        val iterations = input.readInt()
        if (iterations !in 1..MAX_ITERATIONS) throw NotABackup("unsupported backup")
        val salt = ByteArray(16).also(input::readFully)
        val iv = ByteArray(12).also(input::readFully)
        val headerSize = MAGIC.size + 4 + 16 + 12
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, derive(password, salt, iterations), GCMParameterSpec(128, iv))
        cipher.updateAAD(bytes, 0, headerSize)
        val zip = try {
            cipher.doFinal(bytes, headerSize, bytes.size - headerSize)
        } catch (_: AEADBadTagException) {
            throw WrongPassword()
        }

        var key: SigningKey? = null
        val files = sortedMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(zip)).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                val data = z.readBytes()
                when {
                    e.name == KEY_ENTRY -> key = SigningKey.fromPkcs12(data, password)
                    e.name.startsWith(FILES_PREFIX) && validName(e.name.removePrefix(FILES_PREFIX)) ->
                        files[e.name.removePrefix(FILES_PREFIX)] = data
                    // Anything else is ignored: room for later versions, and no path tricks.
                }
            }
        }
        return Contents(key ?: throw NotABackup("the backup has no signing key"), files)
    }

    /** A plain file name: no folders, no "..", only what the manager itself writes. */
    fun validName(name: String) = Regex("""[A-Za-z0-9_][A-Za-z0-9_.-]{0,200}""").matches(name) && ".." !in name

    private fun derive(password: CharArray, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(password, salt, iterations, 256)
        try {
            val raw = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            return SecretKeySpec(raw, "AES")
        } finally {
            spec.clearPassword()
        }
    }
}
