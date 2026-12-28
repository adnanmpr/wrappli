package net.wzmn.wrappli.apkengine

import com.android.apksig.ApkVerifier
import com.reandroid.arsc.chunk.xml.AndroidManifestBlock
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile

class ApkEngineTest {
    companion object {
        private lateinit var template: File
        private lateinit var key: SigningKey
        private lateinit var tmp: File

        @BeforeClass @JvmStatic fun setUp() {
            template = File(System.getProperty("wrappli.templateApk") ?: error("wrappli.templateApk not set"))
            key = SigningKey.generate()
            tmp = Files.createTempDirectory("apkengine").toFile().apply { deleteOnExit() }
        }
    }

    private val pkg = PackageNames.forHost("example.com")
    private val config = """{"name":"Example","startUrl":"https://example.com/"}""".toByteArray()
    private val spec = ShellSpec(pkg, "Example ✓ דוגמה", 7, config, linkHost = "Mail.Example.com", linkSchemes = listOf("tg", "web+music"), extraHosts = listOf("T.me", "telegram.me"), fileTypes = listOf("image/vnd.adobe.photoshop", "image/*"))

    private fun build(name: String = "out.apk"): File =
        File(tmp, name).also { ApkEngine.build(template, spec, key, it) }

    @Test fun manifestIsPatched() {
        val apk = build()
        val manifest = ZipFile(apk).use { z ->
            AndroidManifestBlock.load(z.getInputStream(z.getEntry("AndroidManifest.xml")))
        }
        assertEquals(pkg, manifest.packageName)
        assertEquals("Example ✓ דוגמה", manifest.applicationLabelString)
        assertEquals(7, manifest.versionCode)
        val leftovers = manifest.recursiveElements().asSequence()
            .flatMap { it.attributes.asSequence() }
            .mapNotNull { it.valueAsString }
            .filter { it.contains(ApkEngine.TEMPLATE_PACKAGE) }
            .toList()
        assertTrue("template package left in manifest: $leftovers", leftovers.isEmpty())
        val values = manifest.recursiveElements().asSequence().flatMap { it.attributes.asSequence() }.mapNotNull { it.valueAsString }.toList()
        assertTrue("link host not set", "mail.example.com" in values)
        assertFalse("placeholder host left", ApkEngine.TEMPLATE_HOST in values)
        assertTrue("link schemes not set", "tg" in values && "web+music" in values)
        assertEquals("unused scheme places", ApkEngine.SCHEME_SLOTS - 2, values.count { it.startsWith(ApkEngine.SCHEME_PLACEHOLDER) })
        assertTrue("other hosts not set", "t.me" in values && "telegram.me" in values)
        assertTrue("file types not set", "image/vnd.adobe.photoshop" in values && "image/*" in values)
        assertEquals("unused file places", ApkEngine.FILE_SLOTS - 2, values.count { it.startsWith(ApkEngine.FILE_PLACEHOLDER) })
        assertFalse("host placeholder left", values.any { it.startsWith(ApkEngine.HOST_PLACEHOLDER) })
    }

    @Test fun cleartextOnlyWhenAsked() {
        fun cleartext(spec: ShellSpec, name: String): Boolean {
            val apk = File(tmp, name).also { ApkEngine.build(template, spec, key, it) }
            val manifest = ZipFile(apk).use { z -> AndroidManifestBlock.load(z.getInputStream(z.getEntry("AndroidManifest.xml"))) }
            return manifest.applicationElement.searchAttributeByResourceId(ApkEngine.USES_CLEARTEXT_TRAFFIC).valueAsBoolean
        }
        assertFalse(cleartext(spec, "plain.apk"))
        assertTrue(cleartext(ShellSpec(pkg, "X", 1, config, "example.com", cleartext = true), "clear.apk"))
    }

    /** The network security config is what the system reads; cleartext apps get its open twin. */
    @Test fun securityConfigFollowsCleartext() {
        fun configBytes(apk: File): Pair<ByteArray, ByteArray> = ZipFile(apk).use { z ->
            val table = z.getInputStream(z.getEntry("resources.arsc")).use { com.reandroid.arsc.chunk.TableBlock.load(it) }
            fun read(name: String) = z.getInputStream(z.getEntry(ApkEngine.resourcePaths(table, "xml", name).single())).readBytes()
            read(ApkEngine.SECURITY_CONFIG) to read(ApkEngine.SECURITY_CLEARTEXT)
        }
        val (plainConfig, plainOpen) = configBytes(build("sec-plain.apk"))
        assertFalse(plainConfig.contentEquals(plainOpen))
        val clear = File(tmp, "sec-clear.apk").also { ApkEngine.build(template, ShellSpec(pkg, "X", 1, config, "example.com", cleartext = true), key, it) }
        val (clearConfig, clearOpen) = configBytes(clear)
        assertArrayEquals(clearOpen, clearConfig)
    }

