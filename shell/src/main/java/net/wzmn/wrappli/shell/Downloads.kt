package net.wzmn.wrappli.shell

import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.ContentValues
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.text.BidiFormatter
import android.util.Base64
import android.webkit.CookieManager
import android.webkit.MimeTypeMap
import android.webkit.URLUtil
import android.webkit.WebMessage
import android.webkit.WebMessagePort
import android.webkit.WebView
import android.widget.Toast
import net.wzmn.wrappli.webmanifest.Json
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * Files the site offers for download, saved to the phone's Downloads folder.
 *
 * The app downloads them itself, not through Android's DownloadManager: that runs in a system
 * process of its own, which does not go through this app's VPN tunnel (RethinkDNS routes per
 * app) and has none of its sign-ins. Here the request carries the app's cookies and leaves
 * through its own network. Saved through MediaStore, so no storage permission (Android 9 needs it: [Android9]).
 *
 * The WebView hands over only an address. Two kinds need the page's help ([DownloadHooks]):
 * - `blob:` (a file the page made itself) is valid only inside that page: the page reads it and
 *   sends it in base64 chunks through a [WebMessagePort].
 *
 * A download that answers a POST form is not supported: the WebView has already sent the form
 * when it hands over the address, and getting the file would mean sending the form a second
 * time (a payment, an order…). Never done; the user is told instead.
 *
 * A file the site offers is asked about first ([askFirst]), with its name and size; one the user chose
 * from the app's own menus is not. Several at once are one question.
 *
 * What became of it is told by a bar that stays ([DownloadBar]); on a TV, whose remote may not reach
 * the bar, and where the screen is gone, by a toast.
 */
class Downloads(private val activity: Activity, private val askFirst: () -> Boolean) {
    private val main = Handler(Looper.getMainLooper())
    private val bar by lazy { DownloadBar(activity) }

    /** One download, for its bar. */
    private inner class Job(@Volatile var name: String) {
        @Volatile var cancelled = false
        /** Ends the waiting for the network, on any thread but the main one. */
        @Volatile var stop: (() -> Unit)? = null
        private var toldAt = 0L

        fun begin() = main.post {
            // A question about another file stays; this one's end is told by a toast.
            if (TvRemote.isTv(activity) || bar.shown === waiting || !bar.running(this, name) { cancelled = true; thread { runCatching { stop?.invoke() } } })
                say(activity.getString(R.string.download_started, name))
        }

        /** Tells the bar, a few times a second at most. */
        fun got(bytes: Long, total: Long) {
            val now = SystemClock.uptimeMillis()
            if (now - toldAt < 150) return
            toldAt = now
            main.post { bar.progress(this, name, bytes, total) }
        }

        fun done(f: PendingFile) = main.post {
            val said = bar.size(f.bytes).let { activity.getString(R.string.download_saved, it) }
            val open = R.string.download_open to { open(f) }
            val folder = R.string.download_folder to { openFolder() }
            // Android opens an app's file only for apps that may install others; from the folder it works.
            val shown = !TvRemote.isTv(activity) && isMine() &&
                if (f.isApp || f.uri == null && f.path == null) bar.ended(this, f.name, said, true, folder) else bar.ended(this, f.name, said, true, folder, open)
            if (!shown) say(activity.getString(R.string.download_done, f.name))
        }

        fun failed() = main.post {
            if (cancelled) return@post
            if (TvRemote.isTv(activity) || !isMine() || !bar.ended(this, name, activity.getString(R.string.download_failed_short), false))
                say(activity.getString(R.string.download_failed, name))
        }

        /** The bar is this download's, or free (closed meanwhile). Another one's is left alone. */
        private fun isMine() = bar.shown == null || bar.shown === this
    }

    /** A download that waits for the user's answer. [size] under 1: not known. */
    private class Question(val name: String, val size: Long, val site: String?, val yes: () -> Unit, val no: () -> Unit)

    private val waiting = ArrayList<Question>()
    private var dialog: AlertDialog? = null

