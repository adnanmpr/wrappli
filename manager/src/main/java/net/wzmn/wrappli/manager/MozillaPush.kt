package net.wzmn.wrappli.manager

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.util.Base64
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import net.wzmn.wrappli.webmanifest.Json
import java.util.UUID

/**
 * Wrappli's own push listener, for its apps' sites: one connection to Mozilla's push server (the
 * one Firefox uses, "autopush"), shared by every app. It is a UnifiedPush distributor for our
 * apps only ([PushDistributorReceiver]) and, unlike the distributor apps, passes on the
 * `Encryption` / `Crypto-Key` headers of the older "aesgcm" format, so sites that still send it
 * (Telegram) can be read.
 *
 * Runs only while the user turned it on and some app is registered ([PushListenerService]).
 * Protocol: hello (with the saved user agent id), register / unregister per channel, notifications
 * acknowledged, "{}" as a keepalive ping.
 */
object MozillaPush {
    private const val TAG = "Wrappli"
    private const val SERVER = "wss://push.services.mozilla.com/"
    /** Keepalive: a VPN or a home router may drop a quiet connection without telling either side. */
    private const val PING_MS = 90_000L
    /** No answer this long after a ping or a request: the connection is dead, connect again. */
    private const val ANSWER_MS = 30_000L

    /** [site]: the site's name as the app gave it. Times in ms; 0 = never. */
    class Registration(
        val token: String, val app: String, val channelId: String, val endpoint: String?, val serverKey: String?,
        val site: String, val since: Long, val lastMessage: Long, val scope: String? = null,
        /** What became of the last message, as the app told ([result]): [SHOWN], [QUIET], or "" (not told). */
        val result: String = "", val detail: String = "",
    )

    const val SHOWN = "shown"
    const val QUIET = "quiet"

    /** From an app: whether its last message became a notification, and if not, why ([detail], for the log). */
    fun result(ctx: Context, app: String, token: String, shown: Boolean, detail: String) {
        // Also for a registration that is gone: the phone is kept awake until this.
        PushHold.release(token)
        val r = registrations(ctx).firstOrNull { it.token == token && it.app == app } ?: return
        Log.i(TAG, "push listener: $app ${if (shown) "showed a notification" else "showed nothing: $detail"}")
        save(ctx, Registration(r.token, r.app, r.channelId, r.endpoint, r.serverKey, r.site, r.since, r.lastMessage, r.scope, if (shown) SHOWN else QUIET, detail.take(300)))
    }

    /** "Receiving · last notification 2 hours ago": only what is known; a message is not yet a notification. */
    fun stateText(ctx: Context, lastMessage: Long, result: String, ago: String): String = when {
        lastMessage <= 0 -> ctx.getString(R.string.scr_notif_state_nothing)
        result == SHOWN -> ctx.getString(R.string.scr_notif_state_last, ago)
        result == QUIET -> ctx.getString(R.string.scr_notif_state_quiet, ago)
        else -> ctx.getString(R.string.scr_notif_state_message, ago)
    }

    enum class Connection { OFF, CONNECTING, CONNECTED, WAITING }

    /** For the Notifications screen: the connection, and a counter that moves when anything changes. */
    val connection: StateFlow<Connection> get() = connectionFlow
    val changes: StateFlow<Int> get() = changesFlow
    private val connectionFlow = MutableStateFlow(Connection.OFF)
    private val changesFlow = MutableStateFlow(0)
    @Volatile var lastError: String? = null; private set

    @Volatile private var socket: TinyWebSocket? = null
    @Volatile private var running = false
    @Volatile private var expectingSince = 0L
    private var thread: Thread? = null
    private val wake = Object()
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    /** Sends from callers on the main thread (Android allows no network there). */
    private val io = java.util.concurrent.Executors.newSingleThreadExecutor()

    // ---- what is kept ----

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("push", Context.MODE_PRIVATE)

    fun enabled(ctx: Context) = prefs(ctx).getBoolean("enabled", false)

    /** The user's switch. Off keeps the registrations: messages wait on the server until it is on again. */
    fun setEnabled(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean("enabled", on).apply()
        if (on) PushListenerService.start(ctx) else PushListenerService.stop(ctx)
        changed()
    }

