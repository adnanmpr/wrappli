package net.wzmn.wrappli.shell

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.util.Log
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.io.ByteArrayInputStream
import net.wzmn.wrappli.webmanifest.AdFilters
import net.wzmn.wrappli.webmanifest.AdRulesFile
import net.wzmn.wrappli.webmanifest.DomainSet

/**
 * Ad blocking, with the filter list the manager keeps (off there until the user turns it on).
 * Ad requests are refused in `shouldInterceptRequest`; ad boxes on the app's site are hidden by a
 * style sheet put into each page as it starts. The user can turn it off for this app in the menu.
 * The list is copied from the manager when it changes and read once per run, off the main thread.
 */
internal object AdBlocker {
    @Volatile private var filters: Lists? = null
    @Volatile private var siteOn = true
    private var started = false
    @Volatile private var loadedVersion = 0L
    /** Set by the open screen: Wrappli said something changed (see [recheck]). */
    var changed: (() -> Unit)? = null
    private var checking = false
    private var hideScript: String? = null
    private val waiting = mutableListOf<() -> Unit>()
    private val scripts = java.util.WeakHashMap<WebView, ScriptHandler>()

    /** The manager has a list and ad blocking is on there. */
    val available: Boolean get() = filters != null

    /** Ads are blocked in this app (the list is there and the user did not turn it off here). */
    val active: Boolean get() = filters != null && siteOn
    /** What the user chose for this app, whether or not Wrappli blocks ads now. */
    val wanted: Boolean get() = siteOn

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("wrappli", Context.MODE_PRIVATE)

    /** Reads the list (once per run); [onReady] runs on the main thread when ad blocking is ready. */
    fun start(ctx: Context, config: ShellConfig, link: ManagerLink, onReady: () -> Unit) {
        val app = ctx.applicationContext
        siteOn = config.blockAds ?: prefs(app).getBoolean(KEY_SITE_ON, true)
        if (filters != null) { onReady(); return }
        waiting += onReady
        if (started) return
        started = true
        Thread {
            val host = config.startUrl.host
            val f = runCatching { load(link, host) }.onFailure { Log.w(TAG, "ad blocking: cannot load the lists", it) }.getOrNull()
            val hide = if (host != null) f?.filters?.hiding(host).orEmpty() else emptyList()
            val script = if (hide.isNotEmpty()) script(hide) else null
            Handler(Looper.getMainLooper()).post {
                filters = f
                hideScript = script
                if (f != null) waiting.forEach { it() }
                waiting.clear()
                // Off in Wrappli (or unreadable): asked again on the next start.
                if (f == null) started = false
            }
        }.start()
    }

    /**
     * On return to the app: ad blocking may have been turned on or off in Wrappli, or its lists
     * updated, while the app was away. [onChange] runs on the main thread when the app's lists
     * changed (the page should load again).
     */
    fun recheck(ctx: Context, config: ShellConfig, link: ManagerLink, onChange: () -> Unit) {
        if (checking || (started && filters == null)) { Log.i(TAG, "ad blocking: recheck skipped (checking $checking, loading ${started && filters == null})"); return }
        checking = true
        val app = ctx.applicationContext
        Thread {
            val answer = runCatching { link.call("adblock") }.getOrNull()
            val version = answer?.getLong("version", 0) ?: 0L
            // Only the version is wanted here: close what was handed over.
            @Suppress("DEPRECATION")
            for (key in listOf("domains", "rules", "filters")) runCatching { answer?.getParcelable<ParcelFileDescriptor>(key)?.close() }
            Handler(Looper.getMainLooper()).post {
                checking = false
                Log.i(TAG, "ad blocking: Wrappli has version $version (answer ${answer != null}), the app has $loadedVersion, lists ${filters != null}")
                if (answer == null) return@post
                if (version == 0L && filters != null) {
                    filters = null
                    hideScript = null
                    loadedVersion = 0
                    started = false
                    onChange()
                } else if (version != 0L && version != loadedVersion) {
                    filters = null
                    hideScript = null
                    started = false
                    start(app, config, link, onChange)
                }
            }
        }.start()
    }

