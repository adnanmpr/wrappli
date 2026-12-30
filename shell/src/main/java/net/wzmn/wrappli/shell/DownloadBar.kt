package net.wzmn.wrappli.shell

import android.app.Activity
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.BidiFormatter
import android.text.TextUtils
import android.text.format.Formatter
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView

/**
 * The bar at the bottom of the page for a download ([Downloads]): how much has come, then the file
 * with buttons to open it. It stays until used or closed; a toast was gone before it was noticed.
 * One at a time: the latest download. Main thread only.
 */
class DownloadBar(private val activity: Activity) {
    private val density = activity.resources.displayMetrics.density
    private fun dp(v: Int) = (v * density).toInt()
    private var view: View? = null
    private var icon: ImageView? = null
    private var name: TextView? = null
    private var detail: TextView? = null
    private var line: ProgressBar? = null
    private var buttons: LinearLayout? = null
    private var dim = 0
    private var accent = 0

    /** Closing the bar by its ✕ is also an answer. */
    private var closed: (() -> Unit)? = null

    /** The download shown now. */
    var shown: Any? = null
        private set

    fun running(what: Any, title: String, cancel: () -> Unit): Boolean {
        if (!make(what, title)) return false
        icon!!.setImageResource(R.drawable.ic_download)
        icon!!.imageTintList = ColorStateList.valueOf(dim)
        actions(R.string.cancel to cancel)
        progress(what, title, 0, -1)
        return true
    }

    /** [total]: under 1 when the site did not say. */
    fun progress(what: Any, title: String, bytes: Long, total: Long) {
        if (shown !== what) return
        name!!.text = title
        val known = total > 0 && bytes <= total
        detail!!.text = if (known) activity.getString(R.string.download_progress, size(bytes), size(total)) else activity.getString(R.string.download_progress_unknown, size(bytes))
        line!!.visibility = View.VISIBLE
        line!!.isIndeterminate = !known
        if (known) line!!.progress = (bytes * 1000 / total).toInt()
    }

    /** The end of it, well or not. False: it could not be shown. */
    fun ended(what: Any, title: String, text: String, ok: Boolean, vararg actions: Pair<Int, () -> Unit>): Boolean {
        if (!make(what, title)) return false
        name!!.text = title
        // Read out by a screen reader; the progress before it is not.
        detail!!.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        detail!!.text = text
        line!!.visibility = View.GONE
        icon!!.setImageResource(if (ok) R.drawable.ic_download_done else R.drawable.err_ic_error)
        icon!!.imageTintList = ColorStateList.valueOf(if (ok) 0xff2e9e5b.toInt() else 0xffd9534f.toInt())
        actions(*actions)
        return true
    }

    fun size(bytes: Long): String = BidiFormatter.getInstance().unicodeWrap(Formatter.formatShortFileSize(activity, bytes))

    /** Before the download: [accept] or, by the button or the ✕, [refuse]. Asked again with other words, the same bar changes. */
    fun ask(what: Any, title: String, text: String, accept: () -> Unit, refuse: () -> Unit): Boolean {
        if (!make(what, title)) return false
        name!!.text = title
        detail!!.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        detail!!.text = text
        line!!.visibility = View.GONE
        icon!!.setImageResource(R.drawable.ic_download)
        icon!!.imageTintList = ColorStateList.valueOf(dim)
        closed = refuse
        actions(R.string.cancel to refuse, R.string.download to accept)
        return true
    }

    fun hide() {
        (view?.parent as? ViewGroup)?.removeView(view)
        view = null
        shown = null
        closed = null
    }

    private fun actions(vararg list: Pair<Int, () -> Unit>) {
        val row = buttons!!
        row.removeAllViews()
        row.visibility = if (list.isEmpty()) View.GONE else View.VISIBLE
        for ((label, run) in list) row.addView(TextView(activity).apply {
            setText(label)
            setTextColor(accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER
            minHeight = dp(48)
            setPaddingRelative(dp(14), 0, dp(14), 0)
            background = ripple()
            isFocusable = true
            accessibilityDelegate = object : View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = android.widget.Button::class.java.name
                }
            }
            setOnClickListener { hide(); run() }
        })
    }

    private fun attr(id: Int) = activity.obtainStyledAttributes(intArrayOf(id))
    private fun ripple() = attr(android.R.attr.selectableItemBackgroundBorderless).let { a -> try { a.getDrawable(0) } finally { a.recycle() } }

    private fun contrast(a: Int, b: Int): Float { val x = Color.luminance(a); val y = Color.luminance(b); return (maxOf(x, y) + .05f) / (minOf(x, y) + .05f) }

    /** The empty bar on the screen for [what], or the one already there for it. */
    private fun make(what: Any, title: String): Boolean {
        if (shown === what && view?.parent != null) return true
        hide()
        if (activity.isFinishing || activity.isDestroyed) return false
        val root = activity.findViewById<ViewGroup>(android.R.id.content)?.getChildAt(0) as? FrameLayout ?: return false
        val night = (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val (container, color, grey) = PageMenuPopup(activity).menuColors(night)
        dim = grey
        accent = attr(android.R.attr.colorAccent).let { a -> try { a.getColor(0, color) } finally { a.recycle() } }
        // Some devices' own accent (light teal on Android 9) can hardly be read on the bar.
        if (contrast(accent, container) < 3f) accent = color
        val texts = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPaddingRelative(dp(12), dp(4), dp(8), dp(4))
            name = TextView(activity).apply {
                text = title
                setTextColor(color)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                isSingleLine = true
                ellipsize = TextUtils.TruncateAt.MIDDLE // the ending of the name stays
                textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            }
            detail = TextView(activity).apply {
                setTextColor(dim)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            }
            addView(name)
            addView(detail)
        }
        val v = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { setColor(container); cornerRadius = dp(20).toFloat() }
            elevation = dp(8).toFloat()
            isClickable = true
            setPaddingRelative(dp(16), dp(8), dp(8), dp(8))
            addView(LinearLayout(activity).apply {
                gravity = Gravity.CENTER_VERTICAL
                icon = ImageView(activity)
                addView(icon, LinearLayout.LayoutParams(dp(26), dp(26)))
                addView(texts, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                addView(ImageView(activity).apply {
                    setImageResource(R.drawable.ic_close)
                    imageTintList = ColorStateList.valueOf(dim)
                    scaleType = ImageView.ScaleType.CENTER
                    contentDescription = activity.getString(R.string.close)
                    background = ripple()
                    setOnClickListener { val then = closed; hide(); then?.invoke() }
                }, LinearLayout.LayoutParams(dp(48), dp(48)))
            })
            line = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 1000
                progressTintList = ColorStateList.valueOf(accent)
                progressBackgroundTintList = ColorStateList.valueOf(dim)
                indeterminateTintList = ColorStateList.valueOf(accent)
            }
            addView(line, LinearLayout.LayoutParams(MATCH_PARENT, dp(16)).apply { marginEnd = dp(8) })
            buttons = LinearLayout(activity).apply { gravity = Gravity.END }
            addView(buttons, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        val side = dp(12)
        val width = minOf(root.width - root.paddingLeft - root.paddingRight - 2 * side, dp(480)).takeIf { it > 0 } ?: MATCH_PARENT
        root.addView(v, FrameLayout.LayoutParams(width, WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { setMargins(side, side, side, side) })
        v.alpha = 0f
        v.animate().alpha(1f).setDuration(150).start()
        view = v
        shown = what
        return true
    }
}
