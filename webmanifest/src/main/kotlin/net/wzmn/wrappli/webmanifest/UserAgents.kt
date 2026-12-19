package net.wzmn.wrappli.webmanifest

/**
 * The user agent the apps send. WebView's default has two extra markers, `; wv` and
 * `Version/4.0`, and sites treat it as a lesser browser: Gmail serves its old basic HTML version,
 * Facebook sends story links to its Android app. It also names the phone model and the full
 * version, which Chrome stopped sending.
 *
 * Instead: Chrome's own reduced form, as Chromium browsers send it (checked 2026-11-28:
 * `Mozilla/5.0 (Linux; Android 10; K) … Chrome/151.0.0.0 Mobile Safari/537.36`), with the
 * WebView's own major version, so sites see the engine they really get.
 */
object UserAgents {
    /** How an app presents itself to sites (per app, "Advanced" in the manager). */
    const val MODE_CHROME = "chrome"
    /** Android's WebView default, untouched (`; wv`, "Android WebView" brand). */
    const val MODE_WEBVIEW = "webview"
    /** The user's own user agent string. */
    const val MODE_CUSTOM = "custom"

    /** The engine's major version in a WebView user agent, e.g. "143". */
    fun majorVersion(userAgent: String): String? = Regex("""Chrome/(\d+)""").find(userAgent)?.groupValues?.get(1)

    /** Chrome on a computer, with the same version: what a site shows a computer (its full site, not the mobile one). */
    fun desktopLike(webViewDefault: String): String {
        val major = Regex("""Chrome/(\d+)""").find(webViewDefault)?.groupValues?.get(1) ?: "140"
        return "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$major.0.0.0 Safari/537.36"
    }

    fun chromeLike(webViewDefault: String): String {
        val major = Regex("""Chrome/(\d+)""").find(webViewDefault)?.groupValues?.get(1) ?: return webViewDefault
        return "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$major.0.0.0 Mobile Safari/537.36"
    }
}