    fun registrations(ctx: Context): List<Registration> = prefs(ctx).all.mapNotNull { (k, v) ->
        if (!k.startsWith("reg:")) return@mapNotNull null
        val m = runCatching { Json.parseObject(v as String) }.getOrNull() ?: return@mapNotNull null
        Registration(
            k.removePrefix("reg:"), m["app"] as String, m["channel"] as String, m["endpoint"] as? String, m["key"] as? String,
            m["site"] as? String ?: "", (m["since"] as? Number)?.toLong() ?: 0L, (m["last"] as? Number)?.toLong() ?: 0L,
            m["scope"] as? String, m["result"] as? String ?: "", m["detail"] as? String ?: "",
        )
    }

    private fun save(ctx: Context, r: Registration) {
        prefs(ctx).edit().putString(
            "reg:${r.token}",
            Json.write(mapOf(
                "app" to r.app, "channel" to r.channelId, "endpoint" to r.endpoint, "key" to r.serverKey,
                "site" to r.site, "since" to r.since, "last" to r.lastMessage, "scope" to r.scope, "result" to r.result, "detail" to r.detail,
            )),
        ).apply()
        changed()
    }

    private fun changed() { changesFlow.value = changesFlow.value + 1 }

    // ---- from the apps, and from the user ----

    /** An app's REGISTER: answered with NEW_ENDPOINT once the server gave the channel an address. */
    fun register(ctx: Context, app: String, token: String, serverKey: String?, site: String, scope: String?) {
        val old = registrations(ctx).firstOrNull { it.token == token }
        if (old?.endpoint != null && old.serverKey == serverKey) { sendEndpoint(ctx, old); return }
        old?.let { drop(ctx, it) }
        // The same site of the same app subscribing anew: the earlier registration is over.
        if (scope != null) registrations(ctx).filter { it.app == app && it.scope == scope }.forEach { drop(ctx, it) }
        val r = Registration(token, app, UUID.randomUUID().toString(), null, serverKey, site, System.currentTimeMillis(), 0L, scope)
        save(ctx, r)
        Log.i(TAG, "push listener: register $app")
        PushListenerService.start(ctx)
        socket?.let { ws -> io.execute { sendRegister(ws, r) } }
    }

    /** The app's UNREGISTER (the site unsubscribed). */
    fun unregister(ctx: Context, token: String) {
        registrations(ctx).firstOrNull { it.token == token }?.let { drop(ctx, it) }
    }

    /**
     * "Stop" on the Notifications screen: the registration ends, and the app forgets the site's
     * permission (back to "ask"), so it cannot quietly subscribe again on its next visit; it may
     * ask, and the user chooses.
     */
    fun stopApp(ctx: Context, r: Registration) {
        drop(ctx, r)
        ctx.sendBroadcast(
            Intent("org.unifiedpush.android.connector.UNREGISTERED").setPackage(r.app)
                .putExtra("token", r.token).putExtra("wrappliBlock", true),
        )
    }

    /**
     * Blocked or forgotten in Wrappli's Notifications screen: this app's registrations for
     * [origin] end here too. The app unsubscribes what it knows of, but a registration can be left
     * over from a subscription the app no longer has (seen 2026-11-30: Telegram stayed "Receiving").
     */
    fun endSite(ctx: Context, app: String, origin: String) {
        registrations(ctx).filter { it.app == app && (it.scope == null || it.scope.startsWith("$origin/") || it.scope == origin) }.forEach { r ->
            drop(ctx, r)
            ctx.sendBroadcast(Intent("org.unifiedpush.android.connector.UNREGISTERED").setPackage(r.app).putExtra("token", r.token))
        }
    }

    /** "Stop" for every site of one app. */
    fun stopApp(ctx: Context, app: String) = registrations(ctx).filter { it.app == app }.forEach { stopApp(ctx, it) }

    /** Registrations of apps that are gone, or turned off in the app's settings. */
    fun forgetApp(ctx: Context, app: String) = registrations(ctx).filter { it.app == app }.forEach { drop(ctx, it) }