    /** Reads the manager's files (through the descriptors it hands over; no copy is kept). */
    private fun load(link: ManagerLink, appHost: String?): Lists? {
        val answer = link.call("adblock") ?: return null
        if (answer.getLong("version", 0) == 0L) return null
        loadedVersion = answer.getLong("version", 0)
        val t = System.currentTimeMillis()
        val domains = map(answer, "domains")?.let { DomainSet.read(it) }
        // The rules ready in a file all the apps map; the text is read only without one that is whole.
        val mapped = runCatching { map(answer, "rules")?.let { AdRulesFile.read(it) } }.getOrNull()
        @Suppress("DEPRECATION")
        val filters = answer.getParcelable<ParcelFileDescriptor>("filters").let { fd ->
            if (mapped != null) { runCatching { fd?.close() }; mapped }
            else fd?.let { ParcelFileDescriptor.AutoCloseInputStream(it).use { s -> AdFilters.parse(s.readBytes().toString(Charsets.UTF_8)) } }
        }
        if (domains == null && filters == null) return null
        Log.i(TAG, "ad blocking: ${domains?.size ?: 0} domains, ${filters?.size ?: 0} rules (${if (mapped != null) "shared" else "own"}), read in ${System.currentTimeMillis() - t} ms")
        return Lists(domains, filters, appHost?.let(AdFilters::registrable))
    }

    /** A file the manager handed over, mapped: its pages are shared by all the apps that map it. */
    @Suppress("DEPRECATION")
    private fun map(answer: android.os.Bundle, key: String): java.nio.ByteBuffer? = answer.getParcelable<ParcelFileDescriptor>(key)?.use { fd ->
        java.io.FileInputStream(fd.fileDescriptor).channel.use { ch -> ch.map(java.nio.channels.FileChannel.MapMode.READ_ONLY, 0, ch.size()) }
    }

    private class Lists(val domains: DomainSet?, val filters: AdFilters?, val appSite: String?) {
        fun blocks(url: String, host: String, pageHost: String?): Boolean {
            // The app's own site is never cut off by a domain list (a DNS list may name it).
            val own = appSite != null && (host == appSite || host.endsWith(".$appSite"))
            if (!own && domains?.contains(host) == true) {
                // ...unless a page rule makes an exception for it.
                return filters == null || !filters.excepted(url, pageHost)
            }
            return filters?.blocks(url, pageHost) == true
        }
    }

    fun setSiteOn(ctx: Context, on: Boolean) {
        siteOn = on
        prefs(ctx).edit().putBoolean(KEY_SITE_ON, on).apply()
    }

    /** Call from `shouldInterceptRequest`: a refusal for an ad, else null. */
    fun intercept(request: WebResourceRequest, pageHost: String?): WebResourceResponse? {
        if (!siteOn || request.isForMainFrame) return null
        val f = filters ?: return null
        val url = request.url.toString()
        val host = request.url.host?.lowercase() ?: return null
        if (!url.startsWith("http")) return null
        // Whatever goes wrong with the lists, the page still loads.
        val ad = runCatching { f.blocks(url, host, pageHost) }.onFailure { Log.w(TAG, "ad blocking: a request could not be checked", it) }.getOrDefault(false)
        if (!ad) return null
        return WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0)))
    }

    /** Puts the hiding style sheet into every page of [w] from its start (and into the page now). */
    fun install(w: WebView) {
        scripts.remove(w)?.remove()
        val s = hideScript ?: return
        if (!siteOn) return
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            runCatching { scripts[w] = WebViewCompat.addDocumentStartJavaScript(w, s, setOf("*")) }
        }
        w.evaluateJavascript(s, null)
    }

    private fun script(selectors: List<String>): String {
        val list = org.json.JSONArray(selectors).toString()
        return """
            (function(){
              if (window.top !== window || document.querySelector('style[data-wrappli-ads]')) return;
              // Whole rules (a selector with its own style, from :style()) one by one; the rest hidden in groups.
              var all = $list, sels = [], rules = [];
              all.forEach(function(s){ (s.indexOf('{') >= 0 ? rules : sels).push(s); });
              var st = document.createElement('style');
              st.setAttribute('data-wrappli-ads', '');
              (document.head || document.documentElement).appendChild(st);
              var sh = st.sheet;
              // One bad selector spoils its whole rule: groups of 100, and one by one if a group fails.
              for (var i = 0; i < sels.length; i += 100) {
                var g = sels.slice(i, i + 100);
                try { sh.insertRule(g.join(',') + '{display:none!important}', sh.cssRules.length); }
                catch (e) { g.forEach(function(s){ try { sh.insertRule(s + '{display:none!important}', sh.cssRules.length); } catch (e2) {} }); }
              }
              rules.forEach(function(r){ try { sh.insertRule(r, sh.cssRules.length); } catch (e) {} });
            })();
        """.trimIndent()
    }

    private const val TAG = "Wrappli"
    private const val KEY_SITE_ON = "blockAds"
}
