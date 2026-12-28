package net.wzmn.wrappli.shell

import android.app.Activity
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.ConnectivityManager
import android.net.Network
import android.net.Uri
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.webkit.WebView

/**
 * A plain screen of our own, over the page, when it could not be shown: in place of the engine's
 * own error page (no connection, a host that is not found, a site that does not answer…), and when
 * the site answered an error (404, 500…) with an empty page. A site's own error page, with
 * something on it, is left as it is.
 *
 * It says what happened in ordinary words, with the address, Try again, and the technical detail
 * in small type. "Go to the start page" only when one page of a site that works is missing or
 * closed (404, 403…), and that page is not the start page itself: when the whole site cannot be
 * reached it would fail the same way (owner's choice). No "Open in browser" here: the browser is
 * outside the app's own network route, and the page menu has it anyway. Without a connection it
 * tries again by itself as soon as Android reports a network.
 */
class ErrorScreen(
    private val activity: Activity,
    private val box: FrameLayout,
    private val retry: () -> Unit,
    private val home: () -> Unit,
    /** Whether an address is the app's start page (no "Go to the start page" there). */
    private val isStart: (Uri) -> Boolean,
    /** The header's page title follows the screen (not the engine's error page title). */
    private val titleChanged: (String?) -> Unit = {},
    /** Offline only: loads the missing page from the internet once. */
    private val loadOnline: () -> Unit = {},
    /** Whether the app is in Offline only now: a page missing from the copy is then no error of the site. */
    private val offlineOnly: () -> Boolean = { false },
) {
    /**
     * [warn]: something passing or expected (a slow site, a page not in the offline copy), in yellow;
     * the others are errors, in red. Kinds with no picture of their own use the general warning sign.
     */
    enum class Kind(val title: Int, val text: Int, val icon: Int, val warn: Boolean = false) {
        OFFLINE(R.string.err_offline_title, R.string.err_offline_text, R.drawable.err_ic_offline),
        NOT_FOUND(R.string.err_dns_title, R.string.err_dns_text, R.drawable.err_ic_not_found),
        TIMEOUT(R.string.err_timeout_title, R.string.err_timeout_text, R.drawable.err_ic_timeout, warn = true),
        REFUSED(R.string.err_refused_title, R.string.err_refused_text, R.drawable.err_ic_refused),
        OTHER(R.string.err_other_title, R.string.err_other_text, R.drawable.err_ic_other),
        HTTP_404(R.string.err_404_title, R.string.err_404_text, R.drawable.err_ic_missing),
        HTTP_DENIED(R.string.err_denied_title, R.string.err_denied_text, R.drawable.err_ic_denied),
        HTTP_4XX(R.string.err_4xx_title, R.string.err_4xx_text, R.drawable.err_ic_error),
        HTTP_5XX(R.string.err_5xx_title, R.string.err_5xx_text, R.drawable.err_ic_server, warn = true),
        /** Offline only, and the page is not in the copy. */
        NOT_SAVED(R.string.err_not_saved_title, R.string.err_not_saved_text, R.drawable.err_ic_not_saved, warn = true),
    }

    private var view: View? = null
    private var waiting: ConnectivityManager.NetworkCallback? = null
    /**
     * The address whose load failed, and the error status a site answered for an address. Kept by
     * address, not reset blindly on each page start: WebView may report the error before it starts
     * its own error page for the same address.
     */
    private var failedUrl: String? = null
    private var httpUrl: String? = null
    private var httpStatus = 0

    val isShown get() = view != null

    /** While shown: what the header shows as the page's title. */
    var title: String? = null
        private set

    /** The app is in front ([onResume] to [onPause]). */
    private var front = false
    private var cameBackAt = 0L
    private var beenAway = false
    private var retriedAt = 0L
    /** The load failed while the app was out of sight: it is tried again on the way back. */
    private var forReturn = false

    fun onPause() { front = false; beenAway = true }

    fun onResume() {
        front = true
        if (beenAway) cameBackAt = SystemClock.elapsedRealtime()
        if (forReturn) retryQuietly()
    }

    /**
     * Android cuts the network of an app that leaves the screen (with the battery saver on, at once), and a page still
     * loading then fails: with the settings opened from the icon's long press the app starts under them, and the user
     * came back to an error. No failure to show: the page loads again when the app is back in front.
     */
    private fun failedAway(url: Uri): Boolean {
        val now = SystemClock.elapsedRealtime()
        // The failure may be told only after the return.
        val late = front && cameBackAt != 0L && now - cameBackAt < 15_000 && now - retriedAt > 30_000
        if (front && !late) return false
        showWaiting(url)
        if (front) retryQuietly() else forReturn = true
        return true
    }

    private fun retryQuietly() {
        forReturn = false
        retriedAt = SystemClock.elapsedRealtime()
        // A moment for Android to give the network back.
        box.postDelayed({ if (isShown && !activity.isDestroyed) again(retry) }, 300)
    }

    /** In place of the engine's error page until the page loads again: only that something is on its way. */
    private fun showWaiting(url: Uri) {
        hide()
        val dark = (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val v = FrameLayout(activity).apply {
            setBackgroundColor(if (dark) Color.rgb(18, 18, 18) else Color.WHITE)
            isClickable = true
            addView(android.widget.ProgressBar(activity), FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        }
        box.addView(v, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        view = v
        title = url.host
        titleChanged(title)
    }

    /** A new address starts loading: what was recorded for another one is forgotten. */
    fun onPageStarted(url: String?) {
        if (url != failedUrl) failedUrl = null
        if (url != httpUrl) { httpUrl = null; httpStatus = 0 }
    }

    private fun httpKind(status: Int) = when (status) {
        404, 410 -> Kind.HTTP_404
        401, 403 -> Kind.HTTP_DENIED
        in 500..599 -> Kind.HTTP_5XX
        else -> Kind.HTTP_4XX
    }

    /** WebViewClient.onReceivedError for the main frame. */
    fun onLoadError(url: Uri, description: String?) {
        val d = description.orEmpty()
        // Not failures to show: a navigation cancelled or handed elsewhere (a download, another app),
        // certificate problems (their own dialog), our own blocking.
        if (IGNORED.any { d.contains(it) }) return
        failedUrl = url.toString()
        // The site answered an error with an empty page (WebView then shows its own error page).
        if (d.contains("HTTP_RESPONSE_CODE_FAILURE")) {
            val status = if (httpUrl == url.toString()) httpStatus else 0
            show(if (status > 0) httpKind(status) else Kind.HTTP_4XX, url, if (status > 0) "HTTP $status" else d)
            return
        }
        val kind = when {
            d.contains("ERR_CACHE_MISS") && offlineOnly() -> Kind.NOT_SAVED
            !online() || d.contains("INTERNET_DISCONNECTED") || d.contains("NETWORK_CHANGED") -> Kind.OFFLINE
            d.contains("NAME_NOT_RESOLVED") || d.contains("NAME_RESOLUTION") || d.contains("ADDRESS_UNREACHABLE") -> Kind.NOT_FOUND
            d.contains("TIMED_OUT") -> Kind.TIMEOUT
            d.contains("REFUSED") || d.contains("CONNECTION_RESET") || d.contains("CONNECTION_CLOSED") -> Kind.REFUSED
            else -> Kind.OTHER
        }
        if (kind != Kind.NOT_SAVED && failedAway(url)) return
        show(kind, url, d.ifEmpty { "error" })
    }

    /** WebViewClient.onReceivedHttpError for the main frame. */
    fun onHttpError(url: Uri, status: Int) {
        if (status < 400) return
        httpUrl = url.toString()
        httpStatus = status
        // Reported after the failure: the screen already shown gets the right words.
        if (isShown && failedUrl == httpUrl) show(httpKind(status), url, "HTTP $status")
    }

    /** WebViewClient.onPageFinished: hides the screen after a good load; an empty error page gets it. */
    fun onPageFinished(web: WebView, url: String?) {
        if (url != null && url == failedUrl) return
        val status = if (url != null && url == httpUrl) httpStatus else 0
        if (status < 400 || url == null) { hide(); return }
        web.evaluateJavascript(EMPTY_PAGE) { empty ->
            if (empty != "true" || web.url != url) { hide(); return@evaluateJavascript }
            show(httpKind(status), Uri.parse(url), "HTTP $status")
        }
    }

    private fun online(): Boolean = runCatching {
        activity.getSystemService(ConnectivityManager::class.java)?.activeNetwork != null
    }.getOrDefault(true)

    private fun show(kind: Kind, url: Uri, detail: String) {
        hide()
        val dark = (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val bg = if (dark) Color.rgb(18, 18, 18) else Color.WHITE
        val fg = if (dark) Color.rgb(230, 230, 230) else Color.rgb(32, 33, 36)
        val muted = if (dark) Color.rgb(160, 160, 160) else Color.rgb(95, 99, 104)
        val chip = if (dark) Color.rgb(42, 42, 42) else Color.rgb(241, 243, 244)
        val ink = when {
            kind.warn -> if (dark) Color.rgb(253, 214, 99) else Color.rgb(249, 171, 0)
            else -> if (dark) Color.rgb(242, 139, 130) else Color.rgb(217, 48, 37)
        }
        val halo = when {
            kind.warn -> if (dark) Color.rgb(58, 46, 18) else Color.rgb(254, 247, 224)
            else -> if (dark) Color.rgb(59, 31, 29) else Color.rgb(253, 236, 234)
        }
        val accent = if (dark) Color.rgb(138, 180, 248) else Color.rgb(26, 115, 232)
        fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), activity.resources.displayMetrics).toInt()
        val host = url.host ?: url.toString()
        fun text(s: CharSequence, size: Float, color: Int, bold: Boolean = false) = TextView(activity).apply {
            text = s
            textSize = size
            setTextColor(color)
            if (bold) typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER_HORIZONTAL
            setLineSpacing(0f, 1.15f)
        }
        fun pill(s: CharSequence, size: Float, mono: Boolean) = text(s, size, muted).apply {
            if (mono) typeface = Typeface.MONOSPACE
            textDirection = View.TEXT_DIRECTION_LTR
            setPadding(dp(12), dp(5), dp(12), dp(5))
            background = GradientDrawable().apply { cornerRadius = dp(if (mono) 8 else 14).toFloat(); setColor(chip) }
        }
        fun button(label: Int, primary: Boolean, action: () -> Unit) = Button(activity).apply {
            text = activity.getString(label)
            isAllCaps = false
            textSize = 15f
            stateListAnimator = null
            setTextColor(if (primary) (if (dark) Color.rgb(18, 18, 18) else Color.WHITE) else fg)
            background = GradientDrawable().apply {
                cornerRadius = dp(24).toFloat()
                if (primary) setColor(accent) else { setColor(Color.TRANSPARENT); setStroke(dp(1), if (dark) Color.rgb(85, 85, 85) else Color.rgb(187, 187, 187)) }
            }
            setOnClickListener { action() }
        }
        val wrap = { LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT) }
        val full = { LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(48)).apply { topMargin = dp(10) } }
        val column = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(28), dp(56), dp(28), dp(24))
            val icon = android.widget.ImageView(activity).apply {
                setImageDrawable(activity.getDrawable(kind.icon)?.mutate()?.apply { setTint(ink) })
                background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(halo) }
                setPadding(dp(25), dp(25), dp(25), dp(25))
            }
            addView(icon, LinearLayout.LayoutParams(dp(104), dp(104)).apply { bottomMargin = dp(24) })
            addView(text(activity.getString(kind.title), 22f, fg, bold = true), wrap())
            addView(text(activity.getString(kind.text, host), 15.5f, fg), wrap().apply { topMargin = dp(10) })
            addView(pill(url.toString(), 12.5f, mono = false).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.MIDDLE }, wrap().apply { topMargin = dp(14); bottomMargin = dp(18) })
            if (kind == Kind.NOT_SAVED) addView(button(R.string.err_load_online, true) { again(loadOnline) }, full())
            else addView(button(R.string.err_retry, true) { again(retry) }, full())
            val onePage = kind == Kind.HTTP_404 || kind == Kind.HTTP_DENIED || kind == Kind.HTTP_4XX
            if ((onePage || kind == Kind.NOT_SAVED) && !isStart(url)) addView(button(R.string.err_start, false) { again(home) }, full())
            // The engine's code, small and quiet at the bottom: for whoever reports the problem.
            addView(View(activity), LinearLayout.LayoutParams(1, 0, 1f))
            addView(pill(detail.removePrefix("net::"), 12f, mono = true).apply { setTextIsSelectable(true) }, wrap().apply { topMargin = dp(24) })
        }
        val v = ScrollView(activity).apply {
            setBackgroundColor(bg)
            isFillViewport = true
            isClickable = true
            addView(column, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }
        box.addView(v, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        view = v
        title = activity.getString(kind.title)
        titleChanged(title)
        if (kind == Kind.OFFLINE) waitForNetwork()
    }

    /** Back online: the page loads again by itself. */
    private fun waitForNetwork() {
        val cm = activity.getSystemService(ConnectivityManager::class.java) ?: return
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                activity.runOnUiThread { if (waiting === this && isShown) again(retry) }
            }
        }
        if (runCatching { cm.registerDefaultNetworkCallback(cb) }.isSuccess) waiting = cb
    }

    /**
     * Loads again with the screen still up, its buttons dimmed: it goes away when the page has
     * loaded (onPageFinished), or comes back fresh if it fails again. Hiding it first showed the
     * engine's error page for a moment.
     */
    /**
     * A load asked for from elsewhere (the page menu's "Load live version") while the screen is up:
     * the same as its own buttons, or the failed address would keep the screen after the page loaded.
     */
    fun loadAgain(load: () -> Unit) { if (isShown) again(load) else load() }

    private fun again(load: () -> Unit) {
        failedUrl = null
        (view as? ScrollView)?.getChildAt(0)?.let { col ->
            (col as LinearLayout).let { for (i in 0 until it.childCount) (it.getChildAt(i) as? Button)?.apply { isEnabled = false; alpha = 0.5f } }
        }
        load()
    }

    fun hide() {
        waiting?.let { cb -> runCatching { activity.getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(cb) } }
        waiting = null
        forReturn = false
        view?.let { box.removeView(it) }
        view = null
        title = null
    }

    private companion object {
        val IGNORED = listOf("ERR_ABORTED", "ERR_CERT", "ERR_SSL", "ERR_BAD_SSL", "ERR_UNKNOWN_URL_SCHEME", "ERR_BLOCKED_BY", "ERR_CLEARTEXT_NOT_PERMITTED", "ERR_FAILED")
        /** True when the page shows nothing at all (the site answered an error with an empty body). */
        const val EMPTY_PAGE = "(function(){var b=document.body;if(!b)return true;" +
            "return b.innerText.trim().length<3&&!document.querySelector('img,video,canvas,svg,iframe,object,embed')})()"
    }
}
