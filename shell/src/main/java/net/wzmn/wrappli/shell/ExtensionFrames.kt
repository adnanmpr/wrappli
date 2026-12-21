package net.wzmn.wrappli.shell

import android.util.Log
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import java.net.HttpURLConnection
import java.net.URL

/**
 * Lets an extension's own page into a site that forbids other sites' frames, as Chrome does: its
 * address is added to the site's Content-Security-Policy (frame-src, else child-src, else default-src).
 * The policy is a header of the page, and the engine lets no app change the headers of a page it
 * loads, so the app fetches the page itself (its cookies, the engine's own request headers) and hands
 * the engine the same answer with the policy changed. Only plain GET page loads over https, and only in
 * an app with such an extension on; a page with no policy is handed on unchanged (asking for it again
 * would load every page twice), a redirect is left to the engine (asked again by it). Reddit refused uBlock's element picker:
 * the picker covered the page with the engine's error ERR_BLOCKED_BY_CSP (2026-12-20).
 *
 * Only on sites where an extension's frame was really refused ([learn], told by the page's own
 * securitypolicyviolation event): the app's request is not the engine's (HTTP/1.1, another TLS
 * handshake), so sites that look for robots may still tell. With every page fetched so, AliExpress
 * answered with its robot check and Gmail with a page with no name (2026-12-20); the cause there was
 * the headers the engine does not hand on ([browserHeaders]): with them AliExpress gave its page.
 */
object ExtensionFrames {
    private const val TAG = "Wrappli"
    private const val KEY = "extensionFrameHosts"

    @Volatile private var hosts: Set<String>? = null

    private fun hosts(ctx: android.content.Context): Set<String> = hosts
        ?: ctx.getSharedPreferences("wrappli", android.content.Context.MODE_PRIVATE).getStringSet(KEY, emptySet()).orEmpty().toSet().also { hosts = it }

    /** An extension's frame was refused on this host: from now on its pages are fetched by the app. True if new. */
    fun learn(ctx: android.content.Context, host: String): Boolean {
        val now = hosts(ctx)
        if (host.isEmpty() || host in now) return false
        val more = now + host
        hosts = more
        ctx.getSharedPreferences("wrappli", android.content.Context.MODE_PRIVATE).edit().putStringSet(KEY, more).apply()
        Log.i(TAG, "extension frames: $host refused one, its pages are fetched by the app from now on")
        return true
    }

    fun intercept(ctx: android.content.Context, request: WebResourceRequest, userAgent: String?): WebResourceResponse? {
        if (!request.isForMainFrame || request.method != "GET" || request.url.scheme != "https") return null
        if (request.url.host?.lowercase() !in hosts(ctx)) return null
        val origins = Extensions.frameOrigins().takeIf { it.isNotEmpty() } ?: return null
        val url = request.url.toString()
        return runCatching { fetch(ctx, request, userAgent, origins) }
            .onFailure { Log.i(TAG, "extension frames, $url: left to the engine: $it") }.getOrNull()
    }

