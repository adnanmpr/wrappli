package net.wzmn.wrappli.apkengine

import com.android.apksig.ApkSigner
import com.android.apksig.KeyConfig
import com.reandroid.arsc.chunk.TableBlock
import com.reandroid.arsc.chunk.xml.AndroidManifestBlock
import com.reandroid.arsc.chunk.xml.ResXmlAttribute
import com.reandroid.arsc.value.ValueType
import java.io.ByteArrayInputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/** What to put into one generated app. */
class ShellSpec(
    val packageName: String,
    val label: String,
    val versionCode: Int,
    /** Content of `assets/wrapp.json`. The engine does not look inside it. */
    val configJson: ByteArray,
    /** Host whose https links the app offers to open (needs the user's OK in "Open by default"). */
    val linkHost: String,
    /** Adaptive launcher icon layers; null keeps the template's placeholder. */
    val icon: LauncherIcon? = null,
    /** Other link schemes the app opens (`tg`, `web+music`…), at most [ApkEngine.SCHEME_SLOTS]. */
    val linkSchemes: List<String> = emptyList(),
    /** Other https hosts the app opens (the site's other addresses), at most [ApkEngine.HOST_SLOTS]. */
    val extraHosts: List<String> = emptyList(),
    /** Android's names (MIME types) of the files the app opens, at most [ApkEngine.FILE_SLOTS]. */
    val fileTypes: List<String> = emptyList(),
    /** Allow plain http at the Android level (`usesCleartextTraffic`); the app limits it further. */
    val cleartext: Boolean = false,
    /** More files for `assets/` (path inside it → bytes): an app made from an HTML file carries the file. */
    val assets: Map<String, ByteArray> = emptyMap(),
    /**
     * Color behind the icon on Android's opening screen (12+), ARGB; null leaves the template's (transparent: Android
     * then drops a one-color icon background that is near the screen's color, showing only the logo).
     */
    val splashIconBackground: Int? = null,
)

/** The two layers of an adaptive icon, as PNG files of 432×432 pixels (108dp at xxxhdpi). */
class LauncherIcon(
    val foregroundPng: ByteArray, val backgroundPng: ByteArray,
    /** The logo in one color, for launchers that paint icons in the wallpaper's colors; null: they keep the icon's own. */
    val monochromePng: ByteArray? = null,
    /** The app's icon is [monochromePng] in the wallpaper's colors everywhere, whatever the launcher does. */
    val alwaysWallpaper: Boolean = false,
)

/**
 * Turns the template APK into a standalone app: new package name, label and config, aligned,
 * signed with APK Signature Scheme v2 and v3. Pure JVM, so it runs on the phone and in unit tests.
 */
object ApkEngine {
    /** The placeholder `applicationId` of the `:shell` module. */
    const val TEMPLATE_PACKAGE = "net.wzmn.wrappli.template"
    /** Placeholder `android:host` of the shell's link intent filter. */
    const val TEMPLATE_HOST = "site.wrappli.invalid"
    /** `android:usesCleartextTraffic`. */
    const val USES_CLEARTEXT_TRAFFIC = 0x010104ec
    const val SECURITY_CONFIG = "network_security"
    const val SECURITY_CLEARTEXT = "network_security_cleartext"
    /** Placeholder schemes `wrappli-scheme-0`… in the shell's second link intent filter. */
    const val SCHEME_PLACEHOLDER = "wrappli-scheme-"
    const val SCHEME_SLOTS = 8
    /** Placeholder hosts `wrappli-host-0.invalid`… in the shell's third link intent filter. */
    const val HOST_PLACEHOLDER = "wrappli-host-"
    const val HOST_SLOTS = 8
    /** Placeholder types `wrappli/file-0`… in the shell's file intent filter. */
    const val FILE_PLACEHOLDER = "wrappli/file-"
    const val FILE_SLOTS = 64
    const val CONFIG_ENTRY = "assets/wrapp.json"
    private const val MANIFEST_ENTRY = "AndroidManifest.xml"
    private const val TABLE_ENTRY = "resources.arsc"
    const val ICON_FOREGROUND = "ic_launcher_foreground"
    const val ICON_BACKGROUND = "ic_launcher_background"
    const val ICON_MONOCHROME = "ic_launcher_monochrome"
    private const val ICON = "ic_launcher"
    private const val ICON_THEMED = "ic_launcher_themed"
    private const val ICON_PLATE = "icon_plate"
    private const val ICON_WALLPAPER = "ic_launcher_wallpaper"
    const val MIN_SDK = 28
    const val SPLASH_ICON_BACKGROUND = "splash_icon_background"

    fun build(template: File, spec: ShellSpec, key: SigningKey, out: File) {
        val unsigned = File(out.parentFile, out.name + ".unsigned")
        try {
            writeUnsigned(template, spec, unsigned)
            sign(unsigned, key, out)
        } finally {
            unsigned.delete()
        }
    }

