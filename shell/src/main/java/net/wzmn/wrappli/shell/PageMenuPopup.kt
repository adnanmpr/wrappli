package net.wzmn.wrappli.shell

import android.app.Activity
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListPopupWindow
import android.widget.TextView

/**
 * The page menu as a pop-up list, styled after Material 3: our own [ListPopupWindow], because
 * the toolbar's built-in overflow menu ignores theme styling and looks dated. Used by the header
 * bar's ⋮ and by the floating menu button.
 */
class PageMenuPopup(private val activity: Activity) {
    private val density = activity.resources.displayMetrics.density

    /**
     * @param rows the items; null is a divider.
     * @param isOn whether an on/off item is on (it then shows a check mark).
     * @param alignEnd line the menu up with the anchor's end (the header's ⋮); else centered on it.
     * @param top round buttons in a row above the list ([PageMenu.TOP]); [enabled] greys one out.
     * @param overAnchor the menu opens over the anchor (the header's ⋮), as Chromium browsers'.
     * @param quick a small button at the end of an item's row ([PageMenu.SHARE]: the app last shared to).
     */
    fun show(
        anchor: View, rows: List<PageMenu.Item?>, isOn: (PageMenu.Item) -> Boolean, alignEnd: Boolean,
        top: List<PageMenu.Item> = emptyList(), enabled: (PageMenu.Item) -> Boolean = { true },
        overAnchor: Boolean = false, quick: (PageMenu.Item) -> PageMenu.Quick? = { null },
        /** Shown greyed but still tappable (it then explains why). */
        dimmed: (PageMenu.Item) -> Boolean = { false },
        onPick: (PageMenu.Item) -> Unit,
    ) {
        val night = (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val (container, text, iconTint) = menuColors(night)
        val circle = circleColor(night)
        val popup = ListPopupWindow(activity)
        // Wider when the row of round buttons is full, so they stay as large.
        val width = maxOf(WIDTH, 8 + top.size * 46)
        popup.setAdapter(object : BaseAdapter() {
            override fun getCount() = rows.size
            override fun getItem(position: Int) = rows[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getViewTypeCount() = 2
            override fun getItemViewType(position: Int) = if (rows[position] == null) 1 else 0
            override fun isEnabled(position: Int) = rows[position] != null
            override fun areAllItemsEnabled() = false

            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val item = rows[position] ?: return View(activity).apply {
                    layoutParams = AbsListView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(17))
                    background = InsetDrawable(ColorDrawable(text and 0x00ffffff or 0x1f000000), dp(16), dp(8), dp(16), dp(8))
                }
                return LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = AbsListView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48))
                    setPaddingRelative(dp(12), 0, dp(12), 0)
                    alpha = if (dimmed(item)) 0.38f else 1f
                    addView(ImageView(activity).apply {
                        setImageResource(item.icon)
                        imageTintList = ColorStateList.valueOf(iconTint)
                    }, LinearLayout.LayoutParams(dp(24), dp(24)))
                    addView(TextView(activity).apply {
                        this.text = activity.getString(item.text)
                        setTextColor(text)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                        setPaddingRelative(dp(12), 0, dp(12), 0)
                        setSingleLine()
                    }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                    quick(item)?.let { q ->
                        addView(ImageButton(activity).apply {
                            setImageDrawable(q.icon)
                            scaleType = ImageView.ScaleType.FIT_CENTER
                            setPadding(dp(4), dp(4), dp(4), dp(4))
                            contentDescription = q.label
                            tooltipText = q.label
                            background = activity.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackgroundBorderless)).let { a -> try { a.getDrawable(0) } finally { a.recycle() } }
                            // Its own tap: the row's tap stays Share with the full chooser.
                            isFocusable = false
                            setOnClickListener { popup.dismiss(); q.run() }
                        }, LinearLayout.LayoutParams(dp(36), dp(36)))
                    }
                    if (isOn(item)) {
                        addView(ImageView(activity).apply {
                            setImageResource(R.drawable.ic_check)
                            imageTintList = ColorStateList.valueOf(text)
                        }, LinearLayout.LayoutParams(dp(24), dp(24)))
                    }
                }
            }
        })
        // Padding on the background is what ListPopupWindow uses as the menu's inner margin.
        popup.setBackgroundDrawable(GradientDrawable().apply {
            setColor(container); cornerRadius = dp(24).toFloat()
            if (android.os.Build.VERSION.SDK_INT >= 29) setPadding(0, dp(8), 0, dp(8))
        })
        popup.anchorView = anchor
        popup.width = dp(width)
        // A little space from the screen edge, as Chromium browsers leave.
        popup.horizontalOffset = if (alignEnd) -dp(width) + anchor.width - dp(8) else (anchor.width - dp(width)) / 2
        if (overAnchor) popup.verticalOffset = -anchor.height
        popup.isModal = true
        if (top.isNotEmpty()) {
            popup.setPromptView(LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPaddingRelative(dp(4), dp(4), dp(4), dp(8))
                for (item in top) {
                    val on = enabled(item)
                    val button = ImageButton(activity).apply {
                        setImageResource(item.icon)
                        imageTintList = ColorStateList.valueOf(text)
                        contentDescription = activity.getString(item.text)
                        tooltipText = contentDescription
                        // A filled circle, a ripple inside it.
                        background = android.graphics.drawable.RippleDrawable(
                            ColorStateList.valueOf(text and 0x00ffffff or 0x33000000),
                            GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(circle) },
                            null,
                        )
                        isEnabled = on
                        alpha = if (on) 1f else 0.38f
                        setOnClickListener { popup.dismiss(); onPick(item) }
                    }
                    // Round: a fixed square in an equal share of the row.
                    addView(android.widget.FrameLayout(activity).apply {
                        addView(button, android.widget.FrameLayout.LayoutParams(dp(44), dp(44), Gravity.CENTER))
                    }, LinearLayout.LayoutParams(0, dp(48), 1f))
                }
            })
            popup.promptPosition = ListPopupWindow.POSITION_PROMPT_ABOVE
        }
        popup.setOnItemClickListener { _, _, position, _ ->
            val item = rows[position] ?: return@setOnItemClickListener
            popup.dismiss()
            onPick(item)
        }
        popup.show()
        popup.listView?.divider = null
        // The row the keys are on: the theme's own highlight hardly shows on the menu's colors.
        popup.listView?.selector = InsetDrawable(GradientDrawable().apply {
            setColor(text and 0x00ffffff or 0x29000000); cornerRadius = dp(12).toFloat()
        }, dp(8), 0, dp(8), 0)
        // Opened with keys (a TV remote's menu key, a keyboard): the list hides its selection until
        // told otherwise (it waits for keys from the anchor), so the arrows showed nothing.
        if (!anchor.isInTouchMode) rows.indexOfFirst { it != null && enabled(it) }.takeIf { it >= 0 }?.let(popup::setSelection)
    }

    /**
     * Material 3 "surface container", "on surface" and "on surface variant" (icons), from the
     * wallpaper palette on Android 12+.
     */
    internal fun menuColors(night: Boolean): Triple<Int, Int, Int> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val r = activity.resources
            fun c(id: Int) = r.getColor(id, null)
            // Dark: a tone lighter than the page's near-black, as Chromium browsers' menu
            // (neutral 900 was almost black, 2026-12-01).
            return if (night) {
                Triple(c(android.R.color.system_neutral2_800), c(android.R.color.system_neutral1_100), c(android.R.color.system_neutral2_200))
            } else {
                Triple(c(android.R.color.system_neutral1_50), c(android.R.color.system_neutral1_900), c(android.R.color.system_neutral2_700))
            }
        }
        return if (night) Triple(0xff3b383e.toInt(), 0xffe6e0e9.toInt(), 0xffcac4d0.toInt())
        else Triple(0xfff3edf7.toInt(), 0xff1d1b20.toInt(), 0xff49454f.toInt())
    }

    /** The round buttons: darker than the menu in dark mode, as in Chromium browsers. */
    private fun circleColor(night: Boolean): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return activity.resources.getColor(if (night) android.R.color.system_neutral1_900 else android.R.color.system_neutral2_100, null)
        }
        return if (night) 0xff1d1b20.toInt() else 0xffe7e0ec.toInt()
    }

    private fun dp(v: Int) = (v * density).toInt()

    private companion object {
        const val WIDTH = 288
    }
}
