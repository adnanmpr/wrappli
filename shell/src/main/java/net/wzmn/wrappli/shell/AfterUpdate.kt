package net.wzmn.wrappli.shell

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.webkit.WebView
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.lang.ref.WeakReference

/**
 * The app's screens and their history over an update started from inside it: Android closes the app
 * while it is replaced and keeps nothing of them. The engine's own state of each page (the addresses
 * to go back to, the place on the page, what was typed) is written just before, and read once when
 * the new version opens.
 *
 * It is as private as the cookies: kept only in this app's own folder, never in a backup and never
 * handed to Wrappli. Gone once read, once the app is back in front without an update, or after an hour.
 */
object AfterUpdate {
    /** A window to open again: its place among what was kept. */
    const val EXTRA_INDEX = "net.wzmn.wrappli.extra.KEPT_WINDOW"
    private const val FORMAT = 2
    private const val MAX_SCREENS = 8
    private const val MAX_BYTES = 8_000_000
    private const val MAX_AGE_MS = 60 * 60_000L
    /** Android 17 starts an updated app again from nothing, a moment after Wrappli did: it gets the same. */
    private const val AGAIN_MS = 15_000L

    private class Screen(val url: String, val state: Bundle)

    /** The open pages, the app's main one first and the windows over it after. */
    private val open = mutableListOf<WeakReference<WebView>>()
    private var read: List<Screen> = emptyList()
    private var readAt = 0L

    private fun file(ctx: Context) = File(ctx.noBackupFilesDir, "after-update")

    fun opened(web: WebView, window: Boolean) {
        if (!window) open.clear()
        open += WeakReference(web)
    }

    fun closed(web: WebView) { open.removeAll { it.get().let { w -> w == null || w === web } } }

    /** On the main thread. [asked]: the address the app will be told to open afterwards. @return writes it; run it off the main thread. */
    fun keep(ctx: Context, asked: String?): () -> Unit {
        val webs = open.mapNotNull { it.get() }
        val screens = (webs.take(1) + webs.drop(1).takeLast(MAX_SCREENS - 1)).mapNotNull { w ->
            val state = Bundle()
            if (w.saveState(state) == null) null else Screen(w.url.orEmpty().takeIf { it.length < 8192 }.orEmpty(), state)
        }
        val f = file(ctx.applicationContext)
        return {
            val part = File(f.path + ".part")
            runCatching {
                @Suppress("DEPRECATION")
                val all = screens.map { s -> s.url to s.state.keySet().mapNotNull { k -> (s.state.get(k) as? ByteArray)?.let { k to it } } }
                if (all.isEmpty() || all.sumOf { s -> s.second.sumOf { it.second.size } } > MAX_BYTES) { f.delete(); return@runCatching }
                DataOutputStream(part.outputStream().buffered()).use { o ->
                    o.writeInt(FORMAT)
                    o.writeLong(System.currentTimeMillis())
                    o.writeUTF(asked.orEmpty().takeIf { it.length < 8192 }.orEmpty())
                    o.writeInt(all.size)
                    for ((url, parts) in all) {
                        o.writeUTF(url)
                        o.writeInt(parts.size)
                        for ((k, v) in parts) { o.writeUTF(k); o.writeInt(v.size); o.write(v) }
                    }
                }
                if (!part.renameTo(f)) f.delete()
            }.onFailure { f.delete() }
            part.delete()
        }
    }

    /** The app is in front and nothing was updated: what was kept is of no use. */
    fun forget(ctx: Context) {
        val f = file(ctx)
        if (!f.exists()) return
        val updated = updatedAt(ctx)
        // Just updated: Android 17 is about to start the app once more ([AGAIN_MS]).
        if (updated >= f.lastModified() && System.currentTimeMillis() - updated in 0..AGAIN_MS) { deleteSoon(f); return }
        f.delete()
    }

    /** Kept for that second start only, not until the app is next opened. */
    private fun deleteSoon(f: File) {
        val written = f.lastModified()
        Handler(Looper.getMainLooper()).postDelayed({ if (f.lastModified() == written) f.delete() }, AGAIN_MS)
    }

    private fun updatedAt(ctx: Context) = ctx.packageManager.getPackageInfo(ctx.packageName, 0).lastUpdateTime

    /**
     * Puts the main page back, if the app was just updated and [intent] asks for nothing else.
     * [again]: Android makes the screen again by itself, and the intent is only the one it once began with.
     * @return false: open as usual.
     */
    fun restore(web: WebView, intent: Intent?, again: Boolean): Boolean {
        if (again) {
            val main = take(web.context.applicationContext, null, again = true, leave = true).firstOrNull() ?: return false
            return put(web, main).also { Log.i("Wrappli", "after update: page back in the screen Android made again: $it") }
        }
        if (read.isEmpty() || SystemClock.elapsedRealtime() - readAt > AGAIN_MS) {
            read = take(web.context.applicationContext, intent, again = false, leave = false)
            if (read.isEmpty()) return false
            readAt = SystemClock.elapsedRealtime()
            Handler(Looper.getMainLooper()).postDelayed({ if (SystemClock.elapsedRealtime() - readAt >= AGAIN_MS) read = emptyList() }, AGAIN_MS + 100)
        } else if (intent?.action != Intent.ACTION_MAIN) return false
        val ok = put(web, read[0])
        Log.i("Wrappli", "after update: ${read.size} screens, main page back: $ok")
        return ok
    }

    /** The windows that were open over the main page: what to open again, bottom first. */
    fun windows(): List<Pair<Int, String>> = read.drop(1).mapIndexed { i, s -> i + 1 to s.url }

    fun restoreWindow(web: WebView, index: Int): Boolean = read.getOrNull(index)?.takeIf { index > 0 }?.let { put(web, it) } ?: false

    private fun put(web: WebView, s: Screen) = (runCatching { web.restoreState(Bundle(s.state)) }.getOrNull()?.size ?: 0) > 0

    private fun take(ctx: Context, intent: Intent?, again: Boolean, leave: Boolean): List<Screen> {
        val f = file(ctx)
        if (!f.exists()) return emptyList()
        val screens = runCatching {
            DataInputStream(f.inputStream().buffered()).use { i ->
                // 1: only the page in front (a few days of test versions).
                val format = i.readInt()
                if (format !in 1..FORMAT) return@runCatching null
                val at = i.readLong()
                val url = i.readUTF()
                val updated = updatedAt(ctx)
                if (updated < at || System.currentTimeMillis() - at !in 0..MAX_AGE_MS) return@runCatching null
                val asked = again || intent?.action == Intent.ACTION_MAIN || (intent?.action == Intent.ACTION_VIEW && url.isNotEmpty() && intent.dataString == url)
                if (!asked) return@runCatching null
                List(if (format == 1) 1 else i.readInt().also { require(it in 1..MAX_SCREENS) }) {
                    val page = if (format == 1) url else i.readUTF()
                    val state = Bundle()
                    repeat(i.readInt()) {
                        val k = i.readUTF()
                        val size = i.readInt()
                        require(size in 0..MAX_BYTES)
                        state.putByteArray(k, ByteArray(size).also(i::readFully))
                    }
                    Screen(page, state)
                }
            }
        }.getOrNull().orEmpty()
        // At once: if the engine cannot take it, the next start is an ordinary one.
        if (!leave) f.delete() else deleteSoon(f)
        Log.i("Wrappli", "after update: kept ${screens.size} screens, asked for ${intent?.action?.substringAfterLast('.')}")
        return screens
    }
}
