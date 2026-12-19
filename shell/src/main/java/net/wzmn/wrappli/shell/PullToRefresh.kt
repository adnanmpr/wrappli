package net.wzmn.wrappli.shell

import android.content.Context
import android.view.MotionEvent
import android.webkit.WebView

/**
 * A WebView that knows when the user is pulling past the top of the page.
 *
 * It uses the engine's own overscroll signal ([onOverScrolled] with `clampedY` at the top). That
 * fires only when nothing on the page can scroll further up: inner scrolling areas chain their
 * scroll to the page first, and pages that handle the gesture themselves never overscroll. The
 * standard SwipeRefreshLayout asks [canScrollUpForRefresh]; its own check (`canScrollVertically`)
 * sees only the page's top level, so it would refresh while an inner list is scrolled down.
 */
class ShellWebView(context: Context) : WebView(context) {
    private var overscrolledTop = false

    /**
     * With "keep playing in the background": the WebView never hears that its window was hidden.
     * When the screen turns off (or the app is left) the window becomes invisible, and the engine
     * then treats the page as hidden and pauses its video, as Chrome on Android does with a
     * background tab, whatever the page script sees.
     */
    var keepVisible = false

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(if (keepVisible) android.view.View.VISIBLE else visibility)
    }

    /** [keepVisible] changed while the window is hidden: the engine hears it now, not at the next change. */
    fun tellEngine() = super.onWindowVisibilityChanged(if (keepVisible) android.view.View.VISIBLE else windowVisibility)

    /** This touch began on the strip where Android's home gesture starts: the page never sees it. */
    private var systemSwipe = false

    /** Adds to the bar over selected text (what the extensions offer for it). */
    var selectionItems: ((android.view.Menu, android.view.ActionMode) -> Unit)? = null

    override fun startActionMode(callback: android.view.ActionMode.Callback, type: Int): android.view.ActionMode? =
        super.startActionMode(if (type == android.view.ActionMode.TYPE_FLOATING) WithItems(callback) else callback, type)

    private inner class WithItems(val own: android.view.ActionMode.Callback) : android.view.ActionMode.Callback2() {
        override fun onCreateActionMode(mode: android.view.ActionMode, menu: android.view.Menu) = own.onCreateActionMode(mode, menu).also { if (it) selectionItems?.invoke(menu, mode) }
        override fun onPrepareActionMode(mode: android.view.ActionMode, menu: android.view.Menu): Boolean {
            val changed = own.onPrepareActionMode(mode, menu)
            // The engine makes the menu anew each time.
            if (changed) selectionItems?.invoke(menu, mode)
            return changed
        }
        // Ours have listeners of their own and never get here.
        override fun onActionItemClicked(mode: android.view.ActionMode, item: android.view.MenuItem) = own.onActionItemClicked(mode, item)
        override fun onDestroyActionMode(mode: android.view.ActionMode) = own.onDestroyActionMode(mode)
        override fun onGetContentRect(mode: android.view.ActionMode, view: android.view.View, out: android.graphics.Rect) {
            if (own is android.view.ActionMode.Callback2) own.onGetContentRect(mode, view, out) else super.onGetContentRect(mode, view, out)
        }
    }

    /** Where the last touch began, in this view's pixels (for a long press: what is under it). */
    var downX = 0f
        private set
    var downY = 0f
        private set

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            downX = ev.x; downY = ev.y
            overscrolledTop = false
            systemSwipe = startsInSystemGestureArea(ev)
        }
        // Android takes a swipe up from the bottom edge (home, recent apps) only after the finger
        // has moved some way; until then the page gets the touch too, and a site that follows
        // drags (Facebook's reels) moved along with the system gesture.
        if (systemSwipe) return true
        return super.dispatchTouchEvent(ev)
    }

    private fun startsInSystemGestureArea(ev: MotionEvent): Boolean {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.Q) return false
        val insets = rootWindowInsets ?: return false
        @Suppress("DEPRECATION")
        val bottom = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            insets.getInsets(android.view.WindowInsets.Type.mandatorySystemGestures()).bottom
        } else insets.mandatorySystemGestureInsets.bottom
        if (bottom <= 0) return false
        val root = rootView ?: return false
        val at = IntArray(2).also { root.getLocationOnScreen(it) }
        return ev.rawY >= at[1] + root.height - bottom
    }

    override fun onOverScrolled(scrollX: Int, scrollY: Int, clampedX: Boolean, clampedY: Boolean) {
        super.onOverScrolled(scrollX, scrollY, clampedX, clampedY)
        if (clampedY && scrollY <= 0) overscrolledTop = true
    }

    /** False only once this touch has pulled past the top: then pull-to-refresh may take over. */
    fun canScrollUpForRefresh(): Boolean = scrollY > 0 || !overscrolledTop
}

/**
 * Android's SwipeRefreshLayout, fed by [ShellWebView.canScrollUpForRefresh].
 *
 * SwipeRefreshLayout notes where a touch starts only if, at that moment, the child cannot scroll
 * up. Our signal comes later (the engine reports overscroll after the finger moves), so on the
 * first touch event it is told "cannot scroll up" to record the start, and asked again on moves.
 */
class PageRefreshLayout(context: Context, private val web: ShellWebView) :
    androidx.swiperefreshlayout.widget.SwipeRefreshLayout(context) {
    private var atDown = false
    /** A second finger touched during this gesture: a pinch, never a pull to refresh. */
    private var pinch = false
    private var downY = 0f

    init {
        setOnChildScrollUpCallback { _, _ -> pinch || (!atDown && web.canScrollUpForRefresh()) }
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> { pinch = false; downY = ev.y }
            MotionEvent.ACTION_POINTER_DOWN -> pinch = true
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (pinch) return false
        if (ev.actionMasked != MotionEvent.ACTION_DOWN) return super.onInterceptTouchEvent(ev)
        atDown = true
        try {
            return super.onInterceptTouchEvent(ev)
        } finally {
            atDown = false
        }
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        // The pull had begun when the second finger came: let the circle go back without refreshing
        // (an "up" where the pull started), and ignore the rest of this gesture.
        if (ev.actionMasked == MotionEvent.ACTION_POINTER_DOWN) {
            val up = MotionEvent.obtain(ev.downTime, ev.eventTime, MotionEvent.ACTION_UP, ev.getX(0), downY, 0)
            super.onTouchEvent(up)
            up.recycle()
            return true
        }
        if (pinch) return true
        return super.onTouchEvent(ev)
    }
}
