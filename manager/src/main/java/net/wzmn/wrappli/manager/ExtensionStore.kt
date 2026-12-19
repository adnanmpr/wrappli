package net.wzmn.wrappli.manager

import android.content.Context
import net.wzmn.wrappli.webmanifest.UserScriptMeta
import net.wzmn.wrappli.webmanifest.UserScripts
import org.json.JSONArray
import org.json.JSONObject
import net.wzmn.wrappli.webmanifest.LinkDomains
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.zip.ZipFile

/** An extension as Wrappli keeps it. [asks]: what it may do. */
data class Extension(
    val id: String,
    val name: String,
    val version: String,
    val description: String,
    /** Where it was downloaded from; null when it came from a file. */
    val source: String?,
    val sha256: String,
    /** The address patterns it works on. */
    val sites: List<String>,
    val asks: Asks,
) {
    private val meta get() = UserScriptMeta(name = name, matches = sites)
    val hosts: List<String> get() = UserScripts.sitesOf(meta)
    fun runsOn(url: String) = sites.isEmpty() || UserScripts.runsOn(meta, url)
}

/** Why an extension cannot be added. */
class Refused(val reason: Int, val detail: String = "") : IOException(detail)

/**
 * The browser extensions: each kept once, as its package (`extensions/<id>.zip`), with which apps
 * it is on in (`apps.json`: package → id → on; an app where it was never turned on is not listed).
 * The apps fetch the packages through [ShellLinkProvider] "extension"; their config names what is on.
 */
object ExtensionStore {
    const val MAX_SIZE = 60 * 1024 * 1024

    /** Without these there is nothing left of what the extension is for. */
    private val IMPOSSIBLE = setOf("debugger", "nativeMessaging", "proxy", "vpnProvider", "desktopCapture", "tabCapture", "pageCapture", "ttsEngine", "wallpaper", "printerProvider", "fileSystemProvider")

    private fun dir(ctx: Context) = File(ctx.filesDir, "extensions").apply { mkdirs() }
    fun file(ctx: Context, id: String) = File(dir(ctx), "$id.zip")
    private fun listFile(ctx: Context) = File(dir(ctx), "list.json")
    private fun appsFile(ctx: Context) = File(dir(ctx), "apps.json")

    private fun read(f: File) = runCatching { JSONObject(f.readText()) }.getOrDefault(JSONObject())

    private fun write(f: File, bytes: ByteArray) {
        val tmp = File(f.path + ".tmp"); tmp.writeBytes(bytes)
        if (!tmp.renameTo(f)) throw IOException("cannot write ${f.name}")
    }

    private fun JSONArray?.strings(): List<String> = if (this == null) emptyList() else (0 until length()).map { optString(it) }

    @Synchronized fun list(ctx: Context): List<Extension> {
        val o = read(listFile(ctx))
        return o.keys().asSequence().filter { file(ctx, it).isFile }.map { id ->
            val e = o.getJSONObject(id)
            Extension(id, e.optString("name"), e.optString("version"), e.optString("description"), e.optString("source").ifEmpty { null },
                e.optString("sha256"), e.optJSONArray("sites").strings(), manifest(ctx, id)?.let(Asks::of) ?: Asks(emptyList(), emptyList(), null))
        }.sortedBy { it.name.lowercase() }.toList()
    }

    fun isValidId(id: String) = id.matches(Regex("[a-p]{32}"))

    /** Why one with this manifest cannot work in the apps; null when it can. */
    fun refusal(m: JSONObject): Refused? {
        val impossible = m.optJSONArray("permissions").strings().filter { it in IMPOSSIBLE }
        return when {
            m.optInt("manifest_version") !in 2..3 -> Refused(R.string.ext_error_old)
            impossible.isNotEmpty() -> Refused(R.string.ext_refused, impossible.joinToString(", "))
            m.optJSONArray("content_scripts") == null && m.optJSONObject("background") == null -> Refused(R.string.ext_error_button_only)
            else -> null
        }
    }

