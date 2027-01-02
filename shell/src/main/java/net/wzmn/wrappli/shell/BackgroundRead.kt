package net.wzmn.wrappli.shell

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import net.wzmn.wrappli.webmanifest.LoginGate

/**
 * "Read the site again" in the manager asks the app first ([ReadSiteReceiver]): the app is signed
 * in and goes through its own network, so it sees the real site where the manager may get a
 * sign-in page. A hidden WebView loads the start page with the app's cookies, and the usual
 * [MetadataReporter] reads it and reports to the manager. Never shown; gone after the report or
 * [TIMEOUT_MS].
 */
class BackgroundRead(
    private val context: Context,
    /** Over 0: only a sharper icon than this is looked for, first on the page a computer gets, then on the phone's. */
    private val largerThan: Int = 0,
    private val auto: Boolean = false,
    private val onDone: () -> Unit,
) {
    private var desktop = largerThan > 0
    private val main = Handler(Looper.getMainLooper())
    private var web: WebView? = null
    private var finished = false

    fun start() {
        val config = ShellConfig.load(context)
        // The site's worker may be checked for a new version now: without our part it could not show notifications.
        WebPush.installServiceWorkerClient(context, config)
        val reporter = MetadataReporter(context, config, SiteActions(context), ManagerLink(context, config)) {}
        val w = WebView(context)
        web = w
        CookieManager.getInstance().setAcceptCookie(true)
        w.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            safeBrowsingEnabled = false
        }
        Identity.apply(w, config)
        // Many sites name only a small icon on their phone pages (m.youtube.com: 32 pixels), large ones on their full site.
        if (desktop) w.settings.userAgentString = net.wzmn.wrappli.webmanifest.UserAgents.desktopLike(android.webkit.WebSettings.getDefaultUserAgent(context))
        var reading = false
        w.webViewClient = object : WebViewClient() {
            override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail) = RendererGone.survive()
            private val gate = LoginGate()
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): android.webkit.WebResourceResponse? {
                gate.request(request.url.toString(), request.isForMainFrame, request.method)
                return null
            }
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (request.isForMainFrame) gate.redirect(request.url.toString())
                return !request.url.scheme.equals("https", ignoreCase = true)
            }
            override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) = gate.shown()
            override fun onReceivedHttpAuthRequest(view: WebView, handler: android.webkit.HttpAuthHandler, host: String, realm: String?) =
                gate.answer(config.login, handler, host)

            override fun onPageFinished(view: WebView, url: String?) {
                if (reading || url == null || !config.inScope(Uri.parse(url))) return
                reading = true
                // A moment for pages that add their manifest link from script.
                main.postDelayed({
                    if (finished) return@postDelayed
                    if (largerThan > 0) reporter.findLarger(view, largerThan, auto) { found ->
                        when {
                            found -> finish()
                            desktop -> { desktop = false; reading = false; Identity.apply(view, config); view.loadUrl(config.startUrl.toString()) }
                            else -> { if (!auto) ManagerLink(context, config).let { l -> kotlin.concurrent.thread { l.call("largerIcon", android.os.Bundle()) } }; finish() }
                        }
                    } else reporter.read(view) { reported -> if (reported) finish() else reading = false }
                }, 1500)
            }
        }
        main.postDelayed(::finish, TIMEOUT_MS)
        w.loadUrl(config.startUrl.toString())
    }

    private fun finish() {
        if (finished) return
        finished = true
        web?.destroy()
        web = null
        onDone()
    }

    private companion object {
        const val TIMEOUT_MS = 35_000L
    }
}

/**
 * The manager's request to read the site now (explicit broadcast). Anyone may send it, but all
 * it does is read this app's own site and report to the verified manager; one at a time.
 */
class ReadSiteReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_CONFIG) {
            // Wrappli changed settings that need no new APK: fetch them now (checked: ManagerLink),
            // so the app opens with them. Nothing comes with the broadcast itself.
            val pending = goAsync()
            val app = context.applicationContext
            kotlin.concurrent.thread(name = "wrappli-config") {
                try {
                    val config = ShellConfig.load(app)
                    ManagerLink(app, config).call("config")?.getString("config")?.let { ShellConfig.storeLive(app, it) }
                    AutoRefresh.schedule(app, ShellConfig.load(app))
                    // Also how Wrappli says ad blocking changed: an open app checks it now.
                    android.os.Handler(android.os.Looper.getMainLooper()).post { AdBlocker.changed?.invoke() }
                } catch (_: Exception) {
                } finally {
                    pending.finish()
                }
            }
            return
        }
        if (intent.action == ACTION_OFFLINE) {
            val pending = goAsync()
            val app = context.applicationContext
            kotlin.concurrent.thread(name = "wrappli-offline") {
                try { Offline.report(app) } catch (_: Exception) { } finally { pending.finish() }
            }
            return
        }
        if (intent.action == ACTION_REFRESH) { AutoRefresh.refreshForSaver(context.applicationContext); return }
        if (intent.action != ACTION && intent.action != ACTION_FIND_ICON || running) return
        running = true
        val pending = goAsync()
        BackgroundRead(context.applicationContext, if (intent.action == ACTION_FIND_ICON) intent.getIntExtra("than", 0).coerceAtLeast(1) else 0, intent.getBooleanExtra("auto", false)) {
            running = false
            pending.finish()
        }.start()
    }

    companion object {
        const val ACTION = "net.wzmn.wrappli.shell.action.READ_SITE"
        /** Wrappli: refresh now, the battery saver keeps this app's own job from running. */
        const val ACTION_REFRESH = "net.wzmn.wrappli.shell.action.REFRESH"
        /** Wrappli: look for a sharper icon than "than" pixels. */
        const val ACTION_FIND_ICON = "net.wzmn.wrappli.shell.action.FIND_ICON"
        const val ACTION_CONFIG = "net.wzmn.wrappli.shell.action.CONFIG"
        /** Wrappli: report the offline copy (and delete it first, if Wrappli says so when asked). */
        const val ACTION_OFFLINE = "net.wzmn.wrappli.shell.action.OFFLINE"
        @Volatile private var running = false
    }
}
