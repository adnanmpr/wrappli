package net.wzmn.wrappli.shell

import android.app.Activity
import android.graphics.Rect
import android.graphics.RectF
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout

/**
 * The floating window (picture-in-picture) shows the video alone, without the site around it. The
 * engine gives apps no access to a page's video layer (Chrome floats just that), so the frame that is
 * playing paints the video's pictures on a layer of ours over the whole page ([MediaWatch], "float"),
 * and here the screen is enlarged until that picture fills the window.
 *
 * Nothing is laid out again meanwhile: the page keeps the size it had and never learns that its window
 * is tiny. Sites rebuild for such a size (Facebook removed the video and showed its buttons).
 */
class FloatingVideo(private val activity: Activity, private val root: View, private val pageOf: () -> View, private val full: () -> View?) {
    /** The page whose video floats: the app's own, or the pop-up's. */
    private val page get() = pageOf()

    /** A screen as it was before the window floated: its size, and where the page is in it. */
    private class Place(val width: Int, val height: Int, val page: Rect)

    private var rootPlace: Place? = null
    private var fullPlace: Place? = null
    private var shown: View? = null
    private var picture: RectF? = null
    /** The window size the last zoom was for. */
    private var appliedW = 0
    private var appliedH = 0

    private val decor get() = activity.window.decorView
    private val whole = RectF(0f, 0f, 1f, 1f)

    init {
        root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> remember() }
        decor.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob -> if (shown != null && (r - l != or - ol || b - t != ob - ot)) decor.post(::apply) }
        // The window took a new size (the first time, or a video of other proportions): fitted before that frame is
        // drawn, not one frame after it, when the page showed unscaled for a moment (a flicker, 2026-12-19).
        decor.viewTreeObserver.addOnPreDrawListener {
            if (shown != null && (decor.width != appliedW || decor.height != appliedH)) apply()
            true
        }
    }

    /** A video's full-screen view: laid out after the page under it, so its size is taken from itself. */
    fun watch(v: View) = v.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> if (full() === v) remember() }

    /** Taken on every layout until the window floats; by then Android has made it small. */
    fun remember() {
        if (activity.isInPictureInPictureMode || shown != null) return
        if (root.width > 0 && page.width > 0) {
            // Its own scrolling is counted as an offset too: taken back here.
            val r = Rect(page.scrollX, page.scrollY, page.scrollX + page.width, page.scrollY + page.height)
            runCatching { (root as ViewGroup).offsetDescendantRectToMyCoords(page, r) }.onSuccess { rootPlace = Place(root.width, root.height, r) }
        }
        fullPlace = full()?.takeIf { it.width > 0 }?.let { Place(it.width, it.height, Rect(0, 0, it.width, it.height)) } ?: fullPlace.takeIf { full() != null }
    }

    /** The window floats now, or the picture moved. [at]: its part of the page, in fractions of it; null: not known yet. */
    fun show(at: RectF?) {
        val v = full() ?: root
        if (shown !== v) { shown?.let(::restore); shown = v }
        picture = at ?: picture ?: whole
        apply()
    }

    fun end() {
        shown?.let(::restore)
        appliedW = 0; appliedH = 0
        shown = null
        picture = null
    }

    /** Where [at] is on the screen now, for Android to grow the window from (null: not laid out). */
    fun onScreen(at: RectF?): Rect? {
        val v = full() ?: page
        if (shown != null || v.width == 0) return null
        val l = IntArray(2).also { v.getLocationInWindow(it) }
        val a = at ?: whole
        return Rect(l[0] + (a.left * v.width).toInt(), l[1] + (a.top * v.height).toInt(), l[0] + (a.right * v.width).toInt(), l[1] + (a.bottom * v.height).toInt())
    }

    private fun apply() {
        val v = shown ?: return
        val p = (if (v === root) rootPlace else fullPlace) ?: return
        val a = picture ?: whole
        val w = decor.width
        val h = decor.height
        val width = a.width() * p.page.width()
        val height = a.height() * p.page.height()
        if (w == 0 || h == 0 || width <= 0 || height <= 0) return
        if (v.layoutParams.let { it.width != p.width || it.height != p.height }) v.layoutParams = FrameLayout.LayoutParams(p.width, p.height, Gravity.TOP or Gravity.LEFT)
        val scale = maxOf(w / width, h / height)
        appliedW = w; appliedH = h
        android.util.Log.i("Wrappli", "floating: window ${w}x$h, ${if (v === root) "page" else "full screen"} ${p.width}x${p.height} page ${p.page}, picture $a = ${width.toInt()}x${height.toInt()}, scale $scale")
        v.pivotX = 0f; v.pivotY = 0f
        v.scaleX = scale; v.scaleY = scale
        v.translationX = w / 2f - scale * (p.page.left + a.centerX() * p.page.width())
        v.translationY = h / 2f - scale * (p.page.top + a.centerY() * p.page.height())
    }

    private fun restore(v: View) {
        v.scaleX = 1f; v.scaleY = 1f
        v.translationX = 0f; v.translationY = 0f
        if (v.layoutParams != null) v.layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    }
}
