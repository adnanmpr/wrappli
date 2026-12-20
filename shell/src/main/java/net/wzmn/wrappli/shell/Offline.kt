package net.wzmn.wrappli.shell

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.ConnectivityManager
import android.net.Network
import android.net.Uri
import android.webkit.ServiceWorkerController
import android.webkit.WebSettings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView

/**
 * "Keep a copy for offline use" and "Offline only" ([ShellConfig.offlineCopy], [ShellConfig.offlineOnly]).
 *
 * The copy is the engine's own HTTP cache, which the app fills anyway while it is used: no store
 * of our own. With the copy kept, a page that fails for want of a connection is loaded again from
 * that cache ([WebSettings.LOAD_CACHE_ELSE_NETWORK]), and back online the app goes on as before.
 * Offline only never goes to the network ([WebSettings.LOAD_CACHE_ONLY]), service workers included.
 * Not covered: live connections (WebSocket), and what a site marks "no-store" is not in the cache.
 *
 * Offline only starts with one visit online, so there is a copy at all: the first time the app opens
 * in that mode, the start page loads from the internet with a "Saving a copy" note, and the app
 * goes offline once it has loaded. A page missing from the copy gets our own screen
 * ([ErrorScreen.Kind.NOT_SAVED]), whose button loads that one page from the internet the same way.
 */
class Offline(private val context: Context, private val config: () -> ShellConfig) {
    // Weak: a pop-up's page is dropped when it closes.
    private val webs = java.util.Collections.newSetFromMap(java.util.WeakHashMap<WebView, Boolean>())
    private var fromCache = false
    private var watching: ConnectivityManager.NetworkCallback? = null
    // Lazy: this object is made with the activity, before Android has given the activity its context.
    private val prefs by lazy { context.getSharedPreferences("wrappli", Context.MODE_PRIVATE) }
    /** Offline only, but this page goes to the internet: the first copy, or one page asked for. */
    private var onlineOnce = false
    private var failedUrl: String? = null
    private var note: View? = null

    /** Where the "Saving a copy" note is shown (the page's box). */
    var box: FrameLayout? = null

    fun attach(web: WebView) {
        webs += web
        val c = config()
        if (c.offlineCopy && !online()) fromCache = true
        if (c.offlineOnly && !onlineOnce && !prefs.getBoolean(KEY_SAVED, false)) {
            onlineOnce = true
            web.post { showNote(saving = true) }
        }
        apply(web)
    }

    /** "Load it from the internet" on the screen for a page not in the copy. */
    fun loadOnline(web: WebView) {
        onlineOnce = true
        failedUrl = null
        webs.toList().forEach(::apply)
        showNote(saving = true)
        web.reload()
    }

    /** A main page finished: after one loaded online in Offline only, back to the copy. */
    fun onPageFinished(web: WebView, url: String?) {
        // The engine's own error page finishing: skipped once, a later load of that address counts.
        if (url != null && url == failedUrl) { failedUrl = null; return }
        if (web !in webs || url == null || url.startsWith("about:")) return
        // A page loaded from the internet with the copy kept: the copy is up to date as of now.
        if (config().offlineCopy && mode() == WebSettings.LOAD_DEFAULT) {
            val now = System.currentTimeMillis()
            prefs.edit().putLong(KEY_UPDATED, now).apply { if (!prefs.contains(KEY_SINCE)) putLong(KEY_SINCE, now) }.apply()
        }
        if (!onlineOnce) return
        // Late parts of the page (pictures, scripts started after load) get a moment to be saved too.
        web.postDelayed({
            if (!onlineOnce) return@postDelayed
            onlineOnce = false
            prefs.edit().putBoolean(KEY_SAVED, true).apply()
            webs.toList().forEach(::apply)
            showNote(saving = false)
            web.postDelayed({ hideNote() }, 2500)
        }, SETTLE_MS)
    }

    private fun mode(): Int {
        val c = config()
        return when {
            c.offlineOnly && onlineOnce -> WebSettings.LOAD_DEFAULT
            c.offlineOnly -> WebSettings.LOAD_CACHE_ONLY
            c.offlineCopy && fromCache -> WebSettings.LOAD_CACHE_ELSE_NETWORK
            else -> WebSettings.LOAD_DEFAULT
        }
    }

    private fun apply(web: WebView) {
        val m = mode()
        runCatching { web.settings.cacheMode = m }
        runCatching { ServiceWorkerController.getInstance().serviceWorkerWebSettings.cacheMode = m }
        if (m == WebSettings.LOAD_CACHE_ELSE_NETWORK) watchNetwork() else stopWatching()
    }

    /**
     * A main page failed. True when the copy takes over: the page is loaded again from the cache,
     * and the error screen is not shown.
     */
    fun onLoadError(web: WebView, url: Uri, description: String?): Boolean {
        val c = config()
        failedUrl = url.toString()
        if (onlineOnce) hideNote()
        if (!c.offlineCopy || c.offlineOnly || fromCache) return false
        val d = description.orEmpty()
        val noConnection = !online() || NO_CONNECTION.any { d.contains(it) }
        if (!noConnection) return false
        fromCache = true
        webs.toList().forEach(::apply)
        web.post { web.loadUrl(url.toString()) }
        return true
    }