    private fun fetch(ctx: android.content.Context, request: WebResourceRequest, userAgent: String?, origins: List<String>): WebResourceResponse? {
        val url = request.url.toString()
        val asked = request.requestHeaders
        val c = URL(url).openConnection() as HttpURLConnection
        c.instanceFollowRedirects = false
        c.connectTimeout = 15_000
        c.readTimeout = 30_000
        // The engine's own headers, but compression is left to this connection (it unpacks gzip itself).
        for ((k, v) in asked) if (!k.equals("Accept-Encoding", true) && !k.equals("Cookie", true)) c.setRequestProperty(k, v)
        if (userAgent != null && asked.keys.none { it.equals("User-Agent", true) }) c.setRequestProperty("User-Agent", userAgent)
        val cookies = CookieManager.getInstance()
        cookies.getCookie(url)?.let { c.setRequestProperty("Cookie", it) }
        // What the engine sends with a page load and does not hand to the app. Without them AliExpress answered with
        // its robot check every time; with them it gave its page (tested on the phone, 2026-12-20).
        for ((k, v) in browserHeaders(ctx, request)) if (asked.keys.none { it.equals(k, true) }) c.setRequestProperty(k, v)
        val code = c.responseCode
        val headers = c.headerFields.filterKeys { it != null }
        // Cookies the answer sets are the engine's from now on, whatever happens next.
        headers.entries.filter { it.key.equals("Set-Cookie", true) }.flatMap { it.value }.forEach { cookies.setCookie(url, it) }
        val policies = headers.entries.filter { it.key.equals("Content-Security-Policy", true) }.flatMap { it.value }
        // A redirect: the engine asks again itself, and follows it (a second request, for redirects only).
        if (code in 300..399) { c.disconnect(); return null }
        val type = c.contentType.orEmpty()
        val mime = type.substringBefore(';').trim().ifEmpty { "text/html" }
        val charset = Regex("charset=([^;]+)", RegexOption.IGNORE_CASE).find(type)?.groupValues?.get(1)?.trim()?.trim('"')
        val out = HashMap<String, String>()
        for ((k, v) in headers) {
            if (k.equals("Content-Encoding", true) || k.equals("Content-Length", true) || k.equals("Transfer-Encoding", true) ||
                k.equals("Set-Cookie", true) || k.equals("Content-Security-Policy", true)) continue
            out[k] = v.joinToString(", ")
        }
        // Several policies all apply; the engine takes them joined by commas as several.
        if (policies.isNotEmpty()) out["Content-Security-Policy"] = policies.joinToString(", ") { allow(it, origins) }
        val body = if (code >= 400) c.errorStream else c.inputStream
        val reason = c.responseMessage?.takeIf { it.isNotBlank() } ?: if (code < 400) "OK" else "Error"
        if (policies.isNotEmpty()) Log.i(TAG, "extension frames: ${origins.size} let into $url")
        return WebResourceResponse(mime, charset, code, reason, out, body ?: java.io.ByteArrayInputStream(ByteArray(0)))
    }

    /** The headers of a page load that the engine keeps to itself, as Chromium sends them. */
    private fun browserHeaders(ctx: android.content.Context, request: WebResourceRequest): Map<String, String> {
        val referer = request.requestHeaders.entries.firstOrNull { it.key.equals("Referer", true) }?.value?.let(android.net.Uri::parse)
        val site = when {
            referer?.host == null -> "none"
            referer.scheme == request.url.scheme && referer.authority == request.url.authority -> "same-origin"
            registrable(referer.host!!) == registrable(request.url.host.orEmpty()) -> "same-site"
            else -> "cross-site"
        }
        return buildMap {
            put("Accept-Language", acceptLanguage())
            put("Sec-Fetch-Site", site)
            put("Sec-Fetch-Mode", "navigate")
            if (request.hasGesture() || site == "none") put("Sec-Fetch-User", "?1")
            put("Sec-Fetch-Dest", "document")
            put("Priority", "u=0, i")
            put("X-Requested-With", ctx.packageName)
        }
    }

    /** Last two labels of a host: enough to tell same-site from cross-site here. */
    private fun registrable(host: String) = host.lowercase().split('.').takeLast(2).joinToString(".")

    /** The phone's languages as Chromium writes them: each with its base language after it, q falling by 0.1. */
    private fun acceptLanguage(): String {
        val tags = LinkedHashSet<String>()
        val list = android.os.LocaleList.getDefault()
        for (i in 0 until list.size()) { val l = list[i]; tags += l.toLanguageTag(); tags += l.language }
        return tags.filter { it.isNotBlank() }.take(9).mapIndexed { i, t -> if (i == 0) t else "$t;q=0.${9 - (i - 1)}" }.joinToString(",")
    }

    private fun directives(policy: String) = policy.split(';').map { it.trim() }.filter { it.isNotEmpty() }

    private fun name(d: String) = d.substringBefore(' ').lowercase()

    /** Which directive decides about frames in [policy], if any. */
    private fun frameDirective(policy: String): String? {
        val names = directives(policy).map(::name)
        return listOf("frame-src", "child-src", "default-src").firstOrNull { it in names }
    }

    internal fun allow(policy: String, origins: List<String>): String {
        val which = frameDirective(policy) ?: return policy
        return directives(policy).joinToString("; ") { d ->
            if (name(d) != which) d
            else {
                // 'none' allows nothing; with sources after it the engine would ignore them, so it goes.
                val sources = d.substringAfter(' ', "").split(' ').filter { it.isNotBlank() && !it.equals("'none'", true) }
                (listOf(which) + sources + origins).joinToString(" ")
            }
        }
    }
}
