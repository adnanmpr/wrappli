package net.wzmn.wrappli.apkengine

import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Not a test: writes a demo app to look at on a phone, when WRAPPLI_DEMO_OUT is set.
 * Package `net.wzmn.wrappli.demo`, so it never clashes with real apps. Signed with a fresh key, or the one kept at WRAPPLI_DEMO_KEY.
 * With WRAPPLI_DEMO_HTML (and `"localFile":true` in the config) an app made from that file, `net.wzmn.wrappli.demofile`.
 * With WRAPPLI_DEMO_MONO (a one-color layer, PNG) its icon is always in the wallpaper's colors.
 * With WRAPPLI_DEMO_OUT2 and WRAPPLI_DEMO_CONFIG2 also a second one, `net.wzmn.wrappli.demo2`, with the same key.
 */
class DemoApk {
    /** The template with the .crx files of WRAPPLI_DEMO_EXTENSIONS (comma separated) in its assets. */
    private fun withExtensions(template: File): File {
        val files = System.getenv("WRAPPLI_DEMO_EXTENSIONS")?.split(',')?.filter { it.isNotEmpty() }?.map(::File) ?: return template
        val out = File.createTempFile("template", ".apk").apply { deleteOnExit() }
        java.util.zip.ZipOutputStream(out.outputStream()).use { z ->
            java.util.zip.ZipFile(template).use { t ->
                for (e in t.entries()) {
                    val bytes = t.getInputStream(e).use { it.readBytes() }
                    z.putNextEntry(java.util.zip.ZipEntry(e.name).apply {
                        if (e.method == java.util.zip.ZipEntry.STORED) {
                            method = java.util.zip.ZipEntry.STORED; size = bytes.size.toLong(); crc = e.crc
                        }
                    })
                    z.write(bytes); z.closeEntry()
                }
            }
            for (f in files) { z.putNextEntry(java.util.zip.ZipEntry("assets/extensions/${f.name}")); z.write(f.readBytes()); z.closeEntry() }
        }
        return out
    }

    @Test fun writeDemo() {
        val out = System.getenv("WRAPPLI_DEMO_OUT")
        assumeTrue(out != null)
        val config = System.getenv("WRAPPLI_DEMO_CONFIG")
            ?: """{"name":"Demo","startUrl":"https://example.org/","scope":"https://example.org/","menuStyle":"header"}"""
        val template = withExtensions(File(System.getProperty("wrappli.templateApk")))
        // A kept key (WRAPPLI_DEMO_KEY) lets a new build go over the old one, with its sign-ins.
        val kept = System.getenv("WRAPPLI_DEMO_KEY")?.let(::File)
        val key = if (kept?.isFile == true) SigningKey.fromPkcs12(kept.readBytes(), "demo".toCharArray())
            else SigningKey.generate().also { k -> kept?.writeBytes(k.toPkcs12("demo".toCharArray())) }
        System.getenv("WRAPPLI_DEMO_OUT2")?.let { out2 ->
            val config2 = System.getenv("WRAPPLI_DEMO_CONFIG2").toByteArray()
            ApkEngine.build(template, ShellSpec("net.wzmn.wrappli.demo2", "Demo 2", 1, config2, "example.com"), key, File(out2))
        }
        System.getenv("WRAPPLI_DEMO_HTML")?.let { html ->
            val name = System.getenv("WRAPPLI_DEMO_NAME") ?: "Demo file"
            ApkEngine.build(template, ShellSpec("net.wzmn.wrappli.demofile" + (System.getenv("WRAPPLI_DEMO_SUFFIX") ?: ""), name, 1, config.toByteArray(), "demo.file.wrappli.invalid", assets = mapOf("site/index.html" to File(html).readBytes())), key, File(out))
            return
        }
        ApkEngine.build(template, ShellSpec("net.wzmn.wrappli.demo", "Demo", 1, config.toByteArray(), (System.getenv("WRAPPLI_DEMO_HOST") ?: "example.org"), icon = System.getenv("WRAPPLI_DEMO_MONO")?.let { f -> ApkEngine.placeholderIcon(template).let { LauncherIcon(it.foregroundPng, it.backgroundPng, File(f).readBytes(), alwaysWallpaper = true) } }, fileTypes = System.getenv("WRAPPLI_DEMO_TYPES")?.split(',').orEmpty(), cleartext = "\"plainHttp\"" in config), key, File(out))
    }
}
