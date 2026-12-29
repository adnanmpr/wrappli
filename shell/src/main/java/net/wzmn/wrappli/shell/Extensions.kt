package net.wzmn.wrappli.shell

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.Log
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.JavaScriptExecutionException
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.ScriptHandler
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import androidx.webkit.WebViewOutcomeReceiver
import net.wzmn.wrappli.webmanifest.UserScripts
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.lang.ref.WeakReference
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipFile
import kotlin.concurrent.thread

/**
 * Chrome extensions (Manifest V3) in the app's pages.
 *
 * Each extension has an address of its own that exists only inside the app ([host]); its files are
 * answered from its package ([intercept]). Its content scripts run in a JavaScript world apart from
 * the page's, so the site cannot see or reach them. Its service worker runs in the engine as a real
 * one; the app cannot talk to a service worker, so a hidden page at the extension's address
 * (`ext/relay.html`) registers it and passes the messages. Both sides get the same chrome.* functions
 * (`ext/api.js`), and everything they ask for that needs the app ends in [Extension.call].
 */
object Extensions {
    private const val TAG = "Wrappli"
    private const val SUFFIX = ".ext.wrappli.invalid"
    private const val BRIDGE = "__wx"
    /** The page made for a Manifest V2 extension that names only scripts for its background. */
    private const val BACKGROUND = "/__wx/background.html"
    /** The longest a request waits for an extension's decision. */
    private const val WAIT_MS = 1500L
    /** In a minute. */
    private const val MOST_RESTARTS = 3
    /** [Place.frame] of an extension's own page shown inside a site's. */
    private const val IN_SITE = -3
    /** Where the large values of an area are, in its file. */
    private const val LARGE = "__wxLarge"
    private val AREAS = setOf("local", "sync", "session", "managed", "dnr", "dnr-session")
    /** The areas kept in Wrappli for an extension shared by all the apps. */
    private val SHARED = setOf("local", "sync")
    /** Everything the extensions save is written and read here, one thing after another. */
    private val disk = java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it, "wrappli-ext-disk") }

    /** From here on a language found by the text is taken as it is. */
    private const val SURE = 0.7f
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var loaded: Map<String, Extension>? = null
    /** The config's list the loaded ones are from; null: not read yet, or some are missing. */
    private var wanted: String? = null
    private lateinit var app: Context
    private lateinit var link: ManagerLink

    val supported get() = WebViewFeature.isFeatureSupported(WebViewFeature.JS_INJECTION_IN_FRAME_AND_WORLD) &&
        WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) &&
        WebViewFeature.isFeatureSupported(WebViewFeature.SERVICE_WORKER_BASIC_USAGE)

    private fun all(): Map<String, Extension> = loaded.orEmpty()

    /**
     * Opens the extensions [config] names, fetching from Wrappli the packages not here yet, and starts
     * their service workers; one already running and unchanged goes on. Main thread, before the first page.
     */
    fun sync(ctx: Context, config: ShellConfig, link: ManagerLink) {
        app = ctx.applicationContext
        this.link = link
        val packed = app.assets.list("extensions").orEmpty()
        if (wanted == config.extensions || (config.extensions.isEmpty() && packed.isEmpty() && !File(app.filesDir, "extensions").exists())) return
        wanted = config.extensions
        val dir = File(app.filesDir, "extensions").apply { mkdirs() }
        // id to the package's hash; "" for one turned off.
        val parts = config.extensions.split(',').mapNotNull { e -> e.split(':').takeIf { (it.size == 2 || it.size == 3 && it[2] == "s") && it[0].matches(Regex("[a-p]{32}")) && it[1].matches(Regex("([0-9a-f]{64})?")) } }
        val named = parts.associate { it[0] to it[1] }
        // Its data kept in Wrappli for all the apps.
        val shared = parts.filter { it.size == 3 }.map { it[0] }.toSet()
        val files = HashMap<String, File>()
        for ((id, hash) in named) {
            if (hash.isEmpty()) continue
            val f = File(dir, "$id.$hash.zip")
            if (f.isFile || fetch(link, id, hash, f)) files[id] = f
            // Wrappli did not answer: the version from before goes on, and the next start asks again.
            else { wanted = null; dir.listFiles { x -> x.name.startsWith("$id.") && x.name.endsWith(".zip") }?.firstOrNull()?.let { files[id] = it } }
        }
        // A test app carries its extensions itself.
        for (name in packed) {
            val f = File(dir, name.removeSuffix(".crx") + ".packed.zip")
            runCatching { f.writeBytes(zipOf(app.assets.open("extensions/$name").use { it.readBytes() })); files[name.removeSuffix(".crx")] = f }
        }
        val before = all()
        // Removed from Wrappli (not only turned off): what it kept in the engine itself goes too, its databases, caches and
        // worker (uBlock Origin: 11–33 MB in every app).
        val removed = dir.listFiles().orEmpty().map { it.name.substringBefore('.') }.filter { it.matches(Regex("[a-p]{32}")) && it !in named && it !in files }.toSet()
        if (removed.isNotEmpty()) android.os.Handler(android.os.Looper.getMainLooper()).post {
            removed.forEach { id -> runCatching { android.webkit.WebStorage.getInstance().deleteOrigin("https://$id$SUFFIX") }; Log.i(TAG, "extension $id removed: its storage deleted") }
        }
        dir.listFiles().orEmpty().filter { it !in files.values }.forEach { it.delete() }
        // What a removed extension saved goes too; one only turned off keeps it.
        File(app.filesDir, "extensions-data").listFiles().orEmpty().filter { f -> f.name.substringBefore('.').let { it !in named && it !in files } }.forEach { it.deleteRecursively() }
        app.getSharedPreferences("extensions", Context.MODE_PRIVATE).let { p -> p.edit().apply { p.all.keys.filter { it !in named && it !in files }.forEach(::remove) }.apply() }
        app.getSharedPreferences(SHARED_PREFS, Context.MODE_PRIVATE).let { p -> p.edit().apply { p.all.keys.filter { it.substringBefore('.') !in named }.forEach(::remove) }.apply() }
        if (files.isNotEmpty() && !supported) Log.w(TAG, "extensions: the phone's WebView is too old")
        val now = if (!supported) emptyMap() else files.mapNotNull { (id, f) ->
            before[id]?.takeIf { it.file == f && it.shared == (id in shared) && packed.isEmpty() } ?: runCatching { Extension(id, f, id in shared) }.onFailure { Log.w(TAG, "extension $id: $it") }.getOrNull()
        }.associateBy { it.id }
        loaded = now
        before.values.filter { now[it.id] !== it }.forEach { it.stop() }
        now.values.filter { before[it.id] !== it }.forEach { it.startWorker() }
    }

    private fun fetch(link: ManagerLink, id: String, hash: String, to: File): Boolean = runCatching {
        val b = link.call("extension", android.os.Bundle().apply { putString("id", id) }) ?: return false
        @Suppress("DEPRECATION")
        val fd = b.getParcelable<android.os.ParcelFileDescriptor>("file") ?: return false
        val tmp = File(to.path + ".tmp")
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        android.os.ParcelFileDescriptor.AutoCloseInputStream(fd).use { s -> java.security.DigestOutputStream(tmp.outputStream(), digest).use { s.copyTo(it) } }
        val ok = digest.digest().joinToString("") { "%02x".format(it) } == hash
        if (ok) tmp.renameTo(to) else { tmp.delete(); false }
    }.onFailure { Log.w(TAG, "extension $id: cannot fetch: $it") }.getOrDefault(false)

    /** A .crx is a zip after a header of its own. */
    private fun zipOf(crx: ByteArray): ByteArray {
        if (crx.size < 12 || String(crx, 0, 4, Charsets.US_ASCII) != "Cr24") return crx
        val header = java.nio.ByteBuffer.wrap(crx, 8, 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).int
        return crx.copyOfRange(12 + header, crx.size)
    }

    /** The extensions' scripts into [w]'s pages. */
    /** One that cannot start never keeps the app from opening. */
    fun install(w: WebView) = all().values.forEach { e -> runCatching { e.install(w) }.onFailure { Log.w("Wrappli", "extension ${e.id}: not started in the page", it) } }

    // ---- their own windows (ExtensionActivity) ----

    /** Some extension here has something to open, or a button to press. */
    val hasWindows get() = all().values.any { it.hasWindow }

    /** The page menu's "Extensions": a list from the bottom of the ones on here, each with its picture; a tap is its toolbar button. */
    fun openFrom(activity: android.app.Activity) {
        val list = all().values.filter { it.hasWindow }.sortedBy { it.name.lowercase() }
        if (list.isEmpty()) return
        BottomList.show(activity, activity.getString(R.string.extensions), list.map { e -> BottomList.Row(e.icon(), e.name) { e.press(activity) } })
    }

    /** From Wrappli's "Extension settings": its settings page, or the window it has in place of one. */
    /** Asked by Wrappli: closing the window goes back there, not to the site under it. */
    fun openSettings(activity: android.app.Activity, id: String) {
        val e = all()[id] ?: return
        (e.options ?: e.popup)?.let { ExtensionActivity.open(activity, id, it, backToWrappli = true) }
    }

    const val ACTION_SETTINGS = "net.wzmn.wrappli.shell.action.EXTENSION"
    const val EXTRA_EXTENSION = "net.wzmn.wrappli.shell.extra.EXTENSION"

    fun nameOf(id: String) = all()[id]?.name
    fun originOf(id: String) = all()[id]?.origin
    fun optionsOf(id: String) = all()[id]?.options
    fun attachWindow(id: String, w: WebView, close: () -> Unit) { all()[id]?.attachWindow(w, close) }
    fun detachWindow(id: String, w: WebView) { all()[id]?.detachWindow(w) }

    fun crossSite(id: String, request: WebResourceRequest): WebResourceResponse? = all()[id]?.crossSite(request)

    /** Where each page is, for the requests it makes: those come on another thread, where a WebView cannot be asked. */
    private val addresses = java.util.concurrent.ConcurrentHashMap<Int, String>()

    /**
     * An extension that blocks requests (an ad blocker) decides about this one; null: it may go. Called on
     * the engine's thread, which waits for the answer, though never long: a request it did not get to goes through.
     */
    fun filter(w: WebView, request: WebResourceRequest): WebResourceResponse? {
        if (request.url.scheme?.startsWith("http") != true) return null
        val url = request.url.toString()
        val asking = all().values.filter { it.watches && it.mayTouch(url) }
        if (asking.isEmpty()) return null
        val tab = tabId(w)
        if (request.isForMainFrame) addresses[tab] = url
        val page = addresses[tab] ?: return null
        val from = request.requestHeaders.entries.firstOrNull { it.key.equals("Referer", true) }?.value ?: page
        val kind = kind(request)
        val details = JSONObject().put("url", url).put("method", request.method).put("type", kind).put("tabId", tab).put("frameId", 0).put("parentFrameId", -1)
            .put("originUrl", from).put("initiator", from).put("timeStamp", System.currentTimeMillis())
        if (kind != "main_frame") details.put("documentUrl", from)
        if (kind == "sub_frame") details.put("frameId", 1 + (url.hashCode() and 0xffffff)).put("parentFrameId", 0)
        return asking.firstNotNullOfOrNull { it.decide(details, wait = !request.isForMainFrame) }
    }

    /** What a request is for: the engine does not say, so from what the page accepts and the address. */
    private fun kind(request: WebResourceRequest): String {
        if (request.isForMainFrame) return "main_frame"
        val accept = request.requestHeaders.entries.firstOrNull { it.key.equals("Accept", true) }?.value.orEmpty()
        val end = request.url.lastPathSegment.orEmpty().substringAfterLast('.', "").lowercase()
        return when {
            accept.startsWith("text/html") -> "sub_frame"
            accept.startsWith("image/") -> "image"
            accept.startsWith("text/css") -> "stylesheet"
            end in setOf("js", "mjs") -> "script"
            end in setOf("woff", "woff2", "ttf", "otf") -> "font"
            end in setOf("mp4", "webm", "m4a", "mp3", "ogg", "m4v") -> "media"
            request.method == "GET" && accept == "*/*" && request.requestHeaders.keys.none { it.equals("Origin", true) } && end !in setOf("json", "xml", "txt", "m3u8", "mpd") -> "script"
            else -> "xmlhttprequest"
        }
    }

    /**
     * The same, asked for in a site's page. As browsers do, a site reaches only the files the extension
     * opened to it (`web_accessible_resources`); those ask for the rest themselves. Otherwise a site could
     * tell which extensions are here, or show their windows inside its own page. [worker]: from a service
     * worker, an extension's own among them, whose script comes with no address it was asked from.
     */
    fun forSite(request: WebResourceRequest, worker: Boolean = false, page: WebView? = null): WebResourceResponse? {
        val host = request.url.host ?: return null
        if (!host.endsWith(SUFFIX)) return null
        val ext = all()[host.removeSuffix(SUFFIX)] ?: return response(404, "text/plain", ByteArray(0))
        val from = request.requestHeaders.entries.firstOrNull { it.key.equals("Referer", true) }?.value
            // A site may send no address with its requests (Referrer-Policy): then the page's own.
            ?: page?.takeIf { !request.isForMainFrame }?.let { addresses[tabId(it)] }
        val own = from?.startsWith(ext.origin + "/") == true || (worker && from == null && ext.isWorker(request.url.path.orEmpty()))
        return if (own || ext.opens(request, from)) ext.serve(request.url) else response(404, "text/plain", ByteArray(0))
    }

    // ---- what they add to the long-press menu ----

    class MenuItem(val id: String, val title: String, val enabled: Boolean, val hasMore: Boolean)

    /** The extensions with something to offer for what is under the finger. */
    fun withMenu(under: LongPressMenu.Under): List<String> = all().values.filter { it.menuItems(null, under).isNotEmpty() }.sortedBy { it.name.lowercase() }.map { it.id }
    fun menuItems(id: String, parent: String?, under: LongPressMenu.Under) = all()[id]?.menuItems(parent, under).orEmpty()
    fun menuClicked(w: WebView, id: String, item: String, under: LongPressMenu.Under) { all()[id]?.menuClicked(w, item, under) }

    /** The addresses of the extensions on in this app that open pages of their own inside sites (a picker, a panel). */
    fun frameOrigins(): List<String> = all().values.filter { it.manifest.has("web_accessible_resources") }.map { it.origin }

    /** The page changed its address, with or without loading another. */
    fun wentTo(w: WebView, url: String) {
        val tab = tabId(w)
        if (addresses.put(tab, url) == url) return
        all().values.forEach { it.wentTo(w, url) }
    }

    /** An address of an extension, answered from its package. */
    fun intercept(request: WebResourceRequest): WebResourceResponse? {
        val host = request.url.host ?: return null
        if (!host.endsWith(SUFFIX)) return null
        val ext = all()[host.removeSuffix(SUFFIX)]
        return ext?.serve(request.url) ?: response(404, "text/plain", ByteArray(0))
    }

    private fun response(status: Int, type: String, body: ByteArray) = WebResourceResponse(
        type, "utf-8", status, if (status == 200) "OK" else "Not Found",
        mapOf("Access-Control-Allow-Origin" to "*", "Service-Worker-Allowed" to "/", "Cache-Control" to "no-cache", "Cross-Origin-Resource-Policy" to "cross-origin"),
        ByteArrayInputStream(body),
    )

    private val TYPES = mapOf(
        "js" to "text/javascript", "mjs" to "text/javascript", "json" to "application/json", "html" to "text/html", "css" to "text/css", "svg" to "image/svg+xml",
        "png" to "image/png", "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "gif" to "image/gif", "webp" to "image/webp", "ico" to "image/x-icon",
        "woff" to "font/woff", "woff2" to "font/woff2", "ttf" to "font/ttf", "oga" to "audio/ogg", "ogg" to "audio/ogg", "mp3" to "audio/mpeg", "wasm" to "application/wasm",
    )

    private val quiet = object : WebViewOutcomeReceiver<String, JavaScriptExecutionException> {
        override fun onResult(result: String?) = Unit
        override fun onError(error: JavaScriptExecutionException) { Log.w(TAG, "extension script: $error") }
    }

    /** The hidden pages of the service workers, held here: a WebView nobody holds is collected, and R8 drops a field that is only written. */
    private val relays = HashSet<WebView>()

    private var nextTab = 1
    private val tabs = java.util.WeakHashMap<WebView, Int>()
    @Synchronized private fun tabId(w: WebView) = tabs.getOrPut(w) { nextTab++ }

    /** The page's process is gone, and their workers with it: all of them start again with the app's next screen. */
    fun startOver() {
        all().values.forEach { it.stop() }
        loaded = null
        wanted = null
    }

    /** The WebView in front: what they call the active tab. */
    private var front = WeakReference<WebView>(null)

    /** The extensions that hold the page up while they get ready (an ad blocker reading its lists, mostly in its first run): named to the user, all of them, until each has answered. */
    private fun sayStarting() {
        val w = front.get()?.takeIf { it.isShown } ?: return
        val names = all().values.filter { it.holding }.map { it.name }.sorted()
        val text = if (names.isEmpty()) null else w.context.getString(R.string.extension_starting, android.icu.text.ListFormatter.getInstance(w.resources.configuration.locales[0]).format(names))
        if ((w.context as? MainActivity)?.sayLoading(text) != true && text != null) android.widget.Toast.makeText(w.context, text, android.widget.Toast.LENGTH_LONG).show()
    }
    fun inFront(w: WebView) { front = WeakReference(w) }

    /** [w] is about to be destroyed: none of its pages is there any more. */
    fun closed(w: WebView) {
        if (front.get() === w) front.clear()
        addresses.remove(tabId(w))
        all().values.forEach { it.closed(w) }
    }

    /** One place a script of the extension runs: a page's frame, or the service worker (through its page). */
    private class Place(val reply: JavaScriptReplyProxy, val web: WeakReference<WebView>?, val frame: Int, val doc: String, var url: String)

    /** `<id>.<area>`: this app's data of that area was given to Wrappli, or taken from it ([Extension.fromShared]). */
    private const val SHARED_PREFS = "extensions-shared"

    private class Extension(val id: String, val file: File, val shared: Boolean = false) {
        private val zip = ZipFile(file)
        val manifest = JSONObject(read("manifest.json")!!.decodeToString().removePrefix("\uFEFF"))
        val origin = "https://$id$SUFFIX"
        private val version = manifest.optString("version", "0")
        private val messages = messages()
        private val background: JSONObject? = manifest.optJSONObject("background")
        private val workerPath = background?.optString("service_worker")?.takeIf { it.isNotEmpty() }?.let(::clean)
        /** Firefox's form: a list of scripts in place of a service worker; they run in one all the same. */
        private val scripts = if (workerPath == null) background?.optJSONArray("scripts").strings().map(::clean) else emptyList()
        private val firefox = listOf("browser_specific_settings", "applications").any { manifest.optJSONObject(it)?.has("gecko") == true }
        /**
         * Manifest V2, which Firefox goes on taking: its background is a page (with a `window` and a document)
         * in place of a service worker, so it gets a hidden page of its own.
         */
        private val v2 = manifest.optInt("manifest_version") == 2
        private val backgroundPage = background?.optString("page")?.takeIf { v2 && it.isNotEmpty() }?.let(::clean)
        private val action = listOf("action", "browser_action", "page_action").firstNotNullOfOrNull(manifest::optJSONObject)
        private val module = background?.optString("type") == "module"
        /** In the same folder as its own script: the files that one loads are named from there. */
        private val workerUrl = "/" + workerPath?.substringBeforeLast('/', "")?.let { if (it.isEmpty()) "" else "$it/" } + "__wx_worker.js"
        private val hosts = (manifest.optJSONArray("host_permissions").strings() + if (v2) manifest.optJSONArray("permissions").strings().filter { "://" in it || it == "<all_urls>" } else emptyList())
            .mapNotNull(UserScripts::matchPattern).map(::Regex)
        private val storage = HashMap<String, JSONObject>()
        private val places = ArrayList<Place>()
        private var worker: Place? = null
        private val toWorker = ArrayDeque<String>()
        private val waiting = HashMap<Int, (Any?, String?) -> Unit>()
        /** Which document each answer is waited for from. */
        private val asked = HashMap<Int, String>()
        /** Its background is on its way: what is meant for it waits. False: there is none, or it did not start. */
        private var starting = false
        private var nextCall = 1

        /** It listens to requests and may stop them. */
        @Volatile var watches = false
            private set
        /** Until when nobody waits for it: it was too slow just now (the page keeps the engine busy, or it is still starting). */
        @Volatile private var hurryUntil = 0L

        /** It answered about a request once: it is past its start. */
        @Volatile private var answered = false
        /** It held a page up before that. */
        var holding = false

        fun decide(details: JSONObject, wait: Boolean): WebResourceResponse? {
            val now = android.os.SystemClock.elapsedRealtime()
            val hurry = !wait || now < hurryUntil
            val done = java.util.concurrent.CountDownLatch(1)
            val answer = java.util.concurrent.atomic.AtomicReference<JSONObject?>()
            var rid = 0
            main.post {
                rid = nextCall++
                if (!hurry) waiting[rid] = { v, _ -> answer.set(v as? JSONObject); done.countDown() }
                tellWorker(JSONObject().put("k", "request").put("rid", rid).put("d", details.put("requestId", rid.toString())))
            }
            if (hurry) return null
            if (!done.await(WAIT_MS, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                main.post { waiting.remove(rid) }
                hurryUntil = android.os.SystemClock.elapsedRealtime() + WAIT_MS
                Log.i(TAG, "extension $id: no answer in time about ${details.optString("url").take(120)}")
                if (!answered) main.post { if (!answered && !holding) { holding = true; sayStarting() } }
                return null
            }
            if (!answered) { answered = true; main.post { if (holding) { holding = false; sayStarting() } } }
            val o = answer.get() ?: return null
            if (o.optBoolean("cancel")) return WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), ByteArrayInputStream(ByteArray(0)))
            // Something harmless of its own in place of what it stopped.
            val to = Uri.parse(o.optString("redirect"))
            if (to.host == "$id$SUFFIX") return serve(to)
            val data = Regex("^data:([^;,]*)[^,]*;base64,(.*)$").find(to.toString()) ?: return null
            return runCatching { response(200, data.groupValues[1].ifEmpty { "text/plain" }, Base64.decode(Uri.decode(data.groupValues[2]), Base64.DEFAULT)) }.getOrNull()
        }
        private var badge = ""
        /** The extension's own pages open now ([ExtensionActivity]), and how to close each. */
        private val pages = ArrayList<Place>()
        private val windows = java.util.WeakHashMap<WebView, () -> Unit>()
        /** Open connections (runtime.connect): id to the documents at its two ends. */
        private val ports = HashMap<String, Pair<String, List<String>>>()
        private var lastFromPage = 0L

        val popup = (action?.optString("default_popup")).orEmpty().let(::clean).ifEmpty { null }
        val options = (manifest.optJSONObject("options_ui")?.optString("page").orEmpty().ifEmpty { manifest.optString("options_page") }).let(::clean).ifEmpty { null }
        val hasWindow get() = popup != null || options != null || action != null
        val name: String by lazy { JSONObject(config).getJSONObject("manifest").optString("name") }

        /** The picture of its toolbar button (else its own), as Android can draw it: not SVG. */
        fun icon(): android.graphics.Bitmap? {
            val sets = listOfNotNull(action?.opt("default_icon"), manifest.opt("icons"))
            val paths = sets.flatMap { s -> if (s is JSONObject) s.keys().asSequence().sortedByDescending { it.toIntOrNull() ?: 0 }.map(s::optString).toList() else listOf(s.toString()) }
            for (p in paths) if (!p.endsWith(".svg", true)) runCatching { read(p)?.let { android.graphics.BitmapFactory.decodeByteArray(it, 0, it.size) } }.getOrNull()?.let { return it }
            return null
        }

        /** Its toolbar button: its window (a panel from the bottom, as a browser's pop-up over the page), else the click itself, else its settings. */
        fun press(activity: android.app.Activity) {
            if (popup != null) { granted = webs().firstOrNull()?.url; ExtensionActivity.open(activity, id, popup, sheet = true) }
            else if (action != null) { val w = webs().firstOrNull(); granted = w?.url; if (w != null) event("action.onClicked", JSONArray().put(tab(w))) else options?.let { ExtensionActivity.open(activity, id, it) } }
            else options?.let { ExtensionActivity.open(activity, id, it) }
        }

        private fun openOwn(path: String) { (webs().firstOrNull()?.context as? android.app.Activity)?.let { ExtensionActivity.open(it, id, path) } }

        /** The same functions as its service worker has, for its own pages only, before their scripts. */
        fun attachWindow(w: WebView, close: () -> Unit) {
            windows[w] = close
            WebViewCompat.addWebMessageListener(w, BRIDGE, setOf(origin)) { view, m, _, _, reply ->
                val o = JSONObject(m.data ?: return@addWebMessageListener)
                if (o.optString("k") == "bye") gone(o.optString("doc"))
                else if (o.optString("k") == "hello") pages += Place(reply, WeakReference(view), -2, o.optString("doc"), o.optString("url"))
                else pages.firstOrNull { it.doc == o.optString("doc") }?.let { receive(o, it) }
            }
            WebViewCompat.addDocumentStartJavaScript(w, setup(page = true), setOf(origin))
        }

        fun detachWindow(w: WebView) {
            windows.remove(w)
            closed(w)
        }

        /** A document is no longer there: its connections end, and nobody waits for its answers. */
        private fun gone(doc: String) {
            places.removeAll { it.doc == doc }
            pages.removeAll { it.doc == doc }
            closePorts(doc)
            for (rid in asked.filterValues { it == doc }.keys) { asked.remove(rid); waiting.remove(rid)?.invoke(null, "The message port closed before a response was received.") }
        }

        fun closed(w: WebView) {
            (places + pages).filter { it.web?.get().let { v -> v == null || v === w } }.forEach { gone(it.doc) }
            handlers.remove(w)
        }

        // ---- connections ----

        private fun send(doc: String, o: JSONObject) {
            if (doc.isEmpty()) tellWorker(o) else (pages + places).firstOrNull { it.doc == doc }?.reply?.postMessage(o.toString())
        }

        private fun port(op: String, pid: String) = JSONObject().put("k", "port").put("op", op).put("pid", pid)

        private fun closePorts(doc: String) {
            for ((pid, ends) in ports.toMap()) if (ends.first == doc || doc in ends.second) {
                val left = ends.second - doc
                // One of several at the other end: the connection goes on with the rest.
                if (ends.first != doc && left.isNotEmpty()) { ports[pid] = ends.first to left; continue }
                ports.remove(pid)
                (if (ends.first == doc) ends.second else listOf(ends.first)).forEach { send(it, port("close", pid)) }
            }
        }

        private fun sender(p: Place): JSONObject {
            val o = JSONObject().put("id", id).put("url", p.url).put("origin", Uri.parse(p.url).let { "${it.scheme}://${it.authority}" })
            val w = p.web?.get()
            if ((p.frame >= 0 || p.frame == IN_SITE) && w != null) o.put("frameId", if (p.frame == IN_SITE) 1 else p.frame).put("documentId", p.doc).put("documentLifecycle", "active").put("tab", tab(w))
            return o
        }
        private val alarms = HashMap<String, Pair<JSONObject, Runnable>>()

        private fun clean(path: String) = path.removePrefix("./").removePrefix("/")

        @Synchronized private fun read(path: String): ByteArray? = zip.getEntry(clean(path))?.let { e -> zip.getInputStream(e).use { it.readBytes() } }

        private fun text(path: String) = read(path)?.decodeToString().orEmpty()

        /** Its texts: its default language's, under them the phone's. */
        private fun messages(): JSONObject {
            val l = java.util.Locale.getDefault()
            val out = JSONObject()
            // Not `language`: Android 14 and earlier still say iw and in there for he and id.
            val lang = l.toLanguageTag().substringBefore('-')
            for (name in listOf(manifest.optString("default_locale", "en"), lang, "${lang}_${l.country}")) {
                val m = read("_locales/$name/messages.json")?.let { runCatching { JSONObject(it.decodeToString().removePrefix("\uFEFF")) }.getOrNull() } ?: continue
                for (k in m.keys()) out.put(k.lowercase(), m.getJSONObject(k).apply {
                    remove("description")
                    optJSONObject("placeholders")?.let { p -> put("placeholders", JSONObject().apply { for (n in p.keys()) put(n.lowercase(), p.get(n)) }) }
                })
            }
            return out
        }

        private val config: String by lazy {
            val shown = JSONObject(manifest.toString())
            for (k in listOf("name", "description", "short_name")) {
                val m = Regex("__MSG_(.+)__").matchEntire(shown.optString(k))?.groupValues?.get(1) ?: continue
                messages.optJSONObject(m.lowercase())?.let { shown.put(k, it.optString("message")) }
            }
            JSONObject().put("id", id).put("origin", origin).put("lang", java.util.Locale.getDefault().toLanguageTag()).put("manifest", shown).put("messages", messages).put("firefox", firefox).put("shared", shared).toString()
        }

        fun serve(url: Uri): WebResourceResponse? {
            val path = url.path ?: return null
            return when {
                path == "/__wx/relay.html" -> response(200, "text/html", asset("relay.html").toByteArray())
                path == "/__wx/before.js" -> response(200, "text/javascript", before().toByteArray())
                path.startsWith("/__wx/body/") -> bodies.remove(path.substringAfterLast('/'))?.let { WebResourceResponse("application/octet-stream", null, 200, "OK", mapOf("Cache-Control" to "no-store"), it.body) } ?: response(404, "text/plain", ByteArray(0))
                path == BACKGROUND -> response(200, "text/html", ("<!doctype html><meta charset=\"utf-8\"><body>" +
                    scripts.joinToString("") { "<script ${if (module) "type=\"module\" " else ""}src=\"/$it\"></script>" }).toByteArray())
                path == workerUrl -> response(200, "text/javascript", (
                    if (module) "import \"/__wx/before.js\";\nimport \"/$workerPath\";\n" else before() + "\n" + (listOfNotNull(workerPath) + scripts).joinToString("") { "importScripts(\"/$it\");\n" }).toByteArray())
                else -> read(path)?.let { response(200, TYPES[path.substringAfterLast('.').lowercase()] ?: "application/octet-stream", it) }
            }
        }

        private fun before() = "self.__wxConfig = $config;\n${asset("worker.js")}\n${asset("api.js")}"

        private fun asset(name: String) = app.assets.open("ext/$name").use { it.readBytes().decodeToString() }

        // ---- its service worker ----

        private var relay: WebView? = null

        /** Turned off, removed or replaced: its worker and timers end. Pages made before keep its scripts until they close. */
        fun stop() {
            observer?.let { runCatching { app.contentResolver.unregisterContentObserver(it) } }
            observer = null
            alarms.values.forEach { main.removeCallbacks(it.second) }
            alarms.clear()
            worker = null
            starting = false
            toWorker.clear()
            watches = false
            relay?.let { relays -= it; it.destroy() }
            relay = null
        }

        fun startWorker() {
            if (v2) { if (backgroundPage != null || scripts.isNotEmpty()) startPage(); return }
            if (workerPath == null && scripts.isEmpty()) return
            starting = true
            val w = WebView(app)
            relays += w
            relay = w
            w.settings.javaScriptEnabled = true
            w.settings.domStorageEnabled = true
            w.webViewClient = object : WebViewClient() {
                override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail) = RendererGone.survive()
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) = intercept(request)
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
            }
            WebViewCompat.addWebMessageListener(w, BRIDGE, setOf(origin)) { _, m, _, _, reply ->
                val o = JSONObject(m.data ?: return@addWebMessageListener)
                when (o.optString("k")) {
                    "ready" -> { Log.i(TAG, "extension $id: service worker running"); running(reply) }
                    "failed" -> {
                        Log.w(TAG, "extension $id: service worker failed: ${o.optString("e")}")
                        starting = false
                        toWorker.clear()
                        gone("")
                    }
                    else -> receive(o, Place(reply, null, -1, "", origin))
                }
            }
            w.loadUrl(Uri.parse("$origin/__wx/relay.html").buildUpon().appendQueryParameter("v", "$version-${file.name.hashCode()}-${app.packageManager.getPackageInfo(app.packageName, 0).lastUpdateTime}" +
                // Another address: the engine then takes the same script for a new worker, and ends the one running.
                if (restarts.isEmpty()) "" else "-${System.currentTimeMillis()}")
                .appendQueryParameter("worker", workerUrl).appendQueryParameter("type", if (module) "module" else "classic").build().toString())
        }

        private val restarts = ArrayDeque<Long>()

        /**
         * It asked to be started again (chrome.runtime.reload). uBlock Origin does so in its first run, and waits for it
         * before it loads anything. One that asks over and over stays as it is.
         */
        private fun restart() = main.post {
            if (all()[id] !== this) return@post
            val now = android.os.SystemClock.elapsedRealtime()
            restarts.removeAll { now - it > 60_000 }
            if (restarts.size >= MOST_RESTARTS) { Log.w(TAG, "extension $id: asks to start again too often"); return@post }
            restarts.addLast(now)
            Log.i(TAG, "extension $id: starts again, as it asked")
            stop()
            gone("")
            startWorker()
            // Its windows spoke with the background that is gone.
            windows.keys.toList().forEach { it.reload() }
        }

        private fun running(reply: JavaScriptReplyProxy) {
            worker = Place(reply, null, -1, "", origin)
            starting = false
            val prefs = app.getSharedPreferences("extensions", Context.MODE_PRIVATE)
            val before = prefs.getString(id, null)
            prefs.edit().putString(id, version).apply()
            if (before != version) event("runtime.onInstalled", JSONArray().put(JSONObject().put("reason", if (before == null) "install" else "update").put("previousVersion", before)))
            event("runtime.onStartup", JSONArray())
            toWorker.forEach(reply::postMessage)
            toWorker.clear()
        }

        /** The background page of a Manifest V2 extension; to the rest of it, it is what the service worker is. */
        private fun startPage() {
            starting = true
            val w = WebView(app)
            relays += w
            relay = w
            w.settings.javaScriptEnabled = true
            w.settings.domStorageEnabled = true
            w.webViewClient = object : WebViewClient() {
                override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail) = RendererGone.survive()
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) = intercept(request) ?: crossSite(request)
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
            }
            WebViewCompat.addWebMessageListener(w, BRIDGE, setOf(origin)) { _, m, _, isMain, reply ->
                val o = JSONObject(m.data ?: return@addWebMessageListener)
                when {
                    !isMain || o.optString("k") in listOf("hello", "bye") -> Unit
                    o.optString("k") == "loaded" -> { Log.i(TAG, "extension $id: background page running"); running(reply) }
                    else -> receive(o, Place(reply, null, -1, "", origin))
                }
            }
            WebViewCompat.addDocumentStartJavaScript(w, setup(page = true, background = true), setOf(origin))
            w.loadUrl(origin + (backgroundPage?.let { "/$it" } ?: BACKGROUND))
        }

        /** XMLHttpRequest to other sites from the extension's own pages, as far as its permissions go: the engine would hold it to the site's CORS rules. */
        fun crossSite(request: WebResourceRequest): WebResourceResponse? {
            val url = request.url.toString()
            if (request.isForMainFrame || request.method != "GET" || request.requestHeaders.keys.none { it.equals("Origin", true) } || hosts.none { it.containsMatchIn(url) }) return null
            return runCatching {
                val h = JSONObject().apply { for ((k, v) in request.requestHeaders) if (!k.equals("Origin", true) && !k.equals("Referer", true)) put(k, v) }
                val a = open(JSONObject().put("url", url).put("method", "GET").put("headers", h))
                val got = a.headers.let { o -> o.keys().asSequence().associateWith { o.getString(it) } }
                val type = got.entries.firstOrNull { it.key.equals("content-type", true) }?.value.orEmpty()
                WebResourceResponse(type.substringBefore(';').trim().ifEmpty { "application/octet-stream" }, Regex("charset=([^;]+)", RegexOption.IGNORE_CASE).find(type)?.groupValues?.get(1)?.trim('"', ' '),
                    a.status.takeIf { it !in 300..399 } ?: 200, "OK", got.filterKeys { !it.startsWith("access-control-", true) } + mapOf("Access-Control-Allow-Origin" to origin, "Access-Control-Allow-Credentials" to "true", "Access-Control-Expose-Headers" to "*"),
                    a.body)
            }.onFailure { Log.w(TAG, "extension $id: $url: $it") }.getOrNull()
        }

        /** The site's page went to another address, or finished loading: told as Chrome tells it, as far as the app knows. */
        private fun moved(w: WebView, p: Place, done: Boolean) {
            val at = JSONObject().put("tabId", tabId(w)).put("frameId", p.frame).put("parentFrameId", if (p.frame == 0) -1 else 0).put("url", p.url).put("timeStamp", System.currentTimeMillis())
            if (p.frame == 0) event("tabs.onUpdated", JSONArray().put(tabId(w)).put(JSONObject().put("status", if (done) "complete" else "loading").apply { if (!done && seesAddress(p.url)) put("url", p.url) }).put(tab(w).apply { if (seesAddress(p.url)) put("url", p.url) }))
            for (n in if (done) listOf("onCompleted") else listOf("onBeforeNavigate", "onCommitted")) event("webNavigation.$n", JSONArray().put(JSONObject(at.toString()).put("transitionType", "link").put("transitionQualifiers", JSONArray())))
        }

        private fun tellWorker(o: JSONObject) {
            val w = worker
            if (w == null) { if (starting) toWorker.addLast(o.toString()) } else w.reply.postMessage(o.toString())
        }

        private fun event(name: String, args: JSONArray) = tellWorker(JSONObject().put("k", "event").put("name", name).put("args", args))

        /** chrome.* and the way to the app, for a content script's world or for a page of the extension. */
        private fun setup(page: Boolean, background: Boolean = false, bridge: String = BRIDGE) = """
            (function(){
              var doc = Array.from(crypto.getRandomValues(new Uint8Array(16)), function(b){ return b.toString(16).padStart(2, '0'); }).join('').toUpperCase();
              var wx = globalThis.__wxSetup = {worker: false, page: $page, config: $config, send: function(o){ o.doc = doc; $bridge.postMessage(JSON.stringify(o)); }};
              $bridge.onmessage = function(e){ wx.receive(JSON.parse(e.data)); };
              wx.config.background = $background;
              wx.send({k: 'hello', url: location.href});
              addEventListener('pagehide', function(e){ if (!e.persisted) wx.send({k: 'bye'}); });
              addEventListener('load', function(){ setTimeout(function(){ wx.send({k: 'loaded'}); }, 0); });
            })();
        """.trimIndent() + "\n" + asset("api.js")

        // ---- its content scripts ----

        fun install(w: WebView) {
            val any = setOf("*")
            val world = WebViewCompat.getExecutionWorld(w, "ext-$id")
            WebViewCompat.addWebMessageListener(w, BRIDGE, any, world) { view, m, _, isMain, reply ->
                val o = JSONObject(m.data ?: return@addWebMessageListener)
                if (o.optString("k") == "bye") gone(o.optString("doc"))
                else if (o.optString("k") == "hello") {
                    places.filter { it.web?.get().let { v -> v == null || (isMain && v === view) } }.forEach { gone(it.doc) }
                    if (isMain) pages.filter { it.frame == IN_SITE && it.web?.get().let { v -> v == null || v === view } }.forEach { gone(it.doc) }
                    val p = Place(reply, WeakReference(view), if (isMain) 0 else (places.maxOfOrNull { it.frame } ?: 0) + 1, o.optString("doc"), o.optString("url"))
                    places += p
                    if (isMain) addresses[tabId(view)] = p.url
                    moved(view, p, done = false)
                } else if (o.optString("k") == "loaded") places.firstOrNull { it.doc == o.optString("doc") }?.let { moved(view, it, done = true) }
                else places.firstOrNull { it.doc == o.optString("doc") }?.let { receive(o, Place(reply, it.web, it.frame, it.doc, it.url)) }
            }
            attachFrames(w)
            // Not in the extensions' own pages inside a site.
            WebViewCompat.addJavaScriptOnEvent(w, "if (!location.hostname.endsWith('$SUFFIX')) {\n${setup(page = false)}\n}", WebViewCompat.INJECTION_EVENT_DOCUMENT_START, any, world)
            manifest.optJSONArray("content_scripts")?.let { for (i in 0 until it.length()) add(w, it.getJSONObject(i), entryNames[i]) }
            handlers[w] = HashMap<String, List<ScriptHandler>>().also { h -> for (id in registered.keys()) h[id] = add(w, registered.getJSONObject(id)) }
        }

        /** Its own page shown inside a site's (a picker, a panel): the same functions as its windows have. */
        private fun attachFrames(w: WebView) {
            // A name of its own: in a site's WebView all the extensions' pages share one world, and a
            // name given twice there throws (an app with two extensions closed as it opened, 2026-12-17).
            val bridge = BRIDGE + id.filter { it.isLetterOrDigit() } + id.hashCode().toUInt()
            WebViewCompat.addWebMessageListener(w, bridge, setOf(origin)) { view, m, _, isMain, reply ->
                val o = JSONObject(m.data ?: return@addWebMessageListener)
                if (isMain) return@addWebMessageListener
                if (o.optString("k") == "bye") gone(o.optString("doc"))
                else if (o.optString("k") == "hello") pages += Place(reply, WeakReference(view), IN_SITE, o.optString("doc"), o.optString("url"))
                else pages.firstOrNull { it.doc == o.optString("doc") }?.let { receive(o, it) }
            }
            WebViewCompat.addDocumentStartJavaScript(w, setup(page = true, bridge = bridge), setOf(origin))
        }

        // ---- the long-press menu ----

        private val menuFile get() = File(File(app.filesDir, "extensions-data").apply { mkdirs() }, "$id.menus.json")
        /** In the order they were added. A service worker adds them once, when it is installed; a background page at each start. */
        private val menus: LinkedHashMap<String, JSONObject> = LinkedHashMap<String, JSONObject>().apply {
            if (!v2) runCatching { JSONObject(menuFile.readText()) }.getOrNull()?.takeIf { it.optString("version") == version }?.getJSONArray("items")?.let { l ->
                for (i in 0 until l.length()) put(l.getJSONObject(i).getString("id"), l.getJSONObject(i))
            }
        }

        private fun saveMenus() { if (!v2) runCatching { menuFile.writeText(JSONObject().put("version", version).put("items", JSONArray(menus.values)).toString()) } }

        private fun removeMenu(item: String) {
            menus.remove(item)
            menus.values.filter { it.optString("parentId") == item }.map { it.getString("id") }.forEach(::removeMenu)
        }

        fun menuItems(parent: String?, u: LongPressMenu.Under): List<MenuItem> = menus.values.filter { it.optString("parentId") == parent.orEmpty() && fits(it, u) }.mapNotNull { m ->
            val item = m.getString("id")
            val more = menus.values.any { it.optString("parentId") == item }
            if (m.optString("type") == "separator" || (more && menuItems(item, u).isEmpty())) return@mapNotNull null
            val title = m.optString("title").replace("%s", u.selection.take(40)).replace(Regex("&(.)"), "$1")
            MenuItem(item, (if (m.optBoolean("checked")) "✓ " else "") + title + if (more) " …" else "", m.optBoolean("enabled", true), more)
        }

        private fun fits(m: JSONObject, u: LongPressMenu.Under): Boolean {
            if (!m.optBoolean("visible", true)) return false
            val contexts = m.optJSONArray("contexts").strings().ifEmpty { listOf("page") }
            val here = listOfNotNull("link".takeIf { u.link.isNotEmpty() }, u.media.ifEmpty { null }, "selection".takeIf { u.selection.isNotEmpty() }, "editable".takeIf { u.editable }).ifEmpty { listOf("page") }
            if ("all" !in contexts && here.none { it in contexts }) return false
            fun matches(k: String, urls: List<String>) = m.optJSONArray(k).strings().let { l -> l.isEmpty() || l.mapNotNull(UserScripts::matchPattern).any { p -> urls.any { Regex(p).containsMatchIn(it) } } }
            return matches("documentUrlPatterns", listOf(u.page)) && matches("targetUrlPatterns", listOf(u.src, u.link).filter { it.isNotEmpty() })
        }

        fun menuClicked(w: WebView, item: String, u: LongPressMenu.Under) {
            val m = menus[item] ?: return
            granted = u.page
            val was = m.optBoolean("checked")
            val info = JSONObject().put("menuItemId", m.opt("key") ?: item).put("pageUrl", u.page).put("frameId", 0).put("editable", u.editable).put("modifiers", JSONArray()).put("button", 0)
            m.opt("parentKey")?.let { info.put("parentMenuItemId", it) }
            if (u.link.isNotEmpty()) info.put("linkUrl", u.link).put("linkText", u.linkText)
            if (u.media.isNotEmpty()) info.put("mediaType", u.media).put("srcUrl", u.src)
            if (u.selection.isNotEmpty()) info.put("selectionText", u.selection)
            when (m.optString("type")) {
                "checkbox" -> m.put("checked", !was)
                "radio" -> { menus.values.filter { it.optString("type") == "radio" && it.optString("parentId") == m.optString("parentId") }.forEach { it.put("checked", it === m) } }
            }
            if (m.optString("type") in listOf("checkbox", "radio")) { info.put("wasChecked", was).put("checked", m.optBoolean("checked")); saveMenus() }
            // Where the finger was, for the extension's scripts in the page: on a computer the right click told them.
            if (u.x >= 0) inTab(tabId(w), JSONObject().put("frameId", 0)).forEach { send(it.doc, JSONObject().put("k", "press").put("x", u.x).put("y", u.y)) }
            event("contextMenus.onClicked", JSONArray().put(info).put(tab(w)))
        }

        // ---- where it may act ----

        /** The page its button or menu item was last used on: `activeTab` opens that one to it, until it is left. */
        private var granted: String? = null

        /** Its host permissions cover the address. */
        fun mayTouch(url: String) = hosts.any { it.containsMatchIn(url) }
        private fun mayAct(url: String) = mayTouch(url) || (asks("activeTab") && url == granted)
        private fun asks(p: String) = manifest.optJSONArray("permissions").strings().contains(p)

        fun isWorker(path: String) = path == workerUrl || path.startsWith("/__wx/")

        /** A file of the extension that the page asking may use. */
        fun opens(request: WebResourceRequest, from: String?): Boolean {
            val path = request.url.path.orEmpty()
            val page = from ?: return false
            if (!accessible(path, page)) return false
            // Some guard them further by their own rule (a secret in the address).
            return !watches || decide(JSONObject().put("url", request.url.toString()).put("method", "GET").put("type", "other").put("tabId", -1).put("frameId", 0).put("parentFrameId", -1)
                .put("originUrl", page).put("documentUrl", page).put("timeStamp", System.currentTimeMillis()), wait = true)?.statusCode != 403
        }

        /** One without a new page loaded (a site that changes its address itself). */
        fun wentTo(w: WebView, url: String) {
            val p = places.firstOrNull { it.frame == 0 && it.web?.get() === w } ?: return
            if (p.url == url) return
            p.url = url
            val at = JSONObject().put("tabId", tabId(w)).put("frameId", 0).put("parentFrameId", -1).put("url", url).put("timeStamp", System.currentTimeMillis()).put("transitionType", "link").put("transitionQualifiers", JSONArray())
            event("webNavigation.onHistoryStateUpdated", JSONArray().put(at))
            event("tabs.onUpdated", JSONArray().put(tabId(w)).put(JSONObject().apply { if (seesAddress(url)) put("url", url) }).put(tab(w)))
        }

        private fun seesAddress(url: String) = asks("tabs") || mayAct(url)

        /**
         * Per entry of the manifest's content scripts, the names it may declare that another entry uses. In a browser the
         * entries share their top level; here each runs inside an `if` (its addresses), which keeps `const`, `let` and
         * `class` to itself (TWP, a translator, found none of its own settings, 2026-12-28).
         */
        private val entryNames: List<Set<String>> by lazy {
            val codes = manifest.optJSONArray("content_scripts")?.let { l -> (0 until l.length()).map { l.getJSONObject(it) } }.orEmpty()
                .map { e -> if (e.optString("world") == "MAIN") "" else e.optJSONArray("js").strings().joinToString("\n;\n", transform = ::text) }
            SharedNames.of(codes)
        }

        /** One entry of content scripts into [w]'s pages, from the next page on; [names]: see [entryNames]. */
        private fun add(w: WebView, e: JSONObject, names: Set<String> = emptySet()): List<ScriptHandler> = buildList {
                val any = setOf("*")
                val world = WebViewCompat.getExecutionWorld(w, "ext-$id")
                val page = WebViewCompat.getExecutionWorld(w, "")
                val inWorld = if (e.optString("world") == "MAIN") page else world
                val test = condition(e)
                val css = e.optJSONArray("css").strings().joinToString("\n") { text(it) }
                if (css.isNotEmpty()) {
                    val sheet = css.replace("__MSG_@@extension_id__", id).replace("chrome-extension://$id", origin)
                    this += WebViewCompat.addJavaScriptOnEvent(w, "if ($test) { (function(){ var s = new CSSStyleSheet({baseURL: ${JSONObject.quote("$origin/")}}); s.replaceSync(${JSONObject.quote(sheet)}); document.adoptedStyleSheets.push(s); })(); }",
                        WebViewCompat.INJECTION_EVENT_DOCUMENT_START, any, world)
                }
                val own = (e.optJSONArray("js").strings().map(::text) + e.optJSONArray("code").strings()).joinToString("\n;\n")
                if (own.isEmpty()) return@buildList
                val code = SharedNames.export(names) + own
                val start = e.optString("run_at") == "document_start"
                val idle = !start && e.optString("run_at") != "document_end"
                val body = if (idle) "setTimeout(function(){\n$code\n}, 0);" else code
                this += WebViewCompat.addJavaScriptOnEvent(w, "if ($test) {\n$body\n}",
                    if (start) WebViewCompat.INJECTION_EVENT_DOCUMENT_START else WebViewCompat.INJECTION_EVENT_DOCUMENT_END, any, inWorld)
        }

        // ---- scripts it registers while it runs (chrome.scripting), kept until its next version ----

        private val handlers = java.util.WeakHashMap<WebView, HashMap<String, List<ScriptHandler>>>()
        private val registeredFile get() = File(File(app.filesDir, "extensions-data").apply { mkdirs() }, "$id.scripts.json")
        private var registered: JSONObject = runCatching { JSONObject(registeredFile.readText()) }.getOrNull()?.takeIf { it.optString("version") == version }?.getJSONObject("scripts") ?: JSONObject()

        private fun register(list: JSONArray) {
            val first = !registeredFile.exists()
            for (i in 0 until list.length()) {
                val s = list.getJSONObject(i)
                val e = JSONObject().put("js", s.optJSONArray("js")).put("code", s.optJSONArray("code")).put("css", s.optJSONArray("css")).put("matches", s.optJSONArray("matches"))
                    .put("exclude_matches", s.optJSONArray("excludeMatches")).put("all_frames", s.optBoolean("allFrames")).put("run_at", s.optString("runAt")).put("world", s.optString("world")).put("as", s)
                val sid = s.getString("id")
                if (registered.optJSONObject(sid)?.toString() == e.toString()) continue
                registered.put(sid, e)
                for ((w, h) in handlers.toMap()) runCatching { h.remove(sid)?.forEach(ScriptHandler::remove); h[sid] = add(w, e) }.onFailure { Log.w(TAG, "extension $id: $sid: $it") }
            }
            saveRegistered()
            Log.i(TAG, "extension $id: registered ${registered.keys().asSequence().toList()}")
            // Added just now: the page open already has none of them.
            if (first) webs().forEach { it.reload() }
        }

        private fun unregister(ids: List<String>?) {
            for (sid in ids ?: registered.keys().asSequence().toList()) {
                registered.remove(sid)
                for (h in handlers.values) runCatching { h.remove(sid)?.forEach(ScriptHandler::remove) }
            }
            if (registeredFile.exists()) saveRegistered()
        }

        private fun saveRegistered() { runCatching { registeredFile.writeText(JSONObject().put("version", version).put("scripts", registered).toString()) } }

        /** The frames a `target` names. */
        private fun targets(t: JSONObject): List<Place> {
            val frames = t.optJSONArray("frameIds")?.let { l -> (0 until l.length()).map { l.optInt(it) } }
            val docs = t.optJSONArray("documentIds")?.strings()
            return places.filter { p ->
                val w = p.web?.get()
                w != null && tabId(w) == t.optInt("tabId") && mayAct(p.url) && when {
                    docs != null -> p.doc in docs
                    frames != null -> p.frame in frames
                    else -> t.optBoolean("allFrames") || p.frame == 0
                }
            }
        }

        /** Whether the entry runs in a page: its addresses, and only the page itself unless it asks for frames. */
        private fun condition(e: JSONObject): String {
            fun list(k: String) = JSONArray(e.optJSONArray(k).strings().mapNotNull(UserScripts::matchPattern)).toString()
            val frames = if (e.optBoolean("all_frames")) "" else "window.top === window && "
            return "${frames}location.protocol.indexOf('http') === 0 && !location.hostname.endsWith('$SUFFIX') && ${list("matches")}.some(function(r){ return new RegExp(r).test(location.href); }) && " +
                "!${list("exclude_matches")}.some(function(r){ return new RegExp(r).test(location.href); })"
        }

        // ---- what they ask for ----

        private fun receive(o: JSONObject, from: Place) {
            when (o.optString("k")) {
                "call" -> {
                    val rid = o.getInt("rid")
                    val answer = { v: Any?, error: String? ->
                        main.post { from.reply.postMessage(JSONObject().put("k", "reply").put("rid", rid).apply { if (error != null) put("e", error) else if (v != null) put("v", v) }.toString()) }
                        Unit
                    }
                    runCatching { call(o.getString("m"), o.optJSONObject("a") ?: JSONObject(), from, answer) }
                        .onFailure { Log.w(TAG, "extension $id: ${o.optString("m")}: $it"); answer(null, it.toString()) }
                }
                "reply" -> waiting.remove(o.getInt("rid").also(asked::remove))?.invoke(o.opt("v"), o.optString("e").ifEmpty { null })
                "log" -> Log.w(TAG, "extension $id: ${o.optString("t").take(1500)}")
            }
        }

        /** [doc]: the document asked; "" is the background. */
        private fun ask(doc: String, data: Any?, sender: JSONObject, answer: (Any?, String?) -> Unit) {
            val rid = nextCall++
            waiting[rid] = answer
            asked[rid] = doc
            send(doc, JSONObject().put("k", "msg").put("rid", rid).put("data", data).put("sender", sender))
        }

        private fun askAll(to: List<String>, data: Any?, sender: JSONObject, answer: (Any?, String?) -> Unit) {
            if (to.isEmpty()) { answer(null, "Could not establish connection. Receiving end does not exist."); return }
            var left = to.size
            var done = false
            var refused: String? = null
            var heard = false
            for (t in to) ask(t, data, sender) { v, e ->
                left--
                if (e == null) heard = true else refused = e
                // Nothing to say is an answer too, unless all of them were gone.
                if (!done && (v != null || left == 0)) { done = true; answer(v, if (v != null || heard) null else refused) }
            }
        }

        private fun inTab(tab: Int, o: JSONObject) = places.filter { p ->
            val w = p.web?.get()
            w != null && tabId(w) == tab && (!o.has("frameId") || o.optInt("frameId") == p.frame) && (!o.has("documentId") || o.optString("documentId") == p.doc)
        }

        private fun tab(w: WebView) = JSONObject().put("id", tabId(w)).put("index", 0).put("windowId", 1).put("active", true).put("highlighted", true).put("pinned", false)
            .put("incognito", false).put("discarded", false).put("status", "complete").apply { val u = w.url.orEmpty(); if (seesAddress(u)) put("url", u).put("title", w.title.orEmpty()) }
            .put("audible", false).put("mutedInfo", JSONObject().put("muted", WebViewFeature.isFeatureSupported(WebViewFeature.MUTE_AUDIO) && muted(w)))

        /** A page closed a moment ago has no engine behind it any more, and asking it throws. */
        private fun muted(w: WebView) = runCatching { WebViewCompat.isAudioMuted(w) }.getOrDefault(false)

        /** Its background, when it has one and is not the one asking. */
        private fun background(from: Place) = if (from.frame != -1 && (worker != null || starting)) listOf("") else emptyList()

        private fun call(m: String, a: JSONObject, from: Place, answer: (Any?, String?) -> Unit) {
            when (m) {
                "runtime.sendMessage" -> {
                    if (from.frame >= 0) lastFromPage = android.os.SystemClock.elapsedRealtime()
                    val to = pages.map { it.doc }.filter { it != from.doc } + background(from)
                    askAll(to, a.opt("data"), sender(from), answer)
                }
                "tabs.sendMessage" -> {
                    val o = a.optJSONObject("o") ?: JSONObject()
                    askAll(inTab(a.optInt("id"), o).map { it.doc }, a.opt("data"), sender(from), answer)
                }
                "port.open" -> {
                    val pid = a.getString("pid")
                    val to = if (a.has("tab")) inTab(a.getInt("tab"), a).map { it.doc } else pages.map { it.doc }.filter { it != from.doc } + background(from)
                    if (to.isEmpty()) send(from.doc, port("close", pid).put("e", "Could not establish connection. Receiving end does not exist."))
                    else { ports[pid] = from.doc to to; to.forEach { send(it, port("connect", pid).put("name", a.optString("name")).put("sender", sender(from))) } }
                    answer(null, null)
                }
                "port.post" -> {
                    ports[a.getString("pid")]?.let { (one, others) -> (if (from.doc == one) others else listOf(one)).forEach { send(it, port("msg", a.getString("pid")).put("data", a.opt("data"))) } }
                    answer(null, null)
                }
                "port.close" -> {
                    val pid = a.getString("pid")
                    ports[pid]?.let { (one, others) ->
                        val left = others - from.doc
                        // One of several at the other end let go: the connection goes on with the rest.
                        if (from.doc != one && left.isNotEmpty()) ports[pid] = one to left
                        else { ports.remove(pid); (if (from.doc == one) others else listOf(one)).forEach { send(it, port("close", pid)) } }
                    }
                    answer(null, null)
                }
                "window.close" -> { from.web?.get()?.let { windows[it]?.invoke() }; answer(null, null) }
                // Only as an answer to the user: from its own page, or just after one of its buttons in the site.
                "runtime.openOptions" -> {
                    if (options != null && (from.frame == -2 || android.os.SystemClock.elapsedRealtime() - lastFromPage < 3000)) openOwn(options)
                    answer(null, null)
                }
                "runtime.reload" -> restart()
                "tabs.query" -> {
                    val urls = (a.optJSONArray("url")?.strings() ?: listOfNotNull(a.optString("url").ifEmpty { null })).takeIf { a.has("url") && !a.isNull("url") }?.mapNotNull(UserScripts::matchPattern)?.map(::Regex)
                    val found = webs().map(::tab).filterIndexed { i, t ->
                        // The page in front is the active one; the others are under it.
                        t.put("active", i == 0).put("highlighted", i == 0).put("index", i)
                        fun same(k: String) = !a.has(k) || a.isNull(k) || a.optBoolean(k) == t.optBoolean(k)
                        same("active") && same("highlighted") && same("pinned") && same("audible") && same("discarded") &&
                            (!a.has("status") || a.optString("status") == t.optString("status")) &&
                            (a.isNull("windowId") || a.optInt("windowId") in listOf(1, -2)) &&
                            (urls == null || (t.has("url") && urls.any { it.containsMatchIn(t.getString("url")) }))
                    }
                    answer(JSONArray(found), null)
                }
                "tabs.get" -> webs().firstOrNull { tabId(it) == a.optInt("id") }?.let { answer(tab(it), null) } ?: answer(null, "No tab with id: ${a.optInt("id")}.")
                "i18n.detectLanguage" -> thread(name = "wrappli-language") {
                    val found = TextLanguage.of(app, a.optString("text"))
                    answer(JSONObject().put("isReliable", (found.firstOrNull()?.second ?: 0f) >= SURE)
                        .put("languages", JSONArray(found.take(3).map { (l, c) -> JSONObject().put("language", l).put("percentage", (c * 100).toInt()) })), null)
                }
                // By the page's text, else by what the page says of itself.
                "tabs.detectLanguage" -> {
                    val w = webs().firstOrNull { a.isNull("id") || tabId(it) == a.optInt("id") }
                    if (w == null) answer(null, "No tab with id: ${a.optInt("id")}.")
                    else w.evaluateJavascript("JSON.stringify([document.documentElement.lang || '', document.body ? document.body.innerText.trim().slice(0, 2000) : ''])") { r ->
                        thread(name = "wrappli-language") {
                            val said = runCatching { JSONArray(JSONArray("[$r]").getString(0)) }.getOrNull()
                            val sure = TextLanguage.of(app, said?.optString(1).orEmpty()).firstOrNull()?.takeIf { it.second >= SURE }?.first
                            answer(sure ?: said?.optString(0)?.ifBlank { null }?.let(TextLanguage::chromeTag) ?: "und", null)
                        }
                    }
                }
                // Mostly a welcome page after it was added: not opened.
                "tabs.update" -> {
                    val w = webs().firstOrNull { a.isNull("id") || tabId(it) == a.optInt("id") }
                    val o = a.getJSONObject("o")
                    if (w != null && o.has("muted") && WebViewFeature.isFeatureSupported(WebViewFeature.MUTE_AUDIO)) {
                        if (muted(w) != o.getBoolean("muted")) Log.i(TAG, "extension $id: ${if (o.getBoolean("muted")) "muted" else "unmuted"} the app")
                        runCatching { WebViewCompat.setAudioMuted(w, o.getBoolean("muted")) }
                    }
                    answer(w?.let(::tab), null)
                }
                "tabs.create" if pages.isNotEmpty() -> {
                    val url = Uri.parse(a.optString("url"))
                    if (url.host == "$id$SUFFIX") openOwn(url.toString().substringAfter("$origin/"))
                    else if (url.scheme == "https") (webs().firstOrNull()?.context as? android.app.Activity)?.let { runCatching { it.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, url)) } }
                    answer(JSONObject().put("id", -1).put("url", url.toString()), null)
                }
                "tabs.create" -> { Log.i(TAG, "extension $id: wants to open ${a.optString("url")}"); answer(JSONObject().put("id", -1).put("url", a.optString("url")), null) }
                // The site's policy refused a frame of this extension (its page in the site, as uBlock's picker): from
                // now on the app lets such frames into this site's pages ([ExtensionFrames]), starting with a reload.
                "frames.refused" -> {
                    val w = from.web?.get()
                    val host = Uri.parse(a.optString("page")).host?.lowercase().orEmpty()
                    if (w != null && ExtensionFrames.learn(app, host)) w.reload()
                    answer(null, null)
                }
                "tabs.reload" -> { webs().filter { a.isNull("id") || tabId(it) == a.optInt("id") }.forEach { it.reload() }; answer(null, null) }
                "scripting.register" -> { register(a.getJSONArray("scripts")); answer(null, null) }
                "scripting.unregister" -> { unregister(a.optJSONArray("ids")?.strings()); answer(null, null) }
                "scripting.registered" -> {
                    val ids = a.optJSONArray("ids")?.strings()
                    answer(JSONArray(registered.keys().asSequence().filter { ids == null || it in ids }.map { registered.getJSONObject(it).getJSONObject("as") }.toList()), null)
                }
                "scripting.css" -> {
                    val css = a.optString("css") + a.optJSONArray("files").strings().joinToString("\n") { text(it) }
                    val q = JSONObject.quote(css)
                    val js = if (a.getBoolean("on")) "(function(){ var m = globalThis.__wxCss = globalThis.__wxCss || new Map(); if (m.has($q)) return; var s = new CSSStyleSheet(); s.replaceSync($q); m.set($q, s); document.adoptedStyleSheets.push(s); (globalThis.__wxRoots || []).forEach(function(w){ var r = w.deref(); if (r) r.adoptedStyleSheets = r.adoptedStyleSheets.concat([s]); }); })()"
                        else "(function(){ var m = globalThis.__wxCss, s = m && m.get($q); if (!s) return; m.delete($q); document.adoptedStyleSheets = document.adoptedStyleSheets.filter(function(x){ return x !== s; }); (globalThis.__wxRoots || []).forEach(function(w){ var r = w.deref(); if (r) r.adoptedStyleSheets = r.adoptedStyleSheets.filter(function(x){ return x !== s; }); }); })()"
                    targets(a.getJSONObject("target")).forEach { it.reply.executeJavaScript(js, quiet) }
                    answer(null, null)
                }
                "scripting.execute" -> {
                    val code = a.optString("code").ifEmpty { a.optJSONArray("files").strings().joinToString("\n;\n") { text(it) } }
                    val to = targets(a.getJSONObject("target"))
                    val mainWorld = a.optString("world") == "MAIN"
                    if (to.isEmpty()) { answer(null, "No frame to run in."); return }
                    val results = JSONArray()
                    var left = to.size
                    for (p in to) {
                        val done = { v: String? ->
                            results.put(JSONObject().put("frameId", p.frame).put("documentId", p.doc).put("result", v?.let { runCatching { org.json.JSONTokener(it).nextValue() }.getOrNull() } ?: JSONObject.NULL))
                            if (--left == 0) answer(results, null)
                        }
                        val w = p.web?.get()
                        if (mainWorld && p.frame == 0 && w != null) w.evaluateJavascript(code) { done(it) }
                        else if (mainWorld) done(null)
                        else p.reply.executeJavaScript(code, object : WebViewOutcomeReceiver<String, JavaScriptExecutionException> {
                            override fun onResult(result: String?) = done(result)
                            override fun onError(error: JavaScriptExecutionException) { Log.w(TAG, "extension $id: $error"); done(null) }
                        })
                    }
                }
                "inject" -> {
                    val path = Uri.decode(a.getString("path"))
                    val w = from.web?.get()
                    when {
                        // evaluateJavascript reaches the page itself only, not its frames.
                        w == null || from.frame != 0 -> answer(null, "only in the page itself")
                        !accessible(path, from.url) -> answer(null, "$path is not in web_accessible_resources")
                        else -> read(path)?.let { w.evaluateJavascript(it.decodeToString().removePrefix("\uFEFF")) { Log.i(TAG, "extension $id: $path ran in the page"); answer(null, null) } } ?: answer(null, "no $path")
                    }
                }
                "file" -> {
                    val path = Uri.decode(a.getString("path"))
                    // A picture the site may have put there itself: only what the site may see.
                    if (a.optBoolean("seen") && !accessible(path, from.url)) { answer(null, "$path is not in web_accessible_resources"); return }
                    read(path)?.let { answer(JSONObject().put("type", TYPES[path.substringAfterLast('.').lowercase()] ?: "application/octet-stream").put("body", Base64.encodeToString(it, Base64.NO_WRAP)), null) }
                        ?: answer(null, "no $path")
                }
                "menus.create" -> {
                    val item = a.getJSONObject("o")
                    menus[item.getString("id")] = item
                    saveMenus(); answer(null, null)
                }
                "menus.update" -> {
                    val item = menus[a.getString("id")]
                    if (item == null) { answer(null, "Cannot find menu item with id ${a.getString("id")}"); return }
                    val o = a.getJSONObject("o")
                    for (k in o.keys()) item.put(k, o.get(k))
                    saveMenus(); answer(null, null)
                }
                "menus.remove" -> { removeMenu(a.getString("id")); saveMenus(); answer(null, null) }
                "menus.removeAll" -> { menus.clear(); saveMenus(); answer(null, null) }
                "webRequest.on" -> { watches = true; Log.i(TAG, "extension $id: asked about requests from now on"); answer(null, null) }
                "action.setBadge" -> { badge = a.getString("text"); Log.i(TAG, "extension $id: badge $badge"); answer(null, null) }
                "action.getBadge" -> answer(badge, null)
                "storage.get" -> {
                    val n = a.getString("area")
                    val all = area(n)
                    val keys = a.optJSONArray("keys")?.strings() ?: all.keys().asSequence().toList()
                    val there = keys.filter(all::has)
                    val large = JSONArray()
                    val o = JSONObject()
                    for (k in there) { val v = all.get(k); if (v is Large) large.put(v.note(n).put("k", k)) else o.put(k, v) }
                    if (large.length() > 0) o.put("__wxLarge", large)
                    answer(o, null)
                }
                // Pieces of large values: on the disk's thread, in the order they came.
                "storage.part" -> {
                    val n = a.getString("area")
                    val value = a.getString("id")
                    val i = a.getInt("i")
                    piece(n, value, i)
                    area(n)
                    val text = a.getString("text")
                    disk.execute { runCatching { writePiece(n, value, i, text) }.fold({ answer(null, null) }, { answer(null, it.toString()) }) }
                }
                "storage.read" -> {
                    val n = a.getString("area")
                    val value = a.getString("id")
                    val i = a.getInt("i")
                    piece(n, value, i)
                    disk.execute { runCatching { readPiece(n, value, i) }.fold({ answer(it, null) }, { answer(null, it.toString()) }) }
                }
                "storage.set" -> {
                    val n = a.getString("area")
                    val v = a.getJSONObject("values")
                    val large = a.optJSONArray("large")?.let { l -> (0 until l.length()).map(l::getJSONObject) }.orEmpty()
                    change(n, v.keys().asSequence().associateWith { v.get(it) } + large.associate { it.getString("k") to Large(it.getString("id"), it.getInt("n")) })
                    disk.execute { answer(null, null) }
                }
                "storage.remove" -> { change(a.getString("area"), a.getJSONArray("keys").strings().associateWith { null }); answer(null, null) }
                "storage.clear" -> { val n = a.getString("area"); change(n, area(n).keys().asSequence().toList().associateWith { null }); answer(null, null) }
                "alarms.create" -> { alarm(a.getString("name"), a.getJSONObject("o")); answer(null, null) }
                "alarms.clear" -> answer(alarms.remove(a.getString("name"))?.let { main.removeCallbacks(it.second); true } ?: false, null)
                "alarms.clearAll" -> { alarms.values.forEach { main.removeCallbacks(it.second) }; alarms.clear(); answer(true, null) }
                "alarms.get" -> answer(alarms[a.getString("name")]?.first, null)
                "alarms.getAll" -> answer(JSONArray(alarms.values.map { it.first }), null)
                "fetch" -> thread(name = "wrappli-ext-fetch") { runCatching { open(a) }.fold({ answer(keep(it), null) }, { answer(null, it.toString()) }) }
                else -> answer(null, "$m is not supported")
            }
        }

        /** The files the extension lets pages of [url]'s site use. */
        private fun accessible(path: String, url: String): Boolean {
            val list = manifest.optJSONArray("web_accessible_resources") ?: return false
            fun named(r: String) = Regex(clean(r).split("*").joinToString(".*") { Regex.escape(it) }).matches(clean(path))
            // Manifest V2: just the files, for every site.
            return if (v2) list.strings().any(::named) else (0 until list.length()).any { i ->
                val e = list.optJSONObject(i) ?: return@any false
                e.optJSONArray("matches").strings().mapNotNull(UserScripts::matchPattern).any { Regex(it).containsMatchIn(url) } &&
                    e.optJSONArray("resources").strings().any(::named)
            }
        }

        /** The one in front first. */
        private fun webs() = places.mapNotNull { it.web?.get() }.distinct().let { l -> front.get()?.takeIf { it in l }?.let { f -> listOf(f) + (l - f) } ?: l }

        private fun alarm(name: String, o: JSONObject) {
            alarms.remove(name)?.let { main.removeCallbacks(it.second) }
            val every = o.optDouble("periodInMinutes", 0.0)
            val at = if (o.has("when")) o.getLong("when") else System.currentTimeMillis() + (o.optDouble("delayInMinutes", every) * 60_000).toLong()
            val info = JSONObject().put("name", name).put("scheduledTime", at).apply { if (every > 0) put("periodInMinutes", every) }
            val run = Runnable {
                alarms.remove(name)
                if (every > 0) alarm(name, JSONObject().put("periodInMinutes", every))
                event("alarms.onAlarm", JSONArray().put(info))
            }
            alarms[name] = info to run
            main.postDelayed(run, maxOf(0, at - System.currentTimeMillis()))
        }

        // ---- storage: one file per area, "session" only while the app runs ----

        private fun file(area: String) = File(File(app.filesDir, "extensions-data").apply { mkdirs() }, "$id.$area.json")

        private fun area(name: String) = storage.getOrPut(name) {
            require(name in AREAS)
            val kept = name != "session" && name != "managed" && name != "dnr-session"
            // After what is still being written.
            val o = when {
                !kept -> JSONObject()
                isShared(name) -> disk.submit(java.util.concurrent.Callable { fromShared(name) }).get()
                else -> disk.submit(java.util.concurrent.Callable { runCatching { takeBack(name); JSONObject(file(name).readText()) }.getOrDefault(JSONObject()) }).get()
            }
            withLarge(o)
            if (isShared(name)) watch()
            else {
                val used = o.keys().asSequence().mapNotNull { (o.get(it) as? Large)?.id }.toSet()
                // Pieces of a value that was never finished, or was replaced just before the app ended. Wrappli sweeps its own.
                disk.execute { largeDir.listFiles().orEmpty().filter { it.name.startsWith("$name.") && it.name.split('.')[1] !in used }.forEach { it.delete() } }
            }
            o
        }

        private fun withLarge(o: JSONObject) = o.apply {
            (remove(LARGE) as? JSONObject)?.let { l -> for (k in l.keys()) l.getJSONObject(k).let { put(k, Large(it.getString("id"), it.getInt("n"))) } }
        }

        // ---- shared by all the apps: kept in Wrappli (its ExtensionData) ----

        private fun isShared(area: String) = shared && area in SHARED

        private val sharedPrefs get() = app.getSharedPreferences(SHARED_PREFS, Context.MODE_PRIVATE)

        private fun ask(op: String, area: String, more: android.os.Bundle.() -> Unit = {}) =
            link.call("extData", android.os.Bundle().apply { putString("op", op); putString("id", id); putString("area", area); more() })

        /** The area as Wrappli keeps it (`__wxLarge` not yet read); null: Wrappli did not answer. On the disk's thread. */
        private fun readShared(area: String): Pair<Boolean, JSONObject>? {
            val b = ask("read", area) ?: return null
            if (!b.getBoolean("exists")) return false to JSONObject()
            @Suppress("DEPRECATION") val fd = b.getParcelable<android.os.ParcelFileDescriptor>("file") ?: return null
            return true to JSONObject(android.os.ParcelFileDescriptor.AutoCloseInputStream(fd).use { it.readBytes().decodeToString() })
        }

        @Suppress("DEPRECATION")
        private fun sharedPiece(area: String, value: String, i: Int, write: Boolean) =
            ask("piece", area) { putString("value", value); putInt("i", i); putBoolean("write", write) }?.getParcelable<android.os.ParcelFileDescriptor>("file")
                ?: throw java.io.IOException("Wrappli did not answer")

        private fun writePiece(area: String, value: String, i: Int, text: String) {
            if (isShared(area)) android.os.ParcelFileDescriptor.AutoCloseOutputStream(sharedPiece(area, value, i, true)).use { it.write(text.toByteArray()) }
            else { val f = piece(area, value, i); try { f.parentFile?.mkdirs(); f.writeText(text) } catch (e: Exception) { f.delete(); throw e } }
        }

        private fun readPiece(area: String, value: String, i: Int): String =
            if (isShared(area)) android.os.ParcelFileDescriptor.AutoCloseInputStream(sharedPiece(area, value, i, false)).use { it.readBytes().decodeToString() }
            else piece(area, value, i).readText()

        /**
         * The first time here since it became shared: what this app kept goes to Wrappli when Wrappli has nothing yet
         * (the first app to start it gives its settings), and is deleted either way. On the disk's thread.
         */
        private fun fromShared(name: String): JSONObject {
            val r = readShared(name) ?: return JSONObject().also { Log.w(TAG, "extension $id: Wrappli did not give its $name data") }
            val key = "$id.$name"
            if (sharedPrefs.getBoolean(key, false)) return r.second
            val local = file(name)
            var o = r.second
            if (!r.first && local.isFile) {
                val mine = runCatching { JSONObject(local.readText()) }.getOrNull()
                if (mine != null && runCatching { give(name, mine) }.onFailure { Log.w(TAG, "extension $id: not given to Wrappli: $it") }.isFailure) return mine
                o = mine ?: o
                Log.i(TAG, "extension $id: its $name data given to Wrappli, for all the apps")
            }
            local.delete()
            largeDir.listFiles().orEmpty().filter { it.name.startsWith("$name.") }.forEach { it.delete() }
            sharedPrefs.edit().putBoolean(key, true).commit()
            return o
        }

        private fun give(name: String, o: JSONObject) {
            val notes = o.optJSONObject(LARGE) ?: JSONObject()
            for (k in notes.keys()) {
                val n = notes.getJSONObject(k)
                for (i in 0 until n.getInt("n")) android.os.ParcelFileDescriptor.AutoCloseOutputStream(sharedPiece(name, n.getString("id"), i, true)).use { out -> piece(name, n.getString("id"), i).inputStream().use { it.copyTo(out) } }
            }
            val values = o.keys().asSequence().filter { it != LARGE }.associateWith { o.get(it) } + notes.keys().asSequence().associateWith { notes.getJSONObject(it) }
            for (c in batches(values.keys, { values[it] }, notes.keys().asSequence().toSet())) if (ask("change", name) { putString("change", c.toString()) } == null) throw java.io.IOException("Wrappli did not answer")
        }

        /** No longer shared: the first time, what Wrappli kept becomes this app's own again. On the disk's thread. */
        private fun takeBack(name: String) {
            val key = "$id.$name"
            if (!sharedPrefs.getBoolean(key, false)) return
            val r = readShared(name) ?: return
            if (r.first) {
                val notes = r.second.optJSONObject(LARGE) ?: JSONObject()
                for (k in notes.keys()) {
                    val n = notes.getJSONObject(k)
                    for (i in 0 until n.getInt("n")) {
                        val f = piece(name, n.getString("id"), i).apply { parentFile?.mkdirs() }
                        ask("piece", name) { putString("value", n.getString("id")); putInt("i", i); putBoolean("write", false) }
                            ?.let { @Suppress("DEPRECATION") it.getParcelable<android.os.ParcelFileDescriptor>("file") }
                            ?.let { fd -> android.os.ParcelFileDescriptor.AutoCloseInputStream(fd).use { s -> f.outputStream().use { s.copyTo(it) } } } ?: return
                    }
                }
                val f = file(name)
                File(f.path + ".tmp").apply { writeText(r.second.toString()) }.renameTo(f)
            }
            sharedPrefs.edit().remove(key).commit()
            Log.i(TAG, "extension $id: its $name data taken back from Wrappli")
        }

        /** Changes for Wrappli, each small enough for one call. [large]: keys whose value is a note of where it is. */
        private fun batches(keys: Collection<String>, value: (String) -> Any?, large: Set<String>): List<JSONObject> {
            val out = ArrayList<JSONObject>()
            var c = JSONObject(); var size = 0
            for (k in keys) {
                val v = value(k)
                val text = v?.toString().orEmpty()
                if (size > 0 && size + text.length > 200_000) { out += c; c = JSONObject(); size = 0 }
                when {
                    v == null -> (c.optJSONArray("remove") ?: JSONArray().also { c.put("remove", it) }).put(k)
                    k in large -> (c.optJSONObject("large") ?: JSONObject().also { c.put("large", it) }).put(k, v)
                    else -> (c.optJSONObject("set") ?: JSONObject().also { c.put("set", it) }).put(k, v)
                }
                size += text.length + k.length
            }
            if (c.length() > 0) out += c
            return out
        }

        private var observer: android.database.ContentObserver? = null
        /** When each key was last changed here ([edits] counts): a reading from Wrappli older than that does not undo it. */
        private val editedAt = HashMap<String, Long>()
        private var edits = 0L

        /** Another app changed what Wrappli keeps: read again, and tell the extension what changed. */
        private fun watch() {
            if (observer != null) return
            val authority = link.authority ?: return
            val o = object : android.database.ContentObserver(main) {
                override fun onChange(self: Boolean, uri: Uri?) {
                    if (uri == null || uri.getQueryParameter("by") == app.packageName) return
                    uri.lastPathSegment?.takeIf { it in SHARED && storage.containsKey(it) && all()[id] === this@Extension }?.let(::reload)
                }
            }
            runCatching { app.contentResolver.registerContentObserver(Uri.parse("content://$authority/ext/$id"), true, o); observer = o }
                .onFailure { Log.w(TAG, "extension $id: cannot hear of changes from other apps: $it") }
        }

        private fun reload(name: String) {
            val at = edits
            disk.execute {
                val r = runCatching { readShared(name) }.getOrNull() ?: return@execute
                main.post {
                    if (all()[id] !== this || !storage.containsKey(name)) return@post
                    val fresh = withLarge(r.second)
                    val now = area(name)
                    val values = HashMap<String, Any?>()
                    for (k in fresh.keys()) if ((editedAt["$name/$k"] ?: 0) <= at) values[k] = fresh.get(k)
                    for (k in now.keys()) if (!fresh.has(k) && (editedAt["$name/$k"] ?: 0) <= at) values[k] = null
                    change(name, values, fromHere = false)
                }
            }
        }

        /** A value kept in [n] files of its own, as JSON text cut in pieces; memory holds only where it is. */
        private inner class Large(val id: String, val n: Int) {
            init { require(id.matches(Regex("[0-9a-f]{32}")) && n in 1..100_000) }
            fun note(area: String): JSONObject = JSONObject().put("area", area).put("id", id).put("n", n)
            override fun toString() = id
        }

        private val largeDir get() = File(File(app.filesDir, "extensions-data"), "$id.large")

        private fun piece(area: String, value: String, i: Int): File {
            require(area in AREAS && value.matches(Regex("[0-9a-f]{32}")) && i in 0..100_000)
            return File(largeDir, "$area.$value.$i")
        }

        private fun change(name: String, values: Map<String, Any?>, fromHere: Boolean = true) {
            val all = area(name)
            val changes = JSONObject()
            val large = JSONArray()
            val gone = ArrayList<Large>()
            for ((k, v) in values) {
                val old = all.opt(k)
                if (old is Large && v is Large && old.id == v.id) continue
                if (old is Large || v is Large) {
                    changes.put(k, JSONObject().apply { if (old != null && old !is Large) put("oldValue", old); if (v != null && v !is Large) put("newValue", v) })
                    if (old is Large) { large.put(old.note(name).put("k", k).put("w", "oldValue")); gone += old }
                    if (v is Large) large.put(v.note(name).put("k", k).put("w", "newValue"))
                    if (v == null) all.remove(k) else all.put(k, v)
                    continue
                }
                // 1 and "1" are not the same value.
                if (old?.toString() == v?.toString() && (old is String) == (v is String)) continue
                changes.put(k, JSONObject().apply { if (old != null) put("oldValue", old); if (v != null) put("newValue", v) })
                if (v == null) all.remove(k) else all.put(k, v)
            }
            if (changes.length() == 0) return
            if (isShared(name)) {
                if (fromHere) {
                    val keys = changes.keys().asSequence().toList()
                    for (k in keys) editedAt["$name/$k"] = ++edits
                    val large = keys.filter { all.opt(it) is Large }.toSet()
                    val sent = batches(keys, { k -> all.opt(k)?.let { if (it is Large) it.note(name).apply { remove("area") } else it } }, large)
                    disk.execute { for (c in sent) if (runCatching { ask("change", name) { putString("change", c.toString()) } }.getOrNull() == null) Log.w(TAG, "extension $id: Wrappli did not keep a change") }
                }
            } else if (name == "local" || name == "sync" || name == "dnr") {
                val kept = JSONObject()
                val notes = JSONObject()
                for (k in all.keys()) { val v = all.get(k); if (v is Large) notes.put(k, v.note(name)) else kept.put(k, v) }
                if (notes.length() > 0) kept.put(LARGE, notes)
                val f = file(name)
                val text = kept.toString()
                disk.execute { runCatching { val tmp = File(f.path + ".tmp"); tmp.writeText(text); tmp.renameTo(f) }.onFailure { Log.w(TAG, "extension $id: not saved: $it") } }
            }
            // Not at once: somebody may be reading them.
            if (gone.isNotEmpty() && !isShared(name)) main.postDelayed({ disk.execute { for (g in gone) for (i in 0 until g.n) piece(name, g.id, i).delete() } }, 60_000)
            if (name.startsWith("dnr")) return
            for (ev in listOf("storage.onChanged" to JSONArray().put(changes).put(name), "storage.$name" to JSONArray().put(changes))) {
                val o = JSONObject().put("k", "event").put("name", ev.first).put("args", ev.second).apply { if (large.length() > 0) put("large", large) }
                tellWorker(o)
                val t = o.toString()
                (places + pages).forEach { if (it.web?.get() != null) it.reply.postMessage(t) }
            }
        }

        private inner class Answer(val status: Int, val url: String, val headers: JSONObject, val body: java.io.InputStream)

        /** Answers whose contents were not asked for yet ([serve] gives each once). */
        private val bodies = java.util.concurrent.ConcurrentHashMap<String, Answer>()

        private fun keep(a: Answer): JSONObject {
            val key = java.util.UUID.randomUUID().toString()
            bodies[key] = a
            main.postDelayed({ bodies.remove(key)?.let { thread { runCatching { it.body.close() } } } }, 60_000)
            return JSONObject().put("status", a.status).put("url", a.url).put("headers", a.headers).put("body", key)
        }

        /** A request to another site, only where its host permissions allow. No cookies. What comes is read by whoever asked, as it comes. */
        private fun open(a: JSONObject): Answer {
            val url = a.getString("url")
            require(mayTouch(url)) { "$url is not in host_permissions" }
            val c = URL(url).openConnection() as HttpURLConnection
            c.connectTimeout = 15_000; c.readTimeout = 30_000
            c.requestMethod = a.getString("method")
            val h = a.getJSONObject("headers")
            for (k in h.keys()) c.setRequestProperty(k, h.getString(k))
            c.setRequestProperty("User-Agent", android.webkit.WebSettings.getDefaultUserAgent(app))
            if (!a.isNull("body")) { c.doOutput = true; c.outputStream.use { it.write(Base64.decode(a.getString("body"), Base64.DEFAULT)) } }
            try {
                val status = c.responseCode
                val headers = JSONObject()
                for ((k, v) in c.headerFields) if (k != null && !k.equals("content-encoding", true) && !k.equals("content-length", true) && !k.equals("set-cookie", true)) headers.put(k, v.joinToString(", "))
                // Sent on to a site it was not given.
                require(mayTouch(c.url.toString())) { "${c.url.host} is not in host_permissions" }
                val from = (if (status >= 400) c.errorStream else c.inputStream) ?: ByteArrayInputStream(ByteArray(0))
                return Answer(status, c.url.toString(), headers, object : java.io.FilterInputStream(from) {
                    override fun close() = try { super.close() } finally { c.disconnect() }
                })
            } catch (e: Exception) { c.disconnect(); throw e }
        }
    }

    private fun JSONArray?.strings(): List<String> = if (this == null) emptyList() else (0 until length()).map { getString(it) }
}
