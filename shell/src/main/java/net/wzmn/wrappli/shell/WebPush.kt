package net.wzmn.wrappli.shell

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.webkit.CookieManager
import android.webkit.ServiceWorkerClient
import android.webkit.ServiceWorkerController
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.ScriptHandler
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import net.wzmn.wrappli.webmanifest.Json
import net.wzmn.wrappli.webmanifest.PlainHttp
import net.wzmn.wrappli.webmanifest.WebPushCrypto
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.WeakHashMap

/**
 * Web Push for the site, as a browser gives it, through UnifiedPush.
 *
 * The WebView has neither the Notification API nor Web Push, so sites do not even offer
 * notifications. Here:
 * - **The page** gets `Notification`, `PushManager` and `registration.pushManager` ([pageScript]).
 *   Subscribing asks the user (per site, as camera and location are), then registers with the
 *   phone's UnifiedPush distributor (ntfy, for example), whose address becomes the subscription's
 *   endpoint. The keys are the app's own ([WebPushCrypto]); the site encrypts every message to them.
 * - **A message** comes from the distributor as a broadcast ([PushReceiver]), even with the app
 *   closed. It is decrypted and handed to the site's own service worker ([PushDelivery]), which
 *   decides what to show, as in a browser.
 * - **The service worker** gets `showNotification` ([serviceWorkerScript], put in front of its
 *   script when the WebView fetches it), which reaches Android's notifications through a request
 *   the app answers itself ([NOTIFY_PATH]).
 *
 * The page talks to the app through a web message listener limited to the app's own origin; no
 * JavaScript interface.
 */
object WebPush {
    private const val TAG = "Wrappli"
    private const val BRIDGE = "__wrappliPush"
    const val NOTIFY_PATH = "/__wrappli__/notify"
    const val PUSH_PATH = "/__wrappli__/push"
    /** registration.getNotifications() of the site's service worker, and close() of one of them. */
    const val LIST_PATH = "/__wrappli__/notifications"
    const val CLOSE_PATH = "/__wrappli__/close"
    /** clients.openWindow() of the site's service worker (after a notification tap). */
    const val OPEN_PATH = "/__wrappli__/open"
    /** A script the service worker imports from another site, fetched by the app (see [intercept]). */
    const val IMPORT_PATH = "/__wrappli__/import"
    const val ACTION_NOTIFICATION_CLICK = "net.wzmn.wrappli.shell.action.NOTIFICATION_CLICK"
    const val EXTRA_NOTIFICATION = "notification"

    /** The open app's page, for clients.openWindow(); null when no screen is open. */
    @Volatile var openWindow: ((String) -> Unit)? = null
    /** The pages [PushDelivery] opens, by id: served by [intercept], never from the network. */
    /** Notifications shown so far, for [PushDelivery] to see whether a message became one. */
    val shown = java.util.concurrent.atomic.AtomicInteger()

    val pushPages = java.util.concurrent.ConcurrentHashMap<String, String>()
    private const val CHANNEL = "site"

    // UnifiedPush (https://unifiedpush.org/developers/spec/android/).
    private const val DIST_REGISTER = "org.unifiedpush.android.distributor.REGISTER"
    private const val DIST_UNREGISTER = "org.unifiedpush.android.distributor.UNREGISTER"
    const val DIST_ACK = "org.unifiedpush.android.distributor.MESSAGE_ACK"
    /** Wrappli's own names for the same (Wrappli then answers only our apps, not every app on the phone). */
    private const val WRAPPLI_REGISTER = "net.wzmn.wrappli.action.PUSH_REGISTER"
    private const val WRAPPLI_UNREGISTER = "net.wzmn.wrappli.action.PUSH_UNREGISTER"

    private val main = Handler(Looper.getMainLooper())
    /** Subscriptions waiting for their endpoint, by token. */
    private val waiting = mutableMapOf<String, (String?) -> Unit>()
    private val scripts = WeakHashMap<WebView, ScriptHandler>()

    // ---- what is kept: one subscription per service worker scope ----

    class Subscription(val scope: String, val token: String, val endpoint: String?, val keys: WebPushCrypto.Keys, val serverKey: String) {
        fun json(): Map<String, Any?> = mapOf(
            "endpoint" to endpoint, "key" to serverKey,
            "keys" to mapOf("p256dh" to WebPushCrypto.base64Url(keys.publicKey), "auth" to WebPushCrypto.base64Url(keys.auth)),
        )
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("push", Context.MODE_PRIVATE)

    fun all(ctx: Context): List<Subscription> = prefs(ctx).all.mapNotNull { (k, v) ->
        if (!k.startsWith("sub:")) return@mapNotNull null
        val m = runCatching { Json.parseObject(v as String) }.getOrNull() ?: return@mapNotNull null
        Subscription(
            scope = k.removePrefix("sub:"), token = m["token"] as String, endpoint = m["endpoint"] as? String,
            keys = WebPushCrypto.Keys(
                WebPushCrypto.fromBase64Url(m["d"] as String), WebPushCrypto.fromBase64Url(m["p"] as String), WebPushCrypto.fromBase64Url(m["a"] as String),
            ),
            serverKey = m["key"] as? String ?: "",
        )
    }

    fun byToken(ctx: Context, token: String?) = all(ctx).firstOrNull { it.token == token }
    private fun byScope(ctx: Context, scope: String) = all(ctx).firstOrNull { it.scope == scope }

