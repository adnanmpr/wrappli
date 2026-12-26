package net.wzmn.wrappli.shell

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.util.Base64
import android.util.Log
import android.webkit.WebView
import android.widget.Toast
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.io.InputStream
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import net.wzmn.wrappli.webmanifest.FileHandler
import org.json.JSONArray
import org.json.JSONObject

/**
 * Files opened in the app from Android's "Open with", for a site that opens files (its manifest's
 * `file_handlers`). The WebView has no `window.launchQueue`, where a browser hands such files to the
 * page: a script puts one in, on the app's own site only. The page's `getFile()` gets the content in
 * pieces from the app, only of files opened by the user and only while this screen lives. The file
 * itself is only read: what the page writes to it is saved as a new file in Downloads.
 */
class FileLaunch(private val activity: Activity, private val config: ShellConfig) {
    private class Opened(val uri: Uri, val name: String, val type: String, val size: Long, val modified: Long)
    private class Launch(val target: String, val files: List<String>)

    private val opened = HashMap<String, Opened>()
    private val reading = HashMap<String, InputStream>()
    private val reader = Executors.newSingleThreadExecutor()
    private var waiting: Launch? = null
    /** The page that takes files now: it called `launchQueue.setConsumer`, and was not left since. */
    private var ready: JavaScriptReplyProxy? = null
    private var number = 0