    private fun drop(ctx: Context, r: Registration) {
        prefs(ctx).edit().remove("reg:${r.token}").apply()
        socket?.let { ws -> io.execute { runCatching { ws.send(Json.write(mapOf("messageType" to "unregister", "channelID" to r.channelId, "code" to 200))) } } }
        changed()
        // Started again while others are left: its notification says for how many apps it listens.
        if (registrations(ctx).isEmpty()) PushListenerService.stop(ctx) else PushListenerService.start(ctx)
    }

    private fun sendRegister(ws: TinyWebSocket, r: Registration) {
        if (expectingSince == 0L) expectingSince = System.currentTimeMillis()
        val m = mutableMapOf<String, Any?>("messageType" to "register", "channelID" to r.channelId)
        r.serverKey?.takeIf { it.isNotEmpty() }?.let { m["key"] = it }
        runCatching { ws.send(Json.write(m)) }.onFailure { Log.w(TAG, "push listener: register not sent: $it") }
    }

    private fun sendEndpoint(ctx: Context, r: Registration) {
        ctx.sendBroadcast(
            Intent("org.unifiedpush.android.connector.NEW_ENDPOINT").setPackage(r.app)
                .putExtra("token", r.token).putExtra("endpoint", r.endpoint),
        )
    }

    // ---- the connection ----

    @Synchronized fun start(ctx: Context) {
        if (running) return
        running = true
        val app = ctx.applicationContext
        connectionFlow.value = Connection.CONNECTING
        thread = Thread({ loop(app) }, "wrappli-push").apply { isDaemon = true; start() }
        // A new network (Wi-Fi to mobile, the VPN back): connect again at once rather than wait
        // for the dead connection to time out.
        val cm = app.getSystemService(ConnectivityManager::class.java)
        networkCallback = object : ConnectivityManager.NetworkCallback() {
            private var current: Network? = null
            override fun onAvailable(network: Network) {
                if (current != null && current != network) reconnectNow()
                current = network
            }
        }.also { runCatching { cm.registerDefaultNetworkCallback(it) } }
    }

    @Synchronized fun stop(ctx: Context? = null) {
        running = false
        socket?.let { ws -> io.execute { ws.close() } }
        synchronized(wake) { wake.notifyAll() }
        thread = null
        networkCallback?.let { cb -> ctx?.applicationContext?.getSystemService(ConnectivityManager::class.java)?.let { runCatching { it.unregisterNetworkCallback(cb) } } }
        networkCallback = null
        connectionFlow.value = Connection.OFF
    }

    private fun reconnectNow() {
        Log.i(TAG, "push listener: network changed, connecting again")
        socket?.let { ws -> io.execute { ws.close() } }
        synchronized(wake) { wake.notifyAll() }
    }