    private fun save(ctx: Context, s: Subscription) {
        prefs(ctx).edit().putString(
            "sub:${s.scope}",
            Json.write(mapOf(
                "token" to s.token, "endpoint" to s.endpoint, "key" to s.serverKey,
                "d" to WebPushCrypto.base64Url(s.keys.privateKey), "p" to WebPushCrypto.base64Url(s.keys.publicKey), "a" to WebPushCrypto.base64Url(s.keys.auth),
            )),
        ).apply()
    }

    /** Every subscription of [origin] (the site's notification permission was forgotten or blocked). */
    fun unsubscribeOrigin(ctx: Context, origin: String) =
        all(ctx).filter { it.scope.startsWith("$origin/") }.forEach { unsubscribe(ctx, it.scope) }

    fun unsubscribeAll(ctx: Context) = all(ctx).forEach { unsubscribe(ctx, it.scope) }

    /** In the page: tells the site's service worker about a tap on its notification. */
    fun dispatchClick(view: WebView, notificationJson: String) {
        view.evaluateJavascript(
            "navigator.serviceWorker && navigator.serviceWorker.ready.then(function(r){ if (r.active) r.active.postMessage({__wrappliClick: $notificationJson}); });",
            null,
        )
    }

    fun remove(ctx: Context, token: String, block: Boolean = false) {
        val s = byToken(ctx, token) ?: return
        prefs(ctx).edit().remove("sub:${s.scope}").apply()
        if (block) {
            // "Stop" in Wrappli: the site's permission is forgotten, not refused. Without it the
            // site cannot quietly subscribe again (it could while still allowed); it may ask, and
            // the user chooses then.
            val u = Uri.parse(s.scope)
            SitePermissions.forget(ctx, "${u.scheme}://${u.authority}", SitePermissions.Kind.NOTIFICATIONS)
        }
    }

    // ---- UnifiedPush ----

    /** The distributor app (ntfy…), or null when none is installed. */
    fun distributor(ctx: Context): String? {
        // Other apps' own built-in receivers (Element's "KeepInternalDistributor", embedded FCM
        // distributors) answer the same action but serve only their app: not distributors.
        val all = ctx.packageManager.queryBroadcastReceivers(Intent(DIST_REGISTER), 0)
            .filter { r -> r.activityInfo.packageName != ctx.packageName && listOf("Internal", "Embedded", "embedded").none { it in r.activityInfo.name } }
            .map { it.activityInfo.packageName }.distinct()
        // Wrappli itself first: it passes on what the old "aesgcm" format needs (MozillaPush).
        val manager = runCatching { ShellConfig.load(ctx).managerPackage }.getOrNull()
        return manager?.takeIf { it in all || wrappliNames(ctx, it) } ?: all.firstOrNull()
    }

    /** Wrappli answers under its own names (newer Wrappli; older ones only the standard names). */
    private fun wrappliNames(ctx: Context, pkg: String) =
        ctx.packageManager.queryBroadcastReceivers(Intent(WRAPPLI_REGISTER).setPackage(pkg), 0).isNotEmpty()

    /** A REGISTER or UNREGISTER for [dist], under the names it answers to. */
    fun distIntent(ctx: Context, dist: String, register: Boolean): Intent {
        val own = wrappliNames(ctx, dist)
        val action = when {
            register && own -> WRAPPLI_REGISTER
            register -> DIST_REGISTER
            own -> WRAPPLI_UNREGISTER
            else -> DIST_UNREGISTER
        }
        return Intent(action).setPackage(dist)
    }

    private const val REQUEST_SETUP = 7301
    private var setupDone: ((Boolean) -> Unit)? = null

    /** Forwarded by the activity: the answer of Wrappli's "turn on notifications" screen. */
    fun onActivityResult(requestCode: Int, resultCode: Int) {
        if (requestCode != REQUEST_SETUP) return
        setupDone?.invoke(resultCode == Activity.RESULT_OK)
        setupDone = null
    }

    /**
     * The subscription for [scope]: kept, or a new one (new keys, registered with the distributor).
     * [done] gets it with its endpoint, or an error message.
     */
    fun subscribe(ctx: Context, siteName: String, scope: String, serverKey: String, done: (Subscription?, String?) -> Unit) {
        val old = byScope(ctx, scope)
        if (old?.endpoint != null && (serverKey.isEmpty() || old.serverKey == serverKey)) { done(old, null); return }
        val dist = distributor(ctx) ?: run { done(null, "No UnifiedPush app (such as ntfy) is installed."); return }
        // Wrappli's own listener: the user turns it on first (once); the site waits for that.
        val manager = runCatching { ShellConfig.load(ctx).managerPackage }.getOrNull()
        if (dist == manager && ctx is Activity && setupDone == null) {
            setupDone = { ok -> if (ok) register(ctx, dist, siteName, scope, serverKey, old, done) else done(null, "Notifications were not turned on.") }
            @Suppress("DEPRECATION")
            ctx.startActivityForResult(Intent("net.wzmn.wrappli.action.ENABLE_PUSH").setPackage(manager).putExtra("site", siteName), REQUEST_SETUP)
            return
        }
        register(ctx, dist, siteName, scope, serverKey, old, done)
    }

