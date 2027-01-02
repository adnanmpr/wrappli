package net.wzmn.wrappli.shell

import android.graphics.Bitmap
import android.net.Uri
import android.view.View
import android.webkit.GeolocationPermissions
import android.webkit.HttpAuthHandler
import android.webkit.PermissionRequest
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import net.wzmn.wrappli.webmanifest.LoginGate
import net.wzmn.wrappli.webmanifest.SiteLogin

/**
 * What every page of the app gets, whether it is the app's own or a site opened over it ([PopupHost]): videos (full
 * screen, the floating window, the "now playing" card), files, permissions, the request filters, the page scripts.
 * The main page and the pop-up each add only what is theirs on top of [PageChrome] and [PageClient], so a feature
 * added here reaches both (the pop-up had lost full screen, the floating window and play from the card, 2026-12-19).
 */
interface PageFeatures {
    /** A new WebView: settings, and the scripts that run from the start of each page. */
    fun prepare(web: WebView)
    fun chooseFiles(callback: ValueCallback<Array<Uri>>, params: WebChromeClient.FileChooserParams): Boolean
    val permissions: SitePermissions
    /** The login written in the app's address, if any. */
    val login: SiteLogin?
    fun showFullScreen(view: View, callback: WebChromeClient.CustomViewCallback)
    fun hideFullScreen()
    /** Every request of [view]'s page: extensions, ad blocking, the home-network filter. */
    fun intercept(view: WebView, request: WebResourceRequest): WebResourceResponse?
    /** The page has drawn or finished loading: the scripts added once it is there. */
    fun pageShown(view: WebView)
}

open class PageChrome(private val f: PageFeatures) : WebChromeClient() {
    override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams) = f.chooseFiles(callback, params)
    override fun onPermissionRequest(request: PermissionRequest) = f.permissions.onRequest(request)
    override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) = f.permissions.onLocation(origin, callback)
    override fun onShowCustomView(view: View, callback: CustomViewCallback) = f.showFullScreen(view, callback)
    override fun onHideCustomView() = f.hideFullScreen()

    // WebView's own stand-in for a video with no picture yet is a big grey play sign (Chrome shows nothing); a blank
    // one lets the site's own preview show.
    override fun getDefaultVideoPoster(): android.graphics.Bitmap = blankPoster

    private companion object {
        val blankPoster: android.graphics.Bitmap by lazy { android.graphics.Bitmap.createBitmap(1, 1, android.graphics.Bitmap.Config.ARGB_8888) }
    }
}

open class PageClient(private val f: PageFeatures) : WebViewClient() {
    /** When the login in the app's address may be given. */
    protected val gate = LoginGate()

    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
        gate.request(request.url.toString(), request.isForMainFrame, request.method)
        return f.intercept(view, request)
    }

    override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) = gate.shown()

    /** The site asks for a user name and password: the ones in the app's address. Once refused, they are not given again. */
    override fun onReceivedHttpAuthRequest(view: WebView, handler: HttpAuthHandler, host: String, realm: String?) = gate.answer(f.login, handler, host)
    override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean = RendererGone.survive()
    override fun onPageCommitVisible(view: WebView, url: String?) = f.pageShown(view)
    override fun onPageFinished(view: WebView, url: String?) = f.pageShown(view)

    /**
     * Reloading a page that came from a form: WebView's default quietly cancels, so refreshing did nothing and
     * the pull circle turned for ever. Cloudflare's "Just a moment..." check ends by sending a form, so every
     * page reached through it was such a page (rotter.net, 2026-12-20). The form is never sent again (payments,
     * orders): the same address is loaded afresh instead.
     */
    override fun onFormResubmission(view: WebView, dontResend: android.os.Message, resend: android.os.Message) {
        dontResend.sendToTarget()
        view.url?.takeIf { it.startsWith("https://") || it.startsWith("http://") }?.let { view.post { view.loadUrl(it) } }
    }
}

internal fun LoginGate.answer(login: SiteLogin?, handler: HttpAuthHandler, host: String) {
    val given = answer(login, host)
    if (given != null && handler.useHttpAuthUsernamePassword()) handler.proceed(given.user, given.password) else handler.cancel()
}