    private fun loop(ctx: Context) {
        var backoff = 5_000L
        while (running) {
            connectionFlow.value = Connection.CONNECTING
            try {
                val ws = TinyWebSocket.connect(SERVER, "push-notification")
                socket = ws
                expectingSince = 0L
                val uaid = prefs(ctx).getString("uaid", "") ?: ""
                val channels = registrations(ctx).filter { it.endpoint != null }.map { it.channelId }
                ws.send(Json.write(mapOf("messageType" to "hello", "uaid" to uaid, "use_webpush" to true, "channelIDs" to channels, "broadcasts" to emptyMap<String, Any>())))
                val hello = Json.parseObject(ws.receive(15_000) ?: throw java.io.IOException(ctx.getString(R.string.core_push_closed)))
                val newUaid = hello["uaid"] as? String ?: throw java.io.IOException(ctx.getString(R.string.core_push_no_id))
                if (uaid.isNotEmpty() && newUaid != uaid) {
                    // The server forgot us: every address is gone. New ones are asked for below; each
                    // app then tells its site ("pushsubscriptionchange").
                    Log.w(TAG, "push listener: new user agent id, registering again")
                    registrations(ctx).forEach { save(ctx, Registration(it.token, it.app, UUID.randomUUID().toString(), null, it.serverKey, it.site, it.since, it.lastMessage, it.scope, it.result, it.detail)) }
                }
                prefs(ctx).edit().putString("uaid", newUaid).apply()
                Log.i(TAG, "push listener: connected")
                connectionFlow.value = Connection.CONNECTED
                lastError = null
                backoff = 5_000L
                registrations(ctx).filter { it.endpoint == null }.forEach { sendRegister(ws, it) }
                var lastPing = System.currentTimeMillis()
                while (running) {
                    val text = try { ws.receive(10_000) } catch (_: java.net.SocketTimeoutException) { "" } ?: break
                    val now = System.currentTimeMillis()
                    if (text.isNotEmpty()) expectingSince = 0L
                    else if (expectingSince != 0L && now - expectingSince > ANSWER_MS) throw java.io.IOException(ctx.getString(R.string.core_push_no_answer))
                    if (now - lastPing > PING_MS) { ws.send("{}"); lastPing = now; if (expectingSince == 0L) expectingSince = now }
                    if (text.isEmpty() || text == "{}") continue
                    handle(ctx, ws, Json.parseObject(text))
                }
            } catch (e: Exception) {
                if (running) {
                    Log.w(TAG, "push listener: $e; again in ${backoff / 1000} s")
                    lastError = e.message ?: e.javaClass.simpleName
                }
            } finally {
                socket?.close()
                socket = null
            }
            if (!running) break
            connectionFlow.value = Connection.WAITING
            synchronized(wake) { wake.wait(backoff) }
            backoff = (backoff * 2).coerceAtMost(5 * 60_000L)
        }
        connectionFlow.value = Connection.OFF
    }

    private fun handle(ctx: Context, ws: TinyWebSocket, m: Map<String, Any?>) {
        when (m["messageType"]) {
            "register" -> {
                val channel = m["channelID"] as? String ?: return
                val r = registrations(ctx).firstOrNull { it.channelId == channel } ?: return
                val endpoint = m["pushEndpoint"] as? String
                if ((m["status"] as? Number)?.toInt() != 200 || endpoint == null) {
                    Log.w(TAG, "push listener: register refused: $m")
                    ctx.sendBroadcast(Intent("org.unifiedpush.android.connector.REGISTRATION_FAILED").setPackage(r.app).putExtra("token", r.token))
                    prefs(ctx).edit().remove("reg:${r.token}").apply()
                    changed()
                    return
                }
                val done = Registration(r.token, r.app, r.channelId, endpoint, r.serverKey, r.site, r.since, r.lastMessage, r.scope, r.result, r.detail)
                save(ctx, done)
                sendEndpoint(ctx, done)
            }
            "notification" -> {
                val channel = m["channelID"] as? String ?: return
                val version = m["version"] as? String
                version?.let { ws.send(Json.write(mapOf("messageType" to "ack", "updates" to listOf(mapOf("channelID" to channel, "version" to it, "code" to 100))))) }
                val r = registrations(ctx).firstOrNull { it.channelId == channel } ?: return
                if (!PushListenerService.isInstalled(ctx, r.app)) { drop(ctx, r); return }
                val data = (m["data"] as? String)?.let { Base64.decode(it, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP) } ?: ByteArray(0)
                val headers = m["headers"] as? Map<*, *>
                val intent = Intent("org.unifiedpush.android.connector.MESSAGE").setPackage(r.app)
                    .putExtra("token", r.token).putExtra("bytesMessage", data)
                if (headers?.get("encoding") == "aesgcm") {
                    intent.putExtra("wrappliEncryption", headers["encryption"] as? String)
                    intent.putExtra("wrappliCryptoKey", (headers["crypto_key"] ?: headers["encryption_key"]) as? String)
                }
                Log.i(TAG, "push listener: message for ${r.app}, ${data.size} bytes, ${headers?.get("encoding") ?: "no payload"}")
                save(ctx, Registration(r.token, r.app, r.channelId, r.endpoint, r.serverKey, r.site, r.since, System.currentTimeMillis(), r.scope))
                PushHold.hold(ctx, r.app, r.token) { ctx.sendBroadcast(intent) }
            }
        }
    }
}