    /**
     * Copies the template with the manifest patched and files replaced; no signature yet.
     * One at a time: ARSCLib keeps one text decoder for everybody, and two threads in it break each other.
     */
    @Synchronized
    fun writeUnsigned(template: File, spec: ShellSpec, out: File) {
        ZipFile(template).use { zip ->
            val replacements = LinkedHashMap<String, ByteArray>()
            replacements[CONFIG_ENTRY] = spec.configJson
            for ((path, data) in spec.assets) replacements["assets/$path"] = data
            val table by lazy { zip.getInputStream(zip.getEntry(TABLE_ENTRY)).use { TableBlock.load(it) } }
            spec.icon?.let { icon ->
                for (path in drawablePaths(table, ICON_FOREGROUND)) replacements[path] = icon.foregroundPng
                for (path in drawablePaths(table, ICON_BACKGROUND)) replacements[path] = icon.backgroundPng
                icon.monochromePng?.let { png ->
                    for (path in drawablePaths(table, ICON_MONOCHROME)) replacements[path] = png
                    val themed = zip.getInputStream(zip.getEntry(resourcePaths(table, "mipmap", if (icon.alwaysWallpaper) ICON_WALLPAPER else ICON_THEMED).single())).readBytes()
                    for (path in resourcePaths(table, "mipmap", ICON)) replacements[path] = themed
                }
            }
            // Plain http: with a network security config the manifest's usesCleartextTraffic no
            // longer counts, so the config file itself is swapped for its cleartext twin.
            if (spec.cleartext) {
                val open = resourcePaths(table, "xml", SECURITY_CLEARTEXT).single()
                val bytes = zip.getInputStream(zip.getEntry(open)).readBytes()
                for (path in resourcePaths(table, "xml", SECURITY_CONFIG)) replacements[path] = bytes
            }
            spec.splashIconBackground?.let { color ->
                val entry = table.getLocalResource("color", SPLASH_ICON_BACKGROUND) ?: error("template has no color/$SPLASH_ICON_BACKGROUND")
                for (e in entry.iterator().asSequence().toList()) e.setValueAsRaw(ValueType.COLOR_ARGB8, color)
                replacements[TABLE_ENTRY] = table.bytes
            }
            // The plate behind the logo there too, following the wallpaper as the icon does.
            if (spec.icon?.alwaysWallpaper == true && spec.icon.monochromePng != null) {
                val plate = table.getLocalResource("color", ICON_PLATE) ?: error("template has no color/$ICON_PLATE")
                val entry = table.getLocalResource("color", SPLASH_ICON_BACKGROUND) ?: error("template has no color/$SPLASH_ICON_BACKGROUND")
                for (e in entry.iterator().asSequence().toList()) e.setValueAsReference(plate.resourceId)
                replacements[TABLE_ENTRY] = table.bytes
            }
            out.outputStream().buffered().use { os ->
                AlignedZipWriter(os).use { writer ->
                    for (entry in zip.entries().asSequence().sortedBy { it.name }) {
                        if (entry.isDirectory || isSignatureFile(entry.name)) continue
                        val data = when (entry.name) {
                            MANIFEST_ENTRY -> patchManifest(zip.getInputStream(entry).readBytes(), spec)
                            in replacements -> replacements.remove(entry.name)!!
                            else -> zip.getInputStream(entry).readBytes()
                        }
                        write(writer, entry.name, data, stored = entry.method == ZipEntry.STORED)
                    }
                    for ((name, data) in replacements.toSortedMap()) {
                        write(writer, name, data, stored = false)
                    }
                }
            }
        }
    }

    /**
     * Files behind a drawable resource. The release build shortens resource paths (`res/0w.png`),
     * so they are looked up in the resource table rather than assumed.
     */
    fun drawablePaths(table: TableBlock, name: String): List<String> = resourcePaths(table, "drawable", name)

    /** The template's own launcher icon (what an app without an icon of its own shows). */
    @Synchronized
    fun placeholderIcon(template: File): LauncherIcon = ZipFile(template).use { zip ->
        val table = zip.getInputStream(zip.getEntry("resources.arsc")).use { TableBlock.load(it) }
        fun read(name: String) = zip.getInputStream(zip.getEntry(drawablePaths(table, name).first())).readBytes()
        LauncherIcon(read(ICON_FOREGROUND), read(ICON_BACKGROUND))
    }

    fun resourcePaths(table: TableBlock, type: String, name: String): List<String> {
        val entry = table.getLocalResource(type, name) ?: error("template has no $type/$name")
        val paths = entry.stringValues.asSequence().filter { it.startsWith("res/") }.toList()
        check(paths.isNotEmpty()) { "$type/$name has no file" }
        return paths
    }