    @Test fun iconsAreReplaced() {
        val fg = byteArrayOf(1, 2, 3)
        val bg = byteArrayOf(4, 5, 6, 7)
        val apk = File(tmp, "icons.apk")
        ApkEngine.build(template, ShellSpec(pkg, "X", 1, config, "example.com", LauncherIcon(fg, bg)), key, apk)
        ZipFile(apk).use { z ->
            val table = z.getInputStream(z.getEntry("resources.arsc")).use { com.reandroid.arsc.chunk.TableBlock.load(it) }
            val fgPaths = ApkEngine.drawablePaths(table, ApkEngine.ICON_FOREGROUND)
            val bgPaths = ApkEngine.drawablePaths(table, ApkEngine.ICON_BACKGROUND)
            assertTrue(fgPaths.intersect(bgPaths.toSet()).isEmpty())
            for (p in fgPaths) assertArrayEquals(p, fg, z.getInputStream(z.getEntry(p)).readBytes())
            for (p in bgPaths) assertArrayEquals(p, bg, z.getInputStream(z.getEntry(p)).readBytes())
        }
    }

    /** The one-color layer is in the icon's own file only when there is one: launchers use it whenever it is there. */
    @Test fun oneColorIconOnlyWhenGiven() {
        fun icon(name: String, mono: ByteArray?): Triple<ByteArray, ByteArray, ByteArray> {
            val apk = File(tmp, name)
            ApkEngine.build(template, ShellSpec(pkg, "X", 1, config, "example.com", LauncherIcon(byteArrayOf(1), byteArrayOf(2), mono)), key, apk)
            return ZipFile(apk).use { z ->
                val table = z.getInputStream(z.getEntry("resources.arsc")).use { com.reandroid.arsc.chunk.TableBlock.load(it) }
                fun read(type: String, n: String) = z.getInputStream(z.getEntry(ApkEngine.resourcePaths(table, type, n).single())).readBytes()
                Triple(read("mipmap", "ic_launcher"), read("mipmap", "ic_launcher_themed"), read("drawable", ApkEngine.ICON_MONOCHROME))
            }
        }
        val (plain, themedFile, _) = icon("mono-none.apk", null)
        assertFalse(plain.contentEquals(themedFile))
        val (used, themed, png) = icon("mono.apk", byteArrayOf(9, 8))
        assertArrayEquals(themed, used)
        assertArrayEquals(byteArrayOf(9, 8), png)
    }

    /** Always in the wallpaper's colors: the icon's own file, and Android's opening screen follows the wallpaper too. */
    @Test fun wallpaperIconIsTheApps() {
        val apk = File(tmp, "wallpaper.apk")
        ApkEngine.build(template, ShellSpec(pkg, "X", 1, config, "example.com", LauncherIcon(byteArrayOf(1), byteArrayOf(2), byteArrayOf(9), alwaysWallpaper = true)), key, apk)
        ZipFile(apk).use { z ->
            val table = z.getInputStream(z.getEntry("resources.arsc")).use { com.reandroid.arsc.chunk.TableBlock.load(it) }
            fun read(n: String) = z.getInputStream(z.getEntry(ApkEngine.resourcePaths(table, "mipmap", n).single())).readBytes()
            assertArrayEquals(read("ic_launcher_wallpaper"), read("ic_launcher"))
            val plate = table.getLocalResource("color", "icon_plate")!!.resourceId
            assertEquals(setOf(plate), table.getLocalResource("color", ApkEngine.SPLASH_ICON_BACKGROUND)!!.iterator().asSequence().map { it.resValue.data }.toSet())
        }
    }

    /** The opening screen's icon background is a color in the resource table; the rest of the table stays as it was. */
    @Test fun splashIconBackgroundIsWritten() {
        fun splash(apk: File): Pair<Set<Int>, Int> = ZipFile(apk).use { z ->
            val table = z.getInputStream(z.getEntry("resources.arsc")).use { com.reandroid.arsc.chunk.TableBlock.load(it) }
            val entry = table.getLocalResource("color", ApkEngine.SPLASH_ICON_BACKGROUND)!!
            entry.iterator().asSequence().map { it.resValue.data }.toSet() to ApkEngine.resourcePaths(table, "xml", ApkEngine.SECURITY_CONFIG).size
        }
        val (plain, plainXml) = splash(build("splash-plain.apk"))
        assertEquals(setOf(0), plain)
        val apk = File(tmp, "splash-red.apk").also { ApkEngine.build(template, ShellSpec(pkg, "X", 1, config, "example.com", splashIconBackground = 0xff850105.toInt()), key, it) }
        val (red, redXml) = splash(apk)
        assertEquals(setOf(0xff850105.toInt()), red)
        assertEquals(plainXml, redXml)
        ApkVerifier.Builder(apk).setMinCheckedPlatformVersion(ApkEngine.MIN_SDK).build().verify().let { assertTrue(it.errors.toString(), it.isVerified) }
    }

