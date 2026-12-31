package net.wzmn.wrappli.shell

import android.app.Activity
import android.content.pm.ActivityInfo
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.FrameLayout

/**
 * Full-screen video (the site's "full screen" button, `requestFullscreen()`): the WebView hands
 * over a view, shown here over everything, black behind, system bars hidden (a swipe from the
 * edge shows them for a moment), the screen kept on, and turned by [turn]. Back leaves it.
 */
class Fullscreen(
    private val activity: Activity,
    /** The whole app is set to full screen: the bars stay hidden after a video leaves it. */
    private val appFullScreen: () -> Boolean = { false },
    /** In the app's full screen, the navigation bar stays (only the status bar is hidden). */
    private val appKeepsNavigation: () -> Boolean = { false },
    private val keepVisible: () -> Boolean = { false },
    /** [BY_VIDEO]: a wide video in landscape, a tall one upright; [BY_TILT]: with the phone, also while Android's auto-rotate is off; [BY_PHONE]: as everywhere on the phone. */
    private val turn: () -> String = { BY_VIDEO },
    /** The page the video is in. */
    private val page: () -> WebView? = { null },
    private val onChange: () -> Unit,
) {
    private var view: Holder? = null
    private var scroll: KeptScroll? = null
    private var callback: WebChromeClient.CustomViewCallback? = null
    private var orientationBefore = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED

    val isOn: Boolean get() = view != null

    /** The view on screen now (null: none), for the floating window. */
    val shown: View? get() = view

    /**
     * Holds the video's view. With "keep playing in the background" it never hears that its window was
     * hidden, as [ShellWebView] does for the page: the engine pauses a hidden video, so one in full
     * screen (or floating) stopped when the screen was turned off.
     */
    private inner class Holder : FrameLayout(activity) {
        override fun dispatchWindowVisibilityChanged(visibility: Int) =
            super.dispatchWindowVisibilityChanged(if (keepVisible()) View.VISIBLE else visibility)

        /**
         * Black over the picture while full screen begins and whenever the screen turns: for some frames the engine
         * still draws the page, or the video at its old size in the wrong place or cut (filmed 2026-12-27). The video
         * comes in once it is drawn at its new size. Always laid out (never GONE), so it covers from the first frame.
         */
        private val cover = View(activity).apply { setBackgroundColor(0xff000000.toInt()) }
        private var waits = 0
        private val late = Runnable { uncover() }

        fun begin() {
            addView(cover, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            postDelayed(late, COVER_MAX_MS)
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            if (oldw <= 0 || oldh <= 0 || (w > h) == (oldw > oldh)) return
            cover.animate().cancel()
            cover.alpha = 1f
            removeCallbacks(late)
            postDelayed(late, COVER_MAX_MS)
            settle()
        }

        /** The picture has its final size: shown when the engine has drawn it. */
        fun settle() {
            val wait = ++waits
            // After the layout under way, so the engine has been told the new size first.
            post {
                page()?.postVisualStateCallback(wait.toLong(), object : WebView.VisualStateCallback() {
                    override fun onComplete(requestId: Long) {
                        postOnAnimation { postOnAnimation { if (wait == waits) uncover() } }
                    }
                })
            }
        }

        private fun uncover() {
            waits++
            removeCallbacks(late)
            cover.animate().alpha(0f).setDuration(UNCOVER_MS)
        }
    }

    fun show(v: View, cb: WebChromeClient.CustomViewCallback) {
        if (view != null) { cb.onCustomViewHidden(); return }
        scroll = page()?.let { KeptScroll(it) }
        val holder = Holder()
        holder.addView(v, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        holder.begin()
        view = holder; callback = cb
        orientationBefore = activity.requestedOrientation
        when (turn()) {
            BY_TILT -> { activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR; holder.settle() }
            // Also in an app kept one way.
            BY_PHONE -> { activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED; holder.settle() }
            // The page tells the video's size in a moment ([onSize]). Not told: wide, as most are.
            else -> decor.postDelayed(unknown, NOT_TOLD_MS)
        }
        activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            activity.window.attributes = activity.window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        // No turning picture of the old screen: black, then the video ([Holder]).
        activity.window.attributes = activity.window.attributes.apply { rotationAnimation = WindowManager.LayoutParams.ROTATION_ANIMATION_JUMPCUT }
        holder.setBackgroundColor(0xff000000.toInt())
        decor.addView(holder, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        setBars(visible = false)
        // Again once it is on screen: hiding before the view is attached does not always hold.
        holder.post { if (view === holder) setBars(visible = false) }
        onChange()
    }

    /**
     * The size of the video in full screen; 0: not known yet. A tall video stays upright: turned to landscape it was
     * small, and the engine left full screen at once (2026-12-25). A square one stays as the phone is.
     * Negative: no video at all (a game's own full screen): the app's own orientation.
     */
    fun onSize(width: Int, height: Int) {
        val holder = view ?: return
        if (width < 0) {
            decor.removeCallbacks(unknown)
            activity.requestedOrientation = orientationBefore
            holder.settle()
            return
        }
        if (turn() != BY_VIDEO) return
        if (width <= 0 || height <= 0) return
        decor.removeCallbacks(unknown)
        activity.requestedOrientation = when {
            width > height * 1.05f -> LANDSCAPE
            height > width * 1.05f -> ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT
            else -> orientationBefore
        }
        // The screen is about to turn: [Holder.onSizeChanged] goes on from there.
        val turns = if (width > height * 1.05f) holder.height > holder.width else height > width * 1.05f && holder.width > holder.height
        if (!turns) holder.settle()
    }

    /** What the screen goes back to when full screen ends. */
    fun turnAfter(orientation: Int) { orientationBefore = orientation }

    private val decor get() = activity.window.decorView as FrameLayout
    private val unknown = Runnable { if (view != null) activity.requestedOrientation = LANDSCAPE }

    companion object {
        const val BY_VIDEO = "video"
        const val BY_TILT = "tilt"
        const val BY_PHONE = "phone"
        /** Either way round; the phone's rotation lock still decides which. */
        private const val LANDSCAPE = ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE
        private const val NOT_TOLD_MS = 700L
        /** Shown by then in any case. Longer than [NOT_TOLD_MS] and a turn. */
        private const val COVER_MAX_MS = 1200L
        private const val UNCOVER_MS = 120L
    }

    /** Leaves full screen, from Back or when the page asks. */
    fun hide() {
        val v = view ?: return
        view = null
        (activity.window.decorView as FrameLayout).removeView(v)
        v.removeAllViews()
        activity.window.attributes = activity.window.attributes.apply { rotationAnimation = WindowManager.LayoutParams.ROTATION_ANIMATION_ROTATE }
        activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setBars(visible = !appFullScreen(), keepNavigation = appKeepsNavigation())
        decor.removeCallbacks(unknown)
        activity.requestedOrientation = orientationBefore
        callback?.onCustomViewHidden()
        callback = null
        scroll?.restore()
        scroll = null
        onChange()
    }

    /**
     * Android's status and navigation bars shown, or hidden until a swipe from the edge shows them
     * for a moment. With [keepNavigation] only the status bar is hidden: the navigation bar stays,
     * so the back gesture does not bring the bars back.
     */
    @Suppress("DEPRECATION")
    fun setBars(visible: Boolean, keepNavigation: Boolean = false) {
        val w = activity.window
        // The older flags too: they also hide the bars on every version.
        w.decorView.systemUiVisibility = when {
            visible -> View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            keepNavigation -> View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
            else -> View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val c = w.decorView.windowInsetsController ?: w.insetsController ?: return
            if (visible) c.show(WindowInsets.Type.systemBars())
            else {
                c.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                if (keepNavigation) {
                    c.show(WindowInsets.Type.navigationBars())
                    c.hide(WindowInsets.Type.statusBars())
                } else c.hide(WindowInsets.Type.systemBars())
            }
        }
    }
}
