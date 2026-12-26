package net.wzmn.wrappli.shell

import android.app.Activity
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** The bar at the bottom of the page that offers to save a password or to fill one ([Passwords]). Does not cover the page's own form: it stands above the keyboard. */
class SecretsBar(val activity: Activity, val kind: Int, text: String, actions: List<Pair<Int, () -> Unit>>, private val closed: () -> Unit) {
    private val density = activity.resources.displayMetrics.density
    private fun dp(v: Int) = (v * density).toInt()
    private val view: View

    init {
        val night = (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val (container, color, dim) = PageMenuPopup(activity).menuColors(night)
        fun ripple() = activity.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackgroundBorderless)).let { a -> try { a.getDrawable(0) } finally { a.recycle() } }
        view = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { setColor(container); cornerRadius = dp(20).toFloat() }
            elevation = dp(8).toFloat()
            isClickable = true
            setPaddingRelative(dp(16), dp(8), dp(8), dp(8))
            addView(LinearLayout(activity).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(ImageView(activity).apply { setImageResource(R.drawable.ic_passkey); imageTintList = ColorStateList.valueOf(dim) }, LinearLayout.LayoutParams(dp(24), dp(24)))
                addView(TextView(activity).apply {
                    this.text = text
                    setTextColor(color)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                    maxLines = 3
                    setPaddingRelative(dp(12), dp(6), dp(8), dp(6))
                }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                addView(ImageView(activity).apply {
                    setImageResource(R.drawable.ic_close)
                    imageTintList = ColorStateList.valueOf(dim)
                    scaleType = ImageView.ScaleType.CENTER
                    contentDescription = activity.getString(R.string.close)
                    background = ripple()
                    setOnClickListener { closed() }
                }, LinearLayout.LayoutParams(dp(48), dp(48)))
            })
            addView(LinearLayout(activity).apply {
                gravity = Gravity.END
                for ((label, run) in actions) addView(TextView(activity).apply {
                    setText(label)
                    setTextColor(activity.obtainStyledAttributes(intArrayOf(android.R.attr.colorAccent)).let { a -> try { a.getColor(0, color) } finally { a.recycle() } })
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                    typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
                    gravity = Gravity.CENTER
                    minHeight = dp(44)
                    setPaddingRelative(dp(14), 0, dp(14), 0)
                    background = ripple()
                    isFocusable = true
                    setOnClickListener { run() }
                })
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
    }

    val isShown get() = view.parent != null

    fun showIn(root: FrameLayout) {
        val side = dp(12)
        val width = minOf(root.width - root.paddingLeft - root.paddingRight - 2 * side, dp(480)).takeIf { it > 0 } ?: MATCH_PARENT
        root.addView(view, FrameLayout.LayoutParams(width, WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { setMargins(side, side, side, side) })
        Secrets.noOverlays(activity.window, view, true)
        view.alpha = 0f
        view.animate().alpha(1f).setDuration(150).start()
    }

    fun hide() {
        if (isShown) Secrets.noOverlays(activity.window, view, false)
        (view.parent as? ViewGroup)?.removeView(view)
    }

    companion object { const val SAVE = 1; const val FILL = 2 }
}
