package net.wzmn.wrappli.shell

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView

/**
 * Back in the app (most often after the screen was off for some minutes), the engine now and then draws nothing at all,
 * though the page is alive: the user sees the bare color behind it until the app is left and opened again. A moment
 * after each return the screen is looked at; when the whole page is that one color, the page is hidden and shown, and
 * if that is not enough taken off the screen and put back, which makes the engine draw it anew. Nothing is reloaded.
 */
class BlankPage(private val activity: Activity, private val root: View, private val web: WebView, private val covered: () -> Boolean) {
    private val main = Handler(Looper.getMainLooper())

    private val bornAt = SystemClock.elapsedRealtime()
    private var leftAt = bornAt
    private var startedAt = bornAt

    fun onStart() { main.removeCallbacksAndMessages(null); startedAt = SystemClock.elapsedRealtime(); main.postDelayed({ look(0) }, FIRST_MS) }

    fun stop() { main.removeCallbacksAndMessages(null); leftAt = SystemClock.elapsedRealtime() }

    /** Kept in the app's own files too, the last few only: Android's log forgets within minutes. No address in it. */
    private fun note(what: String) {
        Log.w(TAG, "blank page: $what")
        runCatching {
            val f = java.io.File(activity.filesDir, "blank-page.txt")
            val before = if (f.isFile) f.readLines().takeLast(39) else emptyList()
            f.writeText((before + "${java.time.LocalDateTime.now().withNano(0)} $what").joinToString("\n"))
        }
    }

    private fun look(tried: Int) {
        if (activity.isFinishing || activity.isDestroyed || covered() || !web.isAttachedToWindow || web.width < GRID || web.height < GRID || web.url == null) return
        val behind = (root.background as? ColorDrawable)?.color ?: (activity.window.decorView.background as? ColorDrawable)?.color ?: return
        val at = IntArray(2).also(web::getLocationInWindow)
        val area = Rect(at[0], at[1], at[0] + web.width, at[1] + web.height)
        if (!area.intersect(0, 0, activity.window.decorView.width, activity.window.decorView.height)) return
        val picture = Bitmap.createBitmap(GRID, GRID, Bitmap.Config.ARGB_8888)
        runCatching {
            PixelCopy.request(activity.window, area, picture, { result ->
                val blank = result == PixelCopy.SUCCESS && allOf(picture, behind)
                picture.recycle()
                if (blank) again(tried) else if (tried > 0) note("drawn again (step $tried)")
            }, main)
        }.onFailure { picture.recycle() }
    }

    private fun again(tried: Int) {
        if (activity.isFinishing || activity.isDestroyed || covered()) return
        note("the engine drew nothing (tried $tried, loaded ${web.progress}%, away ${(startedAt - leftAt) / 1000} s, app up ${(startedAt - bornAt) / 1000} s)")
        when (tried) {
            0 -> { web.visibility = View.INVISIBLE; web.post { web.visibility = View.VISIBLE; web.invalidate() } }
            1 -> (web.parent as? ViewGroup)?.let { p ->
                val i = p.indexOfChild(web); val size = web.layoutParams; val focused = web.hasFocus()
                p.removeView(web); p.addView(web, i, size)
                if (focused) web.requestFocus()
            }
            else -> return
        }
        main.postDelayed({ look(tried + 1) }, NEXT_MS)
    }

    /** Nearly all of it: the menu button and the loading line may be over the page. */
    private fun allOf(b: Bitmap, color: Int): Boolean {
        val px = IntArray(GRID * GRID).also { b.getPixels(it, 0, GRID, 0, 0, GRID, GRID) }
        return px.count { it or OPAQUE == color or OPAQUE } >= px.size * 0.95
    }

    private companion object {
        const val TAG = "Wrappli"
        const val GRID = 24
        const val OPAQUE = 0xff000000.toInt()
        const val FIRST_MS = 700L
        const val NEXT_MS = 600L
    }
}
