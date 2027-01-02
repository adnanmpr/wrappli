package net.wzmn.wrappli.shell

import android.app.Activity
import android.graphics.Typeface
import android.net.Uri
import android.os.Message
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * New windows (`target=_blank`, `window.open`) to another site open here, on top of the page,
 * not in the external browser (which may not be on the app's VPN or signed in). This keeps
 * sign-in pop-ups working: `window.opener` stays connected. Its bar shows the site's name (so
 * you see where you sign in), "open in browser" and ✕. New windows on the app's own site become another screen of
 * the app instead ([openAsScreen], [WindowActivity]).
 */
class PopupHost(
    private val activity: Activity,
    private val root: FrameLayout,
    private val themeColor: Int?,
    /** What every page of the app gets ([PageFeatures]): the pop-up's page is no different. */
    private val features: PageFeatures,
    private val openExternally: (Uri) -> Unit,
    private val onChange: () -> Unit,
    /**
     * Offered the window's first address: true if it opened elsewhere (another screen of the
     * app, for the site's own pages), and the pop-up is dropped before it shows.
     */
    private val openAsScreen: (Uri) -> Boolean = { false },
    /** Plain http may load as is ([ConnectionProblems.httpAllowed]). */
    private val httpAllowed: (Uri) -> Boolean = { false },
    /** Its secure version failed too: the same message as the main page ([ConnectionProblems.httpOnly]). */
    private val httpOnly: (Uri) -> Unit = {},
    /** Certificate problems: the same question as the main page ([ConnectionProblems.onSslError]). */
    private val sslError: (WebView, android.webkit.SslErrorHandler, android.net.http.SslError, String?) -> Unit = { _, h, _, _ -> h.cancel() },
    /** Pull to refresh is on in this app (the page menu's switch), as on the main page. */
    private val pullToRefresh: () -> Boolean = { true },
    /** The bar's ⋮: the page menu for the pop-up's page, under [anchor]. */
    private val showMenu: (View) -> Unit = {},
    /** The pop-up's page went somewhere else (null: a page start), or the pop-up closed. */
    private val onNavigated: (WebView, String?) -> Unit = { _, _ -> },
    /**
     * A tapped link that an app on the phone opens ([OtherApps.handle]): address, the site it
     * leaves (null: the main page's), stay, left, cancel. True when taken.
     */
    private val otherApp: (Uri, String?, () -> Unit, () -> Unit, () -> Unit) -> Boolean = { _, _, _, _, _ -> false },
) {
    private var container: View? = null
    private var popup: WebView? = null

    /** The open pop-up's page, if any. */
    val webView: WebView? get() = popup

    val isOpen: Boolean get() = popup != null

    /** Address shown in the pop-up, if one is open. */
    val currentUrl: String? get() = popup?.url

    /**
     * For [WebChromeClient.onCreateWindow]. Windows the user did not tap for never get here: the
     * WebView's own pop-up blocker stops them (`javaScriptCanOpenWindowsAutomatically` is off).
     * Its `isUserGesture` is not checked: it is false when the site opens the window a moment
     * after the tap (Facebook's external links), which the blocker rightly lets through.
     */
    fun create(resultMsg: Message, mayBeScreen: Boolean = false, link: Uri? = null): Boolean {
        close()

        val web = ShellWebView(activity)
        features.prepare(web)
        val refresh = PageRefreshLayout(activity, web).apply {
            setOnRefreshListener { web.reload() }
            isEnabled = pullToRefresh()
            addView(web, ViewGroup.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        }
        val title = TextView(activity).apply {
            setSingleLine(); ellipsize = TextUtils.TruncateAt.END
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTypeface(typeface, Typeface.BOLD)
        }
        // Hidden until its first address is known: a page of the site itself goes to its own
        // screen instead, and the pop-up never shows.
        var decided = false
        // The address asked for: "Open in browser" needs it while nothing has loaded (a refused
        // http link left the pop-up empty and the button did nothing; while a site loaded the
        // button did nothing either, 2026-11-29). Starts as the tapped link, when there was one.
        var requested: Uri? = link?.takeIf { it.scheme == "http" || it.scheme == "https" }
        requested?.host?.let { title.text = it }
        // A plain-http address being tried over https; if that fails, the message is shown.
        var upgradedFrom: Uri? = null
        lateinit var box: View
        // Something to see while the site loads: before its first paint the WebView is an empty
        // black box (the user saw only black until the page appeared, 2026-11-29). A line under
        // the bar for the progress, a spinner on a plain page until the first paint.
        val night = (activity.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        val pageColor = if (night) 0xff121212.toInt() else 0xffffffff.toInt()
        web.setBackgroundColor(pageColor)
        val progress = android.widget.ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            isIndeterminate = false
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(0)
        }
        val spinner = android.widget.ProgressBar(activity).apply { isIndeterminate = true }
        val cover = FrameLayout(activity).apply {
            setBackgroundColor(pageColor)
            isClickable = false
            addView(spinner, FrameLayout.LayoutParams(dp(40), dp(40), Gravity.CENTER))
        }
        fun painted() {
            if (cover.visibility != View.VISIBLE) return
            cover.animate().alpha(0f).setDuration(150).withEndAction { cover.visibility = View.GONE }.start()
        }
        fun reveal() {
            if (decided) return
            decided = true
            // Slides up from the bottom: another site, shown over this one.
            box.translationY = root.height.toFloat()
            box.visibility = View.VISIBLE
            box.animate().translationY(0f).setDuration(SLIDE_MS).setInterpolator(android.view.animation.DecelerateInterpolator()).start()
        }
        /** Where an address the pop-up is sent to goes; true when it was handled (not loaded as is). */
        fun route(view: WebView, url: Uri, tapped: Boolean = false): Boolean {
            if (!decided && mayBeScreen && openAsScreen(url)) {
                decided = true
                // Not from inside the WebView's own callback.
                root.post { if (popup === web) close() }
                return true
            }
            if (url.scheme == "https" && (if (decided) tapped else mayBeScreen)) {
                val first = !decided
                val drop = { root.post { if (popup === web) close() }; Unit }
                if (otherApp(url, if (first) null else view.url?.let { Uri.parse(it).host },
                        { view.loadUrl(url.toString()) }, { if (first) drop() }, { if (first) drop() })) return true
            }
            reveal()
            if (url.scheme == "http" || url.scheme == "https") {
                requested = url
                if (title.text.isNullOrEmpty()) title.text = url.host
            }
            return when (url.scheme?.lowercase()) {
                "https" -> false
                "http" -> {
                    if (httpAllowed(url)) return false
                    val secure = url.buildUpon().scheme("https").build()
                    if (decided && tapped && otherApp(secure, view.url?.let { Uri.parse(it).host }, { upgradedFrom = url; view.loadUrl(secure.toString()) }, {}, {})) return true
                    upgradedFrom = url
                    view.post { view.loadUrl(secure.toString()) }
                    true
                }
                "mailto", "tel", "sms", "geo" -> { openExternally(url); true }
                "intent" -> { IntentLinks.fallback(url)?.let { view.post { view.loadUrl(it) } }; true }
                else -> { if (AppLinks.mayOpen(url, tapped)) openExternally(url); true }
            }
        }
        web.webViewClient = object : PageClient(features) {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (request.isForMainFrame) gate.redirect(request.url.toString())
                return route(view, request.url, request.hasGesture())
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: android.webkit.WebResourceError) {
                if (request.isForMainFrame) upgradeFailed(request.url)
            }

            override fun onReceivedSslError(view: WebView, handler: android.webkit.SslErrorHandler, error: android.net.http.SslError) {
                val from = upgradedFrom
                if (from != null && Uri.parse(error.url).host.equals(from.host, ignoreCase = true)) {
                    // Our own https try of a plain-http address: not a site that claims https.
                    handler.cancel()
                    upgradeFailed(Uri.parse(error.url))
                } else sslError(view, handler, error, requested?.host)
            }

            /** The https try of a plain-http address failed: close and say why, as the main page does. */
            fun upgradeFailed(url: Uri) {
                val from = upgradedFrom ?: return
                if (!url.host.equals(from.host, ignoreCase = true)) return
                upgradedFrom = null
                root.post { if (popup === web) close(); httpOnly(from) }
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                super.onPageStarted(view, url, favicon)
                onNavigated(view, null)
                url?.let(Uri::parse)?.takeIf { it.scheme == "https" || it.scheme == "http" }?.let { requested = it }
                reveal()
            }

            override fun onPageCommitVisible(view: WebView, url: String?) { super.onPageCommitVisible(view, url); painted() }

            override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) = onNavigated(view, url)

            override fun onPageFinished(view: WebView, url: String?) {
                refresh.isRefreshing = false
                painted()
                super.onPageFinished(view, url)
                if (title.text.isNullOrEmpty()) title.text = url?.let { Uri.parse(it).host }
            }
        }
        web.webChromeClient = object : PageChrome(features) {
            override fun onCloseWindow(window: WebView) = close()
            // A link in the pop-up that opens a new window (target=_blank, window.open): it
            // opens in the pop-up itself, Back returns. Without this it did nothing (a third
            // site's link from a pop-up, 2026-12-01). A throwaway WebView takes the new window
            // just to learn its first address.
            override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
                val temp = WebView(activity)
                fun drop() { if (!temp.isAttachedToWindow) temp.post { temp.destroy() } }
                temp.webViewClient = object : WebViewClient() {
                    override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail) = RendererGone.survive()
                    override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean {
                        val url = request.url
                        if (popup === web && !route(web, url, isUserGesture)) web.loadUrl(url.toString())
                        drop()
                        return true
                    }
                }
                // A window that never goes anywhere.
                root.postDelayed({ drop() }, 10_000)
                (resultMsg.obj as WebView.WebViewTransport).webView = temp
                resultMsg.sendToTarget()
                return true
            }
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                progress.progress = newProgress
                progress.visibility = if (newProgress in 0..99) View.VISIBLE else View.INVISIBLE
                if (newProgress == 100) painted()
            }
            override fun onReceivedTitle(view: WebView, t: String?) { title.text = t ?: view.url?.let { Uri.parse(it).host } }
        }

        val bg = themeColor?.let { it or 0xff000000.toInt() } ?: 0xff37474f.toInt()
        val fg = if (isLight(bg)) 0xff000000.toInt() else 0xffffffff.toInt()
        title.setTextColor(fg)
        // The bar's color, darker or lighter when too close to the page's.
        progress.progressTintList = android.content.res.ColorStateList.valueOf(LineColor.readable(bg, pageColor))
        spinner.indeterminateTintList = android.content.res.ColorStateList.valueOf(if (night) 0xffbbbbbb.toInt() else 0xff666666.toInt())
        val bar = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(bg)
            val pad = dp(12)
            // At the start side: in a right-to-left language that is the right edge.
            setPaddingRelative(pad, 0, 0, 0)
            addView(title, LinearLayout.LayoutParams(0, dp(48), 1f).apply { gravity = Gravity.CENTER_VERTICAL; marginEnd = dp(4) })
            title.gravity = Gravity.CENTER_VERTICAL or Gravity.START
            title.textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            addView(button(R.drawable.ic_open_in_new, fg, activity.getString(R.string.open_in_browser)) {
                (web.url?.takeIf { it.startsWith("http") }?.let(Uri::parse) ?: upgradedFrom ?: requested)?.let(openExternally)
            })
            addView(button(R.drawable.ic_more_vert, fg, activity.getString(R.string.page_menu)) { showMenu(it) })
            addView(button(R.drawable.ic_close, fg, activity.getString(R.string.close)) { close() })
        }
        box = LinearLayout(activity).apply {
            visibility = View.INVISIBLE
            orientation = LinearLayout.VERTICAL
            addView(bar, LinearLayout.LayoutParams(MATCH_PARENT, dp(48)))
            addView(FrameLayout(activity).apply {
                addView(refresh, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
                addView(cover, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
                // Over the page's top edge, as the main screen's loading line.
                addView(progress, FrameLayout.LayoutParams(MATCH_PARENT, dp(3), Gravity.TOP))
            }, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        }
        root.addView(box, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        container = box
        popup = web

        (resultMsg.obj as WebView.WebViewTransport).webView = web
        resultMsg.sendToTarget()
        // A window the page fills itself (no address to load) shows anyway.
        root.postDelayed({ if (popup === web) reveal() }, 500)
        onChange()
        return true
    }

    fun reload() { popup?.reload() }

        /** Back inside the pop-up, or closes it. False when no pop-up is open. */
    fun back(): Boolean {
        val p = popup ?: return false
        if (p.canGoBack()) p.goBack() else close()
        return true
    }

    fun close() {
        val p = popup ?: return
        val box = container
        onNavigated(p, null)
        popup = null
        container = null
        onChange()
        fun remove() { box?.let(root::removeView); Extensions.closed(p); Passwords.closed(p); p.destroy() }
        if (box != null && box.visibility == View.VISIBLE) {
            // Back down the way it came.
            box.animate().translationY(root.height.toFloat()).setDuration(SLIDE_MS)
                .setInterpolator(android.view.animation.AccelerateInterpolator()).withEndAction(::remove).start()
        } else remove()
    }

    private fun button(icon: Int, color: Int, description: String, onClick: (View) -> Unit) =
        android.widget.ImageButton(activity).apply {
            setImageResource(icon)
            imageTintList = android.content.res.ColorStateList.valueOf(color)
            background = activity.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackgroundBorderless))
                .let { a -> try { a.getDrawable(0) } finally { a.recycle() } }
            contentDescription = description
            setOnClickListener { onClick(it) }
        }.let { v -> v.also { it.layoutParams = LinearLayout.LayoutParams(dp(48), dp(48)) } }

    private companion object {
        const val SLIDE_MS = 250L
    }

    private fun dp(v: Int) = (v * activity.resources.displayMetrics.density).toInt()

    private fun isLight(color: Int): Boolean {
        val r = (color shr 16) and 0xff; val g = (color shr 8) and 0xff; val b = color and 0xff
        return (0.299 * r + 0.587 * g + 0.114 * b) > 160
    }
}