    @Test fun placeholderIconIsReadable() {
        val icon = ApkEngine.placeholderIcon(template)
        assertTrue(icon.foregroundPng.isNotEmpty() && icon.backgroundPng.isNotEmpty())
        assertFalse(icon.foregroundPng.contentEquals(icon.backgroundPng))
    }

    @Test fun configIsReplaced() {
        val apk = build()
        ZipFile(apk).use { z ->
            assertArrayEquals(config, z.getInputStream(z.getEntry(ApkEngine.CONFIG_ENTRY)).readBytes())
        }
    }

    @Test fun signatureVerifiesV2AndV3() {
        val apk = build()
        val result = ApkVerifier.Builder(apk).setMinCheckedPlatformVersion(ApkEngine.MIN_SDK).build().verify()
        assertTrue(result.errors.toString(), result.isVerified)
        assertTrue(result.isVerifiedUsingV3Scheme)
        // On Android 9+ the verifier stops at v3, so check the v2 block on its own as Android 7-8 would.
        val v2 = ApkVerifier.Builder(apk).setMinCheckedPlatformVersion(24).setMaxCheckedPlatformVersion(27).build().verify()
        assertTrue(v2.errors.toString(), v2.isVerifiedUsingV2Scheme)
        assertFalse(result.isVerifiedUsingV1Scheme)
        assertArrayEquals(key.certificate.encoded, result.signerCertificates.single().encoded)
    }

    @Test fun storedEntriesAreAligned() {
        val apk = build()
        val offsets = storedDataOffsets(apk)
        assertTrue("resources.arsc must be stored", "resources.arsc" in offsets)
        for ((name, offset) in offsets) assertEquals("$name at $offset", 0L, offset % 4)
    }

    @Test fun unsignedOutputIsDeterministic() {
        val a = File(tmp, "a.apk").also { ApkEngine.writeUnsigned(template, spec, it) }
        val b = File(tmp, "b.apk").also { ApkEngine.writeUnsigned(template, spec, it) }
        assertArrayEquals(a.readBytes(), b.readBytes())
    }

    @Test fun keyRoundTripsThroughPkcs12() {
        val pw = "correct horse".toCharArray()
        val back = SigningKey.fromPkcs12(key.toPkcs12(pw), pw)
        assertEquals(key.certificateSha256, back.certificateSha256)
        assertArrayEquals(key.privateKey.encoded, back.privateKey.encoded)
    }

    /** Ask Android's own tool to read the result, when the SDK is available (it is in the build container). */
    @Test fun aapt2ReadsPackage() {
        val home = System.getProperty("wrappli.androidHome")
        val aapt2 = home?.let { File(it, "build-tools").listFiles()?.sortedBy { f -> f.name }?.lastOrNull() }
            ?.let { File(it, "aapt2") }
        assumeTrue("aapt2 not available", aapt2?.canExecute() == true)
        val proc = ProcessBuilder(aapt2!!.path, "dump", "badging", build().path).redirectErrorStream(true).start()
        val text = proc.inputStream.bufferedReader().readText()
        proc.waitFor(60, TimeUnit.SECONDS)
        assertEquals(text, 0, proc.exitValue())
        assertTrue(text, text.contains("package: name='$pkg' versionCode='7'"))
        assertTrue(text, text.contains("application-label:'Example ✓ דוגמה'"))
    }

    /** Data offset of every STORED entry, from the central directory and local headers. */
    private fun storedDataOffsets(apk: File): Map<String, Long> {
        RandomAccessFile(apk, "r").use { f ->
            val bytes = ByteArray(f.length().toInt()).also { f.readFully(it) }
            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            var eocd = bytes.size - 22
            while (buf.getInt(eocd) != 0x06054b50) eocd--
            val count = buf.getShort(eocd + 10).toInt() and 0xffff
            var p = buf.getInt(eocd + 16)
            val result = mutableMapOf<String, Long>()
            repeat(count) {
                check(buf.getInt(p) == 0x02014b50)
                val method = buf.getShort(p + 10).toInt()
                val nameLen = buf.getShort(p + 28).toInt() and 0xffff
                val extraLen = buf.getShort(p + 30).toInt() and 0xffff
                val commentLen = buf.getShort(p + 32).toInt() and 0xffff
                val local = buf.getInt(p + 42)
                val name = String(bytes, p + 46, nameLen, Charsets.UTF_8)
                if (method == 0) {
                    val lNameLen = buf.getShort(local + 26).toInt() and 0xffff
                    val lExtraLen = buf.getShort(local + 28).toInt() and 0xffff
                    result[name] = (local + 30 + lNameLen + lExtraLen).toLong()
                }
                p += 46 + nameLen + extraLen + commentLen
            }
            return result
        }
    }
}
