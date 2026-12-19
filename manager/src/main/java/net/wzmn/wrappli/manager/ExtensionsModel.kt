package net.wzmn.wrappli.manager

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/** An extension being added: downloading, read ([extension]), or refused ([error]). [forPackage]: the app it is added from, where it is turned on at once. */
class ExtensionOffer(val forPackage: String?, val extension: Extension? = null, val zip: ByteArray? = null, val error: String? = null, /** For a new version that asks for more: what the one kept now asks for. */ val before: Asks? = null, /** The one kept now that this takes the place of, in every app where it is on. */ val replaces: Extension? = null)

/** Adding, updating and removing extensions, and turning them on per app; [changed] tells an app its settings changed. */
class ExtensionsModel(private val ctx: Context, private val scope: CoroutineScope, private val changed: (String) -> Unit) {
    var offer by mutableStateOf<ExtensionOffer?>(null)
    /** Bumped on every change, so the lists are read again. */
    var version by mutableIntStateOf(0)
        private set
    val updates = mutableStateMapOf<String, Pair<UpdateState, String>>()
    /** The store being looked around in; null: none. */
    var store by mutableStateOf<Store?>(null)

    /** The extension whose page is open. */
    var open by mutableStateOf<String?>(null)

    fun list() = ExtensionStore.list(ctx)
    fun isOn(pkg: String, id: String) = ExtensionStore.isOn(ctx, pkg, id)

    fun offerUrl(text: String, pkg: String?) = offer(pkg) { download(text.trim()) }

    fun offerFile(uri: Uri, pkg: String?) = offer(pkg) {
        val data = ctx.contentResolver.openInputStream(uri)?.use(::readAll) ?: throw IOException(ctx.getString(R.string.us_error_file))
        ExtensionStore.inspect(ctx, data, null, null)
    }

    private fun offer(pkg: String?, read: () -> Pair<Extension, ByteArray>) {
        val started = ExtensionOffer(pkg)
        offer = started
        scope.launch {
            val got = withContext(Dispatchers.IO) { runCatching(read).fold({ ExtensionOffer(pkg, it.first, it.second, replaces = list().firstOrNull { e -> e.id == it.first.id }) }, { ExtensionOffer(pkg, error = message(it)) }) }
            // Cancelled meanwhile.
            if (offer === started) offer = got
        }
    }

    private fun message(e: Throwable) = if (e is Refused) ctx.getString(e.reason, e.detail) else ctx.getString(R.string.ext_error_fetch, e.message ?: e.javaClass.simpleName)

    /** Keeps the offered one; added from an app, it is on there at once. */
    fun add(o: ExtensionOffer) {
        val e = o.extension ?: return
        val zip = o.zip ?: return
        scope.launch {
            // Up to 60 MB: not on the main thread, and the phone may be full.
            runCatching { withContext(Dispatchers.IO) { ExtensionStore.save(ctx, e, zip).also { if (o.before == null && o.forPackage != null) ExtensionStore.setOn(ctx, o.forPackage, e.id, true) } } }
                .fold({ added(o, e, it.toSet()) }, { offer = ExtensionOffer(o.forPackage, error = message(it)) })
        }
    }

    private fun added(o: ExtensionOffer, e: Extension, apps: Set<String>) {
        if (o.before != null) { version++; updates[e.id] = UpdateState.UPDATED to e.version; apps.forEach(changed); return }
        if (o.forPackage == null) open = e.id
        store = null
        version++
        (apps + setOfNotNull(o.forPackage)).forEach(changed)
    }

    /** From its start: no page of it left open from before. */
    fun home() { open = null; store = null }

    fun setOn(pkg: String, id: String, on: Boolean) { written { ExtensionStore.setOn(ctx, pkg, id, on) }; version++; changed(pkg) }

    fun isShared(id: String) = ExtensionStore.isShared(ctx, id)

    fun setShared(id: String, on: Boolean) { written { ExtensionStore.setShared(ctx, id, on) }?.forEach(changed); version++ }

    fun remove(id: String) { val had = written { ExtensionStore.remove(ctx, id) }.orEmpty(); open = null; version++; had.forEach(changed) }

    /** Nothing could be written (the phone is full): said, not a crash. */
    private fun <T> written(write: () -> T): T? = runCatching(write).onFailure { android.widget.Toast.makeText(ctx, it.message ?: it.javaClass.simpleName, android.widget.Toast.LENGTH_LONG).show() }.getOrNull()

