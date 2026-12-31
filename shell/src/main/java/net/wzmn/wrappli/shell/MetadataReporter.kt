package net.wzmn.wrappli.shell

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import net.wzmn.wrappli.webmanifest.IconRasterScript
import net.wzmn.wrappli.webmanifest.IconRef
import net.wzmn.wrappli.webmanifest.IconSource
import net.wzmn.wrappli.webmanifest.LinkDomains
import net.wzmn.wrappli.webmanifest.Json
import net.wzmn.wrappli.webmanifest.PageInfo
import net.wzmn.wrappli.webmanifest.PageMarks
import net.wzmn.wrappli.webmanifest.SiteMetadataResolver
import net.wzmn.wrappli.webmanifest.WebManifestParser
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Reads the site's name, colors and icon from inside the app and sends them to the manager.
 *
 * The app, unlike the manager, goes through the right VPN and holds the site's login, so it can
 * see sites the manager cannot. Runs once each time the app is opened (on the first page in
 * scope), and on request from the manager in the background ([BackgroundRead]). The manager
 * decides whether anything changed and offers the user an update.
 *
 * The page is read with [WebView.evaluateJavascript]; no JavaScript interface is exposed to the site.
 */
class MetadataReporter(
    private val context: Context,
    private val config: ShellConfig,
    private val actions: SiteActions,
    private val link: ManagerLink,
    /** The site asks for another screen orientation than before ([ScreenTurn]); called on the main thread. */
    private val onOrientation: () -> Unit = {},
    /** The manager has something new to offer; called on the main thread. */
    private val onChanged: () -> Unit,
) {
    private val prefs = context.getSharedPreferences("wrappli", Context.MODE_PRIVATE)
    private var doneThisRun = false

    fun maybeReport(web: WebView, pageUrl: String) {
        if (doneThisRun) return
        if (!config.inScope(Uri.parse(pageUrl))) return
        // Only the app's start page (also when it redirected): other pages of the site have other
        // titles, and a site without a manifest got its name from whichever page was open, so the
        // manager offered one name, then the other (rotter.net: "רוטר.נט" and a section's title).
        // An app that has no details yet takes any page of its site.
        val original = runCatching { web.copyBackForwardList().currentItem?.originalUrl }.getOrNull()
        if (!config.needsMetadata && !isStartPage(pageUrl) && (original == null || !isStartPage(original))) return
        val last = prefs.getLong(KEY_LAST, 0)
        if (!config.needsMetadata && actions.upToDate && System.currentTimeMillis() - last < INTERVAL_MS) return
        doneThisRun = true
        // A bot check in front of the site: read the next page instead, once it has passed.
        read(web) { reported -> if (!reported) doneThisRun = false }
    }

    /** The app's start address: same site (with or without www), path (a final "/" aside) and query. */
    private fun isStartPage(url: String): Boolean {
        val u = Uri.parse(url)
        val s = config.startUrl
        fun bare(h: String?) = h?.lowercase()?.removePrefix("www.")
        fun path(p: String?) = p.orEmpty().trimEnd('/')
        return bare(u.host) == bare(s.host) && path(u.path) == path(s.path) && u.query.orEmpty() == s.query.orEmpty()
    }

    /**
     * Reads the page now loaded in [web] and reports it; [done] on the main thread afterwards,
     * with false when there was nothing to report (a bot-check page, or the page could not be read).
     */
    fun read(web: WebView, done: (Boolean) -> Unit) {
        val main = Handler(Looper.getMainLooper())
        web.evaluateJavascript(READ_PAGE_JS) { result ->
            val page = try {
                PageInfo.fromJson(Json.parseObject(Json.parse(result) as String))
            } catch (_: Exception) {
                done(false)
                return@evaluateJavascript
            }
            // A page that failed to load is the engine's own error page (its address is
            // chrome-error://chromewebdata/, its title "chromewebdata"): an app reported that
            // as its site when its server was out of reach, and lost its icon.
            if (!page.url.startsWith("https://") && !page.url.startsWith("http://")) {
                Log.i(TAG, "page ${page.url}: not the site (error page), not read")
                done(false)
                return@evaluateJavascript
            }
            if (page.blocked) {
                Log.i(TAG, "page ${page.url}: a bot check, not read")
                done(false)
                return@evaluateJavascript
            }
            val userAgent = web.settings.userAgentString ?: WebSettings.getDefaultUserAgent(context)
            thread(name = "wrappli-metadata") {
                var read = true
                try { read = collectAndSend(web, page, userAgent) } finally { main.post { done(read) } }
            }
        }
    }

    /**
     * Wrappli's search for a sharper icon: the first of the page's icons wider than [than] pixels, sent as "largerIcon"
     * ([auto]: Wrappli's own daily look, else the user's button). [done] is told whether one was found.
     */
    fun findLarger(web: WebView, than: Int, auto: Boolean, done: (Boolean) -> Unit) {
        val main = Handler(Looper.getMainLooper())
        web.evaluateJavascript(READ_PAGE_JS) { result ->
            val page = runCatching { PageInfo.fromJson(Json.parseObject(Json.parse(result) as String)) }.getOrNull()
            if (page == null || page.blocked || !page.url.startsWith("https://")) { done(false); return@evaluateJavascript }
            val userAgent = web.settings.userAgentString ?: WebSettings.getDefaultUserAgent(context)
            thread(name = "wrappli-larger-icon") {
                var found = false
                try {
                    val manifest = page.manifestUrl?.let { url ->
                        (fetch(url, userAgent, MAX_MANIFEST_BYTES, manifest = true) ?: fetchInPage(web, url, MAX_MANIFEST_BYTES))
                            ?.let { runCatching { WebManifestParser.parse(it.decodeToString(), url, page.url) }.getOrNull() }
                    }
                    // Not the share picture (og:image): larger than a favicon, but a wide banner, not an icon.
                    for (icon in SiteMetadataResolver.resolve(page, manifest).icons.filter { it.source != IconSource.SHARE_IMAGE }.let { all -> all.take(10).filterNot { othersFavicon(it, all, userAgent) } }) {
                        val png = (if (icon.decodable) fetch(icon.url, userAgent, MAX_ICON_BYTES)?.let(::normalizeIcon) else null)
                            ?: rasterizeInPage(web, icon.url)?.let(::normalizeIcon) ?: continue
                        val side = BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { BitmapFactory.decodeByteArray(png, 0, png.size, it) }.let { minOf(it.outWidth, it.outHeight) }
                        Log.i(TAG, "larger icon? ${icon.url}: $side px (more than $than wanted)")
                        val (w, h) = BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { BitmapFactory.decodeByteArray(png, 0, png.size, it) }.let { it.outWidth to it.outHeight }
                        if (side <= than || maxOf(w, h) > side * 6 / 5) continue
                        link.call("largerIcon", Bundle().apply { putByteArray("icon", png); putString("iconUrl", icon.url); putBoolean("iconMaskable", icon.maskable); putBoolean("auto", auto) })
                        found = true
                        break
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "larger icon: $e")
                } finally { main.post { done(found) } }
            }
        }
    }

    /** False when the site's files are behind a login that has ended, or its manifest did not load: nothing is reported then, rather than half of it. */
    private fun collectAndSend(web: WebView, page: PageInfo, userAgent: String): Boolean {
        Log.i(TAG, "page ${page.url}: manifest=${page.manifestUrl}, ${page.links.size} icon links")
        if (page.manifestUrl?.let { leadsToSignIn(it, userAgent, manifest = true) } == true) return false
        val manifest = page.manifestUrl?.let { url ->
            // A bot manager may refuse the plain request (its TLS handshake is not a browser's)
            // but not the page itself, which has passed the check: ask the page (yad2, 2026-11-29).
            (fetch(url, userAgent, MAX_MANIFEST_BYTES, manifest = true) ?: fetchInPage(web, url, MAX_MANIFEST_BYTES))?.let { bytes ->
                try {
                    WebManifestParser.parse(bytes.decodeToString(), url, page.url)
                } catch (_: Exception) {
                    null
                }
            }
        }
        Log.i(TAG, if (manifest != null) "manifest read: ${manifest.icons.size} icons, ${manifest.shortcuts.size} shortcuts, share=${manifest.shareTarget != null}" else "no manifest")
        // The page links a manifest that did not load: what the page says instead (its color tag, its icons) is not the
        // site's, so nothing is reported this time. Facebook's failed and its page's white tag became an offer (2026-12-19).
        if (manifest == null && page.manifestUrl != null) return false
        // Only apply "no actions" when the manifest is really missing, not when it failed to load.
        if (manifest != null || page.manifestUrl == null) {
            actions.apply(manifest) { url -> fetch(url, userAgent, MAX_ICON_BYTES) }
        }
        val meta = SiteMetadataResolver.resolve(page, manifest)
        if (ScreenTurn.keep(context, config, meta.orientation)) Handler(context.mainLooper).post(onOrientation)

        var iconPng: ByteArray? = null
        var iconUrl: String? = null
        var maskable = false
        for (icon in meta.icons.take(MAX_ICON_TRIES)) {
            if (othersFavicon(icon, meta.icons, userAgent)) continue
            // Android cannot decode SVG, and some icons need the page's own session: then let the
            // WebView draw the icon into a canvas inside the page.
            val native = if (icon.decodable) fetch(icon.url, userAgent, MAX_ICON_BYTES)?.let(::normalizeIcon) else null
            if (native == null && leadsToSignIn(icon.url, userAgent)) {
                // The site's own file: its login has ended. A picture kept elsewhere is just not there.
                if (sameHost(URL(icon.url).host, Uri.parse(page.url).host)) return false
                continue
            }
            val png = native ?: rasterizeInPage(web, icon.url)?.let(::normalizeIcon)
            Log.i(TAG, "icon ${icon.url} (${icon.source}, ${icon.size}px, maskable=${icon.maskable}): " +
                when { native != null -> "ok"; png != null -> "ok, drawn in page"; else -> "failed" })
            if (png == null) continue
            iconPng = png; iconUrl = icon.url; maskable = icon.maskable
            break
        }

        val extras = Bundle().apply {
            putString("metadata", Json.write(meta.toJson()))
            putByteArray("icon", iconPng)
            putString("iconUrl", iconUrl)
            putBoolean("iconMaskable", maskable)
        }
        if (config.managerPackage == null || config.managerCertSha256 == null) return true
        val reply = link.call("report", extras)
        Log.i(TAG, "sent to manager: label=${meta.label}, icon=${iconUrl ?: "none"}, reply=${reply?.getBoolean("changed")}")
        if (reply == null) return true
        prefs.edit().putLong(KEY_LAST, System.currentTimeMillis()).apply()
        if (reply.getBoolean("changed")) Handler(context.mainLooper).post(onChanged)
        return true
    }

    /**
     * Loads [url] as an image in the page and exports it from a canvas as PNG, polling for the
     * result (evaluateJavascript cannot wait for a promise). Fails for cross-origin images without
     * CORS, which the native fetch covers instead. Runs on a worker thread; blocks up to ~10 s.
     */
    private fun rasterizeInPage(web: WebView, url: String): ByteArray? {
        val main = Handler(Looper.getMainLooper())
        val done = CountDownLatch(1)
        var png: ByteArray? = null
        var tries = 0
        fun poll() {
            try {
                web.evaluateJavascript(IconRasterScript.POLL) { v ->
                    when (val r = IconRasterScript.result(v)) {
                        is IconRasterScript.Result.Png -> { png = r.bytes; done.countDown() }
                        IconRasterScript.Result.Failed -> done.countDown()
                        IconRasterScript.Result.Pending -> if (++tries >= 30) done.countDown() else main.postDelayed(::poll, 300)
                    }
                }
            } catch (_: Exception) {
                done.countDown()
            }
        }
        main.post {
            try {
                web.evaluateJavascript(IconRasterScript.start(url), null)
                main.postDelayed(::poll, 300)
            } catch (_: Exception) {
                done.countDown()
            }
        }
        done.await(12, TimeUnit.SECONDS)
        return png
    }

    /** [LinkDomains.isOthersFavicon], asked of the site itself; only for a guessed favicon. */
    private fun othersFavicon(icon: IconRef, all: List<IconRef>, userAgent: String): Boolean {
        if (icon.source != IconSource.FAVICON) return false
        val landed = runCatching {
            val conn = URL(icon.url).openConnection() as HttpURLConnection
            conn.connectTimeout = 15_000
            conn.readTimeout = 15_000
            conn.setRequestProperty("User-Agent", userAgent)
            try { conn.responseCode; conn.url.toString() } finally { conn.disconnect() }
        }.getOrNull()
        return LinkDomains.isOthersFavicon(icon, all, landed).also { if (it) Log.i(TAG, "icon ${icon.url}: another site's ($landed)") }
    }

    /** GET over https with the app's own cookies for that URL, so pages behind a login work. */
    private fun fetch(url: String, userAgent: String, maxBytes: Int, manifest: Boolean = false): ByteArray? {
        if (!url.startsWith("https://", ignoreCase = true)) return null
        return try {
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 15_000
            conn.readTimeout = 15_000
            conn.setRequestProperty("User-Agent", userAgent)
            CookieManager.getInstance().getCookie(url)?.let { conn.setRequestProperty("Cookie", it) }
            if (manifest) asManifest(conn)
            try {
                val code = conn.responseCode
                if (code !in 200..299 || !conn.url.protocol.equals("https", true)) {
                    if (manifest) Log.i(TAG, "manifest $url: HTTP $code at ${conn.url}")
                    return null
                }
                conn.inputStream.use { readLimited(it, maxBytes) }
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            if (manifest) Log.i(TAG, "manifest $url: $e")
            null
        }
    }

    /**
     * As the browser asks for a manifest. Facebook answers a request without these with an error page (HTML, 400) on
     * m.facebook.com, which the check for a sign-in page took for one (2026-12-19), and the manifest with them.
     */
    private fun asManifest(conn: HttpURLConnection) {
        conn.setRequestProperty("Sec-Fetch-Mode", "cors")
        conn.setRequestProperty("Sec-Fetch-Dest", "manifest")
        conn.setRequestProperty("Sec-Fetch-Site", "same-origin")
    }

    /** With and without www. is the same site. */
    private fun sameHost(a: String?, b: String?) = a?.lowercase()?.removePrefix("www.") == b?.lowercase()?.removePrefix("www.")

    /**
     * Whether [url] now sends to a page of another site: the login in front of the site has ended.
     * Asked from inside the page, it would begin a sign-in of its own, whose cookie replaces the one
     * of the sign-in the user is in the middle of, and the login server then refuses the user's
     * (oauth2-proxy: 403). This request keeps no cookies, so it changes nothing.
     */
    private fun leadsToSignIn(url: String, userAgent: String, manifest: Boolean = false): Boolean {
        if (!url.startsWith("https://", ignoreCase = true)) return false
        return try {
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 15_000
            conn.readTimeout = 15_000
            conn.setRequestProperty("User-Agent", userAgent)
            CookieManager.getInstance().getCookie(url)?.let { conn.setRequestProperty("Cookie", it) }
            if (manifest) asManifest(conn)
            try {
                conn.responseCode
                val away = !sameHost(conn.url.host, URL(url).host) && !BOT_CHECK.containsMatchIn(conn.url.host) && conn.contentType.orEmpty().startsWith("text/html", ignoreCase = true)
                if (away) Log.i(TAG, "$url leads to a page of ${conn.url.host}: not asked from the page")
                away
            } finally {
                conn.disconnect()
            }
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Fetches [url] from inside the page (its cookies, its engine), polling for the result as
     * [rasterizeInPage] does. Runs on a worker thread; blocks up to ~10 s.
     */
    private fun fetchInPage(web: WebView, url: String, maxBytes: Int): ByteArray? {
        val main = Handler(Looper.getMainLooper())
        val key = "__wrappliFetch" + System.nanoTime()
        val start = CountDownLatch(1)
        main.post {
            web.evaluateJavascript(
                "(function(){window.$key=null;fetch(${Json.write(url)},{credentials:'include'}).then(function(r){" +
                    "if(!r.ok)throw 0;return r.arrayBuffer();}).then(function(b){if(b.byteLength>$maxBytes)throw 0;" +
                    "var u=new Uint8Array(b),s='',i;for(i=0;i<u.length;i+=32768)s+=String.fromCharCode.apply(null,u.subarray(i,i+32768));" +
                    "window.$key='ok:'+btoa(s);}).catch(function(){window.$key='fail';});})()",
            ) { start.countDown() }
        }
        start.await(2, TimeUnit.SECONDS)
        repeat(40) {
            Thread.sleep(250)
            val got = CountDownLatch(1)
            var v: String? = null
            main.post { web.evaluateJavascript("window.$key") { r -> v = r; got.countDown() } }
            got.await(2, TimeUnit.SECONDS)
            val s = v?.let { runCatching { Json.parse(it) as? String }.getOrNull() } ?: return@repeat
            if (s == "fail") return null
            if (s.startsWith("ok:")) return runCatching { android.util.Base64.decode(s.substring(3), android.util.Base64.DEFAULT) }.getOrNull()
        }
        return null
    }

    private fun readLimited(input: java.io.InputStream, max: Int): ByteArray? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) return out.toByteArray()
            if (out.size() + n > max) return null
            out.write(buf, 0, n)
        }
    }

    /** Decodes any image Android can read and re-encodes it as a PNG of at most 512 px. */
    private fun normalizeIcon(bytes: ByteArray): ByteArray? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= ICON_PX) sample *= 2
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: return null
        val scale = minOf(1f, ICON_PX.toFloat() / maxOf(bmp.width, bmp.height))
        val scaled = if (scale < 1f) {
            Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt().coerceAtLeast(1), (bmp.height * scale).toInt().coerceAtLeast(1), true)
        } else bmp
        return ByteArrayOutputStream().also { scaled.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    companion object {
        private const val TAG = "Wrappli"
        /** Where bot managers send a request that is not a browser's; the page itself has passed the check. */
        private val BOT_CHECK = Regex("perfdrive|captcha|challenge", RegexOption.IGNORE_CASE)
        private const val KEY_LAST = "lastMetadataReport"
        /** Not again within this time, even if the app is opened again (it is cheap, not free). */
        private const val INTERVAL_MS = 10L * 60 * 1000
        private const val MAX_MANIFEST_BYTES = 256 * 1024
        private const val MAX_ICON_BYTES = 2 * 1024 * 1024
        private const val MAX_ICON_TRIES = 4
        private const val ICON_PX = 512

        /** Collects the same fields HtmlPageReader reads in the manager, from the live DOM. */
        private val READ_PAGE_JS = """
            (function(){
              var links=[].slice.call(document.querySelectorAll('link[rel][href]')).map(function(l){
                return {href:l.href, rel:l.rel||'', sizes:l.getAttribute('sizes')||'', type:l.getAttribute('type')||''};
              });
              var m=links.filter(function(l){return (' '+l.rel.toLowerCase()+' ').indexOf(' manifest ')>=0;})[0];
              var t=document.querySelector('meta[name="theme-color"][content]');
              // The link preview's picture, as the manager's page reader adds it (HtmlPageReader.SHARE_IMAGE_REL).
              var og=document.querySelector('meta[property="og:image"][content]');
              if(og){try{links.push({href:new URL(og.getAttribute('content'),location.href).href, rel:'${net.wzmn.wrappli.webmanifest.HtmlPageReader.SHARE_IMAGE_REL}', sizes:'', type:''});}catch(e){}}
              function q(s){try{return document.querySelector(s);}catch(e){return null;}}
              var name=null;
              ${Json.write(PageMarks.SITE_NAME_SELECTORS)}.some(function(s){var e=q(s);if(e&&e.content&&e.content.trim()){name=e.content.trim();return true;}return false;});
              var tl=(document.title||'').trim().toLowerCase();
              var blocked=${Json.write(PageMarks.BOT_CHECK_SELECTORS)}.some(function(s){return !!q(s);})||
                ${Json.write(PageMarks.BOT_CHECK_TITLES)}.some(function(t){return tl.indexOf(t)===0;});
              return JSON.stringify({url:location.href, title:document.title||null, siteName:name, blocked:blocked,
                themeColor:t?t.getAttribute('content'):null, manifest:m?m.href:null,
                links:links.filter(function(l){return l!==m;})});
            })()
        """.trimIndent()
    }
}