    private fun register(ctx: Context, dist: String, siteName: String, scope: String, serverKey: String, old: Subscription?, done: (Subscription?, String?) -> Unit) {
        // A different server key is a different subscription (the spec's InvalidStateError case): start over.
        val s = Subscription(scope, UUID.randomUUID().toString(), null, WebPushCrypto.newKeys(), serverKey)
        old?.let { unregister(ctx, it) }
        save(ctx, s)
        waiting[s.token] = { endpoint ->
            if (endpoint == null) { remove(ctx, s.token); done(null, "The UnifiedPush app refused the registration.") }
            else done(byToken(ctx, s.token), null)
        }
        // No address in time: give up, and tell the distributor to forget this attempt too.
        main.postDelayed({
            waiting.remove(s.token)?.let { give ->
                ctx.sendBroadcast(distIntent(ctx, dist, register = false).putExtra("token", s.token))
                give(null)
            }
        }, 20_000)
        ctx.sendBroadcast(
            distIntent(ctx, dist, register = true)
                .putExtra("token", s.token)
                .putExtra("application", ctx.packageName)
                .putExtra("message", siteName)
                // For Wrappli's own listener: a new registration of the same site replaces the old.
                .putExtra("wrappliScope", scope)
                .putExtra("features", arrayListOf("org.unifiedpush.android.distributor.feature.BYTES_MESSAGE"))
                .putExtra("vapid", serverKey.ifEmpty { null })
                // Lets the distributor check which app is asking (UnifiedPush AND_3).
                .putExtra("pi", PendingIntent.getBroadcast(ctx, 0, Intent("org.unifiedpush.dummy_app"), PendingIntent.FLAG_IMMUTABLE)),
        )
        Log.i(TAG, "push: registering $scope with $dist")
    }

    fun onEndpoint(ctx: Context, token: String, endpoint: String) {
        val s = byToken(ctx, token) ?: return
        val fresh = Subscription(s.scope, s.token, endpoint, s.keys, s.serverKey)
        save(ctx, fresh)
        Log.i(TAG, "push: endpoint for ${s.scope}")
        val asked = waiting.remove(token)
        if (asked != null) { asked(endpoint); return }
        // A new address nobody asked for (the push server forgot the old one): the site's service
        // worker hears "pushsubscriptionchange", as in a browser, so it can tell its server.
        if (s.endpoint != null && s.endpoint != endpoint) {
            val change = "{__wrappliSubChange: {old: ${Json.write(s.json())}, new: ${Json.write(fresh.json())}}}"
            PushDelivery(ctx.applicationContext, s.scope, ByteArray(0), {}, message = change).start()
        }
    }

    fun onFailed(token: String) { waiting.remove(token)?.invoke(null) }

    fun unsubscribe(ctx: Context, scope: String) {
        byScope(ctx, scope)?.let { unregister(ctx, it); prefs(ctx).edit().remove("sub:$scope").apply() }
    }

    private fun unregister(ctx: Context, s: Subscription) {
        distributor(ctx)?.let { ctx.sendBroadcast(distIntent(ctx, it, register = false).putExtra("token", s.token)) }
    }

    // ---- the page ----

    /** The app's own origins (start address and scope). */
    private fun origins(config: ShellConfig): Set<String> =
        listOf(config.startUrl, config.scope).mapNotNull { u ->
            val host = u.host ?: return@mapNotNull null
            "${u.scheme}://$host${if (u.port != -1) ":${u.port}" else ""}"
        }.toSet()