    fun checkUpdate(e: Extension, forPackage: String?) {
        val from = e.source ?: return
        updates[e.id] = UpdateState.CHECKING to ""
        scope.launch {
            val got = withContext(Dispatchers.IO) { runCatching { download(from) } }
            val (n, zip) = got.getOrNull() ?: run { updates[e.id] = UpdateState.FAILED to message(got.exceptionOrNull()!!); return@launch }
            // Removed meanwhile.
            if (list().none { it.id == e.id }) { updates.remove(e.id); return@launch }
            updates[e.id] = when {
                n.id != e.id -> UpdateState.FAILED to ctx.getString(R.string.ext_error_not)
                n.sha256 == e.sha256 -> UpdateState.LATEST to ""
                // As browsers do: more than the user agreed to is asked about first.
                n.asks.beyond(e.asks) -> { offer = ExtensionOffer(forPackage, n, zip, before = e.asks); updates.remove(e.id); return@launch }
                else -> runCatching { withContext(Dispatchers.IO) { ExtensionStore.save(ctx, n, zip) } }.fold({ apps -> version++; apps.forEach(changed); UpdateState.UPDATED to n.version }, { UpdateState.FAILED to message(it) })
            }
        }
    }

    private fun download(text: String): Pair<Extension, ByteArray> {
        val id = storeId(text)
        val slug = FIREFOX.find(text)?.groupValues?.get(1)
        val major = Regex("Chrome/(\\d+)").find(android.webkit.WebSettings.getDefaultUserAgent(ctx))?.groupValues?.get(1) ?: "140"
        val address = when {
            id != null -> "https://clients2.google.com/service/update2/crx?response=redirect&prodversion=$major.0.0.0&acceptformat=crx2,crx3&x=id%3D$id%26uc"
            slug != null -> "https://addons.mozilla.org/firefox/downloads/latest/${Uri.encode(Uri.decode(slug))}/latest.xpi"
            else -> text
        }
        return ExtensionStore.inspect(ctx, fetch(address), text, id)
    }

    /** GET over https only, redirects too. */
    private fun fetch(url: String): ByteArray {
        if (!url.startsWith("https://", true)) throw IOException(ctx.getString(R.string.us_error_https))
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000; c.readTimeout = 30_000
        try {
            if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
            if (!c.url.protocol.equals("https", true)) throw IOException(ctx.getString(R.string.us_error_https))
            return c.inputStream.use(::readAll)
        } finally { c.disconnect() }
    }

    private fun readAll(s: InputStream): ByteArray {
        val out = ByteArrayOutputStream(); val buf = ByteArray(64 * 1024)
        while (true) {
            val n = s.read(buf)
            if (n < 0) return out.toByteArray()
            if (out.size() + n > ExtensionStore.MAX_SIZE) throw Refused(R.string.ext_error_too_big)
            out.write(buf, 0, n)
        }
    }

    companion object {
        private val CHROME = Regex("""^https://(?:chromewebstore\.google\.com|chrome\.google\.com/webstore)/(?:[^?#]*/)?([a-p]{32})(?:[/?#].*)?$""")
        private val FIREFOX = Regex("""^https://addons\.mozilla\.org/(?:[\w-]+/)?(?:firefox|android)/addon/([^/?#]+)""")

        /** Chrome's id of the extension whose page this is. */
        fun storeId(text: String) = CHROME.find(text)?.groupValues?.get(1) ?: text.takeIf(ExtensionStore::isValidId)

        /** The store a link is of. */
        fun storeOf(url: String?): Store? = when { url == null -> null; storeId(url) != null -> Store.CHROME; FIREFOX.containsMatchIn(url) -> Store.FIREFOX; else -> null }

        /** One and the same for every address of an extension in its store; null for any other page. */
        fun storeKey(url: String): String? = CHROME.find(url)?.groupValues?.get(1) ?: FIREFOX.find(url)?.groupValues?.get(1)?.let { "firefox:" + Uri.decode(it) }

        /** An extension's page in Chrome's or Firefox's store. */
        fun isStoreLink(url: String) = storeId(url) != null || FIREFOX.containsMatchIn(url)

        fun isFileName(name: String) = name.endsWith(".crx", true) || name.endsWith(".xpi", true)
    }
}
