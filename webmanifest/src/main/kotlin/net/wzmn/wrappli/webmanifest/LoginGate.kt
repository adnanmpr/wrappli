package net.wzmn.wrappli.webmanifest

/**
 * Whether the login in the app's address may answer a site that asks for one. The engine names only the host that
 * asks, not its port, and another port of the same host is another site. So the login is given only while a page of
 * the very site (scheme, host and port) is being opened, never to what a page asks for once it is shown: from then on
 * the engine keeps the login itself, by scheme, host and port, and the site's own requests get it from there.
 *
 * One for each WebView. Requests are told from its network thread, the rest from the main one.
 */
class LoginGate {
    private var opening: String? = null
    private val asked = HashSet<String>()

    /** Any request of the page, before it is sent. */
    @Synchronized fun request(url: String, mainFrame: Boolean, method: String = "GET") {
        // The engine does not tell where a sent form is redirected to, so a form's answer is not a page that gets the login.
        if (mainFrame) opening = url.takeIf { method.equals("GET", ignoreCase = true) }
        else SiteLogin.originOf(url)?.let { asked += it }
    }

    /** The page being opened leads to [url]. */
    @Synchronized fun redirect(url: String) { if (opening != null) opening = url }

    /** The page asked for is here. */
    @Synchronized fun shown() { opening = null; asked.clear() }

    /** The login for [host], which asks for one now; null = not to be given. */
    @Synchronized fun answer(login: SiteLogin?, host: String): SiteLogin? = login?.takeIf {
        // While the next page is opened, the one before may still wait for another port of this host: then it is not known who asks.
        opening?.let(it::isFor) == true && it.isHost(host) && asked.none { o -> !it.isFor(o) && SiteLogin.hostOf(o) == SiteLogin.hostOf(opening!!) }
    }
}
