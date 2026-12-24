package net.wzmn.wrappli.shell

/** The header bar's menu: label and icon of each item. */
object PageMenu {
    /**
     * @param label also names the action; [text] is what the menu shows, when it differs: an
     * ellipsis on items that ask something more before they act ("Share…").
     */
    class Item(val label: Int, val icon: Int, val text: Int = label)

    /** A small button at the end of an item's row: the app last shared to. */
    class Quick(val icon: android.graphics.drawable.Drawable, val label: CharSequence, val run: () -> Unit)

    /**
     * The row of round buttons at the top of the menu (as in Chromium browsers' menu): the
     * actions used most, by icon alone.
     */
    val TOP = listOf(
        Item(R.string.forward, R.drawable.ic_arrow_forward),
        Item(R.string.copy_link, R.drawable.ic_copy),
        Item(R.string.open_in_browser, R.drawable.ic_open_in_new),
        Item(R.string.home, R.drawable.ic_home),
        Item(R.string.reload, R.drawable.ic_refresh),
    )

    /** Share, with a quick button for the app last shared to (as Chromium browsers do). */
    val SHARE = Item(R.string.share_page, R.drawable.ic_share, R.string.menu_share)

    /** While one with a window of its own is on: its window, or which one ([Extensions.openFrom]). */
    val EXTENSIONS = Item(R.string.extensions, R.drawable.ic_extension)

    /** While the app may keep passwords or passkeys: the list of them, and of the passwords ([SecretsActivity]). */
    val SECRETS = Item(R.string.sec_title, R.drawable.ic_passkey)
    @Volatile var secrets = false

    /** An app made from an HTML file ([LocalFile]): its private address means nothing to share or to open elsewhere. */
    @Volatile var localFile = false

    /** The list under the row; null is a divider. */
    val ITEMS: List<Item?> get() = listOfNotNull(
        EXTENSIONS.takeIf { Extensions.hasWindows },
        SHARE.takeIf { !localFile },
    ) + listOf(
        Item(R.string.find_in_page, R.drawable.ic_search),
        Item(R.string.reader_view, R.drawable.ic_reader),
        Item(R.string.text_and_zoom, R.drawable.ic_text_size, R.string.menu_text_and_zoom),
        null,
    ) + listOfNotNull(SECRETS.takeIf { secrets }) + listOf(
        Item(R.string.site_permissions, R.drawable.ic_lock, R.string.menu_site_permissions),
        Item(R.string.app_settings, R.drawable.ic_settings),
    )

    /**
     * The list of every page menu: the header bar's ⋮, the floating button and the pop-up (one place,
     * so an item added here reaches all three). [lead]: first rows (an update, "Load live version");
     * [address] ("Show address") only in the header bar, the only one with an address line; [toggles]
     * after a divider, none in the pop-up (they change the main screen).
     */
    fun rows(lead: List<Item>, toggles: List<Item> = emptyList(), address: Item? = null): List<Item?> =
        lead + ITEMS + (if (address != null || toggles.isNotEmpty()) listOf(null) else emptyList()) + listOfNotNull(address) + toggles

    /** "Always serve from cache": this page once from the internet, saved into the copy. */
    val LOAD_LIVE = Item(R.string.err_load_online, R.drawable.ic_cloud_download)

    /** First in the menu while the manager offers an update. */
    val UPDATE = Item(R.string.update_app, R.drawable.ic_upgrade)

    /** The last round buttons; [DOWNLOAD] only when the page itself is a file (a picture, a video…). */
    val PRINT = Item(R.string.print, R.drawable.ic_print)
    val DOWNLOAD = Item(R.string.download, R.drawable.ic_download)

    /** On/off items, after a divider. */
    /** Only while the manager's ad blocking is on. */
    val BLOCK_ADS = Item(R.string.block_ads, R.drawable.ic_shield)
    val SHOW_ADDRESS = Item(R.string.show_address, R.drawable.ic_link)
    val PULL_TO_REFRESH = Item(R.string.pull_to_refresh, R.drawable.ic_arrow_downward)
    val PULL_TO_READER = Item(R.string.pull_to_reader, R.drawable.ic_arrow_downward)
    /** Off: the bar goes and the floating menu button ([MenuTab]) takes its place. */
    val HEADER_BAR = Item(R.string.header_bar, R.drawable.ic_header)
    /** While auto refresh is set in Wrappli: starts and stops it. */
    val AUTO_REFRESH = Item(R.string.auto_refresh, R.drawable.ic_timer)
    val DESKTOP = Item(R.string.desktop_site, R.drawable.ic_desktop)
    /** On a TV: the remote's arrows jump between links; off, they move a pointer ([TvRemote]). */
    val TV_LINKS = Item(R.string.tv_links, R.drawable.ic_dpad)
    /** The whole screen: Android's bars hidden, the floating menu button. */
    val FULL_SCREEN = Item(R.string.full_screen, R.drawable.ic_fullscreen)
}
