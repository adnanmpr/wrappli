package net.wzmn.wrappli.shell

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri

/**
 * Signing in to another Wrappli app's site with this one's account ("Log in with GitHub" in
 * another app, this one being GitHub's). That app opens this screen over its own, with the OAuth
 * address its site sent it to. This site's cookies are here, so the user is usually signed in
 * already. When this site sends the browser back to the address the request named
 * (`redirect_uri`), that address, with the one-time code in it, is not loaded here: it is the
 * answer to the app that asked, which loads it where the sign-in began and its cookies are.
 */
class SignInActivity : WindowActivity()

/** The OAuth addresses, and who may ask and answer. */
object SignIn {
    /** The address to sign in at; and in the answer, the address to go back to. */
    const val EXTRA_URL = "net.wzmn.wrappli.extra.SIGN_IN_URL"
    /** The other app would not take the request: sign in here. */
    const val RESULT_REFUSED = Activity.RESULT_FIRST_USER

    /**
     * Where the OAuth request [url] asks to send the answer, or null when it is not one, or one
     * whose answer is not an address to open (`response_mode=form_post`, `web_message`).
     */
    fun returnAddress(url: Uri): Uri? {
        if (url.scheme != "https" || !url.isHierarchical || url.host.isNullOrEmpty()) return null
        return runCatching {
            if (url.getQueryParameter("client_id").isNullOrEmpty()) return null
            if (url.getQueryParameter("response_mode") !in listOf(null, "query", "fragment")) return null
            url.getQueryParameter("redirect_uri")?.let(Uri::parse)
                ?.takeIf { it.scheme == "https" && it.isHierarchical && !it.host.isNullOrEmpty() && it.userInfo == null }
        }.getOrNull()
    }

    /** [url] is the [back] address with an answer in it: same site, port and path. */
    fun isAnswer(url: Uri, back: Uri): Boolean =
        url.scheme == "https" && url.userInfo == null && url.host.equals(back.host, ignoreCase = true) &&
            port(url) == port(back) && path(url) == path(back)

    private fun port(u: Uri) = if (u.port == -1) 443 else u.port
    private fun path(u: Uri) = u.encodedPath.orEmpty().ifEmpty { "/" }

    /** Made by the same Wrappli: every app it makes is signed with the same key, which is only on this phone. */
    fun isSibling(activity: Activity, pkg: String?): Boolean =
        pkg != null && activity.packageManager.checkSignatures(activity.packageName, pkg) == PackageManager.SIGNATURE_MATCH

    fun request(pkg: String, url: Uri): Intent =
        Intent().setClassName(pkg, SignInActivity::class.java.name).putExtra(EXTRA_URL, url.toString())
}
