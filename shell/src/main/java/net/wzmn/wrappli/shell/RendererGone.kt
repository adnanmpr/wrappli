package net.wzmn.wrappli.shell

import android.os.SystemClock
import android.util.Log

/**
 * The engine draws all the app's pages in a process of its own, which Android stops when memory runs
 * out (or which crashes on a page). Unless every WebView says it can go on, the whole app is closed.
 * All of them hear of it at once; the app's screen is then made again, with its page and history.
 */
object RendererGone {
    private const val TOGETHER_MS = 2_000L
    private const val AGAIN_MS = 30_000L
    private var at = 0L
    private var survives = true

    /** False when it has just happened before: the page itself does it, and making it again would never end. */
    fun survive(): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (at != 0L && now - at < TOGETHER_MS) return survives
        survives = at == 0L || now - at > AGAIN_MS
        at = now
        Log.w("Wrappli", "the page's process is gone" + if (survives) ": the page is opened again" else " twice")
        if (survives) Extensions.startOver()
        return survives
    }
}
