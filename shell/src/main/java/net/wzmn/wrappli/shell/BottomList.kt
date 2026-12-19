package net.wzmn.wrappli.shell

import android.app.Activity
import android.app.Dialog
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** A short list from the bottom of the screen, a picture and a name a row (the extensions here). */
object BottomList {
    class Row(val icon: Bitmap?, val title: String, val run: () -> Unit)

    fun show(activity: Activity, title: String, rows: List<Row>) {
        val density = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val night = (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val (container, text, dim) = PageMenuPopup(activity).menuColors(night)
        val dialog = Dialog(activity)
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, dp(16))
            addView(TextView(activity).apply {
                this.text = title
                setTextColor(dim)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setPaddingRelative(dp(24), dp(12), dp(24), dp(8))
            })
            for (row in rows) addView(LinearLayout(activity).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(56)
                setPaddingRelative(dp(24), dp(4), dp(24), dp(4))
                background = activity.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground)).let { a -> try { a.getDrawable(0) } finally { a.recycle() } }
                addView(ImageView(activity).apply {
                    if (row.icon != null) setImageBitmap(row.icon) else { setImageResource(R.drawable.ic_extension); imageTintList = android.content.res.ColorStateList.valueOf(dim) }
                }, LinearLayout.LayoutParams(dp(28), dp(28)))
                addView(TextView(activity).apply {
                    this.text = row.title
                    setTextColor(text)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                    setPaddingRelative(dp(20), 0, 0, 0)
                }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                setOnClickListener { dialog.dismiss(); row.run() }
                TvRemote.markFocus(this, text)
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        dialog.setContentView(ScrollView(activity).apply { addView(box) })
        dialog.window?.apply {
            val r = dp(20).toFloat()
            setBackgroundDrawable(GradientDrawable().apply { setColor(container); cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f) })
            setGravity(Gravity.BOTTOM)
            setWindowAnimations(android.R.style.Animation_InputMethod)
        }
        dialog.show()
        dialog.window?.setLayout(MATCH_PARENT, WRAP_CONTENT)
    }
}
