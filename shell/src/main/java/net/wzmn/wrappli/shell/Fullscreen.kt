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
import android.widget.FrameLayout

/**
 * Full-screen video (the site's "full screen" button, `requestFullscreen()`): the WebView hands
 * over a view, shown here over everything, black behind, system bars hidden (a swipe from the
 * edge shows them for a moment), the screen kept on, and turned to landscape. Back leaves it.
 */
class Fullscreen(
    private val activity: Activity,
    /** The whole app is set to full screen: the bars stay hidden after a video leaves it. */
    private val appFullScreen: () -> Boolean = { false },
    /** In the app's full screen, the navigation bar stays (only the status bar is hidden). */
    private val appKeepsNavigation: () -> Boolean = { false },
    private val keepVisible: () -> Boolean = { false },
    private val onChange: () -> Unit,
) {
    private var view: View? = null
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
    }

    fun show(v: View, cb: WebChromeClient.CustomViewCallback) {
        if (view != null) { cb.onCustomViewHidden(); return }
        val holder = Holder()
        holder.addView(v, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        view = holder; callback = cb
        orientationBefore = activity.requestedOrientation
        // Turn first, then show: the video's view is laid out once, at its final size.
        // Landscape either way round; the phone's rotation lock still decides which.
        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE
        activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            activity.window.attributes = activity.window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        val decor = activity.window.decorView as FrameLayout
        holder.setBackgroundColor(0xff000000.toInt())
        decor.addView(holder, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        setBars(visible = false)
        // Again once it is on screen: hiding before the view is attached does not always hold.
        holder.post { if (view === holder) setBars(visible = false) }
        onChange()
    }

    /** Leaves full screen, from Back or when the page asks. */
    fun hide() {
        val v = view ?: return
        view = null
        (activity.window.decorView as FrameLayout).removeView(v)
        (v as ViewGroup).removeAllViews()
        activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setBars(visible = !appFullScreen(), keepNavigation = appKeepsNavigation())
        activity.requestedOrientation = orientationBefore
        callback?.onCustomViewHidden()
        callback = null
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
