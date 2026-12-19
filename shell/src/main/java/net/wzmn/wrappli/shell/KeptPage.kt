package net.wzmn.wrappli.shell

import android.os.Bundle
import android.os.Parcel
import android.webkit.WebView
import java.util.WeakHashMap

/**
 * The page and its history while the screen is away or made again. Android takes about half a
 * megabyte of it and stops the app over more; some sites (YouTube Music) keep that much in their
 * history. A large one stays in the app's memory, and Android gets only the page's address: after
 * it stopped the app, the page opens again without its history.
 */
object KeptPage {
    private const val MAX_BYTES = 100_000
    private const val KEY = "keptPage"
    private const val URL = "keptPageUrl"

    private var next = 1
    /** Each screen has one entry, the latest: an app left many times would else push out the screens under it. */
    private val ids = WeakHashMap<WebView, Int>()
    /** The last few: one for each open screen of the app. */
    private val large = object : LinkedHashMap<Int, Bundle>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, Bundle>) = size > 4
    }
    /** This run of the app: a number from before Android stopped it means nothing. */
    private val run = System.nanoTime()

    fun save(web: WebView, out: Bundle) {
        val state = Bundle()
        web.saveState(state) ?: return
        val size = Parcel.obtain().let { p -> try { p.writeBundle(state); p.dataSize() } finally { p.recycle() } }
        if (size <= MAX_BYTES) { ids[web]?.let(large::remove); out.putAll(state); return }
        val id = ids.getOrPut(web) { next++ }
        large.remove(id)
        large[id] = state
        out.putLongArray(KEY, longArrayOf(run, id.toLong()))
        web.url?.takeIf { it.length < 8192 }?.let { out.putString(URL, it) }
    }

    /** The screen was closed for good. */
    fun closed(web: WebView) { ids.remove(web)?.let(large::remove) }

    /** @return false when there was nothing to go back to. */
    fun restore(web: WebView, saved: Bundle): Boolean {
        val kept = saved.getLongArray(KEY)?.takeIf { it.size == 2 && it[0] == run }?.let { large.remove(it[1].toInt()) }
        if (web.restoreState(kept ?: saved) != null) return true
        val url = saved.getString(URL)?.takeIf { it.startsWith("https://") || it.startsWith("http://") } ?: return false
        web.loadUrl(url)
        return true
    }
}
