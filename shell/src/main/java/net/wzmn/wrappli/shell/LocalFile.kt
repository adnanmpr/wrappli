package net.wzmn.wrappli.shell

import android.content.Context
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse

/**
 * An app made from an HTML file (not a site): the file is inside the app (`assets/site/index.html`) and
 * shows at the app's own address, `https://<name>.file.wrappli.invalid/`, a host no network has. A fixed
 * https address keeps what the page saves (localStorage, IndexedDB) across launches and updates, and lets
 * the page reach the internet as any site does. Any other path there answers 404: one file for now.
 */
object LocalFile {
    const val ASSET = "site/index.html"

    fun serve(ctx: Context, config: ShellConfig, request: WebResourceRequest): WebResourceResponse? {
        if (!config.localFile || request.url.host != config.startUrl.host) return null
        val path = request.url.path.orEmpty()
        val headers = mapOf("Cache-Control" to "no-store")
        if (path != "/" && path != "" && path != "/index.html") {
            return WebResourceResponse("text/plain", "utf-8", 404, "Not Found", headers, "".byteInputStream())
        }
        return runCatching { ctx.assets.open(ASSET) }.getOrNull()
            ?.let { WebResourceResponse("text/html", "utf-8", 200, "OK", headers, it) }
    }
}