    private fun write(writer: AlignedZipWriter, name: String, data: ByteArray, stored: Boolean) {
        // resources.arsc must be stored uncompressed (targetSdk >= 30); keep the template's choice otherwise.
        if (stored || name == "resources.arsc") writer.addStored(name, data) else writer.addDeflated(name, data)
    }

    fun patchManifest(bytes: ByteArray, spec: ShellSpec): ByteArray {
        val manifest = AndroidManifestBlock.load(ByteArrayInputStream(bytes))
        val oldPackage = manifest.packageName
        check(oldPackage == TEMPLATE_PACKAGE) { "template package is $oldPackage, expected $TEMPLATE_PACKAGE" }

        // Every value derived from the package (provider authorities, permissions, affinities)
        // must move with it, or two generated apps would conflict on install.
        val toRename = mutableListOf<ResXmlAttribute>()
        val hosts = mutableListOf<ResXmlAttribute>()
        val schemeSlots = mutableListOf<ResXmlAttribute>()
        val hostSlots = mutableListOf<ResXmlAttribute>()
        val fileSlots = mutableListOf<ResXmlAttribute>()
        for (element in manifest.recursiveElements().asSequence()) {
            for (attr in element.attributes.asSequence()) {
                if (attr.valueType != ValueType.STRING) continue
                val v = attr.valueAsString ?: continue
                if (v == oldPackage || v.startsWith("$oldPackage.")) toRename += attr
                if (v == TEMPLATE_HOST) hosts += attr
                if (v.startsWith(SCHEME_PLACEHOLDER)) schemeSlots += attr
                if (v.startsWith(HOST_PLACEHOLDER)) hostSlots += attr
                if (v.startsWith(FILE_PLACEHOLDER)) fileSlots += attr
            }
        }
        for (attr in toRename) {
            attr.setValueAsString(spec.packageName + attr.valueAsString.removePrefix(oldPackage))
        }
        check(hosts.isNotEmpty()) { "template has no link host placeholder" }
        for (attr in hosts) attr.setValueAsString(spec.linkHost.lowercase())
        check(schemeSlots.size == SCHEME_SLOTS) { "template has ${schemeSlots.size} scheme places, expected $SCHEME_SLOTS" }
        require(spec.linkSchemes.size <= SCHEME_SLOTS) { "too many link schemes" }
        spec.linkSchemes.forEachIndexed { i, scheme -> schemeSlots[i].setValueAsString(scheme.lowercase()) }
        check(hostSlots.size == HOST_SLOTS) { "template has ${hostSlots.size} host places, expected $HOST_SLOTS" }
        // Places left over take the site's own host: Android's "Open by default" lists every host.
        val extra = spec.extraHosts.map { it.lowercase() }.distinct().take(HOST_SLOTS)
        hostSlots.forEachIndexed { i, attr -> attr.setValueAsString(extra.getOrElse(i) { spec.linkHost.lowercase() }) }
        // Places left over keep a type no file has.
        check(fileSlots.size == FILE_SLOTS) { "template has ${fileSlots.size} file places, expected $FILE_SLOTS" }
        spec.fileTypes.map { it.lowercase() }.distinct().take(FILE_SLOTS).forEachIndexed { i, type -> fileSlots[i].setValueAsString(type) }
        if (spec.cleartext) {
            val attr = manifest.applicationElement.searchAttributeByResourceId(USES_CLEARTEXT_TRAFFIC)
                ?: error("template has no usesCleartextTraffic")
            attr.setValueAsBoolean(true)
        }
        manifest.packageName = spec.packageName
        manifest.setApplicationLabel(spec.label)
        manifest.setVersionCode(spec.versionCode)
        manifest.setVersionName(spec.versionCode.toString())
        manifest.refreshFull()
        return manifest.bytes
    }

    private fun sign(input: File, key: SigningKey, out: File) {
        val signer = ApkSigner.SignerConfig.Builder("wrappli", KeyConfig.Jca(key.privateKey), listOf(key.certificate)).build()
        ApkSigner.Builder(listOf(signer))
            .setInputApk(input)
            .setOutputApk(out)
            .setMinSdkVersion(MIN_SDK)
            .setV1SigningEnabled(false) // not needed from Android 7 on
            .setV2SigningEnabled(true)
            .setV3SigningEnabled(true)
            .setV4SigningEnabled(false)
            .setOtherSignersSignaturesPreserved(false)
            .build()
            .sign()
    }

    private fun isSignatureFile(name: String): Boolean {
        if (!name.startsWith("META-INF/")) return false
        val base = name.removePrefix("META-INF/")
        if (base.contains('/')) return false
        return base == "MANIFEST.MF" || base.endsWith(".SF") || base.endsWith(".RSA") ||
            base.endsWith(".DSA") || base.endsWith(".EC") || base.startsWith("SIG-")
    }
}
