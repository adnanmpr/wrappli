package net.wzmn.wrappli.shell

import android.content.Context
import android.os.SystemClock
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
    private var touchedAt = 0L
    /** The user touched the page a moment ago: what it asks for now is probably that. */
    val touchedLately get() = touchedAt > 0 && SystemClock.elapsedRealtime() - touchedAt < 5_000

    private var overscrolledTop = false
    /**
     * This touch scrolled the page before reaching its top: no pull (header bar or refresh) in it, as in Chromium
     * browsers, where only a touch that begins with the page already at its top pulls (owner, 2026-12-22).
     */
    private var scrolledFirst = false
    private var touching = false
    /** Where the page was when the finger came down: a few pixels short of the top still counts as the top. */
    private var startScroll = 0
    /** Yahoo Mail rests ~3 px short of the top: that much scrolled on the way is no scroll before the top. */
    private val nearTop = (4 * context.resources.displayMetrics.density).toInt()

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
        if (ev.actionMasked == MotionEvent.ACTION_UP) touchedAt = SystemClock.elapsedRealtime()
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            downX = ev.x; downY = ev.y
            overscrolledTop = false
            scrolledFirst = false
            startScroll = scrollY
            systemSwipe = startsInSystemGestureArea(ev)
        }
        // Android takes a swipe up from the bottom edge (home, recent apps) only after the finger
        // has moved some way; until then the page gets the touch too, and a site that follows
        // drags (Facebook's reels) moved along with the system gesture.
        if (systemSwipe) return true
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> touching = true
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> touching = false
        }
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

    override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
        super.onScrollChanged(l, t, oldl, oldt)
        if (t != oldt && touching && !overscrolledTop && startScroll > nearTop) scrolledFirst = true
    }

    /** False only once this touch has pulled past the top: then pull-to-refresh may take over. */
    fun canScrollUpForRefresh(): Boolean = scrollY > 0 || !overscrolledTop || scrolledFirst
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
    private var downX = 0f
    /**
     * The touch's first move (past the touch slop) was not mostly downward: no pull in it, even if it turns down later
     * (owner, 2026-12-22). Null until it has moved that far.
     */
    private var sideways: Boolean? = null
    /** The finger's y at the move before this one: the engine tells it reached the top one move late. */
    private var prevY = 0f
    private val slop = android.view.ViewConfiguration.get(context).scaledTouchSlop

    init {
        setOnChildScrollUpCallback { _, _ -> pinch || sideways == true || (!atDown && web.canScrollUpForRefresh()) }
    }

    /** The header bar that a pull at the top of the page brings (the "pull down" menu choice). */
    interface HeaderPull {
        /** 0..1: how much of the bar is out, following the finger; 0 = let go before it was all out, it goes back. */
        fun peek(fraction: Float)
        /** All of it out (true): it stays after the finger lets go; false: pulled back up before that. */
        fun reveal(on: Boolean)
        /** The bar is already out (a pull before brought it): a new pull is a refresh from its start. */
        val isOut: Boolean
        /** Out and in its place (no longer sliding down): the refresh's circle may come from under it. */
        val isSettled: Boolean
    }

    /**
     * Set only in that mode. A pull at the top of the page first brings the header bar, following the finger, with a
     * rough feel (light ticks as it moves) and a click when it is all out; pulled on, it becomes a refresh (Android's
     * circle, which starts only then), with a click when letting go would refresh. Back up undoes each step.
     */
    var headerPull: HeaderPull? = null

    private enum class Phase { NONE, HEADER, REFRESH }
    private var phase = Phase.NONE
    /** Where the pull past the top began (the finger's y), NaN until the page reached its top. */
    private var pullFrom = Float.NaN
    private var revealed = false
    /** The bar was out before this pull: no bar step, the refresh starts at once (owner, 2026-12-22). */
    private var wasOut = false
    private var armed = false
    /** Without pull to refresh: the page has the touch again (the bar is all out, or the finger went back up). */
    private var handed = false
    private var lastTick = 0f
    private val density = context.resources.displayMetrics.density
    /** How far the finger goes for the whole bar. */
    private val headerAt = 110 * density
    /** From here on it is a refresh (the circle starts). */
    private val refreshFrom = 150 * density
    /** Letting go past here refreshes: Android's own distance (its circle moves half the finger's way, 64 dp), and its slop. */
    private val armedAt = refreshFrom + 2 * 64 * density + android.view.ViewConfiguration.get(context).scaledTouchSlop
    /** Going back up this much under a point undoes it. */
    private val back = 24 * density
    /** One light tick every this much of the finger's way. */
    private val tickEvery = 9 * density

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> { pinch = false; downY = ev.y; downX = ev.x; prevY = ev.y; sideways = null; pullFrom = Float.NaN; revealed = false; armed = false; handed = false; phase = Phase.NONE }
            MotionEvent.ACTION_POINTER_DOWN -> { pinch = true; endPull(false) }
            MotionEvent.ACTION_MOVE -> {
                if (sideways == null) {
                    val dx = ev.x - downX; val dy = ev.y - downY
                    if (dx * dx + dy * dy > slop * slop) sideways = !(dy > 0 && dy >= kotlin.math.abs(dx))
                }
                followPull(ev)
                prevY = ev.y
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val handled = super.dispatchTouchEvent(ev)
                endPull(ev.actionMasked == MotionEvent.ACTION_UP)
                return handled
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun followPull(ev: MotionEvent) {
        val hp = headerPull ?: return
        if (pinch || sideways != false) return
        if (pullFrom.isNaN()) {
            // From where the page could go no further up.
            if (ev.y > downY && !web.canScrollUpForRefresh()) {
                // From the move before: on a quick flick the engine says so only after the finger went hundreds of pixels.
                pullFrom = prevY; lastTick = 0f; phase = Phase.HEADER
                wasOut = hp.isOut
                if (wasOut) revealed = true
            } else return
        }
        val dy = ev.y - pullFrom
        // With the bar out, the refresh's distances count from the start of the pull.
        val from = if (wasOut) 0f else refreshFrom
        val armAt = armedAt - refreshFrom + from
        // The rough feel: a light tick for every bit of the way, both ways, until the refresh is armed.
        if (!armed && kotlin.math.abs(dy - lastTick) >= tickEvery) { lastTick = dy; haptic(Feel.TICK) }
        if (!wasOut && !revealed && dy >= headerAt) { revealed = true; hp.reveal(true); haptic(Feel.CLICK) }
        else if (!wasOut && revealed && phase == Phase.HEADER && dy < headerAt - back) { revealed = false; hp.reveal(false) }
        if (!revealed) hp.peek((dy / headerAt).coerceIn(0f, 1f))
        if (isEnabled) {
            // The refresh only once the bar stands in its place: on a quick flick one move crosses both points, and the
            // circle came out while the bar was still sliding down (owner, 2026-12-23). Such a flick brings only the bar.
            if (phase == Phase.HEADER && dy >= from && hp.isSettled) { phase = Phase.REFRESH; startRefreshAt(ev, pullFrom + from) }
            else if (phase == Phase.REFRESH && !wasOut && dy < from - back) { phase = Phase.HEADER; armed = false; letGoOfRefresh(ev, refreshY) }
            if (phase == Phase.REFRESH) {
                if (!armed && dy >= armAt) { armed = true; haptic(Feel.CLICK) }
                else if (armed && dy < armAt - back) { armed = false; haptic(Feel.TICK) }
            }
        }
    }

    private fun endPull(up: Boolean) {
        if (pullFrom.isNaN()) return
        if (!revealed) headerPull?.peek(0f)
        // Let go to refresh: the bar is not wanted (unless it was out before this pull).
        else if (!wasOut && up && phase == Phase.REFRESH && isRefreshing) headerPull?.reveal(false).also { headerPull?.peek(0f) }
        pullFrom = Float.NaN
        phase = Phase.NONE
    }

    private enum class Feel { TICK, CLICK }

    /** None when touch vibration is off on the phone. Android 14+ has a texture tick made for dragging. */
    private fun haptic(feel: Feel) {
        val kind = when (feel) {
            Feel.TICK -> if (android.os.Build.VERSION.SDK_INT >= 34) android.view.HapticFeedbackConstants.SEGMENT_FREQUENT_TICK else android.view.HapticFeedbackConstants.CLOCK_TICK
            Feel.CLICK -> if (android.os.Build.VERSION.SDK_INT >= 30) android.view.HapticFeedbackConstants.CONFIRM else android.view.HapticFeedbackConstants.LONG_PRESS
        }
        performHapticFeedback(kind)
    }

    /** Where the refresh's own pull began. */
    private var refreshY = 0f

    /** The refresh circle goes back without refreshing: an "up" where its pull began. */
    private fun letGoOfRefresh(ev: MotionEvent, y: Float) {
        val up = MotionEvent.obtain(ev.downTime, ev.eventTime, MotionEvent.ACTION_UP, ev.x, y, 0)
        super.onTouchEvent(up)
        up.recycle()
    }

    /** Android's refresh pull starts at [y], from nothing (as a touch beginning at that point). */
    private fun startRefreshAt(ev: MotionEvent, y: Float) {
        // Where the refresh part of the pull began, not where the finger is: a quick flick gives few moves, and
        // Android's refresh measures from its start (it got none of the way before, and refused to refresh).
        refreshY = y
        val down = MotionEvent.obtain(ev.downTime, ev.eventTime, MotionEvent.ACTION_DOWN, ev.x, y, 0)
        atDown = true
        try { super.onInterceptTouchEvent(down) } finally { atDown = false }
        super.onTouchEvent(down)
        down.recycle()
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        // Without pull to refresh, the page does not get the pull while the bar comes ([onTouchEvent] gives it back).
        if (headerPull != null && !isEnabled && !pullFrom.isNaN() && !handed && !pinch) return true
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
        if (headerPull != null && !isEnabled) {
            if (!handed && (revealed || (!pullFrom.isNaN() && ev.y - pullFrom < -tickEvery))) {
                // The rest of the same drag goes to the page, as a touch starting here.
                handed = true
                val down = MotionEvent.obtain(ev.downTime, ev.eventTime, MotionEvent.ACTION_DOWN, ev.x, ev.y, 0)
                web.dispatchTouchEvent(down)
                down.recycle()
                return true
            }
            if (handed) web.dispatchTouchEvent(ev)
            return true
        }
        // The pull had begun when the second finger came: let the circle go back without refreshing
        // (an "up" where the pull started), and ignore the rest of this gesture.
        if (ev.actionMasked == MotionEvent.ACTION_POINTER_DOWN) {
            val up = MotionEvent.obtain(ev.downTime, ev.eventTime, MotionEvent.ACTION_UP, ev.getX(0), downY, 0)
            super.onTouchEvent(up)
            up.recycle()
            return true
        }
        if (pinch) return true
        // With the header bar's pull, Android's refresh gets the touch only from where it becomes a refresh.
        if (headerPull != null && phase != Phase.REFRESH && ev.actionMasked != MotionEvent.ACTION_DOWN) return true
        return super.onTouchEvent(ev)
    }
}