    /** Runs [yes] once the user agrees, or right away when there is nothing to ask. Main thread. */
    private fun ask(chosen: Boolean, name: String, size: Long, site: String?, no: () -> Unit = {}, yes: () -> Unit) {
        if (chosen || !askFirst()) { yes(); return }
        waiting += Question(name, size, site, yes, no)
        val title = activity.getString(if (waiting.size > 1) R.string.download_ask_many else R.string.download_ask)
        val names = BidiFormatter.getInstance().unicodeWrap(waiting[0].name) + if (waiting.size > 1) "  +${waiting.size - 1}" else ""
        val about = listOfNotNull(
            waiting.sumOf { it.size }.takeIf { waiting.all { q -> q.size > 0 } }?.let(bar::size),
            waiting.mapNotNull { it.site }.distinct().take(3).joinToString(", ").ifEmpty { null },
        ).joinToString(" · ")
        val text = if (about.isEmpty()) names else names + "\n" + about
        if (!TvRemote.isTv(activity) && bar.ask(waiting, title, text, { answer(true) }, { answer(false) })) return
        if (activity.isFinishing || activity.isDestroyed) { answer(false); return }
        dialog?.let { it.setTitle(title); it.setMessage(text); return }
        dialog = AlertDialog.Builder(activity).setTitle(title).setMessage(text)
            .setPositiveButton(R.string.download) { _, _ -> answer(true) }
            .setNegativeButton(R.string.cancel) { _, _ -> answer(false) }
            .setOnCancelListener { answer(false) }
            .setOnDismissListener { dialog = null }
            .show()
    }

    private fun answer(yes: Boolean) {
        val all = waiting.toList()
        waiting.clear()
        for (q in all) if (yes) q.yes() else q.no()
    }

    /** The site a file comes from, for the question; null for a page that is a file of the app itself. */
    private fun siteOf(url: String?) = url?.let { Uri.parse(it).host }?.takeIf { it.isNotEmpty() && !it.endsWith(".invalid") }

    private fun open(f: PendingFile) {
        val uri = f.uri ?: run {
            // Android 9: known to other apps once it has been listed.
            MediaScannerConnection.scanFile(activity.applicationContext, arrayOf(f.path!!), arrayOf(f.type)) { _, u -> main.post { if (u != null) view(u, f) else say(activity.getString(R.string.download_no_app)) } }
            return
        }
        view(uri, f)
    }

    private fun view(uri: Uri, f: PendingFile) {
        if (activity.isFinishing || activity.isDestroyed) return
        val type = f.openType(uri)
        try {
            activity.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
            say(activity.getString(R.string.download_no_app))
        }
    }

