package net.wzmn.wrappli.apkengine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupFileTest {
    private val key = SigningKey.generate()
    private val files = mapOf(
        "net.wzmn.wrappli.w.habc.json" to "{\"label\":\"A\"}".toByteArray(),
        "net.wzmn.wrappli.w.habc.png" to byteArrayOf(1, 2, 3),
        "net.wzmn.wrappli.w.habc.site.png" to byteArrayOf(4, 5),
    )
    private val password = "correct horse".toCharArray()

    @Test
    fun roundTrip() {
        val bytes = BackupFile.write(BackupFile.Contents(key, files), password, iterations = 1000)
        val back = BackupFile.read(bytes, password)
        assertEquals(key.certificateSha256, back.key.certificateSha256)
        assertArrayEquals(key.privateKey.encoded, back.key.privateKey.encoded)
        assertEquals(files.keys, back.files.keys)
        for ((k, v) in files) assertArrayEquals(v, back.files[k])
    }

    @Test
    fun wrongPassword() {
        val bytes = BackupFile.write(BackupFile.Contents(key, files), password, iterations = 1000)
        assertThrows(BackupFile.WrongPassword::class.java) { BackupFile.read(bytes, "wrong".toCharArray()) }
    }

    @Test
    fun tamperedHeaderIsRejected() {
        val bytes = BackupFile.write(BackupFile.Contents(key, files), password, iterations = 1000)
        // Change the salt: it is authenticated, so decryption must fail.
        bytes[14] = (bytes[14] + 1).toByte()
        assertThrows(BackupFile.WrongPassword::class.java) { BackupFile.read(bytes, password) }
    }

    @Test
    fun notABackup() {
        assertThrows(BackupFile.NotABackup::class.java) { BackupFile.read("hello".toByteArray(), password) }
        assertThrows(BackupFile.NotABackup::class.java) { BackupFile.read(ByteArray(200), password) }
    }

    @Test
    fun fileNames() {
        assertTrue(BackupFile.validName("net.wzmn.wrappli.w.habc.site.png"))
        assertTrue(BackupFile.validName("wrappli-settings.json"))
        assertFalse(BackupFile.validName("../x.json"))
        assertFalse(BackupFile.validName("a/b.json"))
        assertFalse(BackupFile.validName(".hidden"))
        assertFalse(BackupFile.validName("a..json"))
    }
}