    /** Reads a .crx, .xpi or .zip without keeping it. @throws Refused when it cannot work in the apps. */
    fun inspect(ctx: Context, data: ByteArray, source: String?, storeId: String?): Pair<Extension, ByteArray> {
        val zip = withoutHeader(data)
        val tmp = File.createTempFile("ext", ".zip", ctx.cacheDir)
        try {
            tmp.writeBytes(zip)
            val z = runCatching { ZipFile(tmp) }.getOrElse { throw Refused(R.string.ext_error_not) }
            z.use {
                fun text(path: String) = z.getEntry(path)?.let { e -> z.getInputStream(e).use { LinkDomains.readAtMost(it, 4 * 1024 * 1024) }.decodeToString().removePrefix("\uFEFF") }
                val m = text("manifest.json")?.let { runCatching { JSONObject(it) }.getOrNull() } ?: throw Refused(R.string.ext_error_not)
                refusal(m)?.let { throw it }
                val permissions = m.optJSONArray("permissions").strings()
                // Its texts: the phone's language, else the one it names.
                val l = java.util.Locale.getDefault()
                // Not `language`: Android 14 and earlier still say iw and in there for he and id.
                val lang = l.toLanguageTag().substringBefore('-')
                val texts = listOf("${lang}_${l.country}", lang, m.optString("default_locale", "en")).mapNotNull { n -> text("_locales/$n/messages.json")?.let { runCatching { JSONObject(it) }.getOrNull() } }
                fun shown(s: String): String {
                    val key = Regex("__MSG_(.+)__").matchEntire(s)?.groupValues?.get(1) ?: return s
                    for (t in texts) for (k in t.keys()) if (k.equals(key, true)) return t.optJSONObject(k)?.optString("message").orEmpty()
                    return key
                }
                val sites = buildList {
                    m.optJSONArray("content_scripts")?.let { c -> for (i in 0 until c.length()) addAll(c.optJSONObject(i)?.optJSONArray("matches").strings()) }
                    // One that puts its scripts in itself names its sites only here.
                    if (isEmpty() || "scripting" in permissions) addAll(m.optJSONArray("host_permissions").strings() + permissions.filter { "://" in it || it == "<all_urls>" })
                }.distinct()
                val id = storeId ?: idOf(data, m)
                return Extension(id, shown(m.optString("name")).take(200), m.optString("version").take(50), shown(m.optString("description")).take(1000), source,
                    MessageDigest.getInstance("SHA-256").digest(zip).joinToString("") { "%02x".format(it) }, sites, Asks.of(m)) to zip
            }
        } finally { tmp.delete() }
    }

    /** A .crx is a zip after a header of its own (version 3: magic, version, header length). */
    private fun withoutHeader(b: ByteArray): ByteArray {
        if (b.size < 12 || String(b, 0, 4, Charsets.US_ASCII) != "Cr24") return b
        val n = java.nio.ByteBuffer.wrap(b, 4, 8).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        if (n.int != 3) throw Refused(R.string.ext_error_not)
        val start = 12L + n.int.toLong().and(0xffffffffL)
        if (start >= b.size) throw Refused(R.string.ext_error_not)
        return b.copyOfRange(start.toInt(), b.size)
    }

    /** The id Chrome gives it: in the .crx header, or from its key; else one made from its name. */
    private fun idOf(b: ByteArray, manifest: JSONObject): String {
        fun letters(h: ByteArray) = h.take(16).joinToString("") { x -> "${'a' + (x.toInt() shr 4 and 15)}${'a' + (x.toInt() and 15)}" }
        fun hash(x: ByteArray) = letters(MessageDigest.getInstance("SHA-256").digest(x))
        val mark = byteArrayOf(0x82.toByte(), 0xF1.toByte(), 0x04, 0x12, 0x0A, 0x10)
        if (b.size > 12 && String(b, 0, 4, Charsets.US_ASCII) == "Cr24") for (i in 12 until minOf(b.size - 22, 64 * 1024)) {
            if (mark.indices.all { b[i + it] == mark[it] }) return letters(b.copyOfRange(i + 6, i + 22))
        }
        manifest.optString("key").takeIf { it.isNotEmpty() }?.let { k -> runCatching { hash(android.util.Base64.decode(k, android.util.Base64.DEFAULT)) }.getOrNull()?.let { return it } }
        return hash((manifest.optJSONObject("browser_specific_settings")?.optJSONObject("gecko")?.optString("id")?.ifEmpty { null } ?: manifest.optString("name")).toByteArray())
    }

