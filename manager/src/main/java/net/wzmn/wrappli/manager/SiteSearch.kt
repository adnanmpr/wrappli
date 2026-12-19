package net.wzmn.wrappli.manager

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

/**
 * A site by its name, for the new-app screen: Wikidata, the open database behind Wikipedia (free, no key, CC0). Only
 * entries with an "official website" (P856) that is https are given, so a name leads to the address its community
 * records, not to whatever ranks first somewhere. Only the typed words are sent; Wrappli names itself, as Wikimedia asks.
 */
object SiteSearch {
    class Result(val name: String, val description: String?, val url: String, val host: String, val logo: String?) {
        /** The host as Android would show it to a careful reader: letters of another alphabet become xn--…. */
        val plainHost: String get() = runCatching { java.net.IDN.toASCII(host) }.getOrDefault(host)
        /** A host written with letters outside ASCII may pass for another one. */
        val confusable: Boolean get() = plainHost != host || host.any { it.code > 127 }
    }

    private const val API = "https://www.wikidata.org/w/api.php"
    private const val MAX_BYTES = 512 * 1024
    private val cache = object : LinkedHashMap<String, List<Result>>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<Result>>?) = size > 30
    }

    /** Looks like an address rather than a name: no spaces, and a dot or a scheme. */
    fun isAddress(text: String): Boolean {
        val t = text.trim()
        return t.isNotEmpty() && ' ' !in t && ("://" in t || ('.' in t && !t.endsWith('.') && !t.startsWith('.')))
    }

    /** Wikidata's language code for the phone's (Android still says iw and in for Hebrew and Indonesian). */
    private fun language(): String = when (val l = Locale.getDefault().language) { "iw" -> "he"; "in" -> "id"; "ji" -> "yi"; "" -> "en"; else -> l }

    /** Sites named like [query], most relevant first; throws when Wikidata cannot be reached. */
    suspend fun search(ctx: Context, query: String): List<Result> = withContext(Dispatchers.IO) {
        val q = query.trim()
        if (q.length < 2) return@withContext emptyList()
        val lang = language()
        synchronized(cache) { cache["$lang:$q"] }?.let { return@withContext it }
        val found = json(ctx, "$API?action=wbsearchentities&format=json&type=item&limit=12&language=$lang&uselang=$lang&search=${enc(q)}")
            .optJSONArray("search") ?: return@withContext emptyList()
        val ids = (0 until found.length()).map { found.getJSONObject(it).getString("id") }
        if (ids.isEmpty()) return@withContext emptyList()
        val entities = json(ctx, "$API?action=wbgetentities&format=json&props=claims&ids=${ids.joinToString("|")}").optJSONObject("entities") ?: JSONObject()
        val out = ArrayList<Result>()
        for (i in 0 until found.length()) {
            val s = found.getJSONObject(i)
            val claims = entities.optJSONObject(s.getString("id"))?.optJSONObject("claims") ?: continue
            val url = officialSite(claims) ?: continue
            val host = android.net.Uri.parse(url).host?.lowercase() ?: continue
            if (out.any { it.host == host }) continue
            // The site's root: an official website is sometimes recorded with a page of it (telegram.org/blog).
            out += Result(s.optString("label").ifEmpty { host }, s.optString("description").takeIf { it.isNotEmpty() }, "https://$host/", host, logo(claims))
            if (out.size == 6) break
        }
        synchronized(cache) { cache["$lang:$q"] = out }
        out
    }

    /** The entry's official website: a preferred one first, never a deprecated or ended one, and only https. */
    private fun officialSite(claims: JSONObject): String? {
        val list = claims.optJSONArray("P856") ?: return null
        val all = (0 until list.length()).map { list.getJSONObject(it) }
            .filter { it.optString("rank") != "deprecated" && it.optJSONObject("qualifiers")?.has("P582") != true }
            .sortedBy { if (it.optString("rank") == "preferred") 0 else 1 }
        for (c in all) {
            val v = c.optJSONObject("mainsnak")?.optJSONObject("datavalue")?.optString("value") ?: continue
            if (v.startsWith("https://", ignoreCase = true) && android.net.Uri.parse(v).host?.contains('.') == true) return v
        }
        return null
    }

    /** Its logo on Wikimedia Commons, as a small PNG Commons makes from it (logos are often SVG). */
    private fun logo(claims: JSONObject): String? {
        val list = claims.optJSONArray("P154") ?: return null
        val name = (0 until list.length()).asSequence().map { list.getJSONObject(it) }.filter { it.optString("rank") != "deprecated" }
            .firstNotNullOfOrNull { it.optJSONObject("mainsnak")?.optJSONObject("datavalue")?.optString("value")?.takeIf { v -> v.isNotEmpty() } } ?: return null
        return "https://commons.wikimedia.org/wiki/Special:FilePath/${enc(name.replace(' ', '_'))}?width=96"
    }

    /** A result's logo, small; null when there is none or it cannot be had. */
    suspend fun logoBitmap(ctx: Context, url: String): Bitmap? = withContext(Dispatchers.IO) {
        runCatching { get(ctx, url)?.let { BitmapFactory.decodeByteArray(it, 0, it.size) } }.getOrNull()
    }

    private fun json(ctx: Context, url: String): JSONObject =
        JSONObject(get(ctx, url)?.decodeToString() ?: throw java.io.IOException("no answer"))

    private fun get(ctx: Context, url: String): ByteArray? {
        var u = URL(url)
        repeat(4) {
            val c = (u.openConnection() as HttpURLConnection).apply {
                connectTimeout = 8_000
                readTimeout = 8_000
                instanceFollowRedirects = false
                // Wikimedia asks every program to name itself: the app and its public page, nothing about the user.
                setRequestProperty("User-Agent", "Wrappli/${version(ctx)} (https://github.com/arikw/wrappli)")
            }
            try {
                when (c.responseCode) {
                    in 300..399 -> {
                        val next = URL(u, c.getHeaderField("Location") ?: return null)
                        // Only Wikimedia's own servers, over https.
                        if (next.protocol != "https" || !(next.host.endsWith(".wikimedia.org") || next.host.endsWith(".wikidata.org"))) return null
                        u = next
                    }
                    200 -> return c.inputStream.use { net.wzmn.wrappli.webmanifest.LinkDomains.readAtMost(it, MAX_BYTES) }
                    else -> throw java.io.IOException("HTTP ${c.responseCode}")
                }
            } finally { c.disconnect() }
        }
        return null
    }

    private fun version(ctx: Context) = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "0"

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
}
