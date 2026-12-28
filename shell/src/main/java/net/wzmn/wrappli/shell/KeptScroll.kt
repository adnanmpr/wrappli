package net.wzmn.wrappli.shell

import android.os.SystemClock
import android.webkit.WebView

/**
 * Where [web]'s page was scrolled when a video went to full screen. The engine moves the page to its top then, and in a
 * WebView it never puts it back. The page's script does so at once ([MediaWatch]); when the page is at its top all the
 * same, [restore] puts it back once full screen is over and the page has its former width again (the screen may still be
 * turning). A page that has become much shorter (a feed that let its items go) is left: the place is gone, and its end would
 * only make it load more.
 */
class KeptScroll(private val web: WebView) {
    private val x = web.scrollX
    private val y = web.scrollY
    private val width = web.width
    private val tall = web.contentHeight
    private val url = web.url
    private var since = 0L

    fun restore() {
        if (y == 0 && x == 0) return
        since = SystemClock.uptimeMillis()
        look()
    }

    private fun look() = web.evaluateJavascript("!document.fullscreenElement") { left ->
        val waited = SystemClock.uptimeMillis() - since
        when {
            // Another page (the next video), or the user or the site already moved this one: theirs.
            web.url != url || web.scrollY != 0 -> Unit
            left == "true" && web.width == width && !web.isLayoutRequested -> if (web.contentHeight >= tall * 0.9f) web.scrollTo(x, y)
            // The phone is held the other way now: about the same place in a page of another height.
            left == "true" && waited > TURN_MS -> web.scrollTo(0, if (tall > 0) (y.toLong() * web.contentHeight / tall).toInt() else y)
            waited < GIVE_UP_MS -> web.postDelayed(::look, 30)
        }
    }

    private companion object {
        const val TURN_MS = 1500L
        const val GIVE_UP_MS = 4000L
    }
}
