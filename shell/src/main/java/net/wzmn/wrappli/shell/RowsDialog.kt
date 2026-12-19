package net.wzmn.wrappli.shell

import android.app.Activity
import android.app.AlertDialog
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * The long-press menu's window: rows with an icon, in the look of the page menu ([PageMenuPopup]).
 * Android's own context menu shows no icons.
 */
object RowsDialog {
    class Row(val icon: Int, val title: CharSequence, val run: () -> Unit)

    /** [rows]: null is a divider. [header]: the address under the finger, when there is one. */
    fun show(activity: Activity, header: String?, rows: List<Row?>) {
        val density = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val night = (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val (container, text, iconTint) = PageMenuPopup(activity).menuColors(night)
        lateinit var dialog: AlertDialog
        fun line() = View(activity).apply { background = InsetDrawable(ColorDrawable(text and 0x00ffffff or 0x1f000000), dp(16), dp(8), dp(16), dp(8)) }
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, dp(8))
            if (!header.isNullOrEmpty()) {
                addView(TextView(activity).apply {
                    this.text = header.take(500)
                    setTextColor(iconTint)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    textDirection = View.TEXT_DIRECTION_LTR
                    setPaddingRelative(dp(20), dp(10), dp(20), dp(4))
                })
                addView(line(), LinearLayout.LayoutParams(MATCH_PARENT, dp(17)))
            }
            for (row in rows) {
                if (row == null) { addView(line(), LinearLayout.LayoutParams(MATCH_PARENT, dp(17))); continue }
                addView(LinearLayout(activity).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = dp(48)
                    setPaddingRelative(dp(20), dp(4), dp(20), dp(4))
                    background = activity.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground)).let { a -> try { a.getDrawable(0) } finally { a.recycle() } }
                    addView(ImageView(activity).apply {
                        setImageResource(row.icon)
                        imageTintList = ColorStateList.valueOf(iconTint)
                    }, LinearLayout.LayoutParams(dp(24), dp(24)))
                    addView(TextView(activity).apply {
                        this.text = row.title
                        setTextColor(text)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                        setPaddingRelative(dp(16), 0, 0, 0)
                    }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                    setOnClickListener { dialog.dismiss(); row.run() }
                }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            }
        }
        dialog = AlertDialog.Builder(activity).setView(ScrollView(activity).apply { addView(box) }).create()
        dialog.window?.setBackgroundDrawable(GradientDrawable().apply { setColor(container); cornerRadius = dp(24).toFloat() })
        dialog.show()
        dialog.window?.setLayout(minOf(dp(320), activity.resources.displayMetrics.widthPixels - dp(48)), WRAP_CONTENT)
    }
}