    fun install(w: WebView) {
        if (config.fileHandlers.isEmpty()) return
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) || !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return
        val origins = config.fileHandlers.map { h -> Uri.parse(h.action).let { "${it.scheme}://${it.encodedAuthority}" } }.toSet()
        runCatching {
            WebViewCompat.addWebMessageListener(w, "wrappliFiles", origins) { _, message, _, isMainFrame, proxy ->
                val m = runCatching { JSONObject(message.data.orEmpty()) }.getOrNull()
                if (m != null && isMainFrame) when (m.optString("kind")) {
                    "start" -> ready = null
                    "ready" -> { ready = proxy; deliver() }
                    "read" -> read(m, proxy)
                }
            }
            WebViewCompat.addDocumentStartJavaScript(w, SCRIPT, origins)
        }.onFailure { Log.w(TAG, "files: $it") }
    }

    /** Whether [intent] opens a file here. From the recent apps an old one comes again: its file was opened already. */
    fun takes(intent: Intent?): Boolean = intent?.action == Intent.ACTION_VIEW && intent.data?.scheme.equals("content", true) &&
        config.fileHandlers.isNotEmpty() && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0

    /** Hands [intent]'s file to the page; [load] opens the site's page for it, unless the one open takes it. */
    fun open(intent: Intent, load: (Uri) -> Unit) {
        val uri = intent.data ?: return
        // Read off the main thread: the app that keeps the file may take its time.
        reader.execute {
            val file = runCatching { look(uri, intent.type) }.onFailure { Log.w(TAG, "file: $it") }.getOrNull()
            activity.runOnUiThread {
                if (activity.isDestroyed) return@runOnUiThread
                val h = file?.let { FileHandler.of(config.fileHandlers, it.name, it.type) }
                if (h == null) {
                    Toast.makeText(activity, activity.getString(R.string.file_not_opened, config.name), Toast.LENGTH_LONG).show()
                    if (ready == null) load(config.startUrl)
                    return@runOnUiThread
                }
                val id = "${++number}"
                // A type Android does not know: the site's own name for it.
                opened[id] = if (file.type == FileHandler.ANY_FILE && !h.mime.endsWith("*")) Opened(file.uri, file.name, h.mime, file.size, file.modified) else file
                waiting = Launch(h.action, listOf(id))
                if (ready != null && h.keepsPage) deliver() else { ready = null; load(Uri.parse(h.action)) }
            }
        }
    }

    private fun look(uri: Uri, said: String?): Opened {
        // Never this app's own files, handed to the site by a stranger's intent.
        val owner = activity.packageManager.resolveContentProvider(uri.authority.orEmpty().substringAfter('@'), 0)?.packageName
        require(owner != activity.packageName) { "own file" }
        val cr = activity.contentResolver
        var name: String? = null
        var size = -1L
        var modified = System.currentTimeMillis()
        runCatching {
            cr.query(uri, null, null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    c.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let { name = c.getString(it) }
                    c.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 && !c.isNull(it) }?.let { size = c.getLong(it) }
                    c.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED).takeIf { it >= 0 && !c.isNull(it) }?.let { modified = c.getLong(it) }
                }
            }
        }
        val type = (runCatching { cr.getType(uri) }.getOrNull() ?: said)?.takeIf { '*' !in it } ?: FileHandler.ANY_FILE
        return Opened(uri, name ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotEmpty() } ?: "file", type, size, modified)
    }

    private fun deliver() {
        val l = waiting ?: return
        val to = ready ?: return
        waiting = null
        val files = JSONArray(l.files.mapNotNull { id -> opened[id]?.let { JSONObject().put("id", id).put("name", it.name).put("type", it.type).put("modified", it.modified) } })
        runCatching { to.postMessage(JSONObject().put("kind", "launch").put("url", l.target).put("files", files).toString()) }
        Log.i(TAG, "file: handed to the page")
    }

    /** The next piece of a file: "id" the file, "session" one reading of it from its start, "n" the question's number. */
    private fun read(m: JSONObject, to: JavaScriptReplyProxy) {
        val file = opened[m.optString("id")]
        val session = m.optString("session")
        val n = m.optInt("n")
        if (!reader.isShutdown) reader.execute {
            val piece = runCatching {
                requireNotNull(file) { "no such file" }
                val s = reading.getOrPut(session) { requireNotNull(activity.contentResolver.openInputStream(file.uri)) { "cannot be opened" } }
                val buffer = ByteArray(PIECE)
                var got = 0
                while (got < PIECE) { val r = s.read(buffer, got, PIECE - got); if (r < 0) break; got += r }
                if (got < PIECE) reading.remove(session)?.close()
                buffer.copyOf(got)
            }.onFailure { Log.w(TAG, "file: $it"); runCatching { reading.remove(session)?.close() } }.getOrNull()
            activity.runOnUiThread {
                runCatching {
                    when {
                        piece == null -> to.postMessage(JSONObject().put("kind", "failed").put("n", n).toString())
                        WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_ARRAY_BUFFER) ->
                            to.postMessage(ByteBuffer.allocate(4 + piece.size).putInt(n).put(piece).array())
                        else -> to.postMessage(JSONObject().put("kind", "piece").put("n", n).put("data", Base64.encodeToString(piece, Base64.NO_WRAP)).toString())
                    }
                }
            }
        }
    }

    /** The screen is gone: so are its files. */
    fun close() {
        if (!reader.isShutdown) reader.execute { reading.values.forEach { runCatching { it.close() } }; reading.clear() }
        reader.shutdown()
    }

    private companion object {
        const val TAG = "wrappli"
        const val PIECE = 1024 * 1024

        /** The page's side: `launchQueue` as Chromium browsers have it, with handles that read from the app. */
        val SCRIPT = """
            (function(){
              var port = window.wrappliFiles;
              if (window.top !== window || !port || window.launchQueue) return;
              var consumer = null, held = [], seq = 0, waiting = {}, PIECE = $PIECE;
              function say(m){ port.postMessage(JSON.stringify(m)); }
              port.onmessage = function(e){
                if (typeof e.data !== 'string') {
                  var n = new DataView(e.data).getInt32(0), w = waiting[n]; delete waiting[n];
                  if (w) w.ok(e.data.slice(4));
                  return;
                }
                var m = JSON.parse(e.data);
                if (m.kind === 'launch') { held.push(params(m)); return give(); }
                var q = waiting[m.n]; if (!q) return; delete waiting[m.n];
                if (m.kind === 'failed') return q.no(new DOMException('The file could not be read.', 'NotReadableError'));
                var t = atob(m.data), b = new Uint8Array(t.length); for (var i = 0; i < t.length; i++) b[i] = t.charCodeAt(i);
                q.ok(b.buffer);
              };
              function piece(id, session){ return new Promise(function(ok, no){ var n = ++seq; waiting[n] = { ok: ok, no: no }; say({ kind: 'read', id: id, session: session, n: n }); }); }
              function file(f){
                var parts = [], session = 's' + (++seq);
                return (function next(){ return piece(f.id, session).then(function(b){
                  if (b.byteLength) parts.push(new Blob([b]));
                  return b.byteLength < PIECE ? new File(parts, f.name, { type: f.type, lastModified: f.modified }) : next();
                }); })();
              }
              // What the page saves "to the file" becomes a new one in Downloads: the original is only read.
              function writer(f){
                var parts = [], length = 0, closed = false;
                function add(d){
                  if (closed) return Promise.reject(new TypeError('closed'));
                  if (d && typeof d === 'object' && d.type && !(d instanceof Blob) && !ArrayBuffer.isView(d)) {
                    if (d.type === 'truncate' && d.size === 0) { parts = []; length = 0; return Promise.resolve(); }
                    if ((d.type === 'truncate' && d.size !== length) || ((d.type === 'seek' || d.type === 'write') && d.position != null && d.position !== length))
                      return Promise.reject(new DOMException('Only writing in order is supported.', 'NotSupportedError'));
                    if (d.type !== 'write') return Promise.resolve();
                    d = d.data;
                  }
                  var b = new Blob([d]); parts.push(b); length += b.size; return Promise.resolve();
                }
                return {
                  write: add,
                  seek: function(p){ return add({ type: 'seek', position: p }); },
                  truncate: function(s){ return add({ type: 'truncate', size: s }); },
                  abort: function(){ closed = true; parts = []; return Promise.resolve(); },
                  close: function(){
                    if (closed) return Promise.reject(new TypeError('closed'));
                    closed = true;
                    var a = document.createElement('a');
                    a.href = URL.createObjectURL(new Blob(parts, { type: f.type })); a.download = f.name;
                    a.click(); parts = [];
                    return Promise.resolve();
                  }
                };
              }
              function handle(f){
                var h = Object.create(window.FileSystemFileHandle ? FileSystemFileHandle.prototype : Object.prototype);
                function put(k, v){ Object.defineProperty(h, k, { value: v, enumerable: true }); }
                put('kind', 'file'); put('name', f.name);
                put('getFile', function(){ return file(f); });
                put('createWritable', function(){ return Promise.resolve(writer(f)); });
                put('isSameEntry', function(o){ return Promise.resolve(o === h); });
                put('queryPermission', function(){ return Promise.resolve('granted'); });
                put('requestPermission', function(){ return Promise.resolve('granted'); });
                return h;
              }
              function params(m){ return Object.freeze({ targetURL: m.url, files: Object.freeze(m.files.map(handle)) }); }
              function give(){ while (consumer && held.length) { var p = held.shift(); try { consumer(p); } catch (e) { setTimeout(function(){ throw e; }); } } }
              Object.defineProperty(window, 'launchQueue', { configurable: true, enumerable: true, value: {
                setConsumer: function(f){ if (typeof f !== 'function') throw new TypeError('not a function'); consumer = f; say({ kind: 'ready' }); give(); }
              } });
              say({ kind: 'start' });
            })();
        """.trimIndent()
    }
}