    /** Keeps it, or replaces the version kept. @return the apps it is on in. */
    @Synchronized fun save(ctx: Context, e: Extension, zip: ByteArray): List<String> {
        require(isValidId(e.id))
        write(file(ctx, e.id), zip)
        val o = read(listFile(ctx))
        // A new one starts with its settings shared by all the apps (no app has any of its own yet).
        val shared = o.optJSONObject(e.id)?.optBoolean("shared") ?: true
        o.put(e.id, JSONObject().put("shared", shared).put("name", e.name).put("version", e.version).put("description", e.description).put("source", e.source.orEmpty())
            .put("sha256", e.sha256).put("sites", JSONArray(e.sites)))
        write(listFile(ctx), o.toString().toByteArray())
        return appsWith(ctx, e.id)
    }

    @Synchronized fun appsWith(ctx: Context, id: String): List<String> =
        read(appsFile(ctx)).let { a -> a.keys().asSequence().filter { a.getJSONObject(it).optBoolean(id) }.toList() }

    @Synchronized fun isOn(ctx: Context, pkg: String, id: String) = read(appsFile(ctx)).optJSONObject(pkg)?.optBoolean(id) == true

    @Synchronized fun setOn(ctx: Context, pkg: String, id: String, on: Boolean) {
        val a = read(appsFile(ctx))
        a.put(pkg, (a.optJSONObject(pkg) ?: JSONObject()).put(id, on))
        write(appsFile(ctx), a.toString().toByteArray())
    }

    /** Its saved data kept once in Wrappli for all the apps ([ExtensionData]), not in each. */
    @Synchronized fun isShared(ctx: Context, id: String) = read(listFile(ctx)).optJSONObject(id)?.optBoolean("shared") == true

    /** @return the apps it is on in, to tell them. */
    @Synchronized fun setShared(ctx: Context, id: String, on: Boolean): List<String> {
        val o = read(listFile(ctx))
        val e = o.optJSONObject(id) ?: return emptyList()
        // What was kept from an earlier time would be older than what the apps have now.
        if (on) ExtensionData.clear(ctx, id)
        write(listFile(ctx), o.put(id, e.put("shared", on)).toString().toByteArray())
        return appsWith(ctx, id)
    }

    /** @return the apps that had it, to tell them. */
    @Synchronized fun remove(ctx: Context, id: String): List<String> {
        val a = read(appsFile(ctx))
        val had = a.keys().asSequence().filter { a.getJSONObject(it).has(id) }.toList()
        had.forEach { a.getJSONObject(it).remove(id) }
        write(appsFile(ctx), a.toString().toByteArray())
        write(listFile(ctx), read(listFile(ctx)).apply { remove(id) }.toString().toByteArray())
        file(ctx, id).delete()
        ExtensionData.clear(ctx, id)
        return had
    }

    @Synchronized fun forgetApp(ctx: Context, pkg: String) {
        if (!appsFile(ctx).isFile) return
        val a = read(appsFile(ctx))
        if (a.remove(pkg) != null) write(appsFile(ctx), a.toString().toByteArray())
    }

    /**
     * For the app's config: `id:sha256` for each that is on (`id:sha256:s` when its data is shared), `id:` for one
     * turned off (the app keeps its data), "" for none.
     */
    @Synchronized fun configOf(ctx: Context, pkg: String, sharedKnown: Boolean = true): String {
        val mine = read(appsFile(ctx)).optJSONObject(pkg) ?: return ""
        val all = read(listFile(ctx))
        return mine.keys().asSequence().filter { all.has(it) }.sorted().joinToString(",") { id ->
            val e = all.getJSONObject(id)
            "$id:" + if (mine.optBoolean(id)) e.optString("sha256") + if (sharedKnown && e.optBoolean("shared")) ":s" else "" else ""
        }
    }