    /** Back online: everything goes to the network again (the page shown stays as it is). */
    private fun watchNetwork() {
        if (watching != null) return
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return
        // Android names the current network at once: with one there (a firewall blocking the app),
        // only a network that comes back after a loss counts.
        var lost = !online()
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onLost(network: Network) { lost = true }
            override fun onAvailable(network: Network) {
                if (!lost) return
                webs.firstOrNull()?.post {
                    if (watching !== this) return@post
                    fromCache = false
                    webs.toList().forEach(::apply)
                }
            }
        }
        if (runCatching { cm.registerDefaultNetworkCallback(cb) }.isSuccess) watching = cb
    }

    private fun stopWatching() {
        val cb = watching ?: return
        watching = null
        runCatching { context.getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(cb) }
    }

    fun close() { stopWatching(); hideNote(); webs.clear() }

    private fun showNote(saving: Boolean) {
        val b = box ?: return
        hideNote()
        fun dp(v: Int) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), context.resources.displayMetrics).toInt()
        val v = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(10), dp(18), dp(10))
            background = GradientDrawable().apply { cornerRadius = dp(22).toFloat(); setColor(Color.argb(230, 40, 40, 40)) }
            elevation = dp(6).toFloat()
            if (saving) addView(ProgressBar(context).apply { isIndeterminate = true }, LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(10) })
            addView(TextView(context).apply {
                text = context.getString(if (saving) R.string.offline_saving else R.string.offline_saved)
                setTextColor(Color.WHITE)
                textSize = 14f
            })
        }
        b.addView(v, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(32) })
        note = v
    }

    private fun hideNote() {
        note?.let { (it.parent as? FrameLayout)?.removeView(it) }
        note = null
    }

    private fun online(): Boolean = runCatching {
        context.getSystemService(ConnectivityManager::class.java)?.activeNetwork != null
    }.getOrDefault(true)

    companion object {
        private const val KEY_SAVED = "offlineSaved"
        private const val KEY_SINCE = "offlineSince"
        private const val KEY_UPDATED = "offlineUpdated"

        /**
         * Wrappli asked about the copy (its settings page): delete it first when Wrappli says so
         * (asked through the checked channel, never from the broadcast itself), then report its size
         * and dates. Off the main thread.
         */
        fun report(app: Context) {
            val link = ManagerLink(app, ShellConfig.load(app))
            val ask = link.call("offline") ?: return
            val prefs = app.getSharedPreferences("wrappli", Context.MODE_PRIVATE)
            if (ask.getBoolean("clear")) {
                val done = java.util.concurrent.CountDownLatch(1)
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    runCatching { WebView(app).apply { clearCache(true); destroy() } }
                    done.countDown()
                }
                done.await(10, java.util.concurrent.TimeUnit.SECONDS)
                // The engine deletes in the background after clearCache returns: wait until it is done
                // (measured at once, each press showed a smaller size, never zero).
                var last = -1L
                for (i in 0 until 25) {
                    val now = copySize(app)
                    if (now == 0L || now == last) break
                    last = now
                    Thread.sleep(200)
                }
                prefs.edit().remove(KEY_SAVED).remove(KEY_SINCE).remove(KEY_UPDATED).apply()
            }
            link.call("offlineInfo", android.os.Bundle().apply {
                putLong("size", copySize(app))
                putLong("since", prefs.getLong(KEY_SINCE, 0))
                putLong("updated", prefs.getLong(KEY_UPDATED, 0))
            })
        }

        /**
         * The saved pages themselves: the engine's cache entries, without its index (always there) and
         * its other folders (compiled scripts, crash reports, a font table), which are not the copy.
         */
        private fun copySize(app: Context): Long {
            val data = java.io.File(app.cacheDir, "WebView/Default/HTTP Cache/Cache_Data")
            return data.listFiles()?.filter { it.name != "index" && it.name != "index-dir" }?.sumOf { sizeOf(it) } ?: 0L
        }

        private fun sizeOf(f: java.io.File): Long =
            if (f.isFile) f.length() else f.listFiles()?.sumOf { sizeOf(it) } ?: 0L

        private const val SETTLE_MS = 3000L
        private val NO_CONNECTION = listOf(
            "INTERNET_DISCONNECTED", "NETWORK_CHANGED", "NAME_NOT_RESOLVED", "NAME_RESOLUTION",
            "ADDRESS_UNREACHABLE", "TIMED_OUT", "CONNECTION_REFUSED", "CONNECTION_RESET",
            "CONNECTION_CLOSED", "CONNECTION_FAILED", "PROXY_CONNECTION_FAILED", "NETWORK_ACCESS_DENIED",
        )
    }
}