    /**
     * Shows the Downloads folder. Android's own "view downloads" screen is turned off on some phones (seen on a
     * Pixel with Android 17), so the same list is asked for
     * by its address next: the newest file is first in it. The folder itself, by name in the file browser, is last.
     */
    private fun openFolder() {
        val ways = listOf(
            Intent(DownloadManager.ACTION_VIEW_DOWNLOADS),
            Intent(Intent.ACTION_VIEW).setDataAndType(
                Uri.parse("content://com.android.providers.downloads.documents/root/downloads"),
                "vnd.android.document/root",
            ),
            Intent(Intent.ACTION_VIEW).setDataAndType(
                Uri.parse("content://com.android.externalstorage.documents/document/primary%3ADownload"),
                "vnd.android.document/directory",
            ),
        )
        for (way in ways) {
            try {
                activity.startActivity(way.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (_: Exception) {
                // No such screen here: the next one.
            }
        }
        say(activity.getString(R.string.download_no_folder))
    }

    /** [size]: as the server said, under 1 when it did not. [chosen]: from the app's own menus, nothing to ask. */
    fun start(web: WebView, url: String, userAgent: String?, contentDisposition: String?, mimeType: String?, size: Long = -1, chosen: Boolean = false) {
        val guessed = URLUtil.guessFileName(url, contentDisposition, mimeType)
        if (!Android9.mayStore(activity)) {
            Android9.askToStore(activity) { yes ->
                if (yes == true) start(web, url, userAgent, contentDisposition, mimeType, size, chosen)
                else if (yes == false) toast(activity.getString(R.string.download_failed, guessed))
            }
            return
        }
        when {
            url.startsWith("data:", ignoreCase = true) -> web.evaluateJavascript(DownloadHooks.query(url)) { result ->
                val name = linkName(result)
                val job = Job(name ?: nameFor(url.substring(5).substringBefore(',').substringBefore(';').ifEmpty { mimeType }))
                val bytes = (url.length - url.indexOf(',') - 1L).let { if (url.substringBefore(',').endsWith(";base64")) it * 3 / 4 else it }
                ask(chosen, job.name, bytes, siteOf(web.url)) { thread(name = "wrappli-download") { saveData(job, url, name, mimeType) } }
            }
            url.startsWith("blob:", ignoreCase = true) -> fromBlob(web, url, mimeType, chosen)
            url.startsWith("https://", ignoreCase = true) || url.startsWith("http://", ignoreCase = true) -> {
                // The link's own file name, and the form behind the download if there was one.
                web.evaluateJavascript(DownloadHooks.query(url)) { result ->
                    val info = runCatching { Json.parseObject(Json.parse(result) as String) }.getOrNull()
                    val name = (info?.get("name") as? String)?.takeIf { it.isNotBlank() && contentDisposition.isNullOrBlank() }?.let(::safeName) ?: guessed
                    if (info?.get("post") != null) {
                        toast(activity.getString(R.string.download_after_form))
                        return@evaluateJavascript
                    }
                    val referer = web.url
                    val job = Job(name)
                    ask(chosen, name, size, siteOf(url)) {
                        job.begin()
                        thread(name = "wrappli-download") { fetch(job, url, userAgent, name, mimeType, referer) }
                    }
                }
            }
            else -> toast(activity.getString(R.string.download_unsupported))
        }
    }

    /** The name the link gives its file, from the answer to [DownloadHooks.query]; null: none. */
    private fun linkName(answer: String?): String? =
        runCatching { Json.parseObject(Json.parse(answer!!) as String)["name"] as? String }.getOrNull()?.takeIf { it.isNotBlank() }?.let(::safeName)

    /** A name for a file that came without one, by its [type]. */
    private fun nameFor(type: String?): String = URLUtil.guessFileName("https://x/download", null, type).let {
        // Sound made by a page is mostly this, and older Androids know it by another type only.
        if (it.endsWith(".bin") && type?.lowercase() in setOf("audio/wav", "audio/wave", "audio/x-wav", "audio/vnd.wave")) "download.wav" else it
    }

    /** A `blob:` file, read by the page itself (or the frame that made it) and sent over a message port in chunks. */
    private fun fromBlob(web: WebView, url: String, mimeType: String?, chosen: Boolean) {
        val token = "wrappli-blob-" + java.util.UUID.randomUUID()
        val channel = web.createWebMessageChannel()
        val writer = java.util.concurrent.Executors.newSingleThreadExecutor()
        var sink: PendingFile? = null
        val job = Job(nameFor(mimeType))
        var size = -1L
        var asked = false
        var heard = false
        val site = siteOf(web.url)
        channel[0].setWebMessageCallback(object : WebMessagePort.WebMessageCallback() {
            override fun onMessage(port: WebMessagePort, message: WebMessage) {
                val data = message.data ?: return
                if (asked) heard = true
                if (job.cancelled) {
                    if (!writer.isShutdown) { writer.execute { sink?.abandon() }; writer.shutdown(); port.close() }
                    return
                }
                when {
                    !asked && data.startsWith("{") -> {
                        asked = true
                        val h = runCatching { Json.parseObject(data) }.getOrNull() ?: return
                        val type = (h["type"] as? String)?.ifEmpty { null } ?: mimeType
                        job.name = (h["name"] as? String)?.takeIf { it.isNotBlank() }?.let(::safeName)
                            ?: nameFor(type)
                        size = (h["size"] as? Number)?.toLong() ?: -1
                        ask(chosen, job.name, size, site, no = { writer.shutdown(); port.close() }) {
                            job.begin()
                            sink = PendingFile(job.name, type)
                            writer.execute { runCatching { sink?.open() }.onFailure { sink?.failed = true } }
                            port.postMessage(WebMessage("GO"))
                            // The page that made the file may be gone by now: nobody answers then.
                            main.postDelayed({
                                if (!heard && !job.cancelled) { writer.execute { sink?.abandon() }; writer.shutdown(); port.close(); job.failed() }
                            }, 15_000)
                        }
                    }
                    data.startsWith("D") -> {
                        val f = sink ?: return
                        writer.execute { if (!f.failed) runCatching { f.write(Base64.decode(data.substring(1), Base64.DEFAULT)); job.got(f.bytes, size) }.onFailure { f.failed = true } }
                    }
                    data == "END" -> {
                        val f = sink
                        writer.execute {
                            if (f != null && !f.failed && !job.cancelled && runCatching { f.finish() }.isSuccess) job.done(f)
                            else { f?.abandon(); job.failed() }
                        }
                        writer.shutdown(); port.close()
                    }
                    data == "ERR" -> {
                        writer.execute { sink?.abandon() }
                        writer.shutdown(); port.close()
                        job.failed()
                    }
                }
            }
        })
        web.evaluateJavascript(DownloadHooks.readBlob(url, token)) {
            web.postWebMessage(WebMessage(token, arrayOf(channel[1])), Uri.EMPTY)
        }
    }

    private fun fetch(job: Job, url: String, userAgent: String?, guessed: String, mimeType: String?, referer: String?) {
        try {
            val conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 20_000
            conn.readTimeout = 60_000
            userAgent?.let { conn.setRequestProperty("User-Agent", it) }
            CookieManager.getInstance().getCookie(url)?.let { conn.setRequestProperty("Cookie", it) }
            referer?.let { conn.setRequestProperty("Referer", it) }
            job.stop = conn::disconnect
            try {
                if (conn.responseCode !in 200..299) throw Exception("HTTP ${conn.responseCode}")
                // The server's own name and type, when it gives them after redirects.
                val name = conn.getHeaderField("Content-Disposition")
                    ?.let { URLUtil.guessFileName(conn.url.toString(), it, conn.contentType) }
                    // An address without a file name in it (most pictures): named after what the server sent.
                    ?: if (guessed.endsWith(".bin")) URLUtil.guessFileName(conn.url.toString(), null, conn.contentType?.substringBefore(';')?.trim()) else guessed
                val type = conn.contentType?.substringBefore(';')?.trim()?.takeIf { it.isNotEmpty() } ?: mimeType
                job.name = name
                conn.inputStream.use { save(job, it, name, type, conn.contentLengthLong) }
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            job.failed()
        }
    }

    /** The picture at [url], for copying or sharing; [then] on the main thread, only if it was read. */
    fun picture(web: WebView, url: String, then: (Uri) -> Unit) {
        val agent = web.settings.userAgentString
        val referer = web.url
        thread(name = "wrappli-picture") {
            runCatching {
                val (bytes, type) = if (url.startsWith("data:", ignoreCase = true)) dataOf(url) else {
                    val conn = URL(url).openConnection() as HttpURLConnection
                    conn.connectTimeout = 20_000
                    conn.readTimeout = 60_000
                    conn.setRequestProperty("User-Agent", agent)
                    CookieManager.getInstance().getCookie(url)?.let { conn.setRequestProperty("Cookie", it) }
                    referer?.let { conn.setRequestProperty("Referer", it) }
                    try {
                        if (conn.responseCode !in 200..299) throw Exception("HTTP ${conn.responseCode}")
                        conn.inputStream.use { it.readBytes() } to conn.contentType?.substringBefore(';')?.trim()
                    } finally { conn.disconnect() }
                }
                // A sign-in page in place of the picture is not one.
                if (type != null && !type.startsWith("image/") && type != "application/octet-stream") throw Exception(type)
                PictureProvider.keep(activity, bytes, type)
            }.onSuccess { main.post { then(it) } }.onFailure { toast(activity.getString(R.string.download_failed, activity.getString(R.string.image))) }
        }
    }

    private fun dataOf(url: String): Pair<ByteArray, String?> {
        val comma = url.indexOf(',')
        val header = url.substring(5, comma)
        val bytes = if (header.endsWith(";base64")) Base64.decode(url.substring(comma + 1), Base64.DEFAULT)
        else Uri.decode(url.substring(comma + 1)).toByteArray()
        return bytes to header.substringBefore(';').ifEmpty { null }
    }

    private fun saveData(job: Job, url: String, linkName: String?, mimeType: String?) {
        try {
            val (bytes, own) = dataOf(url)
            val type = own ?: mimeType
            job.name = linkName ?: nameFor(type)
            save(job, bytes.inputStream(), job.name, type, bytes.size.toLong())
        } catch (_: Exception) {
            job.failed()
        }
    }

    /** A file name from the page: no folders, no hidden or empty names. */
    private fun safeName(n: String) = n.substringAfterLast('/').substringAfterLast('\\').trim().trimStart('.').take(200).ifEmpty { "download" }

    /** A file in Downloads written in parts, visible only once complete. */
    private inner class PendingFile(asked: String, val type: String?) {
        /** Once saved, the name it really got ("name (1).pdf"). */
        @Volatile var name = asked
            private set
        @Volatile var bytes = 0L
            private set
        /** Once saved: what another app is given; Android 9 has only the [path]. */
        val uri get() = item
        @Volatile var path: String? = null
            private set
        val isApp get() = name.endsWith(".apk", ignoreCase = true) || type == "application/vnd.android.package-archive"
        @Volatile var failed = false
        private var item: Uri? = null
        /** Android 9: the file itself, under a passing name. */
        private var part: File? = null
        private var out: OutputStream? = null

        fun open() {
            val to = if (Build.VERSION.SDK_INT >= 29) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, name)
                    type?.let { put(MediaStore.Downloads.MIME_TYPE, it) }
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val i = activity.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: throw Exception("no Downloads")
                item = i
                activity.contentResolver.openOutputStream(i)!!
            } else {
                val f = File(folder().apply { mkdirs() }, ".wrappli-" + java.util.UUID.randomUUID())
                part = f
                f.outputStream()
            }
            out = to
        }
        fun write(b: ByteArray, count: Int = b.size) { out!!.write(b, 0, count); bytes += count }

        /** Its kind for the app that opens it: the ending of the name knows better than a site that says "just bytes". */
        fun openType(u: Uri): String {
            val vague = setOf(null, "", "application/octet-stream", "binary/octet-stream", "application/force-download", "application/download", "application/x-download")
            val said = runCatching { activity.contentResolver.getType(u) }.getOrNull()?.takeIf { it !in vague } ?: type?.lowercase()?.takeIf { it !in vague }
            return said ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "*/*"
        }

        fun finish() {
            out!!.close()
            item?.let { i -> activity.contentResolver.update(i, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null) }
            item?.let { i ->
                runCatching { activity.contentResolver.query(i, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0)?.let { name = it } } }
            }
            part?.let { p ->
                // "name (1).pdf" next to one of the same name, as Android 10 does by itself.
                val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
                val to = generateSequence(0) { it + 1 }.map { File(folder(), if (it == 0) name else name.take(dot) + " ($it)" + name.drop(dot)) }.first { !it.exists() }
                if (!p.renameTo(to)) throw Exception("not renamed")
                name = to.name
                path = to.path
                MediaScannerConnection.scanFile(activity.applicationContext, arrayOf(to.path), arrayOf(type), null)
            }
        }
        fun abandon() {
            runCatching { out?.close() }
            item?.let { runCatching { activity.contentResolver.delete(it, null, null) } }
            part?.delete()
        }

        @Suppress("DEPRECATION") // the only way before Android 10
        private fun folder() = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
    }

    private fun save(job: Job, input: InputStream, name: String, mimeType: String?, total: Long) {
        val f = PendingFile(name, mimeType)
        try {
            f.open()
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                if (job.cancelled) throw Exception("cancelled")
                f.write(buffer, n)
                job.got(f.bytes, total)
            }
            if (job.cancelled) throw Exception("cancelled")
            f.finish()
        } catch (e: Exception) {
            f.abandon()
            throw e
        }
        job.done(f)
    }

    private fun toast(text: String) = main.post { say(text) }
    private fun say(text: String) = Toast.makeText(activity, text, Toast.LENGTH_LONG).show()
}
