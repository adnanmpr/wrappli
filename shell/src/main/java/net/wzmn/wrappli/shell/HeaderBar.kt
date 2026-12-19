package net.wzmn.wrappli.shell

import android.app.Activity
import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.InsetDrawable
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ImageButton
import android.widget.ListPopupWindow
import android.widget.TextView
import android.widget.Toolbar

/**
 * Optional bar above the page: Android's [Toolbar] with the app name, the page title as
 * subtitle, and a ⋮ button for the page menu, styled after Material 3.
 *
 * The menu is our own [ListPopupWindow]: the toolbar's built-in overflow menu ignores theme
 * styling on current Android and looks dated (square, large text).
 *
 * The bar stays visible. Hiding it while scrolling changed the page's height, which scrolled the
 * page, which showed the bar again: the page jumped. WebView offers no way to slide a bar away
 * without resizing the page (Chrome does it inside its renderer).
 */
class HeaderBar(
    private val activity: Activity,
    appName: String,
    color: Int?,
    private val onItem: (Int) -> Unit,
    /** On/off items shown after the divider, besides "Show address" (asked each time the menu opens). */
    private val toggles: () -> List<Toggle> = { emptyList() },
    /** Set in Wrappli's settings; null: the app's own earlier choice. */
    showAddressSetting: Boolean? = null,
    /** "Show address" is in the menu (only while Wrappli's settings cannot be opened). */
    private val addressInMenu: Boolean = false,
) {
    class Toggle(val item: PageMenu.Item, val isOn: () -> Boolean, val dimmed: () -> Boolean = { false }, val set: (Boolean) -> Unit)

    val view: Toolbar = Toolbar(activity)
    private val density = activity.resources.displayMetrics.density
    private val prefs = activity.getSharedPreferences("wrappli", android.content.Context.MODE_PRIVATE)
    private var pageTitle: String? = null
    private var pageUrl: String? = null
    private var outsideScope = false
    /** Subtitle shows the page's address instead of its title. Kept per app. */
    private var showAddress = showAddressSetting ?: prefs.getBoolean(KEY_SHOW_ADDRESS, false)
    private var updateAvailable = false
    private lateinit var more: ImageButton
    private var fg = 0

    init {
        val bg = color?.let { it or 0xff000000.toInt() } ?: surfaceColor()
        fg = if (isLight(bg)) 0xde000000.toInt() else 0xffffffff.toInt()
        view.setBackgroundColor(bg)
        view.minimumHeight = dp(64)
        view.setContentInsetsRelative(dp(16), 0)
        view.setTitleTextAppearance(activity, R.style.ShellToolbarTitle)
        view.setSubtitleTextAppearance(activity, R.style.ShellToolbarSubtitle)
        view.title = appName
        view.setTitleTextColor(fg)
        view.setSubtitleTextColor(fg and 0x00ffffff or 0xb3000000.toInt())

        more = ImageButton(activity).apply {
            setImageDrawable(moreIcon())
            background = activity.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackgroundBorderless))
                .let { a -> try { a.getDrawable(0) } finally { a.recycle() } }
            contentDescription = activity.getString(R.string.page_menu)
            setOnClickListener { showMenu(it) }
            TvRemote.markFocus(this, fg)
        }
        view.addView(more, Toolbar.LayoutParams(dp(48), dp(48), Gravity.END or Gravity.CENTER_VERTICAL).apply { marginEnd = dp(4) })
    }

    /** Puts "Update app" first in the menu and a dot on the ⋮ button. */
    fun setUpdateAvailable(on: Boolean) {
        if (on == updateAvailable) return
        updateAvailable = on
        more.setImageDrawable(moreIcon())
        more.contentDescription = activity.getString(if (on) R.string.page_menu_update else R.string.page_menu)
    }

    /** The ⋮ icon in the bar's text color, with a small badge dot while an update waits. */
    private fun moreIcon(): android.graphics.drawable.Drawable {
        val icon = activity.getDrawable(R.drawable.ic_more_vert)!!.mutate().apply { setTint(fg) }
        if (!updateAvailable) return icon
        val dot = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(BADGE_COLOR)
            setStroke(dp(1), view.background.let { (it as? ColorDrawable)?.color ?: 0 })
        }
        return android.graphics.drawable.LayerDrawable(arrayOf(icon, dot)).apply {
            setLayerSize(1, dp(9), dp(9))
            setLayerGravity(1, Gravity.TOP or Gravity.END)
            setLayerInset(1, 0, dp(1), dp(1), 0)
        }
    }

    fun setPageTitle(t: String?) { pageTitle = t; refreshSubtitle() }

    /** @param outsideScope the page is on another site: its address is shown whatever the setting. */
    fun setPageUrl(u: String?, outsideScope: Boolean) { pageUrl = u; this.outsideScope = outsideScope; refreshSubtitle() }

    private fun refreshSubtitle() {
        view.subtitle = if ((showAddress || outsideScope) && pageUrl != null) {
            displayAddress(pageUrl!!)
        } else {
            // The page title often repeats the app name; then it adds nothing.
            pageTitle?.trim()?.takeIf { it.isNotEmpty() && it != view.title?.toString() }
        }
    }

    /** "https://example.com/a/b%20c/" → "example.com/a/b c". */
    private fun displayAddress(url: String): String {
        val decoded = runCatching { android.net.Uri.decode(url) }.getOrDefault(url)
        return decoded.removePrefix("https://").removeSuffix("/")
    }

    /** Whether the page can go forward (the menu's Forward button). */
    var canGoForward: () -> Boolean = { false }

    /** The Share row's quick button ([PageMenu.Quick]). */
    var quick: (PageMenu.Item) -> PageMenu.Quick? = { null }

    /** The round buttons over the list, the page's own last. */
    var topItems: () -> List<PageMenu.Item> = { PageMenu.TOP }

    /** Opens the menu as if ⋮ was pressed. */
    fun openMenu() = more.performClick()

    /** The ⋮ button (on a TV, where Back with no page left to go back to leads). */
    val menuButton: View get() = more

    private fun showMenu(anchor: View) {
        val toggles = toggles()
        val rows: List<PageMenu.Item?> = listOfNotNull(PageMenu.UPDATE.takeIf { updateAvailable }) + PageMenu.ITEMS +
            // A line between the actions and the on/off switches.
            (if (addressInMenu || toggles.isNotEmpty()) listOf(null) else emptyList()) +
            listOfNotNull(PageMenu.SHOW_ADDRESS.takeIf { addressInMenu }) + toggles.map { it.item }
        PageMenuPopup(activity).show(
            anchor, rows,
            isOn = { item -> if (item === PageMenu.SHOW_ADDRESS) showAddress else toggles.firstOrNull { it.item === item }?.isOn?.invoke() == true },
            alignEnd = true,
            top = topItems(), enabled = { it.label != R.string.forward || canGoForward() },
            overAnchor = true, quick = quick,
            dimmed = { item -> toggles.firstOrNull { it.item === item }?.dimmed?.invoke() == true },
        ) { item ->
            val toggle = toggles.firstOrNull { it.item === item }
            if (item === PageMenu.SHOW_ADDRESS) {
                showAddress = !showAddress
                prefs.edit().putBoolean(KEY_SHOW_ADDRESS, showAddress).apply()
                refreshSubtitle()
            } else if (toggle != null) {
                toggle.set(!toggle.isOn())
            } else {
                onItem(item.label)
            }
        }
    }

    private fun surfaceColor(): Int {
        val a = activity.obtainStyledAttributes(intArrayOf(android.R.attr.colorBackground))
        return try { a.getColor(0, 0xffffffff.toInt()) } finally { a.recycle() }
    }

    private fun dp(v: Int) = (v * density).toInt()

    private companion object {
        const val KEY_SHOW_ADDRESS = "headerShowsAddress"
        /** Material 3 "error", the usual badge color. */
        const val BADGE_COLOR = 0xffb3261e.toInt()
    }

    private fun isLight(color: Int): Boolean {
        val r = (color shr 16) and 0xff; val g = (color shr 8) and 0xff; val b = color and 0xff
        return (0.299 * r + 0.587 * g + 0.114 * b) > 160
    }
}