    fun supported(): Boolean =
        WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) &&
            WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)

    /** Gives the page in [w] notifications and push. [ask] asks the user for a site (true = allowed). */
    fun installPage(w: WebView, activity: Activity, config: ShellConfig, siteName: String, state: (String) -> String, ask: (String, (Boolean) -> Unit) -> Unit) {
        if (!supported()) return
        val allowed = origins(config)
        runCatching {
            WebViewCompat.addWebMessageListener(w, BRIDGE, allowed) { view, message, sourceOrigin, isMainFrame, reply ->
                if (!isMainFrame) return@addWebMessageListener
                val origin = sourceOrigin.toString().trimEnd('/')
                val m = runCatching { Json.parseObject(message.data ?: "") }.getOrNull() ?: return@addWebMessageListener
                handle(view, activity, config, siteName, origin, m, reply, state, ask)
            }
        }.onFailure { Log.w(TAG, "push: no message listener", it); return }
        setScript(w, config, state)
    }

    private fun setScript(w: WebView, config: ShellConfig, state: (String) -> String) {
        scripts.remove(w)?.remove()
        val origin = origins(config).first()
        runCatching { scripts[w] = WebViewCompat.addDocumentStartJavaScript(w, pageScript(state(origin)), origins(config)) }
    }

    private fun handle(
        view: WebView, activity: Activity, config: ShellConfig, siteName: String, origin: String, m: Map<String, Any?>,
        reply: JavaScriptReplyProxy, state: (String) -> String, ask: (String, (Boolean) -> Unit) -> Unit,
    ) {
        val id = m["id"]
        val args = m["args"] as? Map<*, *> ?: emptyMap<String, Any?>()
        fun answer(result: Any?) = reply.postMessage(Json.write(mapOf("id" to id, "result" to result, "state" to state(origin))))
        fun fail(message: String, name: String = "NotAllowedError") = reply.postMessage(Json.write(mapOf("id" to id, "error" to message, "name" to name, "state" to state(origin))))
        fun withPermission(then: () -> Unit) {
            when (state(origin)) {
                "granted" -> then()
                "denied" -> fail("Notifications are blocked for this site.")
                else -> ask(origin) { ok -> setScript(view, config, state); if (ok) then() else fail("Notifications are blocked for this site.") }
            }
        }
        when (m["op"]) {
            "requestPermission" -> if (state(origin) == "default") ask(origin) { setScript(view, config, state); answer(state(origin)) } else answer(state(origin))
            "subscribe" -> withPermission {
                val scope = args["scope"] as? String ?: return@withPermission fail("No scope", "InvalidStateError")
                if (!origins(config).any { scope.startsWith("$it/") }) return@withPermission fail("Not this app's site", "SecurityError")
                subscribe(activity, siteName, scope, args["key"] as? String ?: "") { s, error ->
                    if (s != null) answer(s.json()) else fail(error ?: "Push registration failed", "AbortError")
                }
            }
            "getSubscription" -> answer((args["scope"] as? String)?.let { byScope(activity, it) }?.takeIf { it.endpoint != null }?.json())
            "unsubscribe" -> { (args["scope"] as? String)?.let { unsubscribe(activity, it) }; answer(true) }
            "show" -> if (state(origin) == "granted") { (args["n"] as? Map<*, *>)?.let { notify(activity, config, it) }; answer(null) } else fail("No permission")
            "list" -> answer(open(activity, origin, args["tag"] as? String ?: ""))
            "close" -> { (args["nid"] as? String)?.let { close(activity, origin, it) }; answer(null) }
        }
    }

    // ---- the service worker ----

    /**
     * The app's answers to its site's service worker: our part in front of its script, and its
     * notifications. Null: the WebView does the request as usual.
     */
    fun intercept(ctx: Context, config: ShellConfig, request: WebResourceRequest): WebResourceResponse? {
        val url = request.url
        val origin = "${url.scheme}://${url.host}${if (url.port != -1) ":${url.port}" else ""}"
        if (origin !in origins(config)) return null
        if (url.path == PUSH_PATH) {
            val html = url.getQueryParameter("id")?.let { pushPages[it] } ?: return null
            return WebResourceResponse("text/html", "utf-8", 200, "OK", mapOf("Cache-Control" to "no-store"), ByteArrayInputStream(html.toByteArray()))
        }
        if (url.path == OPEN_PATH) {
            url.getQueryParameter("u")?.takeIf { u -> origins(config).any { u.startsWith("$it/") || u == it } }?.let { u ->
                openWindow?.invoke(u) ?: runCatching {
                    ctx.startActivity(Intent(ctx, MainActivity::class.java).setAction(Intent.ACTION_VIEW).setData(Uri.parse(u)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }
            return WebResourceResponse("text/plain", "utf-8", 204, "No Content", emptyMap(), ByteArrayInputStream(ByteArray(0)))
        }
        if (url.path == NOTIFY_PATH) {
            url.getQueryParameter("n")?.let { n -> runCatching { notify(ctx, config, Json.parseObject(n)) } }
            return WebResourceResponse("text/plain", "utf-8", 204, "No Content", emptyMap(), ByteArrayInputStream(ByteArray(0)))
        }
        if (url.path == LIST_PATH) {
            val list = Json.write(open(ctx, origin, url.getQueryParameter("tag").orEmpty()))
            return WebResourceResponse("application/json", "utf-8", 200, "OK", mapOf("Cache-Control" to "no-store"), ByteArrayInputStream(list.toByteArray()))
        }
        if (url.path == CLOSE_PATH) {
            url.getQueryParameter("nid")?.let { close(ctx, origin, it) }
            return WebResourceResponse("text/plain", "utf-8", 204, "No Content", emptyMap(), ByteArrayInputStream(ByteArray(0)))
        }
        if (url.path == IMPORT_PATH) return imported(url.getQueryParameter("u"), request)
        val isScript = request.requestHeaders.entries.any { it.key.equals("Service-Worker", true) && it.value == "script" }
        if (!isScript || request.method != "GET") return null
        return runCatching {
            val conn = URL(url.toString()).openConnection() as HttpURLConnection
            conn.connectTimeout = 10_000; conn.readTimeout = 15_000
            conn.instanceFollowRedirects = false
            // Android's client takes care of compression itself (it cannot read zstd).
            // The worker's requests carry no user agent: Android's would be sent, and Facebook
            // answered it with another script (importing a page's file that needs `window`).
            Identity.userAgent?.let { conn.setRequestProperty("User-Agent", it) }
            for ((k, v) in request.requestHeaders) if (!k.equals("Accept-Encoding", true)) conn.setRequestProperty(k, v)
            // As a browser asks for a worker's script: Facebook answers a page without these.
            conn.setRequestProperty("Sec-Fetch-Dest", "serviceworker")
            conn.setRequestProperty("Sec-Fetch-Mode", "same-origin")
            conn.setRequestProperty("Sec-Fetch-Site", "same-origin")
            CookieManager.getInstance().getCookie(url.toString())?.let { conn.setRequestProperty("Cookie", it) }
            try {
                if (conn.responseCode != 200) return@runCatching null
                if (conn.contentType?.contains("javascript") != true) Log.w(TAG, "push: service worker $url answered ${conn.contentType}")
                val body = conn.inputStream.use { it.readBytes() }
                val headers = mutableMapOf<String, String>()
                conn.getHeaderField("Service-Worker-Allowed")?.let { headers["Service-Worker-Allowed"] = it }
                Log.i(TAG, "push: service worker $url")
                WebResourceResponse("text/javascript", "utf-8", 200, "OK", headers, ByteArrayInputStream(workerScript.toByteArray() + "\n".toByteArray() + body))
            } finally { conn.disconnect() }
        }.getOrNull()
    }

    /**
     * A script the worker imports from another site. Once the worker's script comes from the app,
     * the WebView refuses its importScripts from other sites ("failed to load", even when the app
     * serves that script too), and Facebook's and Instagram's workers never started (2026-12-14).
     * Ours turns such an import into the site's own address; the app fetches it, without cookies.
     */
    private fun imported(u: String?, request: WebResourceRequest): WebResourceResponse? {
        if (u == null || !u.startsWith("https://")) return null
        return runCatching {
            val conn = URL(u).openConnection() as HttpURLConnection
            conn.connectTimeout = 10_000; conn.readTimeout = 15_000
            Identity.userAgent?.let { conn.setRequestProperty("User-Agent", it) }
            try {
                if (conn.responseCode != 200) return@runCatching null
                val body = conn.inputStream.use { it.readBytes() }
                Log.i(TAG, "push: service worker imports $u")
                WebResourceResponse("text/javascript", "utf-8", 200, "OK", emptyMap(), ByteArrayInputStream(body))
            } finally { conn.disconnect() }
        }.getOrNull()
    }

    /** Answers the service worker's requests in every WebView of the app (process-wide). */
    fun installServiceWorkerClient(ctx: Context, config: ShellConfig) {
        val app = ctx.applicationContext
        ServiceWorkerController.getInstance().setServiceWorkerClient(object : ServiceWorkerClient() {
            override fun shouldInterceptRequest(request: WebResourceRequest): WebResourceResponse? =
                Extensions.forSite(request, worker = true) ?: intercept(app, config, request)
                    ?: if (config.plainHttp == PlainHttp.LOCAL) LocalNetwork.filter(request) else null
        })
    }

    // ---- Android's notification ----

    /** The notifications of the site at [origin] that are still shown, with [tag] when one is given, oldest first. */
    private fun open(ctx: Context, origin: String, tag: String): List<Map<String, Any?>> =
        shownNow(ctx, origin).sortedBy { it.first.postTime }.map { it.second }.filter { tag.isEmpty() || it["tag"] == tag }

    /** Takes one away, as the site asked. A newer one that took its place stays: it has another [nid]. */
    private fun close(ctx: Context, origin: String, nid: String) {
        if (nid.isEmpty()) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        for ((sbn, n) in shownNow(ctx, origin)) if (n["nid"] == nid) {
            nm.cancel(sbn.tag, sbn.id)
            Log.i(TAG, "push: the site closed a notification")
        }
    }

    private fun shownNow(ctx: Context, origin: String): List<Pair<android.service.notification.StatusBarNotification, Map<String, Any?>>> =
        runCatching {
            ctx.getSystemService(NotificationManager::class.java).activeNotifications.mapNotNull { sbn ->
                val n = sbn.notification.extras.getString(EXTRA_NOTIFICATION)?.let { runCatching { Json.parseObject(it) }.getOrNull() }
                if (n == null || n["site"] != origin) null else sbn to n
            }
        }.getOrDefault(emptyList())

    /** Takes all the sites' notifications away (not the "now playing" card): the app was opened from its icon. */
    fun clearShown(ctx: Context) {
        runCatching {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            val ours = nm.activeNotifications.filter { it.notification.channelId == CHANNEL }
            ours.forEach { nm.cancel(it.tag, it.id) }
            if (ours.isNotEmpty()) Log.i(TAG, "push: opened from the icon, ${ours.size} notifications cleared")
        }
    }

    /** Shows a notification from the site: title, body, icon, and the page a tap opens. */
    fun notify(ctx: Context, config: ShellConfig, n: Map<*, *>) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, ctx.getString(R.string.push_channel), NotificationManager.IMPORTANCE_HIGH))
        }
        val title = (n["title"] as? String).orEmpty().take(200)
        val body = (n["body"] as? String).orEmpty().take(2000)
        val tag = (n["tag"] as? String).orEmpty()
        val json = Json.write(n.entries.associate { (k, v) -> k.toString() to v })
        // A tap opens the page the notification names when it is on the app's site.
        val target = (n["url"] as? String)?.let(Uri::parse)?.takeIf { u -> u.host != null && origins(config).any { u.toString().startsWith("$it/") || u.toString() == it } }
        // A tap opens the app (on the page the notification names, if any), which then tells the
        // site's service worker ("notificationclick"), as a browser does.
        val open = Intent(ctx, MainActivity::class.java).setAction(ACTION_NOTIFICATION_CLICK).setData(target)
            .putExtra(EXTRA_NOTIFICATION, json)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val id = if (tag.isNotEmpty()) tag.hashCode() else (System.currentTimeMillis() and 0x7fffffff).toInt()
        val builder = Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(NotificationIcon.get(ctx))
            .setContentTitle(title.ifEmpty { config.name })
            .setContentText(body)
            .setStyle(Notification.BigTextStyle().bigText(body))
            .setAutoCancel(true)
            // What the site may ask for later: getNotifications(), close().
            .addExtras(android.os.Bundle().apply { putString(EXTRA_NOTIFICATION, json) })
            .setContentIntent(PendingIntent.getActivity(ctx, id, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        NotificationIcon.color?.let(builder::setColor)
        if (n["silent"] == true) builder.setOnlyAlertOnce(true)
        (n["icon"] as? String)?.takeIf { it.startsWith("https://") || it.startsWith("http://") }?.let { icon ->
            runCatching {
                val c = URL(icon).openConnection() as HttpURLConnection
                c.connectTimeout = 5_000; c.readTimeout = 5_000
                CookieManager.getInstance().getCookie(icon)?.let { c.setRequestProperty("Cookie", it) }
                c.inputStream.use { BitmapFactory.decodeStream(it) }?.let(builder::setLargeIcon)
            }
        }
        runCatching { nm.notify(tag.ifEmpty { null }, id, builder.build()); shown.incrementAndGet() }.onFailure { Log.w(TAG, "push: cannot notify", it) }
        Log.i(TAG, "push: notification \"$title\"")
    }

    // ---- scripts ----

    /** Normalizes showNotification(title, options) into what [notify] takes (also used by the page). */
    private const val NORM = """
      function __wrappliNorm(title, opts, base){
        opts = opts || {};
        function abs(u){ try { return u ? new URL(u, base).href : ''; } catch(e){ return ''; } }
        var d = opts.data, url = '';
        try { if (d && typeof d === 'object') url = abs(d.url || d.link || d.href || d.click_action || ''); else if (typeof d === 'string' && /^https?:/.test(d)) url = d; } catch(e){}
        var data = ''; try { data = d === undefined ? '' : JSON.stringify(d); if (data.length > 2000) data = ''; } catch(e) {}
        return {title: String(title || ''), body: String(opts.body || ''), tag: String(opts.tag || ''), icon: abs(opts.icon), url: url, silent: !!opts.silent, data: data,
          nid: Date.now().toString(36) + Math.random().toString(36).slice(2), site: new URL(base).origin};
      }
      // One the app still shows, as the site sees it.
      function __wrappliShown(n, close){
        var data = null; try { data = n.data ? JSON.parse(n.data) : null; } catch(e) {}
        return {title: n.title || '', body: n.body || '', tag: n.tag || '', icon: n.icon || '', silent: !!n.silent, data: data,
          actions: [], onclick: null, onclose: null, close: function(){ close(n.nid || ''); }, addEventListener: function(){}, removeEventListener: function(){}};
      }
    """

    /**
     * Which version of our part a service worker holds. The WebView keeps a worker as it was and looks
     * for a new one only when a page of the site opens, so after an update of the app the old part
     * could go on answering messages for days ([PushDelivery] asks it, and renews it).
     */
    val workerVersion: String by lazy { Integer.toHexString(serviceWorkerScript.hashCode()) }

    private val workerScript: String by lazy { serviceWorkerScript.replace("%VERSION%", workerVersion) }

    /** Put in front of the site's service worker script, with its version ([workerScript]). */
    private val serviceWorkerScript = """
        (function(){
          if (self.__wrappliSW) return; self.__wrappliSW = true;
          // The page that delivers a message asks which version this is, and may put a new one to work
          // at once instead of when the last page of the site closes.
          self.addEventListener('message', function(e){
            var d = e.data; if (!d || !(d.__wrappliVersion || d.__wrappliSkipWaiting)) return;
            e.stopImmediatePropagation();
            if (d.__wrappliSkipWaiting) e.waitUntil(self.skipWaiting());
            else if (e.source) e.source.postMessage({__wrappliVersion: '%VERSION%'});
          });
          // Scripts from other sites come through the site's own address (see WebPush.imported).
          var imp = self.importScripts;
          if (imp) self.importScripts = function(){
            var a = Array.prototype.map.call(arguments, function(u){
              var x = new URL(u, self.location.href);
              return x.origin === self.location.origin ? x.href : self.location.origin + '$IMPORT_PATH?u=' + encodeURIComponent(x.href);
            });
            return imp.apply(self, a);
          };
          $NORM
          function show(title, opts){
            var n = __wrappliNorm(title, opts, self.location.href);
            return fetch(self.location.origin + '$NOTIFY_PATH?n=' + encodeURIComponent(JSON.stringify(n)), {cache: 'no-store'}).then(function(){});
          }
          try { ServiceWorkerRegistration.prototype.showNotification = show; } catch(e){}
          function close(nid){ fetch(self.location.origin + '$CLOSE_PATH?nid=' + encodeURIComponent(nid), {cache: 'no-store'}).catch(function(){}); }
          try {
            ServiceWorkerRegistration.prototype.getNotifications = function(o){
              return fetch(self.location.origin + '$LIST_PATH?tag=' + encodeURIComponent(o && o.tag || ''), {cache: 'no-store'})
                .then(function(r){ return r.json(); }).then(function(l){ return l.map(function(n){ return __wrappliShown(n, close); }); })
                .catch(function(){ return []; });
            };
          } catch(e){}
          // clients.openWindow(): the app opens the page itself.
          try {
            self.clients.openWindow = function(u){
              var href = new URL(u, self.location.href).href;
              return fetch(self.location.origin + '$OPEN_PATH?u=' + encodeURIComponent(href), {cache: 'no-store'}).then(function(){ return null; });
            };
          } catch(e){}
          // A tap on one of the site's notifications, from the app: the browser's "notificationclick".
          self.addEventListener('message', function(e){
            var c = e.data && e.data.__wrappliClick; if (!c) return;
            e.stopImmediatePropagation();
            var n = __wrappliShown(c, close);
            var waits = [];
            var ev = new Event('notificationclick');
            Object.defineProperty(ev, 'notification', {value: n});
            Object.defineProperty(ev, 'action', {value: ''});
            Object.defineProperty(ev, 'reply', {value: null});
            Object.defineProperty(ev, 'waitUntil', {value: function(p){ waits.push(Promise.resolve(p)); }});
            try { self.dispatchEvent(ev); } catch(err) {}
            if (typeof self.onnotificationclick === 'function' && !('onnotificationclick' in ServiceWorkerGlobalScope.prototype)) { try { self.onnotificationclick(ev); } catch(err) {} }
            e.waitUntil(Promise.all(waits.map(function(p){ return p.catch(function(){}); })));
          });
          // The push server gave a new address: "pushsubscriptionchange", so the site can tell its server.
          self.addEventListener('message', function(e){
            var c = e.data && e.data.__wrappliSubChange; if (!c) return;
            e.stopImmediatePropagation();
            function unb64url(s){ s = s.replace(/-/g, '+').replace(/_/g, '/'); while (s.length % 4) s += '='; var b = atob(s), u = new Uint8Array(b.length); for (var i = 0; i < b.length; i++) u[i] = b.charCodeAt(i); return u.buffer; }
            function sub(j){ return j && j.endpoint ? {endpoint: j.endpoint, expirationTime: null, options: {userVisibleOnly: true, applicationServerKey: j.key ? unb64url(j.key) : null},
              getKey: function(n){ return j.keys[n] ? unb64url(j.keys[n]) : null; }, toJSON: function(){ return {endpoint: j.endpoint, expirationTime: null, keys: j.keys}; },
              unsubscribe: function(){ return Promise.resolve(true); }} : null; }
            var waits = [];
            var ev = new Event('pushsubscriptionchange');
            Object.defineProperty(ev, 'oldSubscription', {value: sub(c.old)});
            Object.defineProperty(ev, 'newSubscription', {value: sub(c.new)});
            Object.defineProperty(ev, 'waitUntil', {value: function(p){ waits.push(Promise.resolve(p)); }});
            try { self.dispatchEvent(ev); } catch(err) {}
            if (typeof self.onpushsubscriptionchange === 'function' && !('onpushsubscriptionchange' in ServiceWorkerGlobalScope.prototype)) { try { self.onpushsubscriptionchange(ev); } catch(err) {} }
            e.waitUntil(Promise.all(waits.map(function(p){ return p.catch(function(){}); })).then(function(){
              if (e.source) e.source.postMessage({__wrappliPushDone: true});
            }));
          });
          // The app's own delivery page: straight to the app, past the site's own fetch handler.
          self.addEventListener('fetch', function(e){
            try { if (new URL(e.request.url).pathname === '$PUSH_PATH') { e.stopImmediatePropagation(); e.respondWith(fetch(e.request)); } } catch(x) {}
          });
          function decode(b64){ var s = atob(b64), u = new Uint8Array(s.length); for (var i = 0; i < s.length; i++) u[i] = s.charCodeAt(i); return u; }
          // What a push handler sees of the app's pages. Many sites show no notification while one of
          // them is in use, and the WebView says "focused" also after the app was left: it is so only
          // when the app is in front. The page that delivers the message is nobody's window.
          var front = true;
          try {
            var C = self.WindowClient.prototype, F = Object.getOwnPropertyDescriptor(C, 'focused').get, V = Object.getOwnPropertyDescriptor(C, 'visibilityState').get;
            Object.defineProperty(C, 'focused', {configurable: true, get: function(){ return front && V.call(this) === 'visible' && F.call(this); }});
            Object.defineProperty(C, 'visibilityState', {configurable: true, get: function(){ return front ? V.call(this) : 'hidden'; }});
            var all = self.clients.matchAll.bind(self.clients);
            self.clients.matchAll = function(o){ return all(o).then(function(l){ return l.filter(function(c){ return new URL(c.url).pathname !== '$PUSH_PATH'; }); }); };
          } catch(x) {}
          // A push message from the app: delivered as the browser's "push" event.
          self.addEventListener('message', function(e){
            var m = e.data; if (!m || typeof m.__wrappliPush !== 'string') return;
            e.stopImmediatePropagation();
            front = m.front !== false;
            var bytes = m.__wrappliPush ? decode(m.__wrappliPush) : null;
            function text(){ return new TextDecoder().decode(bytes); }
            var data = bytes ? {arrayBuffer: function(){ return bytes.buffer.slice(0); }, blob: function(){ return new Blob([bytes]); },
              bytes: function(){ return bytes.slice(); }, json: function(){ return JSON.parse(text()); }, text: text} : null;
            var waits = [];
            var ev = new Event('push'), errs = [];
            function failed(x){ errs.push(String(x && x.message || x).slice(0, 200)); }
            Object.defineProperty(ev, 'data', {value: data});
            Object.defineProperty(ev, 'waitUntil', {value: function(p){ waits.push(Promise.resolve(p)); }});
            function onError(x){ failed(x.error || x.message); }
            self.addEventListener('error', onError);
            try { self.dispatchEvent(ev); } catch(err) { failed(err); }
            self.removeEventListener('error', onError);
            if (typeof self.onpush === 'function' && !('onpush' in ServiceWorkerGlobalScope.prototype)) { try { self.onpush(ev); } catch(err) { failed(err); } }
            e.waitUntil(Promise.all(waits.map(function(p){ return p.catch(failed); })).then(function(){
              if (e.source) e.source.postMessage({__wrappliPushDone: true, error: errs.join(' | ')});
            }));
          });
        })();
    """.trimIndent()

    /** At the start of every page of the site: Notification, PushManager, registration.pushManager. */
    private fun pageScript(state: String) = """
        (function(){
          if (window.__wrappliPushPage) return; window.__wrappliPushPage = true;
          var bridge = window.$BRIDGE; if (!bridge) return;
          var state = ${Json.write(state)};
          $NORM
          var waiting = {}, seq = 0;
          bridge.addEventListener('message', function(e){
            var m; try { m = JSON.parse(e.data); } catch(x) { return; }
            if (m.state) state = m.state;
            var w = waiting[m.id]; if (!w) return; delete waiting[m.id];
            if (m.error) w[1](new DOMException(m.error, m.name || 'NotAllowedError')); else w[0](m.result);
          });
          function call(op, args){ return new Promise(function(ok, fail){ var id = ++seq; waiting[id] = [ok, fail]; bridge.postMessage(JSON.stringify({id: id, op: op, args: args || {}})); }); }
          function b64url(src){
            var u = src instanceof ArrayBuffer ? new Uint8Array(src) : new Uint8Array(src.buffer, src.byteOffset, src.byteLength), s = '';
            for (var i = 0; i < u.length; i++) s += String.fromCharCode(u[i]);
            return btoa(s).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
          }
          function unb64url(s){ s = s.replace(/-/g, '+').replace(/_/g, '/'); while (s.length % 4) s += '='; var b = atob(s), u = new Uint8Array(b.length); for (var i = 0; i < b.length; i++) u[i] = b.charCodeAt(i); return u.buffer; }

          function N(title, opts){
            if (state !== 'granted') throw new TypeError('Notification permission has not been granted.');
            var n = __wrappliNorm(title, opts, location.href), shown = call('show', {n: n});
            this.close = function(){ shown.then(function(){ return call('close', {nid: n.nid}); }).catch(function(){}); };
            var o = opts || {}; this.title = String(title); this.body = o.body || ''; this.tag = o.tag || ''; this.icon = o.icon || ''; this.data = o.data;
            this.onclick = this.onshow = this.onclose = this.onerror = null;
          }
          N.prototype.addEventListener = function(){}; N.prototype.removeEventListener = function(){};
          Object.defineProperty(N, 'permission', {get: function(){ return state; }});
          N.maxActions = 2;
          N.requestPermission = function(cb){ return call('requestPermission').then(function(s){ state = s; if (typeof cb === 'function') cb(s); return s; }); };
          try { Object.defineProperty(window, 'Notification', {value: N, configurable: true, writable: true}); } catch(e) { window.Notification = N; }

          function Sub(j, scope){ this.endpoint = j.endpoint; this.expirationTime = null; this.options = {userVisibleOnly: true, applicationServerKey: j.key ? unb64url(j.key) : null}; this._j = j; this._scope = scope; }
          Sub.prototype.getKey = function(n){ var k = this._j.keys[n]; return k ? unb64url(k) : null; };
          Sub.prototype.toJSON = function(){ return {endpoint: this.endpoint, expirationTime: null, keys: {p256dh: this._j.keys.p256dh, auth: this._j.keys.auth}}; };
          Sub.prototype.unsubscribe = function(){ return call('unsubscribe', {scope: this._scope}).then(function(){ return true; }); };
          function PM(scope){ this._scope = scope; }
          PM.supportedContentEncodings = ['aes128gcm'];
          PM.prototype.subscribe = function(o){
            o = o || {}; var k = o.applicationServerKey, s = this._scope;
            if (k && typeof k !== 'string') k = b64url(k);
            return call('subscribe', {scope: s, key: k || ''}).then(function(j){ return new Sub(j, s); });
          };
          PM.prototype.getSubscription = function(){ var s = this._scope; return call('getSubscription', {scope: s}).then(function(j){ return j ? new Sub(j, s) : null; }); };
          PM.prototype.permissionState = function(){ return Promise.resolve(state === 'default' ? 'prompt' : state); };
          window.PushManager = PM; window.PushSubscription = Sub;
          if (window.ServiceWorkerRegistration) {
            Object.defineProperty(ServiceWorkerRegistration.prototype, 'pushManager', {configurable: true, get: function(){ return this.__wrappliPM || (this.__wrappliPM = new PM(this.scope)); }});
            ServiceWorkerRegistration.prototype.showNotification = function(t, o){
              return state === 'granted' ? call('show', {n: __wrappliNorm(t, o, location.href)}).then(function(){}) : Promise.reject(new TypeError('No permission'));
            };
            ServiceWorkerRegistration.prototype.getNotifications = function(o){
              return call('list', {tag: String(o && o.tag || '')}).then(function(l){ return l.map(function(n){ return __wrappliShown(n, function(nid){ call('close', {nid: nid}); }); }); });
            };
          }
          if (navigator.permissions && navigator.permissions.query) {
            var query = navigator.permissions.query.bind(navigator.permissions);
            navigator.permissions.query = function(d){
              if (d && (d.name === 'notifications' || d.name === 'push')) return Promise.resolve({name: d.name, state: state === 'default' ? 'prompt' : state, onchange: null, addEventListener: function(){}, removeEventListener: function(){}});
              return query(d);
            };
          }
        })();
    """.trimIndent()
}