    private fun manifest(ctx: Context, id: String): JSONObject? = runCatching { ZipFile(file(ctx, id)).use(::manifest) }.getOrNull()

    private fun manifest(z: ZipFile) = JSONObject(z.getInputStream(z.getEntry("manifest.json")).use { it.readBytes() }.decodeToString().removePrefix("\uFEFF"))

    /** It has a window or a settings page of its own ([net.wzmn.wrappli.shell] ExtensionActivity shows it). */
    fun hasPage(ctx: Context, id: String): Boolean = runCatching {
        ZipFile(File(dir(ctx), "$id.zip")).use { z ->
            val m = JSONObject(z.getInputStream(z.getEntry("manifest.json")).use { it.readBytes() }.decodeToString().removePrefix("\uFEFF"))
            listOf(m.optJSONObject("options_ui")?.optString("page"), m.optString("options_page"), *listOf("action", "browser_action", "page_action").map { m.optJSONObject(it)?.optString("default_popup") }.toTypedArray()).any { !it.isNullOrEmpty() }
        }
    }.getOrDefault(false)

    /** Opens the extension's settings in [pkg], where it runs and keeps them. */
    fun openSettings(ctx: Context, pkg: String, id: String) {
        val i = ctx.packageManager.getLaunchIntentForPackage(pkg) ?: return
        runCatching { ctx.startActivity(i.setAction("net.wzmn.wrappli.shell.action.EXTENSION").putExtra("net.wzmn.wrappli.shell.extra.EXTENSION", id).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    /** Its own picture, from its package: the largest one Android can show, else the one of its button, else a drawing made into a picture. */
    suspend fun icon(ctx: Context, id: String): android.graphics.Bitmap? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        runCatching { ZipFile(file(ctx, id)).use { icon(ctx, it) } }.getOrNull()
    }

    /** The same for one not added yet. */
    suspend fun icon(ctx: Context, zip: ByteArray): android.graphics.Bitmap? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val tmp = File.createTempFile("ext", ".zip", ctx.cacheDir)
        try { tmp.writeBytes(zip); runCatching { ZipFile(tmp).use { icon(ctx, it) } }.getOrNull() } finally { tmp.delete() }
    }

    /** A picture of a few bytes can be thousands of pixels wide, more than Android draws. */
    private fun small(b: ByteArray): android.graphics.Bitmap? {
        val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeByteArray(b, 0, b.size, o)
        var by = 1
        while (maxOf(o.outWidth, o.outHeight) / by > 512) by *= 2
        return android.graphics.BitmapFactory.decodeByteArray(b, 0, b.size, android.graphics.BitmapFactory.Options().apply { inSampleSize = by })
    }

    private suspend fun icon(ctx: Context, z: ZipFile): android.graphics.Bitmap? {
        val m = manifest(z)
        val sets = listOfNotNull(m.opt("icons"), *listOf("action", "browser_action", "page_action").map { m.optJSONObject(it)?.opt("default_icon") }.toTypedArray())
        // Either sizes with a file each, or one file.
        val paths = sets.flatMap { s -> if (s is JSONObject) s.keys().asSequence().sortedByDescending { it.toIntOrNull() ?: 0 }.map(s::optString).toList() else listOf(s.toString()) }
            .map { it.removePrefix("./").removePrefix("/") }.distinct()
        fun bytes(path: String) = z.getEntry(path)?.let { e -> z.getInputStream(e).use { LinkDomains.readAtMost(it, 1024 * 1024) } }
        for (p in paths) if (!p.endsWith(".svg", true)) bytes(p)?.let(::small)?.takeIf { it.width >= 32 }?.let { return it }
        return paths.firstOrNull { it.endsWith(".svg", true) }?.let(::bytes)?.let { drawSvg(ctx, it) }
    }
}
