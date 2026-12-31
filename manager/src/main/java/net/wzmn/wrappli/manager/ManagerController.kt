package net.wzmn.wrappli.manager

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.cancel
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import net.wzmn.wrappli.webmanifest.PlainHttp
import net.wzmn.wrappli.webmanifest.UserAgents
import net.wzmn.wrappli.webmanifest.SiteMetadata
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import net.wzmn.wrappli.apkengine.PackageNames
import net.wzmn.wrappli.webmanifest.CssColor
import net.wzmn.wrappli.webmanifest.LinkHandler

class AppRow(val record: AppRecord, val installed: Boolean, val icon: Bitmap?)
class PendingRow(val update: PendingUpdate, val record: AppRecord, val icon: Bitmap?, val changes: List<String> = emptyList())

/** The new-app form, filled from the site when it could be read. */
/** What the app that shared a link sent with it. */
class Shared(val name: String?, val picture: Uri?)

/**
 * A link shared to Wrappli that an existing app can open: [apps] are those apps (copies too),
 * each with the address it takes. The user picks one of them or a new app.
 */
class SharedLink(val url: String, val shared: Shared?, val apps: List<Pair<AppRow, Uri>>)

/** The settings both the new-app form and the edit form offer ([AppSettings]). */
interface AppSettingsState {
    var desktop: Boolean
    var plainHttp: String
    var linkHandlers: List<LinkHandler>
    var theme: String
    var darkenSites: Boolean
    var backgroundPlay: Boolean
    var pictureInPicture: Boolean
    var videoTurn: String
    var screenOrientation: String
    var fullScreen: Boolean
    var safeBrowsing: Boolean
    var keepNavigationBar: Boolean
    var readerAlways: Boolean
    var autoRefresh: Boolean
    var autoRefreshBackground: Boolean
    var autoRefreshSaver: Boolean
    var autoRefreshHidden: Boolean
    var headerTap: Boolean
    var headerPull: Boolean
    var menuHidden: Boolean
    var autoRefreshEvery: Int
    var readerLinks: Boolean
    var askDownload: Boolean
    var tvLinks: Boolean
    var clearOnOpen: Boolean
    var otherSitesBrowser: Boolean
    var otherSubdomains: Boolean
    var linkExceptions: List<net.wzmn.wrappli.webmanifest.LinkException>
    var incognito: Boolean
    var passkeys: Boolean
    var passwords: Boolean
    var passwordsAuto: Boolean
    var offlineCopy: Boolean
    var offlineOnly: Boolean
    var cameraSpace: String
    var cameraSpaceTall: Boolean
    var appLock: Boolean
    var appLockAfter: Int
    var language: String
    var blockedPermissions: Set<String>
    var userAgentMode: String
    var userAgentCustom: String
    var headerShown: Boolean
    var showAddress: Boolean
    var pullAction: String
    var pullOn: Boolean
    var blockAds: Boolean
    /** The site's other addresses ([AppRecord.extraHosts]). */
    var extraHosts: List<String>
    /** Addresses the user added ([AppRecord.userHosts]). */
    var userHosts: List<String>
    /** Addresses the site names in its manifest ([AppRecord.siteHosts]). */
    var siteHosts: List<String>
    /** Kinds of files the site opens ([AppRecord.siteFiles]), and those chosen ([AppRecord.openFiles]). */
    var siteFiles: List<net.wzmn.wrappli.webmanifest.FileHandler>
    var openFiles: List<String>
}

/** The icon as themed icons show it ([ThemedIcon]); [clear]: its logo is recognized that way. */
/** [plate], [ink]: the icon's own colors, around the logo and the logo's main one. */
class ThemedPreview(val picture: Bitmap, val clear: Boolean, val plate: Int, val ink: Int)

/** "Icons from the site": the pictures found, while they are looked for. */
class SiteIconChoices {
    var list by mutableStateOf<List<IconRules.Choice>>(emptyList())
    var looking by mutableStateOf(false)
    var asked = false
}

class Draft(val inputUrl: String) : AppSettingsState {
    val siteIcons = SiteIconChoices()
    /** The icon Wrappli took from the site, kept apart from one the user picked in its place ([siteIcons]). */
    var siteIconPng: ByteArray? = null
    var siteIconUrl: String? = null
    /** An icon the user took from elsewhere ([IconSearch]), not the site's; the icon while it is [iconPng]. */
    var pickedIcon: ByteArray? = null
    /** One of the site's icons the user tapped, the very one already in use included: their choice from then on. */
    var sitePicked: ByteArray? = null
    /** Filled in the background after the site was read. */
    override var extraHosts by mutableStateOf<List<String>>(emptyList())
    override var userHosts by mutableStateOf<List<String>>(emptyList())
    override var siteHosts by mutableStateOf<List<String>>(emptyList())
    override var siteFiles by mutableStateOf<List<net.wzmn.wrappli.webmanifest.FileHandler>>(emptyList())
    override var openFiles by mutableStateOf<List<String>>(emptyList())
    var fetching by mutableStateOf(true)
    /** How far the reading got: 1 the page, 2 its name and colors, 3 its icon (the reading screen's steps). */
    var stage by mutableStateOf(0)
    /** The reading screen has shown what it found (the site's icon turning up): the form may show. */
    var revealed by mutableStateOf(false)
    /** "Find a high-resolution icon" is looking, and what it said last (none found, or the size found). */
    var searchingIcon by mutableStateOf(false)
    var iconNote by mutableStateOf<String?>(null)
    val iconIsSmall get() = iconPng != null && SiteFetcher.iconSide(iconPng) < SiteFetcher.SMALL_ICON
    /** The reading's current step (a known longest wait shows as a progress bar), and since when. */
    var step by mutableStateOf<SiteFetcher.Step?>(null)
    var stepSince by mutableStateOf(0L)
    /** Set when the manager could not read the site. */
    var fetchError by mutableStateOf<String?>(null)
    /** The site sent the manager to another host (a sign-in page); the app reads it itself. */
    var redirectedAway by mutableStateOf(false)
    /** Came as a link someone shared ([ShareLink]). */
    var fromLink = false
    /** Made from an HTML file ([ManagerController.startDraftFromFile]): its content and name. */
    var htmlBytes: ByteArray? = null
    var htmlName: String? = null
    var scriptAddresses: List<String> = emptyList()
    var addScripts by mutableStateOf(false)
    var scriptsLoading by mutableStateOf(false)
    var scripts by mutableStateOf<List<net.wzmn.wrappli.webmanifest.UserScript>>(emptyList())
    var scriptError by mutableStateOf<String?>(null)
    var label by mutableStateOf("")
    var startUrl by mutableStateOf(inputUrl)
    var scope by mutableStateOf("")
    var display by mutableStateOf("standalone")
    var themeHex by mutableStateOf("")
    var backgroundColor by mutableStateOf<Int?>(null)
    var iconPng by mutableStateOf<ByteArray?>(null)
    var iconUrl by mutableStateOf<String?>(null)
    var iconMaskable by mutableStateOf(false)
    var preview by mutableStateOf<Bitmap?>(null)
    var siteLabel by mutableStateOf<String?>(null)
    var siteTheme by mutableStateOf<Int?>(null)
    var siteStart by mutableStateOf<String?>(null)
    /** Empty = the site's background color. */
    var iconBgHex by mutableStateOf("")
    var iconShape by mutableStateOf(IconShape.FULL)
    var iconScale by mutableFloatStateOf(1f)
    var iconCutout by mutableStateOf(IconCutout.UNSET)
    var iconTintHex by mutableStateOf("")
    var iconTintMode by mutableStateOf(IconTintMode.FILL)
    var iconWallpaper by mutableStateOf(false)
    val minimal = MinimalColors()
    var themed by mutableStateOf<ThemedPreview?>(null)
    /** The icon chosen: its own colors or the wallpaper's. */
    val shownIcon get() = themed?.picture?.takeIf { iconWallpaper } ?: preview
    var menuStyle by mutableStateOf(MenuStyle.HEADER)
    override var desktop by mutableStateOf(false)
    override var linkHandlers by mutableStateOf<List<LinkHandler>>(emptyList())
    override var plainHttp by mutableStateOf(PlainHttp.OFF)
    override var theme by mutableStateOf("system")
    override var darkenSites by mutableStateOf(false)
    override var backgroundPlay by mutableStateOf(false)
    override var pictureInPicture by mutableStateOf(false)
    override var videoTurn by mutableStateOf(VideoTurn.VIDEO)
    override var screenOrientation by mutableStateOf(ScreenOrientation.SITE)
    /** The site's manifest asks for this orientation. */
    var siteOrientation: String? = null
    override var fullScreen by mutableStateOf(false)
    override var safeBrowsing by mutableStateOf(false)
    override var keepNavigationBar by mutableStateOf(false)
    override var readerAlways by mutableStateOf(false)
    override var autoRefresh by mutableStateOf(false)
    override var autoRefreshBackground by mutableStateOf(false)
    override var autoRefreshSaver by mutableStateOf(false)
    override var autoRefreshHidden by mutableStateOf(false)
    override var headerTap by mutableStateOf(false)
    override var headerPull by mutableStateOf(false)
    override var menuHidden by mutableStateOf(false)
    override var autoRefreshEvery by mutableStateOf(60)
    override var readerLinks by mutableStateOf(true)
    override var askDownload by mutableStateOf(true)
    override var tvLinks by mutableStateOf(true)
    override var clearOnOpen by mutableStateOf(false)
    override var otherSitesBrowser by mutableStateOf(false)
    override var otherSubdomains by mutableStateOf(false)
    override var linkExceptions by mutableStateOf<List<net.wzmn.wrappli.webmanifest.LinkException>>(emptyList())
    override var incognito by mutableStateOf(false)
    override var passkeys by mutableStateOf(false)
    override var passwords by mutableStateOf(false)
    override var passwordsAuto by mutableStateOf(false)
    override var offlineCopy by mutableStateOf(false)
    override var offlineOnly by mutableStateOf(false)
    override var cameraSpace by mutableStateOf(CameraSpace.OFF)
    override var cameraSpaceTall by mutableStateOf(false)
    override var appLock by mutableStateOf(false)
    override var appLockAfter by mutableStateOf(0)
    override var language by mutableStateOf("")
    override var blockedPermissions by mutableStateOf(emptySet<String>())
    override var userAgentMode by mutableStateOf(UserAgents.MODE_CHROME)
    override var userAgentCustom by mutableStateOf("")
    override var headerShown by mutableStateOf(true)
    override var showAddress by mutableStateOf(false)
    override var pullAction by mutableStateOf(PullAction.REFRESH)
    override var pullOn by mutableStateOf(true)
    override var blockAds by mutableStateOf(true)
}

/** The edit form of an existing app. */
class EditState(record0: AppRecord, icon: ByteArray?, val copiedFrom: String? = null) : AppSettingsState {
    val siteIcons = SiteIconChoices()
    /** The app as saved; settings applied at once ([ManagerController.applyLive]) move it on. */
    var record by mutableStateOf(record0)
    /** The settings page last shown ([EditScreen]), so a screen opened from it returns there. */
    var settingsPage: String? = null
    /** What "Save" had before it, while the app is being installed with it: put back when that fails. */
    class Unsaved(val record: AppRecord, val iconChanged: Boolean, val reset: Set<String>, val newSiteIcon: ByteArray?, val askApp: Boolean)
    var installing: Unsaved? = null
    val isNewCopy: Boolean get() = copiedFrom != null
    var label by mutableStateOf(record.label)
    var startUrl by mutableStateOf(record.startUrl)
    var themeHex by mutableStateOf(record.themeColor?.let(CssColor::toHex).orEmpty())
    var iconPng by mutableStateOf(icon)
    var iconMaskable by mutableStateOf(record.iconMaskable)
    var iconChanged by mutableStateOf(false)
    var iconBgHex by mutableStateOf(record.iconBackground?.let(CssColor::toHex).orEmpty())
    var iconShape by mutableStateOf(record.iconShape)
    var iconScale by mutableFloatStateOf(record.iconScale)
    var iconCutout by mutableStateOf(record.iconCutout)
    var iconTintHex by mutableStateOf(record.iconTint?.let(CssColor::toHex).orEmpty())
    var iconTintMode by mutableStateOf(record.iconTintMode)
    var iconWallpaper by mutableStateOf(record.iconWallpaper)
    val minimal = MinimalColors().also { it.take(record) }
    var themed by mutableStateOf<ThemedPreview?>(null)
    /** The icon chosen: its own colors or the wallpaper's. */
    val shownIcon get() = themed?.picture?.takeIf { iconWallpaper } ?: preview
    var menuStyle by mutableStateOf(record.menuStyle)
    override var desktop by mutableStateOf(record.desktop)
    override var plainHttp by mutableStateOf(record.plainHttp)
    override var userAgentMode by mutableStateOf(record.userAgentMode)
    override var userAgentCustom by mutableStateOf(record.userAgentCustom.orEmpty())
    override var blockedPermissions by mutableStateOf(record.blockedPermissions)
    override var theme by mutableStateOf(record.theme)
    override var darkenSites by mutableStateOf(record.darkenSites)
    override var backgroundPlay by mutableStateOf(record.backgroundPlay)
    override var pictureInPicture by mutableStateOf(record.pictureInPicture)
    override var videoTurn by mutableStateOf(record.videoTurn)
    override var screenOrientation by mutableStateOf(record.screenOrientation)
    override var fullScreen by mutableStateOf(record.fullScreen)
    override var safeBrowsing by mutableStateOf(record.safeBrowsing)
    override var keepNavigationBar by mutableStateOf(record.keepNavigationBar)
    override var readerAlways by mutableStateOf(record.readerAlways)
    override var autoRefresh by mutableStateOf(record.autoRefresh)
    override var autoRefreshBackground by mutableStateOf(record.autoRefreshBackground)
    override var autoRefreshSaver by mutableStateOf(record.autoRefreshSaver)
    override var autoRefreshHidden by mutableStateOf(record.autoRefreshHidden)
    override var headerTap by mutableStateOf(record.headerTap)
    override var headerPull by mutableStateOf(record.headerPull)
    override var menuHidden by mutableStateOf(record.menuHidden)
    override var autoRefreshEvery by mutableStateOf(record.autoRefreshEvery)
    override var readerLinks by mutableStateOf(record.readerLinks)
    override var askDownload by mutableStateOf(record.askDownload)
    override var tvLinks by mutableStateOf(record.tvLinks)
    override var clearOnOpen by mutableStateOf(record.clearOnOpen)
    override var otherSitesBrowser by mutableStateOf(record.otherSitesBrowser)
    override var otherSubdomains by mutableStateOf(record.otherSubdomains)
    override var linkExceptions by mutableStateOf(record.linkExceptions)
    override var incognito by mutableStateOf(record.incognito)
    override var passkeys by mutableStateOf(record.passkeys)
    override var passwords by mutableStateOf(record.passwords)
    override var passwordsAuto by mutableStateOf(record.passwordsAuto)
    override var offlineCopy by mutableStateOf(record.offlineCopy)
    override var offlineOnly by mutableStateOf(record.offlineOnly)
    override var cameraSpace by mutableStateOf(record.cameraSpace)
    override var cameraSpaceTall by mutableStateOf(record.cameraSpaceTall)
    override var appLock by mutableStateOf(record.appLock)
    override var appLockAfter by mutableStateOf(record.appLockAfter)
    override var language by mutableStateOf(record.language)
    override var linkHandlers by mutableStateOf(record.linkHandlers)
    override var extraHosts by mutableStateOf(record.extraHosts)
    override var userHosts by mutableStateOf(record.userHosts)
    override var siteHosts by mutableStateOf(record.siteHosts)
    override var siteFiles by mutableStateOf(record.siteFiles)
    override var openFiles by mutableStateOf(record.openFiles)
    // Unknown until the app sends its own earlier choice: shown as the app's default meanwhile,
    // and kept only once changed here ([touched]).
    override var headerShown by mutableStateOf(record.headerShown ?: (record.menuStyle == MenuStyle.HEADER))
    override var showAddress by mutableStateOf(record.showAddress ?: false)
    override var pullAction by mutableStateOf(record.pullAction?.takeIf { it != PullAction.NONE } ?: PullAction.REFRESH)
    override var pullOn by mutableStateOf(record.pullOn ?: (record.pullAction != PullAction.NONE))
    override var blockAds by mutableStateOf(record.blockAds ?: true)
    /** Settings changed in this form (for those the app may still hold itself). */
    var touched by mutableStateOf(emptySet<String>())
    var preview by mutableStateOf<Bitmap?>(null)
    /** Fields to stop treating as the user's own, after "use the site's details". */
    var reset by mutableStateOf(emptySet<String>())
    var fetching by mutableStateOf(false)
    /** The site's own icon, to go back to; null if Wrappli never got one. */
    var siteIcon: ByteArray? = null
    /** What the site says; replaced by "Read the site again". */
    var site by mutableStateOf(record.site)
    var siteBackground by mutableStateOf(record.backgroundColor)
    /** The site's icon as just read again, to keep for "back to the site's icon". */
    var newSiteIcon: ByteArray? = null
    /** The picture chosen from the phone in this form. */
    var pickedIcon: ByteArray? = null
    /** "Read the site again" met a sign-in page: ask the app to read its site itself. */
    var askApp = false
    /** "Find a sharper icon" is looking. */
    var searchingIcon by mutableStateOf(false)
    /** The icon is small: blurred on large screens; a sharper one may be found. */
    val iconIsSmall get() = iconPng != null && pickedIcon?.let { iconPng === it } != true && SiteFetcher.iconSide(iconPng) < SiteFetcher.SMALL_ICON

    // What differs from the site: each such field gets a "back to the site's" button.
    val labelIsOwn get() = site.label != null && label.trim() != site.label
    val colorIsOwn get() = CssColor.parse(themeHex) != site.themeColor && !(themeHex.isEmpty() && site.themeColor == null)
    val iconBgIsOwn get() = iconBgHex.isNotEmpty()
    val iconIsOwn get() = siteIcon != null && iconPng?.contentEquals(siteIcon) != true
}

/** "Update all" builds and installs this many apps at the same time. */
private const val UPDATES_AT_ONCE = 3

/** An install of "Update all", begun while Wrappli was not in front, that took longer than this was held by something (Play Protect's window): one at a time then. */
private const val QUIET_INSTALL_MS = 8_000L

/** Quick installs in a row before several go at once (owner, 2026-12-20). */
private const val QUIET_BEFORE_MANY = 2

/** Holds the manager's screen state and runs its actions. One per activity; the main screen's outlives it while "Update all" runs ([leave]). */
class ManagerController(private val ctx: Context, private val scope: CoroutineScope) {
    val context: Context get() = ctx
    companion object {
        /** Updating apps after its screen was closed. */
        private var working: ManagerController? = null
        /** One build at a time of each app, whoever asked. Main thread. */
        private val buildLocks = HashMap<String, Mutex>()

        /** The main screen's: the one still updating apps, else a new one. */
        fun forMainScreen(ctx: Context): ManagerController = working?.also { working = null }
            ?: ManagerController(ctx, CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)).also { c -> c.scope.launch { Installer.events.collect(c::onInstallEvent) } }
    }

    /** The main screen is gone, often because Android wanted its memory: what it was doing ends with it, but not "Update all". */
    fun leave() { if (updateTotal > 0) working = this else scope.cancel() }

    var apps by mutableStateOf<List<AppRow>>(emptyList())
        private set
    /** The list has been read once: until then the home screen draws nothing (it had flashed the empty screen). */
    var loaded by mutableStateOf(false)
        private set

    /** A short note at the bottom of the home screen, with "Open" for an app ([openPkg]). */
    class Snack(val text: String, val openPkg: String? = null, val at: Long = android.os.SystemClock.uptimeMillis())
    var snack by mutableStateOf<Snack?>(null)
    /** The home screen's list has come in once (its entrance plays once per window, not on every return to it). */
    var entered = false
    /** An app the home screen should bring into view (just installed or made). */
    var scrollTo by mutableStateOf<String?>(null)
    /** Installed apps built from an older template. */
    var outdated by mutableStateOf<List<AppRecord>>(emptyList())
        private set
    /** Apps still waiting in "Update all", and how many it started with. */
    private val updateQueue = ArrayDeque<AppRecord>()
    private var updateTotal = 0
    private var onlyInstalled = true
    /** "Update all": the apps being built or installed now. */
    private var updating by mutableStateOf(emptySet<String>())
    /** Android asked about an update in this round: the rest one by one, so its questions do not pile up. */
    private var asksEveryTime = false

    /** An app of this round went in without Android asking: the rest may go several at once. */
    private var passedQuietly = false
    private var quietInstalls = 0

    /** When Android was asked to install each app of "Update all", to tell a quiet install from one that waited. */
    private val updateStarted = HashMap<String, Long>()

    /** Wrappli's window has the focus: no window of another app (Play Protect, Android's question) is over it. */
    private var focused = false

    /** Apps of the trial whose install began while Wrappli was not in front: for them only the time tells. */
    private val unseen = HashSet<String>()

    /** A window came over Wrappli while an app of the trial was being installed. */
    private var lostFocus = false

    /**
     * Wrappli's window got or lost the focus. While the first apps of "Update all" install (the trial), a window of
     * another app over Wrappli means Android or Play Protect is asking about each install: the rest go one by one
     * (owner, 2026-12-20). Leaving Wrappli counts the same: from then on it cannot see such windows.
     */
    fun windowFocus(has: Boolean) {
        focused = has
        if (!has && updating.isNotEmpty() && updateTotal > 0 && !passedQuietly) lostFocus = true
    }
    /** More of Android's questions, for after the one on the screen. */
    private val confirmations = ArrayDeque<Pair<String?, Intent>>()
    private var confirmingPackage by mutableStateOf<String?>(null)

    /** What the app's icon shows on the home screen ([iconState]). */
    enum class IconState { NONE, QUEUED, WORKING, CONFIRM, FAILED }

    /** Installs Android refused, by package: the reason, shown when its icon (red mark) is tapped. */
    val failures = androidx.compose.runtime.mutableStateMapOf<String, String>()

    fun iconState(pkg: String): IconState = when {
        pkg in failures -> IconState.FAILED
        confirmingPackage == pkg && confirmation != null -> IconState.CONFIRM
        installing == pkg || pkg in updating -> IconState.WORKING
        busy && updateTotal > 0 && updateQueue.any { it.packageName == pkg } -> IconState.QUEUED
        else -> IconState.NONE
    }

    fun clearFailure(pkg: String) { failures -= pkg }

    /** The home screen leaves out [message] while it only repeats what an icon shows. */
    var messageOnIcon by mutableStateOf(false)

    fun isInstalling(pkg: String) = installing == pkg || pkg in updating
    /**
     * This app's actions are off: something is being built, and during "Update all" only for the apps still waiting or
     * being updated. One already updated (or not in the round) is fully usable (owner, 2026-12-19).
     */
    fun locked(pkg: String) = busy && (updateTotal == 0 || installing == pkg || pkg in updating || updateQueue.any { it.packageName == pkg })
    var pending by mutableStateOf<List<PendingRow>>(emptyList())
        private set
    var draft by mutableStateOf<Draft?>(null)
        private set
    /** The new-app screen: a site's name or address, with what Wikidata knows by that name. */
    var showAdd by mutableStateOf(false)
    /** A new app being made, shown on its own screen until it is ready ([Creating]). */
    var creating by mutableStateOf<Creating?>(null)
        private set
    /** Just made: it glows on the home screen, and a message offers to open it. */
    var newApp by mutableStateOf<String?>(null)
    /** The Notifications screen is open. */
    var showNotifications by mutableStateOf(false)
    var showAdBlock by mutableStateOf(false)
    var showOtherApps by mutableStateOf(false)
    var showExtensions by mutableStateOf(false)
    var showDefaults by mutableStateOf(false)
    /** The defaults' page shown, kept while Wrappli's ad blocking is opened over it. */
    internal var defaultsPage by mutableStateOf(SettingsPage.MAIN)
    var showUpdates by mutableStateOf(false)
    /** Wrappli's own settings (the gear); the screens above open over it. */
    var showSettings by mutableStateOf(false)
    /** "Reorder apps" was chosen there: the home screen starts it. */
    var arrangeApps by mutableStateOf(false)
    /** A shared link an existing app can open: asks which (or a new app). */
    var sharedLink by mutableStateOf<SharedLink?>(null)
        private set
    /** The apps' user scripts, and a script being added. */
    val userScripts = UserScriptsModel(ctx, scope) { pkg -> sendSettings(pkg) }
    /** The browser extensions, and one being added. */
    val extensions = ExtensionsModel(ctx, scope) { pkg -> sendSettings(pkg) }
    /** Apps whose sites send notifications (the home screen's card). */
    var pushApps by mutableStateOf(0)
        private set
    var edit by mutableStateOf<EditState?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    private var shownMessage by mutableStateOf("")
    var message: String
        get() = shownMessage
        set(v) { shownMessage = v; messageOnIcon = false; messageAbout = null }
    /** The app [message] is about ("": "Update all" as a whole); null: what was just done on the screen shown. */
    private var messageAbout by mutableStateOf<String?>(null)
    /** What [pkg]'s settings screens show of [message]: nothing of other apps being updated meanwhile (owner, 2026-12-24). */
    fun messageFor(pkg: String) = if (messageAbout == null || messageAbout == pkg) message else ""
    /** Last failure, for windows that show only the outcome (UpdateActivity). */
    var lastError by mutableStateOf<String?>(null)
        private set
    /**
     * Apps in the list that are not installed: after a restore (from a backup file or Android's
     * own backup, which brings back the manager's data but not the apps), or removed by hand.
     * Offered as "Install all", unless the user hid the notice for them.
     */
    var missing by mutableStateOf<List<AppRecord>>(emptyList())
        private set
    /** The app being built and installed now: not "missing" while its first install runs. */
    var installing by mutableStateOf<String?>(null)
        private set

    private var refreshes = 0

    fun refresh() {
        val mine = ++refreshes
        scope.launch {
            // "Update all" asks for this several times an app, and it draws every app's icon: once is enough.
            if (updateTotal > 0) { delay(700); if (mine != refreshes) return@launch }
            val (a, p) = withContext(Dispatchers.IO) {
                val records = AppStore.all(ctx)
                AppsWidget.refresh(ctx)
                val rows = AppOrder.sort(ctx, records) { it.packageName }.map { r -> AppRow(r, isInstalled(r.packageName), iconPreview(AppStore.icon(ctx, r.packageName), r.iconMaskable, r.effectiveIconBackground, r.iconShape, r.iconBackground != null, r.iconScale, r.iconCutout, r.iconTint, r.iconTintMode, r.minimalLook)) }
                val byPkg = records.associateBy { it.packageName }
                // An app removed from the phone has nothing to update: its card waits until it is back.
                val installedPkgs = rows.filter { it.installed }.map { it.record.packageName }.toSet()
                val pend = AppStore.pending(ctx).mapNotNull { u ->
                    val r = byPkg[u.packageName]?.takeIf { u.packageName in installedPkgs } ?: return@mapNotNull null
                    // Waiting from before it was checked, and changing nothing visible: take it quietly.
                    val changes = siteChanges(ctx, r, u.site, AppStore.sameAsSiteIcon(ctx, u.packageName, AppStore.pendingIcon(ctx, u.packageName)))
                    if (changes.isEmpty()) {
                        AppStore.save(ctx, r.copy(site = u.site), siteIconPng = AppStore.pendingIcon(ctx, u.packageName))
                        AppStore.deletePending(ctx, u.packageName)
                        return@mapNotNull null
                    }
                    PendingRow(u, r, iconPreview(AppStore.pendingIcon(ctx, u.packageName) ?: AppStore.icon(ctx, u.packageName), u.iconMaskable, r.iconBackground ?: u.site.backgroundColor, r.iconShape, r.iconBackground != null, r.iconScale, r.iconCutout, r.iconTint, r.iconTintMode, r.minimalLook), changes)
                }
                val current = AppFactory.templateVersion(ctx)
                Triple(rows, pend, rows.filter {
                    // The record is written before the app is built: a newer number in it is an update that did not get through.
                    it.installed && !isInstalling(it.record.packageName) &&
                        (it.record.templateVersion != current || it.record.hostsUnbuilt || installedVersionCode(it.record.packageName) < it.record.versionCode)
                }.map { it.record })
            }.let { (rows, pend, old) ->
                // A later one has started: this one read the apps as they were before, and would bring back ones just updated.
                if (mine != refreshes) return@launch
                outdated = old; rows to pend
            }
            apps = a
            pending = p
            loaded = true
            // Notifications: apps no longer on the phone are dropped; the rest are counted.
            withContext(Dispatchers.IO) {
                MozillaPush.registrations(ctx).map { it.app }.distinct().filter { !PushListenerService.isInstalled(ctx, it) }.forEach { MozillaPush.forgetApp(ctx, it) }
            }
            pushApps = MozillaPush.registrations(ctx).filter { it.endpoint != null }.map { it.app }.distinct().size
            val hidden = Backups.hiddenMissing(ctx)
            // Installed again: a later removal should be noticed again.
            a.filter { it.installed && it.record.packageName in hidden }.forEach { Backups.setMissingHidden(ctx, it.record.packageName, false) }
            missing = a.filter { !it.installed && it.record.packageName !in hidden && !isInstalling(it.record.packageName) }.map { it.record }
        }
    }

    private fun isInstalled(pkg: String) = try {
        ctx.packageManager.getPackageInfo(pkg, 0); true
    } catch (_: PackageManager.NameNotFoundException) {
        false
    }

    /** As the launcher will show it; without an icon, the template's own (what the app gets then). */
    private fun iconPreview(png: ByteArray?, maskable: Boolean, bg: Int?, shape: String = IconShape.FULL, userBackground: Boolean = true, scale: Float = 1f, cutout: String = IconCutout.UNSET, tint: Int? = null, tintMode: String = IconTintMode.FILL, look: MinimalLook? = null): Bitmap? =
        iconLayers(png, maskable, bg, shape, userBackground, scale, cutout, tint, tintMode)?.let { ThemedIcon.shown(ctx, it, look) }?.let { Icons.preview(it) }

    private fun iconLayers(png: ByteArray?, maskable: Boolean, bg: Int?, shape: String, userBackground: Boolean, scale: Float, cutout: String, tint: Int?, tintMode: String) =
        png?.let { Icons.launcherIcon(it, maskable, bg, shape, userBackground, scale, cutout, tint, tintMode) } ?: AppFactory.placeholderIcon(ctx)

    /** [layers] in the wallpaper's colors; null where this Android has no themed icons, or there is no logo to draw. */
    fun themedPreview(layers: net.wzmn.wrappli.apkengine.LauncherIcon?, px: Int = 192, look: MinimalLook? = null): ThemedPreview? {
        if (layers == null || !ThemedIcon.supported) return null
        val shape = runCatching { ThemedIcon.of(layers, look?.flat == true) }.onFailure { android.util.Log.w("Wrappli", "themed icon: $it") }.getOrNull() ?: return null
        return ThemedIcon.preview(ctx, shape, px, look)?.let { ThemedPreview(it, shape.clear, shape.plate, shape.ink) }
    }

    // ---- a shared link ----

    /**
     * A link shared to Wrappli: if an installed app is for its site, ask whether to open it
     * there or make a new app; otherwise the new-app form, as before.
     */
    fun onShared(url: String, shared: Shared?) {
        scope.launch {
            val matches = withContext(Dispatchers.IO) { appsFor(url) }
            if (matches.isEmpty()) startDraft(url, shared) else sharedLink = SharedLink(url, shared, matches)
        }
    }

    /**
     * Installed apps that open [url], each with the address to give it. The same site with or
     * without `www.` counts, written with the app's own host (the app takes links to that host
     * only); the site's other addresses ([AppRecord.extraHosts]) too.
     */
    private fun appsFor(url: String): List<Pair<AppRow, Uri>> {
        val u = Uri.parse(url)
        if (u.scheme != "https" || u.host == null) return emptyList()
        return AppOrder.sort(ctx, AppStore.all(ctx)) { it.packageName }.filter { isInstalled(it.packageName) }.mapNotNull { r ->
            val host = Uri.parse(r.startUrl).host ?: return@mapNotNull null
            val target = when {
                u.host.equals(host, true) || r.extraHosts.any { it.equals(u.host, true) } -> u
                SiteFetcher.sameSite(u.host, host) -> u.buildUpon().authority(host).build()
                else -> return@mapNotNull null
            }
            AppRow(r, true, iconPreview(AppStore.icon(ctx, r.packageName), r.iconMaskable, r.effectiveIconBackground, r.iconShape, r.iconBackground != null, r.iconScale, r.iconCutout, r.iconTint, r.iconTintMode, r.minimalLook)) to target
        }
    }

    fun openShared(pkg: String, target: Uri) {
        sharedLink = null
        val launch = ctx.packageManager.getLaunchIntentForPackage(pkg)
        try {
            ctx.startActivity(Intent(Intent.ACTION_VIEW, target).setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
            launch?.let { ctx.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
    }

    fun newAppFromShared() {
        val s = sharedLink ?: return
        sharedLink = null
        startDraft(s.url, s.shared)
    }

    fun dismissShared() { sharedLink = null }

    // ---- new app ----

    /**
     * The new-app form for an HTML file (opened or shared with Wrappli, or picked in the form's menu). The file goes
     * into the app; its name, icon and color come from the file itself. Nothing is fetched: it may not be online at all.
     */
    fun startFromFile(uri: Uri) {
        scope.launch {
            val read = withContext(Dispatchers.IO) {
                runCatching {
                    val cr = ctx.contentResolver
                    val name = cr.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                        if (c.moveToFirst()) c.getString(0) else null
                    } ?: uri.lastPathSegment ?: "page.html"
                    val bytes = cr.openInputStream(uri)!!.use { net.wzmn.wrappli.webmanifest.LinkDomains.readAtMost(it, LocalFiles.MAX_BYTES + 1) }
                    name to bytes
                }.getOrNull()
            }
            val (name, bytes) = read ?: run { message = ctx.getString(R.string.file_unreadable); return@launch }
            if (bytes.size > LocalFiles.MAX_BYTES) { message = ctx.getString(R.string.file_too_big); return@launch }
            val page = withContext(Dispatchers.Default) { LocalFiles.read(bytes, name) }
            val d = Draft(page.startUrl)
            AppDefaults.fill(ctx, d)
            d.htmlBytes = bytes
            d.htmlName = name
            d.blockAds = false
            d.label = page.title
            d.siteLabel = page.title
            d.startUrl = page.startUrl
            d.scope = page.startUrl
            d.themeHex = page.themeColor?.let(CssColor::toHex).orEmpty()
            d.siteTheme = page.themeColor
            d.iconPng = page.iconPng
            d.siteIconPng = page.iconPng
            d.fetching = false
            d.stage = 3
            d.revealed = true
            message = ""
            draft = d
            updateDraftPreview(d)
        }
    }

    /** An app someone shared as a link ([ShareLink]): the new-app form, with their settings. */
    fun startFromLink(link: String) {
        val r = ShareLink.read(link)
        if (r == null) message = ctx.getString(R.string.share_bad) else {
            startDraft(r.startUrl, preset = r, presetIcon = ShareLink.icon(link))
            draft?.scriptAddresses = ShareLink.scripts(link)
        }
    }

    /** The link's user scripts, downloaded when the user asks for them and added as the app is made. */
    fun setSharedScripts(d: Draft, on: Boolean) {
        d.addScripts = on
        d.scriptError = null
        d.scripts = emptyList()
        if (!on) return
        d.scriptsLoading = true
        scope.launch {
            val got = withContext(Dispatchers.IO) { d.scriptAddresses.map { userScripts.readNow(it) } }
            d.scriptsLoading = false
            if (!d.addScripts) return@launch
            d.scripts = got.mapNotNull { it.first }
            d.scriptError = got.firstNotNullOfOrNull { it.second }
        }
    }

    fun startDraft(input: String, shared: Shared? = null, preset: AppRecord? = null, presetIcon: Pair<String, Boolean>? = null) {
        if (preset == null && ShareLink.isOne(input)) { startFromLink(input); return }
        // Always tried as https first, even when typed as http.
        val uri = UrlInput.normalize(input)
        if (uri == null) { message = ctx.getString(R.string.core_enter_address); return }
        val typedHttp = input.trim().startsWith("http://", ignoreCase = true)
        val d = Draft(uri.toString())
        // On only when Wrappli blocks ads at all; turning it on asks to turn that on too.
        d.blockAds = AdBlock.isOn(ctx)
        // The default settings for new apps (Wrappli's settings); a shared link's own come over them later.
        AppDefaults.fill(ctx, d)
        d.fromLink = preset != null
        draft = d
        message = ""
        scope.launch {
            try {
                val site = SiteFetcher.fetch(ctx, uri.toString(), { st -> d.step = st; d.stepSince = System.currentTimeMillis() }) { n -> d.stage = maxOf(d.stage, n) }
                val m = site.metadata
                d.label = m.label
                d.siteLabel = m.label
                d.siteTheme = m.themeColor
                d.siteStart = m.startUrl
                d.startUrl = m.startUrl
                d.scope = m.scope
                d.display = m.display
                d.siteOrientation = m.orientation
                // The site asks for the whole screen in its manifest: where the app starts.
                d.fullScreen = m.display == "fullscreen"
                d.themeHex = m.themeColor?.let(CssColor::toHex).orEmpty()
                d.backgroundColor = m.backgroundColor
                d.iconPng = site.iconPng
                d.siteIconPng = site.iconPng
                d.siteIconUrl = site.iconUrl
                d.siteIcons.list = site.choices.sortedByDescending { it.score }
                d.iconUrl = site.iconUrl
                d.iconMaskable = site.iconMaskable
                d.redirectedAway = site.redirectedAway
                // The address the sign-in page returns to is the site itself.
                site.realStart?.let(net.wzmn.wrappli.webmanifest.StartUrls::clean)?.let { d.startUrl = it; d.scope = UrlInput.siteRoot(Uri.parse(it)); d.siteStart = it }
                d.linkHandlers = m.linkHandlers
                d.siteHosts = m.scopeHosts
                d.siteFiles = m.fileHandlers.orEmpty()
                d.openFiles = emptyList()
                // The site's other addresses (t.me…), checked while the user looks at the form.
                val siteHost = Uri.parse(d.startUrl).host
                if (siteHost != null && !site.redirectedAway) launch {
                    val found = withContext(Dispatchers.IO) { runCatching { SiteFetcher.otherAddresses(ctx, siteHost, site.links) }.getOrDefault(emptyList()) }
                    d.extraHosts = found
                }
                // A browser-check page's title is not the site's name.
                if (site.redirectedAway) shared?.name?.let { d.label = it }
                if (d.iconPng == null) sharedIcon(shared)?.let { d.iconPng = it; d.iconMaskable = false }
                updateDraftPreview(d)
            } catch (e: Exception) {
                d.fetchError = e.message ?: e.javaClass.simpleName
                d.label = shared?.name ?: uri.host!!.removePrefix("www.")
                d.scope = UrlInput.siteRoot(uri)
                // Typed as http and https did not work: if the site answers over http, it is http
                // only (often a device at home). Keep the address as typed and let the app use
                // http there. If http does not answer either, stay with https.
                val http = uri.buildUpon().scheme("http").build()
                if (typedHttp && UrlInput.answersHttp(http)) {
                    d.plainHttp = if (PlainHttp.isLocal(http.host)) PlainHttp.LOCAL else PlainHttp.ALL
                    d.startUrl = http.toString()
                    d.scope = UrlInput.siteRoot(http)
                }
                sharedIcon(shared)?.let { d.iconPng = it; d.iconMaskable = false; updateDraftPreview(d) }
            } finally {
                presetIcon?.let { (url, maskable) ->
                    SiteFetcher.icon(ctx, url)?.let {
                        // The same picture this phone found on the site: what the site says of it holds.
                        d.iconMaskable = maskable || (d.iconUrl == url && d.iconMaskable)
                        d.iconPng = it; d.iconUrl = url
                    }
                }
                preset?.let { ShareLink.applyTo(d, it, AdBlock.isOn(ctx)); updateDraftPreview(d) }
                d.fetching = false
            }
        }
    }

    /** The sharing app's preview picture as an icon, when it is an image we may read. */
    private suspend fun sharedIcon(shared: Shared?): ByteArray? {
        val uri = shared?.picture ?: return null
        return withContext(Dispatchers.IO) {
            runCatching {
                val type = ctx.contentResolver.getType(uri)
                if (type?.startsWith("image/") != true) return@runCatching null
                ctx.contentResolver.openInputStream(uri)?.use { input ->
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        if (out.size() + n > 2 * 1024 * 1024) return@runCatching null
                        out.write(buf, 0, n)
                    }
                    Icons.normalize(out.toByteArray())
                }
            }.getOrNull()
        }
    }

    fun cancelDraft() { draft = null }

    fun updateDraftPreview(d: Draft) {
        val png = d.iconPng
        val maskable = d.iconMaskable
        val bg = CssColor.parse(d.iconBgHex) ?: d.backgroundColor
        val shape = d.iconShape
        val k = d.iconScale
        val cut = d.iconCutout
        val tint = CssColor.parse(d.iconTintHex)
        val tintMode = d.iconTintMode
        scope.launch {
            val layers = withContext(Dispatchers.Default) { iconLayers(png, maskable, bg, shape, d.iconBgHex.isNotEmpty(), k, cut, tint, tintMode) }
            d.preview = layers?.let { withContext(Dispatchers.Default) { Icons.preview(it) } }
            d.themed = withContext(Dispatchers.Default) { themedPreview(layers, look = d.minimal.look) }
        }
    }

    fun createFromDraft() {
        val d = draft ?: return
        val start = UrlInput.normalize(d.startUrl, d.plainHttp) ?: run { message = ctx.getString(R.string.core_enter_address); return }
        if (!ensureInstallPermission { createFromDraft() }) return
        // Another app of a site that already has one installed is a new copy (`.c2`, `.c3`…), not
        // a replacement: a second page of the same site used to overwrite the first app. A record
        // whose app is gone is made again under its own name (same data).
        // An app made from a file: its name from its own private address (`<name>-<code>.file.wrappli.invalid`).
        val base = PackageNames.forHost(if (d.htmlBytes != null) start.host!!.removeSuffix(LocalFiles.HOST_SUFFIX) else start.host!!)
        val taken = AppStore.all(ctx).map { it.packageName }.toSet()
        // A name is also taken by an app another Wrappli made (another phone's key restored, a test copy of Wrappli):
        // Android refuses an app signed with another key over it.
        val mine = runCatching { KeyRepository.existing(ctx)?.certificate?.encoded }.getOrNull()
            ?.let { java.security.MessageDigest.getInstance("SHA-256").digest(it) }
        fun othersApp(p: String) = isInstalled(p) && mine != null &&
            runCatching { !ctx.packageManager.hasSigningCertificate(p, mine, android.content.pm.PackageManager.CERT_INPUT_SHA256) }.getOrDefault(false)
        val pkg = (1..99).map { if (it == 1) base else "$base.c$it" }
            .firstOrNull { (it !in taken || !isInstalled(it)) && !othersApp(it) } ?: base
        android.util.Log.i("Wrappli", "new app $pkg (base $base: in list ${base in taken}, installed ${isInstalled(base)}, another key's ${othersApp(base)}, own key ${mine != null})")
        val existing = AppStore.get(ctx, pkg)
        val now = System.currentTimeMillis()
        val theme = CssColor.parse(d.themeHex)
        val scopeUrl = d.scope.ifEmpty { UrlInput.siteRoot(start) }.let { s ->
            // A start URL outside the edited scope would open the app straight into the browser.
            if (start.toString().startsWith(s)) s else UrlInput.siteRoot(start)
        }
        val label0 = d.label.trim().ifEmpty { start.host!!.removePrefix("www.") }
        // Two apps with one name on the home screen cannot be told apart: a copy gets its number.
        val copyNumber = Regex("""\.c(\d+)$""").find(pkg)?.groupValues?.get(1)
        // Only apps on the phone count (an install that failed leaves its record).
        val label = if (copyNumber != null && AppStore.all(ctx).any { it.label == label0 && isInstalled(it.packageName) && !othersApp(it.packageName) }) "$label0 $copyNumber" else label0
        val ownIcon = d.pickedIcon != null && d.iconPng === d.pickedIcon
        val overrides = buildSet {
            if (label != (d.siteLabel ?: start.host!!.removePrefix("www."))) add(Field.LABEL)
            if (d.siteStart != null && start.toString() != d.siteStart) add(Field.START)
            if (d.fetchError == null && theme != d.siteTheme) add(Field.COLOR)
            // Another of the site's pictures, picked by the user: theirs. The site's own (seen and turned down) is
            // then never offered as a "new icon".
            if (ownIcon || d.sitePicked != null && d.iconPng === d.sitePicked || d.siteIconPng != null && d.iconPng != null && !d.iconPng.contentEquals(d.siteIconPng)) add(Field.ICON)
        }
        val siteIconUrl = if (Field.ICON in overrides) d.siteIconUrl else d.iconUrl
        val record = AppRecord(
            packageName = pkg,
            label = label,
            startUrl = start.toString(),
            scope = scopeUrl,
            display = d.display,
            themeColor = theme,
            backgroundColor = d.backgroundColor,
            iconMaskable = d.iconMaskable,
            iconFromFile = if (ownIcon) true else null,
            iconBackground = CssColor.parse(d.iconBgHex),
            iconShape = d.iconShape,
            iconScale = d.iconScale,
            iconCutout = d.iconCutout,
            iconTint = CssColor.parse(d.iconTintHex),
            iconTintMode = d.iconTintMode,
            iconWallpaper = d.iconWallpaper,
            iconPlate = d.minimal.plate,
            iconInk = d.minimal.ink,
            iconFlat = d.minimal.flat,
            menuStyle = d.menuStyle,
            desktop = d.desktop,
            linkHandlers = d.linkHandlers,
            extraHosts = d.extraHosts,
            userHosts = d.userHosts,
            siteHosts = d.siteHosts,
            siteFiles = d.siteFiles,
            openFiles = d.openFiles,
            plainHttp = d.plainHttp,
            theme = d.theme,
            darkenSites = d.darkenSites,
            backgroundPlay = d.backgroundPlay,
            pictureInPicture = d.pictureInPicture,
            videoTurn = d.videoTurn,
            screenOrientation = d.screenOrientation,
            siteOrientation = d.siteOrientation,
            fullScreen = d.fullScreen,
            safeBrowsing = d.safeBrowsing,
            keepNavigationBar = d.keepNavigationBar,
            readerAlways = d.readerAlways,
            autoRefresh = d.autoRefresh,
            autoRefreshBackground = d.autoRefreshBackground,
            autoRefreshSaver = d.autoRefreshSaver,
            autoRefreshHidden = d.autoRefreshHidden,
            headerTap = d.headerTap,
            headerPull = d.headerPull,
            menuHidden = d.menuHidden,
            autoRefreshEvery = d.autoRefreshEvery,
            readerLinks = d.readerLinks,
            askDownload = d.askDownload,
            tvLinks = d.tvLinks,
            clearOnOpen = d.clearOnOpen,
            otherSitesBrowser = d.otherSitesBrowser,
            otherSubdomains = d.otherSubdomains,
            linkExceptions = d.linkExceptions,
            incognito = d.incognito,
            passkeys = d.passkeys,
            passwords = d.passwords,
            passwordsAuto = d.passwordsAuto,
            offlineCopy = d.offlineCopy,
            offlineOnly = d.offlineOnly,
            cameraSpace = d.cameraSpace,
            cameraSpaceTall = d.cameraSpaceTall,
            appLock = d.appLock,
            appLockAfter = d.appLockAfter,
            language = d.language,
            blockedPermissions = d.blockedPermissions,
            userAgentMode = if (d.userAgentMode == UserAgents.MODE_CUSTOM && d.userAgentCustom.isBlank()) UserAgents.MODE_CHROME else d.userAgentMode,
            userAgentCustom = d.userAgentCustom.trim().takeIf { d.userAgentMode == UserAgents.MODE_CUSTOM && it.isNotEmpty() },
            headerShown = d.headerShown,
            showAddress = d.showAddress,
            pullAction = d.pullAction,
            pullOn = d.pullOn,
            blockAds = d.blockAds,
            versionCode = (existing?.versionCode ?: 0) + 1,
            // Ask the app to send what the manager could not see: a site behind a VPN or login.
            needsMetadata = d.htmlBytes == null && (d.fetchError != null || d.iconPng == null || d.redirectedAway),
            localFile = d.htmlName.takeIf { d.htmlBytes != null },
            // Not sure the page read was the site itself: its details are not taken as the site's. But
            // the icon used is remembered with its address, so a later report of the same icon is not
            // "new" and a different one is.
            site = SiteSnapshot(d.siteLabel, siteIconUrl, theme, d.backgroundColor).takeIf { d.fetchError == null && !d.redirectedAway }
                ?: SiteSnapshot(null, siteIconUrl?.takeIf { d.iconPng != null }, null, null),
            overrides = overrides,
            createdAt = existing?.createdAt ?: now,
            updatedAt = now,
        )
        draft = null
        creating = Creating(pkg, label, d.shownIcon)
        unopened(pkg, true)
        if (d.addScripts) d.scripts.forEach { userScripts.add(pkg, it) }
        runCatching { AppDefaults.extensionsFor(ctx).forEach { ExtensionStore.setOn(ctx, pkg, it, true) } }
        d.htmlBytes?.let { AppStore.saveHtml(ctx, pkg, it, keepPrevious = false, name = d.htmlName ?: "page.html") }
        buildAndInstall(record, d.iconPng, siteIconPng = if (Field.ICON in overrides) d.siteIconPng else d.iconPng)
    }

    // ---- updates reported by apps ----

    fun applyPending(row: PendingRow) {
        if (!ensureInstallPermission { applyPending(row) }) return
        val u = row.update
        val r = row.record
        val o = r.overrides
        val siteIcon = AppStore.pendingIcon(ctx, u.packageName)
        val newIcon = siteIcon.takeIf { !r.iconIsUsers }
        val record = r.copy(
            label = if (Field.LABEL in o) r.label else u.site.label ?: r.label,
            themeColor = if (Field.COLOR in o) r.themeColor else u.site.themeColor ?: r.themeColor,
            // It is also behind the icon: the user's own icon stays as it is, unless the color is the app's too.
            backgroundColor = if (r.iconIsUsers && !backgroundShows(r, u.site)) r.backgroundColor else u.site.backgroundColor ?: r.backgroundColor,
            iconMaskable = if (newIcon != null) u.iconMaskable else r.iconMaskable,
            versionCode = r.versionCode + 1,
            needsMetadata = false,
            site = u.site,
            updatedAt = System.currentTimeMillis(),
        )
        AppStore.deletePending(ctx, u.packageName)
        buildAndInstall(record, newIcon ?: AppStore.icon(ctx, r.packageName), siteIconPng = siteIcon)
    }

    fun dismissPending(row: PendingRow) {
        scope.launch(Dispatchers.IO) {
            AppStore.decline(ctx, row.update)
            withContext(Dispatchers.Main) { refresh() }
        }
    }

    // ---- editing an existing app ----

    fun startEdit(row: AppRecord) {
        // As it is now: the home screen's rows are drawn again only a while after an update ("Update all").
        val r = AppStore.get(ctx, row.packageName) ?: row
        val e = EditState(r, AppStore.icon(ctx, r.packageName))
        e.siteIcon = AppStore.siteIcon(ctx, r.packageName)
        edit = e
        message = ""
        updateEditPreview(e)
    }

    /** The edit was opened from the app's own menu: after saving, go back to it (package, page). */
    var returnTo by mutableStateOf<Pair<String, String?>?>(null)
        private set

    /** "Manage in Wrappli" in an app's menu. @return false if the app is not known here. */
    fun startEditFromApp(pkg: String, url: String?): Boolean {
        val r = AppStore.get(ctx, pkg) ?: run { message = ctx.getString(R.string.core_app_not_in_list); return false }
        draft = null
        startEdit(r)
        returnTo = pkg to url
        return true
    }

    fun cancelEdit() { edit = null; returnTo = null }

    /**
     * Starts a copy of [r]: a separate app (own package, so own data, sign-ins and VPN route),
     * opened in the edit form before it is created. Package: same base, next free `.c<n>`.
     */
    fun startCopy(r: AppRecord) {
        val base = r.packageName.replace(Regex("""\.c\d+$"""), "")
        val taken = AppStore.all(ctx).map { it.packageName }.toSet()
        val n = (2..99).first { n -> "$base.c$n" !in taken && !isInstalled("$base.c$n") }
        val now = System.currentTimeMillis()
        val copy = r.copy(
            packageName = "$base.c$n",
            label = "${r.label.replace(Regex(""" \d+$"""), "")} $n",
            versionCode = 0,
            overrides = r.overrides + Field.LABEL,
            templateVersion = null,
            createdAt = now,
            updatedAt = now,
        )
        val e = EditState(copy, AppStore.icon(ctx, r.packageName), copiedFrom = r.packageName)
        e.siteIcon = AppStore.siteIcon(ctx, r.packageName)
        e.iconChanged = true
        edit = e
        message = ""
        updateEditPreview(e)
    }

    fun updateEditPreview(e: EditState) {
        val png = e.iconPng
        val bg = CssColor.parse(e.iconBgHex) ?: e.siteBackground
        val maskable = e.iconMaskable
        val shape = e.iconShape
        val k = e.iconScale
        val cut = e.iconCutout
        val tint = CssColor.parse(e.iconTintHex)
        val tintMode = e.iconTintMode
        scope.launch {
            val layers = withContext(Dispatchers.Default) { iconLayers(png, maskable, bg, shape, e.iconBgHex.isNotEmpty(), k, cut, tint, tintMode) }
            e.preview = layers?.let { withContext(Dispatchers.Default) { Icons.preview(it) } }
            e.themed = withContext(Dispatchers.Default) { themedPreview(layers, look = e.minimal.look) }
        }
    }

    /** An image the user picked; any format Android decodes. */
    fun setCustomIcon(e: EditState, uri: Uri) {
        scope.launch {
            val png = withContext(Dispatchers.IO) {
                runCatching { ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } }.getOrNull()?.let(Icons::normalize)
            }
            if (png == null) { message = ctx.getString(R.string.core_image_unreadable); return@launch }
            e.iconPng = png
            e.pickedIcon = png
            e.iconChanged = true
            e.reset = e.reset - Field.ICON
            updateEditPreview(e)
        }
    }

    /**
     * "Find a sharper icon": a larger icon on the site, as a computer or a phone sees it. What is found becomes the
     * user's own choice, so the site's later icons are not offered in its place.
     */
    fun findLargerIcon(e: EditState) {
        if (e.searchingIcon) return
        e.searchingIcon = true
        scope.launch {
            val than = SiteFetcher.iconSide(e.iconPng)
            val pkg = e.record.packageName
            // Wrappli itself, then the app: it is signed in, and its network may reach what Wrappli's does not.
            val found = runCatching { SiteFetcher.largerIcon(ctx, e.startUrl, than, alsoPhone = true) }.onFailure { android.util.Log.w("Wrappli", "larger icon: $it") }.getOrNull()
                ?: if (e.isNewCopy || apps.none { it.record.packageName == pkg && it.installed }) null else coroutineScope {
                    val answer = async(start = CoroutineStart.UNDISPATCHED) { withTimeoutOrNull(60_000L) { LargerIcons.found.first { it.pkg == pkg } } }
                    LargerIcons.ask(ctx, pkg, than, auto = false)
                    answer.await()?.icon
                }
            e.searchingIcon = false
            if (found == null) { message = ctx.getString(R.string.main_larger_icon_none); return@launch }
            e.iconPng = found.png
            e.iconMaskable = found.maskable
            e.iconChanged = true
            e.reset = e.reset - Field.ICON
            message = ctx.getString(R.string.main_larger_icon_found, SiteFetcher.iconSide(found.png))
            updateEditPreview(e)
        }
    }

    /**
     * "Icons from the site", for the icon screen: what Wrappli finds on the site as a phone and as a computer, and the
     * pictures the app itself last saw there (signed in). Asked once per screen.
     */
    fun loadSiteIcons(into: SiteIconChoices, url: String, pkg: String?) {
        if (into.asked) return
        into.asked = true
        into.looking = true
        var all = emptyList<IconRules.Choice>()
        suspend fun add(found: List<IconRules.Choice>) {
            val now = (all + found).distinctBy { java.util.Arrays.hashCode(it.png) }
            all = now
            val shown = withContext(Dispatchers.Default) { IconRules.merged(now) }
            if (all === now) into.list = shown
        }
        scope.launch {
            val found = runCatching {
                SiteFetcher.iconChoices(ctx, url, pkg?.let { withContext(Dispatchers.IO) { AppStore.iconRefs(ctx, it) } }.orEmpty()) { first -> scope.launch { add(first) } }
            }.onFailure { android.util.Log.w("Wrappli", "site icons: $it") }.getOrDefault(emptyList())
            add(found)
            into.looking = false
        }
    }

    /** One of the site's pictures, picked by the user: their own choice, so the site's later icons are not offered instead. */
    fun pickSiteIcon(e: EditState, c: IconRules.Choice) {
        e.iconPng = c.png
        e.iconMaskable = c.maskable
        e.iconChanged = true
        e.reset = e.reset - Field.ICON
        updateEditPreview(e)
    }

    fun pickSiteIcon(d: Draft, c: IconRules.Choice) {
        d.iconPng = c.png
        d.iconUrl = c.url
        d.iconMaskable = c.maskable
        d.sitePicked = c.png
        updateDraftPreview(d)
    }

    /** An icon from [IconSearch]: the user's own, like a picture from the phone. */
    fun pickFoundIcon(e: EditState, png: ByteArray) {
        e.iconPng = png
        e.pickedIcon = png
        e.iconMaskable = false
        e.iconChanged = true
        e.reset = e.reset - Field.ICON
        updateEditPreview(e)
    }

    fun pickFoundIcon(d: Draft, png: ByteArray) {
        d.iconPng = png
        d.pickedIcon = png
        d.iconMaskable = false
        updateDraftPreview(d)
    }

    /** The same search for a new app: Wrappli's own only, since there is no app yet to ask. */
    fun findLargerIcon(d: Draft) {
        if (d.searchingIcon) return
        d.searchingIcon = true
        d.iconNote = null
        scope.launch {
            val than = SiteFetcher.iconSide(d.iconPng)
            val found = runCatching { SiteFetcher.largerIcon(ctx, d.startUrl, than, alsoPhone = true) }.onFailure { android.util.Log.w("Wrappli", "larger icon: $it") }.getOrNull()
            d.searchingIcon = false
            if (found == null) { d.iconNote = ctx.getString(R.string.main_larger_icon_none); return@launch }
            d.iconPng = found.png
            d.iconUrl = found.url
            d.iconMaskable = found.maskable
            d.iconNote = ctx.getString(R.string.main_larger_icon_found, SiteFetcher.iconSide(found.png))
            updateDraftPreview(d)
        }
    }

    // One field back to what the site says. Changing it again later makes it the user's again.
    fun resetLabel(e: EditState) { e.site.label?.let { e.label = it }; e.reset += Field.LABEL }
    fun resetColor(e: EditState) { e.themeHex = e.site.themeColor?.let(CssColor::toHex).orEmpty(); e.reset += Field.COLOR }

    /**
     * Reads the site again from the manager (its name, colors and icon may have changed, or the
     * first read failed). Fields the user set are left alone; the ↺ buttons offer the new values.
     */
    fun readSiteAgain(e: EditState) {
        if (e.fetching) return
        e.fetching = true
        scope.launch {
            try {
                // First the app itself: it is signed in and goes through its own network. The
                // manager reads the site only when the app does not answer.
                // Only when the address is still the app's: a new address is not what it would read.
                if (isInstalled(e.record.packageName) && e.startUrl.trim() == e.record.startUrl) {
                    message = ctx.getString(R.string.core_asking_app)
                    val r = askAppToRead(e.record.packageName)
                    if (r != null) {
                        applySiteRead(e, r.metadata, r.iconPng, r.iconUrl, r.iconMaskable)
                        message = ctx.getString(R.string.core_app_read_site)
                        return@launch
                    }
                }
                message = ctx.getString(R.string.core_reading_site)
                // The address in the form: it may have just been changed.
                val address = UrlInput.normalize(e.startUrl, e.plainHttp)?.toString() ?: e.record.startUrl
                val s = SiteFetcher.fetch(ctx, address, onStep = { st -> message = st.maxMs?.let { ctx.getString(R.string.core_step_up_to, st.text, it / 1000) } ?: st.text })
                if (s.redirectedAway) {
                    // A sign-in page, not the site: the app reads it after you sign in there.
                    e.askApp = true
                    message = ctx.getString(R.string.core_site_signin_page)
                    return@launch
                }
                applySiteRead(e, s.metadata, s.iconPng, s.iconUrl, s.iconMaskable)
                message = ctx.getString(R.string.core_site_read)
            } catch (ex: Exception) {
                message = ctx.getString(R.string.core_site_unreachable)
            } finally {
                e.fetching = false
            }
        }
    }

    /**
     * Asks the app to read its site in the background and waits for its report (at most
     * 25 s); null when it does not answer (an older app, or no network).
     */
    private suspend fun askAppToRead(pkg: String): SiteReports.Report? = coroutineScope {
        val answer = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeoutOrNull(25_000L) { SiteReports.reports.first { it.packageName == pkg } }
        }
        ctx.sendBroadcast(
            Intent(SiteReports.ACTION_READ_SITE)
                .setClassName(pkg, SiteReports.READ_SITE_RECEIVER)
                .addFlags(Intent.FLAG_INCLUDE_STOPPED_PACKAGES),
        )
        answer.await()
    }

    /** Puts what was read into the form; fields the user set are left alone. */
    private fun applySiteRead(e: EditState, m: SiteMetadata, iconPng: ByteArray?, iconUrl: String?, iconMaskable: Boolean) {
        e.site = SiteSnapshot(m.label, iconUrl ?: e.site.iconUrl, m.themeColor, m.backgroundColor)
        e.siteBackground = m.backgroundColor ?: e.siteBackground
        // New kinds of links from the site; the user's own stay as they are.
        val have = e.linkHandlers.map { it.scheme }.toSet()
        e.linkHandlers = (e.linkHandlers + m.linkHandlers.filter { it.scheme !in have }).take(LinkHandler.MAX)
        if (m.hasManifest) { e.siteHosts = m.scopeHosts; m.fileHandlers?.let { e.siteFiles = it } }
        val own = e.record.overrides - e.reset
        if (Field.LABEL !in own) { e.label = m.label; e.reset += Field.LABEL }
        if (Field.COLOR !in own) { e.themeHex = m.themeColor?.let(CssColor::toHex).orEmpty(); e.reset += Field.COLOR }
        iconPng?.let { png ->
            e.siteIcon = png; e.newSiteIcon = png
            if (Field.ICON !in own) { e.iconPng = png; e.iconMaskable = iconMaskable; e.iconChanged = true; e.reset += Field.ICON }
        }
        updateEditPreview(e)
    }
    /** After a save: the form shows [saved] as the app's state, with nothing left to save. */
    private fun settled(e: EditState, saved: AppRecord) {
        e.installing = null
        e.record = saved
        e.label = saved.label
        e.startUrl = saved.startUrl
        e.iconChanged = false
        e.reset = e.reset.filter { it == Field.COLOR }.toSet()
        e.site = saved.site
        e.siteBackground = saved.backgroundColor
        e.newSiteIcon = null
        e.askApp = false
    }

    /** Leaving "App details" without saving: its fields go back to the app as saved. */
    fun discardDetails(e: EditState) {
        val r = e.record
        e.label = r.label
        e.startUrl = r.startUrl
        e.iconPng = AppStore.icon(ctx, r.packageName)
        e.iconChanged = false
        e.iconMaskable = r.iconMaskable
        e.iconBgHex = r.iconBackground?.let(CssColor::toHex).orEmpty()
        e.iconShape = r.iconShape
        e.iconScale = r.iconScale
        e.iconCutout = r.iconCutout
        e.iconTintHex = r.iconTint?.let(CssColor::toHex).orEmpty()
        e.iconTintMode = r.iconTintMode
        e.iconWallpaper = r.iconWallpaper
        e.minimal.take(r)
        e.linkHandlers = r.linkHandlers
        e.plainHttp = r.plainHttp
        e.reset = e.reset.filter { it == Field.COLOR }.toSet()
        e.site = r.site
        e.siteBackground = r.backgroundColor
        e.newSiteIcon = null
        e.askApp = false
        message = ""
        updateEditPreview(e)
    }

    fun resetIconBackground(e: EditState) { e.iconBgHex = ""; updateEditPreview(e) }
    fun resetIcon(e: EditState) {
        e.iconPng = e.siteIcon ?: return
        e.iconChanged = true
        e.reset += Field.ICON
        updateEditPreview(e)
    }

    /** Back to what the site says for name, color and icon. */
    fun useSiteDetails(e: EditState) {
        val site = e.site
        site.label?.let { e.label = it }
        e.themeHex = site.themeColor?.let(CssColor::toHex).orEmpty()
        e.siteIcon?.let { e.iconPng = it; e.iconChanged = true }
        e.iconBgHex = ""
        e.iconScale = 1f
        e.iconCutout = IconCutout.UNSET
        e.iconTintHex = ""
        e.iconTintMode = IconTintMode.FILL
        e.iconShape = IconShape.FULL
        e.iconWallpaper = false
        e.minimal.custom = false
        e.minimal.flat = false
        e.reset = setOf(Field.LABEL, Field.COLOR, Field.ICON)
        updateEditPreview(e)
    }

    fun saveEdit() {
        val e = edit ?: return
        val r = e.record
        val start = UrlInput.normalize(e.startUrl, e.plainHttp) ?: run { message = ctx.getString(R.string.core_enter_address); return }
        val theme = CssColor.parse(e.themeHex)
        val oldStart = Uri.parse(r.startUrl)
        // Keep the scope while the new address stays inside it; otherwise the whole new site.
        val scopeUrl = if (start.host == oldStart.host && start.toString().startsWith(r.scope)) r.scope else UrlInput.siteRoot(start)
        val overrides = (r.overrides - e.reset).toMutableSet().apply {
            if (e.label.trim() != r.label && Field.LABEL !in e.reset) add(Field.LABEL)
            if (start.toString() != r.startUrl) add(Field.START)
            if (theme != r.themeColor && Field.COLOR !in e.reset) add(Field.COLOR)
            if (e.iconChanged && Field.ICON !in e.reset) add(Field.ICON)
            if (e.iconMaskable != r.iconMaskable) add(Field.ICON)
        }
        val record = r.copy(
            label = e.label.trim().ifEmpty { r.label },
            startUrl = start.toString(),
            // Another site: the old one's other addresses are not its own.
            // Another site: the old one's other addresses are not its own. Found by the app meanwhile: kept.
            extraHosts = if (start.host.equals(oldStart.host, true)) (AppStore.get(ctx, r.packageName)?.extraHosts ?: r.extraHosts) else emptyList(),
            linkPatterns = if (start.host.equals(oldStart.host, true)) (AppStore.get(ctx, r.packageName)?.linkPatterns ?: r.linkPatterns).filter { it.host in e.extraHosts } else emptyList(),
            scope = scopeUrl,
            themeColor = theme,
            iconMaskable = e.iconMaskable,
            iconBackground = CssColor.parse(e.iconBgHex),
            iconShape = e.iconShape,
            iconScale = e.iconScale,
            iconCutout = e.iconCutout,
            iconFromFile = when {
                e.pickedIcon != null && e.iconPng === e.pickedIcon -> true
                // Untouched, or a copy with the same picture: as it was.
                !e.iconChanged || e.iconPng.contentEquals(AppStore.icon(ctx, e.copiedFrom ?: r.packageName)) -> r.iconFromFile
                else -> false
            },
            iconTint = CssColor.parse(e.iconTintHex),
            iconTintMode = e.iconTintMode,
            iconWallpaper = e.iconWallpaper,
            iconPlate = e.minimal.plate,
            iconInk = e.minimal.ink,
            iconFlat = e.minimal.flat,
            menuStyle = e.menuStyle,
            desktop = e.desktop,
            plainHttp = e.plainHttp,
            userAgentMode = if (e.userAgentMode == UserAgents.MODE_CUSTOM && e.userAgentCustom.isBlank()) UserAgents.MODE_CHROME else e.userAgentMode,
            blockedPermissions = e.blockedPermissions,
            theme = e.theme,
            darkenSites = e.darkenSites,
            backgroundPlay = e.backgroundPlay,
            pictureInPicture = e.pictureInPicture,
            videoTurn = e.videoTurn,
            screenOrientation = e.screenOrientation,
            fullScreen = e.fullScreen,
            safeBrowsing = e.safeBrowsing,
            keepNavigationBar = e.keepNavigationBar,
            readerAlways = e.readerAlways,
            autoRefresh = e.autoRefresh,
            autoRefreshBackground = e.autoRefreshBackground,
            autoRefreshSaver = e.autoRefreshSaver,
            autoRefreshHidden = e.autoRefreshHidden,
            headerTap = e.headerTap,
            headerPull = e.headerPull,
            menuHidden = e.menuHidden,
            autoRefreshEvery = e.autoRefreshEvery,
            readerLinks = e.readerLinks,
            askDownload = e.askDownload,
            tvLinks = e.tvLinks,
            clearOnOpen = e.clearOnOpen,
            otherSitesBrowser = e.otherSitesBrowser,
            otherSubdomains = e.otherSubdomains,
            linkExceptions = e.linkExceptions,
            incognito = e.incognito,
            passkeys = e.passkeys,
            passwords = e.passwords,
            passwordsAuto = e.passwordsAuto,
            offlineCopy = e.offlineCopy,
            offlineOnly = e.offlineOnly,
            cameraSpace = e.cameraSpace,
            cameraSpaceTall = e.cameraSpaceTall,
            appLock = e.appLock,
            appLockAfter = e.appLockAfter,
            language = e.language,
            userAgentCustom = e.userAgentCustom.trim().takeIf { e.userAgentMode == UserAgents.MODE_CUSTOM && it.isNotEmpty() },
            headerShown = if ("headerShown" in e.touched || r.headerShown != null || e.isNewCopy) e.headerShown else null,
            showAddress = if ("showAddress" in e.touched || r.showAddress != null || e.isNewCopy) e.showAddress else null,
            pullAction = if ("pullAction" in e.touched || r.pullAction != null || e.isNewCopy) e.pullAction else null,
            pullOn = if ("pullOn" in e.touched || r.pullOn != null || e.isNewCopy) e.pullOn else null,
            blockAds = if ("blockAds" in e.touched || r.blockAds != null || e.isNewCopy) e.blockAds else null,
            linkHandlers = e.linkHandlers,
            userHosts = e.userHosts,
            // Another site: the old one's addresses are not its own.
            siteHosts = if (start.host.equals(oldStart.host, true)) e.siteHosts else emptyList(),
            siteFiles = if (start.host.equals(oldStart.host, true)) e.siteFiles else emptyList(),
            openFiles = if (start.host.equals(oldStart.host, true)) e.openFiles else emptyList(),
            versionCode = r.versionCode + 1,
            overrides = overrides,
            site = e.site,
            backgroundColor = e.siteBackground,
            needsMetadata = e.askApp || (e.record.needsMetadata && e.newSiteIcon == null),
            updatedAt = System.currentTimeMillis(),
        )
        val rebuild = needsNewApk(e, record)
        if (rebuild && !ensureInstallPermission { saveEdit() }) return
        // The settings screen stays open (with the install's progress); a new copy is done with it.
        if (e.isNewCopy) edit = null
        // A copy keeps the original's site icon too, for "Reset to site".
        // Notifications turned off for this app: its subscription ends now (the app forgets it on its next start).
        if ("notifications" in record.blockedPermissions) MozillaPush.forgetApp(ctx, record.packageName)
        val siteIcon = e.newSiteIcon ?: e.copiedFrom?.let { AppStore.siteIcon(ctx, it) }
        if (rebuild) {
            // Saved from now on: Back during the install asks about nothing. It counts as unsaved again if the install fails.
            if (!e.isNewCopy) {
                val was = EditState.Unsaved(r, e.iconChanged, e.reset, e.newSiteIcon, e.askApp)
                settled(e, record)
                e.installing = was
            }
            buildAndInstall(record, e.iconPng, siteIconPng = siteIcon)
            return
        }
        // Only settings the app takes from Wrappli: no new APK, no install.
        val saved = record.copy(versionCode = r.versionCode)
        AppStore.save(ctx, saved, siteIconPng = siteIcon)
        sendSettings(record.packageName)
        settled(e, saved)
        message = ctx.getString(R.string.core_saved)
        returnTo?.takeIf { it.first == record.packageName }?.let { (pkg, _) ->
            returnTo = null
            // Back to the app as it was; it makes its screen again with the new settings.
            ctx.packageManager.getLaunchIntentForPackage(pkg)?.let { ctx.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
        refresh()
    }

    /**
     * Whether saving [record] needs the app built and installed again: what Android reads from
     * the APK (name, icon, the host of its "open links" filter, other kinds of links, unencrypted
     * connections), a copy or an app not installed, or an app built from another template (it
     * may not take settings from Wrappli, or take fewer).
     */
    private fun needsNewApk(e: EditState, record: AppRecord): Boolean {
        val r = e.record
        if (e.isNewCopy || installedVersionCode(r.packageName) == 0L) return true
        if (r.templateVersion != AppFactory.templateVersion(ctx) || AppStore.isBehind(ctx, r)) return true
        if (record.label != r.label || record.plainHttp != r.plainHttp || record.linkHandlers != r.linkHandlers || record.fileHandlers != r.fileHandlers || record.filterHosts != r.filterHosts) return true
        if (!Uri.parse(record.startUrl).host.equals(Uri.parse(r.startUrl).host, ignoreCase = true)) return true
        if (record.iconMaskable != r.iconMaskable || record.iconBackground != r.iconBackground || record.iconShape != r.iconShape ||
            record.iconScale != r.iconScale || record.iconCutout != r.iconCutout || record.iconTint != r.iconTint ||
            record.iconTintMode != r.iconTintMode || record.minimalLook != r.minimalLook
        ) return true
        // The launcher icon is drawn from the site's background color when the user chose none.
        if (r.iconBackground == null && record.backgroundColor != r.backgroundColor) return true
        val icon = AppStore.icon(ctx, r.packageName)
        return e.iconPng?.let { icon == null || !it.contentEquals(icon) } ?: (icon != null)
    }

    /**
     * A setting the app takes without a new APK changed in the settings screen: kept, and sent to
     * the app at once. The app's name, address, icon and links wait for "Save" ([saveEdit]).
     */
    fun applyLive(e: EditState) {
        if (e.isNewCopy) return
        val r = e.record
        val theme = CssColor.parse(e.themeHex)
        val overrides = r.overrides.toMutableSet().apply {
            if (Field.COLOR in e.reset) remove(Field.COLOR) else if (theme != r.themeColor) add(Field.COLOR)
        }
        fun <T> kept(key: String, value: T, old: T?): T? = if (key in e.touched || old != null) value else old
        val record = r.copy(
            themeColor = theme,
            overrides = overrides,
            theme = e.theme,
            darkenSites = e.darkenSites,
            backgroundPlay = e.backgroundPlay,
            pictureInPicture = e.pictureInPicture,
            videoTurn = e.videoTurn,
            screenOrientation = e.screenOrientation,
            fullScreen = e.fullScreen,
            safeBrowsing = e.safeBrowsing,
            keepNavigationBar = e.keepNavigationBar,
            readerAlways = e.readerAlways,
            autoRefresh = e.autoRefresh,
            autoRefreshBackground = e.autoRefreshBackground,
            autoRefreshSaver = e.autoRefreshSaver,
            autoRefreshHidden = e.autoRefreshHidden,
            headerTap = e.headerTap,
            headerPull = e.headerPull,
            menuHidden = e.menuHidden,
            autoRefreshEvery = e.autoRefreshEvery,
            readerLinks = e.readerLinks,
            askDownload = e.askDownload,
            tvLinks = e.tvLinks,
            clearOnOpen = e.clearOnOpen,
            otherSitesBrowser = e.otherSitesBrowser,
            otherSubdomains = e.otherSubdomains,
            linkExceptions = e.linkExceptions,
            incognito = e.incognito,
            passkeys = e.passkeys,
            passwords = e.passwords,
            passwordsAuto = e.passwordsAuto,
            offlineCopy = e.offlineCopy,
            offlineOnly = e.offlineOnly,
            cameraSpace = e.cameraSpace,
            cameraSpaceTall = e.cameraSpaceTall,
            appLock = e.appLock,
            appLockAfter = e.appLockAfter,
            language = e.language,
            blockedPermissions = e.blockedPermissions,
            desktop = e.desktop,
            userAgentMode = if (e.userAgentMode == UserAgents.MODE_CUSTOM && e.userAgentCustom.isBlank()) r.userAgentMode else e.userAgentMode,
            userAgentCustom = if (e.userAgentMode == UserAgents.MODE_CUSTOM) e.userAgentCustom.trim().takeIf { it.isNotEmpty() } ?: r.userAgentCustom else null,
            headerShown = kept("headerShown", e.headerShown, r.headerShown),
            showAddress = kept("showAddress", e.showAddress, r.showAddress),
            pullAction = kept("pullAction", e.pullAction, r.pullAction?.takeIf { it != PullAction.NONE } ?: r.pullAction?.let { PullAction.REFRESH }),
            pullOn = kept("pullOn", e.pullOn, r.pullOn ?: r.pullAction?.let { it != PullAction.NONE }),
            blockAds = kept("blockAds", e.blockAds, r.blockAds),
        )
        if (record == r) return
        val saved = record.copy(updatedAt = System.currentTimeMillis())
        AppStore.save(ctx, saved)
        e.record = saved
        // Notifications turned off for this app: its subscription ends now.
        if ("notifications" in saved.blockedPermissions && "notifications" !in r.blockedPermissions) MozillaPush.forgetApp(ctx, saved.packageName)
        sendSettings(saved.packageName)
        refresh()
    }

    /**
     * The default settings of [lines] ([AppDefaults.GROUPS], `ext:<id>`) given to the apps [pkgs] and sent to
     * them. Apps too old for a setting keep the value and take it with their next update. Afterwards the
     * defaults' changes are counted from now.
     */
    fun applyDefaults(lines: Collection<String>, pkgs: Collection<String>, reset: Boolean = false): Int {
        val d = AppDefaults.current(ctx)
        val was = if (reset) null else AppDefaults.base(ctx)
        val settings = lines.filterNot { it.startsWith(AppDefaults.EXT) }
        val ext = lines.filter { it.startsWith(AppDefaults.EXT) }.map { it.removePrefix(AppDefaults.EXT) }
        var n = 0
        for (pkg in pkgs) {
            val r = AppStore.get(ctx, pkg) ?: continue
            val next = AppDefaults.applyTo(r, d, settings, was)
            var touched = false
            if (next != r) {
                AppStore.save(ctx, next.copy(updatedAt = System.currentTimeMillis()))
                if ("notifications" in next.blockedPermissions && "notifications" !in r.blockedPermissions) MozillaPush.forgetApp(ctx, pkg)
                touched = true
            }
            for (id in ext) {
                val on = id in d.extensions
                if (ExtensionStore.isOn(ctx, pkg, id) != on) { runCatching { ExtensionStore.setOn(ctx, pkg, id, on) }; touched = true }
            }
            if (touched) { sendSettings(pkg); n++ }
        }
        AppDefaults.settle(ctx)
        refresh()
        return n
    }

    /** Wrappli's language chosen for every app too: each app's own choice is replaced, and sent to it. */
    fun setLanguageForAll(tag: String) {
        for (r in AppStore.all(ctx)) {
            if (r.language == tag) continue
            AppStore.save(ctx, r.copy(language = tag, updatedAt = System.currentTimeMillis()))
            sendSettings(r.packageName)
        }
        refresh()
    }

    /** Whether [r]'s app (as installed) takes [key] (with [value]) from Wrappli without a new APK. */
    fun takesLive(r: AppRecord, key: String, value: String? = null): Boolean {
        installs // read, so an open settings screen asks again once an install is over
        return !isInstalled(r.packageName) || (!AppStore.isBehind(ctx, r) && SettingVersions.supported(r.notesSeen, key, value))
    }

    /** Counts the installs that are over, well or not. */
    private var installs by mutableIntStateOf(0)

    /**
     * Apps being built again with nothing of theirs changed, as recorded before. The record is written before the
     * app is built: when Android's question is refused, or the install fails, it goes back to what is on the phone
     * (else an app just updated kept saying "Needs an update of the app", 2026-12-25).
     */
    private val before = mutableMapOf<String, AppRecord>()

    private fun rebuildFailed(pkg: String?) {
        edit?.takeIf { it.record.packageName == pkg }?.let { e -> e.installing?.let { was ->
            e.record = was.record
            e.iconChanged = was.iconChanged
            e.reset = was.reset
            e.newSiteIcon = was.newSiteIcon
            e.askApp = was.askApp
            e.installing = null
        } }
        val was = before.remove(pkg ?: return) ?: return
        val now = AppStore.get(ctx, pkg) ?: return
        val back = now.copy(versionCode = was.versionCode, templateVersion = was.templateVersion, notesSeen = was.notesSeen, builtHosts = was.builtHosts)
        AppStore.save(ctx, back)
        edit?.takeIf { it.record.packageName == pkg && !it.isNewCopy }?.record = back
    }

    /** Tells the app its settings changed; it fetches them from [ShellLinkProvider]. */
    private fun sendSettings(pkg: String) {
        runCatching {
            ctx.sendBroadcast(Intent(SiteReports.ACTION_CONFIG).setClassName(pkg, SiteReports.READ_SITE_RECEIVER))
        }
    }

    /** Android's "Open by default" page of the app, where the user lets it open the site's links. */
    fun addToHomeScreen(r: AppRecord) {
        message = if (HomeScreen.request(ctx, r)) {
            ctx.getString(R.string.core_home_shortcut_added)
        } else {
            ctx.getString(R.string.core_home_not_supported)
        }
    }

    val homeScreenSupported: Boolean get() = HomeScreen.supported(ctx)

    fun openLinkSettings(pkg: String) {
        val uri = Uri.parse("package:$pkg")
        val intent = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            Intent(Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS, uri)
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri)
        }
        ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    // ---- existing apps ----

    /** Moves an app on the main screen (while dragging); [saveOrder] keeps it. */
    fun moveApp(from: Int, to: Int) {
        if (from == to || from !in apps.indices || to !in apps.indices) return
        apps = apps.toMutableList().apply { add(to, removeAt(from)) }
    }

    fun saveOrder() = AppOrder.set(ctx, apps.map { it.record.packageName })

    /** [from]: where its card or icon is in [view], so the app grows out of it, as from the home screen. */
    /** The new app's screen is left: back home, where it glows and can be opened from a message. */
    fun leaveCreating() {
        val c = creating ?: return
        creating = null
        if (c.phase == Creating.Phase.READY) {
            newApp = c.packageName
            scrollTo = c.packageName
            snack = Snack(ctx.getString(R.string.add_ready, c.label), c.packageName)
        }
        message = ""
    }

    /** Made here and never opened yet: a dot on its icon until it is. */
    fun isUnopened(pkg: String) = pkg in unopenedApps
    private var unopenedApps by mutableStateOf(ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).getStringSet("unopened", emptySet()).orEmpty())
    private fun unopened(pkg: String, on: Boolean) {
        unopenedApps = if (on) unopenedApps + pkg else unopenedApps - pkg
        ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putStringSet("unopened", unopenedApps).apply()
    }

    fun open(pkg: String, view: android.view.View? = null, from: androidx.compose.ui.geometry.Rect? = null) {
        if (pkg in unopenedApps) unopened(pkg, false)
        if (newApp == pkg) newApp = null
        val options = (if (view != null && from != null) android.app.ActivityOptions.makeScaleUpAnimation(view, from.left.toInt(), from.top.toInt(), from.width.toInt(), from.height.toInt()) else android.app.ActivityOptions.makeBasic())
            // Android's opening screen with the app's icon, as from the home screen (opened by another app it is a plain color).
            .apply { if (android.os.Build.VERSION.SDK_INT >= 33) setSplashScreenStyle(android.window.SplashScreen.SPLASH_SCREEN_STYLE_ICON) }.toBundle()
        // The app itself makes it grow from the middle (Android lets no other app choose how it opens).
        ctx.packageManager.getLaunchIntentForPackage(pkg)?.let { ctx.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("net.wzmn.wrappli.extra.FROM_WRAPPLI", true), options) }
            ?: run { message = ctx.getString(R.string.core_cannot_open, pkg) }
    }

    fun remove(pkg: String) {
        message = ctx.getString(R.string.core_removing)
        Installer.uninstall(ctx, pkg)
    }

    fun forget(pkg: String) {
        scope.launch(Dispatchers.IO) {
            AppStore.delete(ctx, pkg)
            withContext(Dispatchers.Main) { refresh() }
        }
    }

    /** A new version of the file an app was made from: the app is built with it, its data kept; the old one kept to go back to. */
    fun replaceFile(r: AppRecord, uri: Uri) {
        scope.launch {
            val read = withContext(Dispatchers.IO) {
                runCatching {
                    val name = ctx.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                        ?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: r.localFile
                    name to ctx.contentResolver.openInputStream(uri)!!.use { net.wzmn.wrappli.webmanifest.LinkDomains.readAtMost(it, LocalFiles.MAX_BYTES + 1) }
                }.getOrNull()
            }
            val (name, bytes) = read ?: run { message = ctx.getString(R.string.file_unreadable); return@launch }
            if (bytes.size > LocalFiles.MAX_BYTES) { message = ctx.getString(R.string.file_too_big); return@launch }
            AppStore.saveHtml(ctx, r.packageName, bytes, keepPrevious = true, name = name ?: r.localFile ?: "page.html")
            val next = r.copy(localFile = name ?: r.localFile, updatedAt = System.currentTimeMillis())
            AppStore.save(ctx, next)
            reinstall(next)
        }
    }

    /** Back to the file before the last replacement (and again, to undo that). */
    fun previousFile(r: AppRecord) {
        val v = AppStore.swapHtml(ctx, r.packageName, r.localFile) ?: return
        val next = r.copy(localFile = v.currentName, updatedAt = System.currentTimeMillis())
        AppStore.save(ctx, next)
        reinstall(next)
    }

    fun reinstall(r: AppRecord) {
        if (!ensureInstallPermission { reinstall(r) }) return
        buildAndInstall(r.copy(versionCode = r.versionCode + 1, updatedAt = System.currentTimeMillis()), AppStore.icon(ctx, r.packageName))
    }

    /**
     * The update an app asked for from its own menu or pop-up: the site's new details if any are
     * waiting, else a rebuild with the current template. @return false if it could not start.
     */
    fun updateFromApp(pkg: String): Boolean {
        val r = AppStore.get(ctx, pkg) ?: run { lastError = ctx.getString(R.string.core_app_not_in_wrappli); return false }
        if (!ctx.packageManager.canRequestPackageInstalls()) { ensureInstallPermission(); return false }
        val p = AppStore.pending(ctx).firstOrNull { it.packageName == pkg }
        if (p != null) applyPending(PendingRow(p, r, null)) else reinstall(r)
        return true
    }

    /** Rebuilds every outdated app with the current template. */
    fun updateAll() = rebuildAll(outdated, installed = true)

    /** Installs the apps of a restored backup that are not on the phone. */
    fun installMissing() = rebuildAll(missing, installed = false)

    /** "Not now" on the notice: keep the apps listed (each can still be installed from its menu). */
    fun hideMissing() {
        missing.forEach { Backups.setMissingHidden(ctx, it.packageName, true) }
        missing = emptyList()
    }

    /** [installed]: one removed from the phone before its turn is left alone. */
    private fun rebuildAll(list: List<AppRecord>, installed: Boolean) {
        if (busy || list.isEmpty() || !ensureInstallPermission { rebuildAll(list, installed) }) return
        updateQueue.clear()
        updateQueue.addAll(list)
        updateTotal = updateQueue.size
        updating = emptySet()
        asksEveryTime = false
        passedQuietly = false
        quietInstalls = 0
        lostFocus = false
        unseen.clear()
        confirmations.clear()
        onlyInstalled = installed
        continueUpdates()
    }

    /**
     * Most of an update's time is Android's: it compiles each app as it is installed, and does several
     * at once when asked to. Where Android asks the user about every update (before 12), one at a time.
     */
    private fun updateNext() {
        // One at a time at first: where Android asks about each update (a Samsung Fold froze with two at once), the
        // questions come one by one. Several at once only after two went in quickly without a question.
        val most = if (asksEveryTime || !passedQuietly || android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.S) 1 else UPDATES_AT_ONCE
        while (updating.size < most) {
            // As it is now: its settings may have changed while it waited.
            val r = AppStore.get(ctx, (updateQueue.removeFirstOrNull() ?: break).packageName) ?: continue
            if (onlyInstalled && !isInstalled(r.packageName)) continue
            updating = updating + r.packageName
            val n = updateTotal - updateQueue.size
            UpdateService.show(ctx, r.label, n, updateTotal)
            buildAndInstall(
                r.copy(versionCode = r.versionCode + 1, updatedAt = System.currentTimeMillis()),
                AppStore.icon(ctx, r.packageName),
                progress = ctx.getString(R.string.core_progress_of, n, updateTotal),
            )
        }
    }

    /**
     * Android's "Install?" screen of the install in progress. It can end up behind other windows
     * (another share to Wrappli, the home button), and Recents does not list it: without it the
     * install would wait for ever. The home screen offers a button to bring it back.
     */
    private var confirmation by mutableStateOf<Intent?>(null)
    val awaitingConfirmation get() = confirmation != null

    fun showConfirmation() {
        confirmation?.let { runCatching { ctx.startActivity(it) } }
    }

    fun onInstallEvent(e: InstallEvent) {
        if (e !is InstallEvent.NeedsConfirmation && (confirmingPackage == null || confirmingPackage == e.packageName)) {
            confirmation = null
            confirmingPackage = null
        }
        // Wrappli itself ([SelfUpdate]): its own screen tells; when it worked, Android restarts Wrappli.
        if (e is InstallEvent.Failure && e.packageName == ctx.packageName) {
            SelfUpdate.failed(if (e.status == PackageInstaller.STATUS_FAILURE_ABORTED) null else failureReason(e))
            askNext(); return
        }
        if (e is InstallEvent.Success) {
            e.packageName?.let { pkg ->
                before -= pkg
                edit?.takeIf { it.record.packageName == pkg && !it.isNewCopy }?.let { ed -> AppStore.get(ctx, pkg)?.let { ed.record = it } }
            }
        } else if (e is InstallEvent.Failure) rebuildFailed(e.packageName)
        if (e !is InstallEvent.NeedsConfirmation) installs++
        when (e) {
            is InstallEvent.NeedsConfirmation -> {
                asksEveryTime = true
                confirmations.addLast(e.packageName to e.confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                askNext()
            }
            is InstallEvent.Success -> {
                // Quiet means quick too: Play Protect's "App scan recommended" (Samsung) is no question of the installer,
                // it only holds the install until answered; several at once, its windows hid each other and
                // installs were rejected (2026-12-20). An install that took long keeps "Update all" one by one.
                val took = e.packageName?.let { updateStarted.remove(it) }?.let { android.os.SystemClock.elapsedRealtime() - it }
                // The trial (the first apps, one at a time): a window over Wrappli during it, or, for an app whose
                // install began while Wrappli was not in front, a long install, keeps the rest one by one.
                if (updateTotal > 0 && !asksEveryTime && !passedQuietly) {
                    val slow = e.packageName in unseen && (took == null || took > QUIET_INSTALL_MS)
                    if (lostFocus || slow) asksEveryTime = true
                    else if (++quietInstalls >= QUIET_BEFORE_MANY) passedQuietly = true
                }
                e.packageName?.let { unseen.remove(it) }
                ended(e.packageName)
                val pkg = e.packageName
                outdated = outdated.filter { it.packageName != pkg }
                missing = missing.filter { it.packageName != pkg }
                if (pkg != null && !e.uninstalled) AppStore.get(ctx, pkg)?.let { r ->
                    HomeScreen.update(ctx, r)
                    // A small icon: the daily look for a larger one starts now, not when the app is first opened
                    // (it asks the app too, which may reach the site where Wrappli cannot). Not during "Update all".
                    val side = SiteFetcher.iconSide(AppStore.siteIcon(ctx, pkg))
                    if (updateTotal == 0 && side in 1 until SiteFetcher.SMALL_ICON && !r.iconIsUsers) LargerIcons.lookLater(ctx, pkg, r.startUrl, side)
                }
                if (pkg != null && e.uninstalled) HomeScreen.disable(ctx, pkg)
                if (e.uninstalled) {
                    message = ctx.getString(R.string.core_removed)
                } else if (updateTotal > 0) {
                    if (updateQueue.isEmpty() && updating.isEmpty()) { message = ctx.getString(R.string.core_all_done); messageAbout = "" }
                } else if (creating?.packageName == e.packageName) {
                    // Its own screen says it is ready, with Open: no line on the home screen.
                    creating?.phase = Creating.Phase.READY
                    message = ""
                } else {
                    // On the home screen: a short note with Open, and the list goes to it. A settings screen shows the line.
                    if (edit == null && e.packageName != null) {
                        message = ""
                        scrollTo = e.packageName
                        snack = Snack(ctx.getString(R.string.add_ready, AppStore.get(ctx, e.packageName)?.label ?: e.packageName), e.packageName)
                    } else { message = ctx.getString(R.string.core_installed); messageAbout = e.packageName }
                    // The settings screen of that app goes on with what was just installed.
                    edit?.takeIf { it.record.packageName == e.packageName }?.let { ed -> AppStore.get(ctx, ed.record.packageName)?.let { settled(ed, it) } }
                    returnTo?.takeIf { it.first == e.packageName }?.let { (pkg, url) ->
                        returnTo = null
                        AppStore.get(ctx, pkg)?.let { AppLauncher.reopen(ctx, pkg, it.startUrl, url) }
                    }
                }
                refresh()
                continueUpdates()
            }
            is InstallEvent.Failure -> {
                ended(e.packageName)
                e.packageName?.let { updateStarted.remove(it); unseen.remove(it) }
                // A refusal by the user (or by Play Protect's window, closed) comes on some phones as a plain failure
                // whose text says so: "INSTALL_FAILED_ABORTED: User rejected installing unknown source package" (Samsung).
                val cancelled = e.status == PackageInstaller.STATUS_FAILURE_ABORTED || e.message.contains("INSTALL_FAILED_ABORTED")
                val reason = if (cancelled) ctx.getString(R.string.inst_cancelled) else failureReason(e)
                val made = creating?.takeIf { it.packageName == e.packageName }
                if (made != null) {
                    made.phase = Creating.Phase.FAILED; made.error = reason
                } else if (cancelled) {
                    message = ""
                    android.widget.Toast.makeText(ctx, reason, android.widget.Toast.LENGTH_SHORT).show()
                } else {
                    e.packageName?.let { failures[it] = reason }
                    message = reason; messageOnIcon = e.packageName != null; messageAbout = e.packageName; lastError = reason
                }
                refresh(); continueUpdates()
            }
        }
    }

    /** Android's reason in plain words, where it gives one. */
    private fun failureReason(e: InstallEvent.Failure): String = when (e.status) {
        PackageInstaller.STATUS_FAILURE_BLOCKED -> ctx.getString(R.string.inst_blocked)
        PackageInstaller.STATUS_FAILURE_STORAGE -> ctx.getString(R.string.inst_storage)
        PackageInstaller.STATUS_FAILURE_CONFLICT -> ctx.getString(R.string.inst_conflict)
        PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> ctx.getString(R.string.inst_incompatible)
        PackageInstaller.STATUS_FAILURE_INVALID -> ctx.getString(R.string.inst_invalid)
        else -> ctx.getString(R.string.core_failed, e.message)
    }

    private fun continueUpdates() {
        askNext()
        if (updateQueue.isNotEmpty()) updateNext()
        if (updateQueue.isEmpty() && updating.isEmpty() && updateTotal > 0) {
            updateTotal = 0
            busy = false
            UpdateService.stop(ctx)
            if (working === this) { working = null; scope.cancel() }
        }
    }

    /** One install is over, well or not. */
    private fun ended(pkg: String?) {
        updating = if (pkg == null) emptySet() else updating - pkg
        // "Update all" is one job until its last app: between two of them its button stays off, or a
        // second tap starts over (and Android asks about every app it updated less than half a minute ago).
        busy = updating.isNotEmpty() || updateQueue.isNotEmpty()
        if (installing == pkg || pkg == null || updating.isEmpty()) installing = updating.firstOrNull()
    }

    private fun askNext() {
        if (confirmation != null) return
        val (pkg, intent) = confirmations.removeFirstOrNull() ?: return
        confirmingPackage = pkg
        confirmation = intent
        // From the background Android may not show it: the notification says that the rest waits for it.
        if (updateTotal > 0) UpdateService.show(ctx, pkg?.let { AppStore.get(ctx, it)?.label }.orEmpty(), updateTotal - updateQueue.size, updateTotal, waiting = true)
        ctx.startActivity(intent)
    }

    private fun buildAndInstall(record0: AppRecord, iconPng: ByteArray?, siteIconPng: ByteArray? = null, progress: String = "") {
        // Android refuses an older version over a newer one; a record from a backup can be behind.
        val installed = installedVersionCode(record0.packageName)
        val record = record0.copy(
            templateVersion = AppFactory.templateVersion(ctx),
            notesSeen = TemplateNotes.latest,
            builtHosts = record0.filterHosts,
            versionCode = if (record0.versionCode <= installed) installed.toInt() + 1 else record0.versionCode,
        )
        AppStore.get(ctx, record.packageName)?.let { was ->
            val same = was.copy(versionCode = record.versionCode, updatedAt = record.updatedAt, templateVersion = record.templateVersion, notesSeen = record.notesSeen, builtHosts = record.builtHosts) == record
            if (same && installed > 0) before[record.packageName] = was else before -= record.packageName
        }
        lastError = null
        busy = true
        installing = record.packageName
        // "Building … 3/22" belongs to the round, also while it is this app's turn.
        val about = if (progress.isEmpty()) record.packageName else ""
        message = ctx.getString(R.string.core_building, record.label, progress).trim()
        messageOnIcon = true
        messageAbout = about
        failures -= record.packageName
        scope.launch {
            try {
                // The same app may be asked for twice (its own "Update app" during "Update all"): its files are one set.
                buildLocks.getOrPut(record.packageName) { Mutex() }.withLock {
                    val apk = withContext(Dispatchers.IO) {
                        AppStore.save(ctx, record, iconPng, siteIconPng)
                        AppFactory.build(ctx, record, iconPng)
                    }
                    message = ctx.getString(R.string.core_installing, record.label, progress).trim()
                    messageOnIcon = true
                    messageAbout = about
                    creating?.takeIf { it.packageName == record.packageName }?.phase = Creating.Phase.INSTALLING
                    withContext(Dispatchers.IO) { Installer.install(ctx, apk, record.packageName) }
                    // Timed from the request to Android, not from building it (owner, 2026-12-20).
                    if (record.packageName in updating) {
                        updateStarted[record.packageName] = android.os.SystemClock.elapsedRealtime()
                        if (!focused) unseen += record.packageName
                    }
                }
            } catch (e: Exception) {
                rebuildFailed(record.packageName)
                installs++
                ended(record.packageName)
                message = ctx.getString(R.string.core_failed_detail, e.javaClass.simpleName, e.message)
                messageAbout = record.packageName
                lastError = message
                creating?.takeIf { it.packageName == record.packageName }?.let { it.phase = Creating.Phase.FAILED; it.error = message }
                continueUpdates()
            }
            refresh()
        }
    }

    private fun installedVersionCode(pkg: String): Long = try {
        ctx.packageManager.getPackageInfo(pkg, 0).longVersionCode
    } catch (_: PackageManager.NameNotFoundException) {
        0
    }

    // ---- backup ----

    /** Writes a backup to [uri] (a file the user picked). */
    fun backup(uri: Uri, password: CharArray) {
        busy = true
        message = ctx.getString(R.string.core_saving_backup)
        scope.launch {
            message = try {
                withContext(Dispatchers.IO) {
                    val bytes = Backups.create(ctx, password)
                    ctx.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(bytes) }
                    Backups.markDone(ctx)
                }
                ctx.getString(R.string.core_backup_saved)
            } catch (e: Exception) {
                // No empty or half-written file left behind.
                runCatching { android.provider.DocumentsContract.deleteDocument(ctx.contentResolver, uri) }
                ctx.getString(R.string.core_backup_failed, e.message ?: e.javaClass.simpleName)
            } finally {
                password.fill(' ')
                busy = false
            }
            refresh()
        }
    }

    fun restore(uri: Uri, password: CharArray) {
        busy = true
        message = ctx.getString(R.string.core_restoring)
        scope.launch {
            message = try {
                val result = withContext(Dispatchers.IO) {
                    val bytes = ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
                    Backups.restore(ctx, bytes, password)
                }
                when (result) {
                    is Backups.RestoreResult.Restored -> {
                        result.missing.forEach { Backups.setMissingHidden(ctx, it.packageName, false) }
                        Backups.markDone(ctx)
                        ctx.resources.getQuantityString(R.plurals.core_restored_apps, result.count, result.count) +
                            if (result.missing.isNotEmpty()) " " + ctx.resources.getQuantityString(R.plurals.core_restored_missing, result.missing.size, result.missing.size) else ""
                    }
                    is Backups.RestoreResult.KeyConflict ->
                        ctx.getString(R.string.core_restore_key_conflict, result.apps.joinToString())
                }
            } catch (_: net.wzmn.wrappli.apkengine.BackupFile.WrongPassword) {
                ctx.getString(R.string.core_wrong_password)
            } catch (e: net.wzmn.wrappli.apkengine.BackupFile.NotABackup) {
                ctx.getString(R.string.core_not_a_backup)
            } catch (e: Exception) {
                ctx.getString(R.string.core_restore_failed, e.message ?: e.javaClass.simpleName)
            } finally {
                password.fill(' ')
                busy = false
            }
            refresh()
        }
    }

    /**
     * Android's "install unknown apps" permission is being asked for: [then] is what the user was doing, done when they
     * come back with it given. [sent]: they went to Android's settings screen (back without it: the window says so).
     */
    class InstallAsk(val then: () -> Unit) { var sent by mutableStateOf(false) }
    var installAsk by mutableStateOf<InstallAsk?>(null)

    /** "Continue" in the window that explains, before Android's own screen (which says nothing of why). */
    fun openInstallSettings() {
        installAsk?.sent = true
        ctx.startActivity(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    /** Back on screen: with the permission given, what was asked goes on by itself. */
    fun installPermissionBack() {
        val a = installAsk ?: return
        if (a.sent && ctx.packageManager.canRequestPackageInstalls()) { installAsk = null; a.then() }
    }

    fun cancelInstallAsk() { installAsk = null }

    /** [then]: explain first, and go on once given (see [InstallAsk]); null: straight to Android's screen. */
    private fun ensureInstallPermission(then: (() -> Unit)? = null): Boolean {
        if (ctx.packageManager.canRequestPackageInstalls()) return true
        if (then != null) { installAsk = InstallAsk(then); return false }
        message = ctx.getString(R.string.core_allow_install)
        lastError = message
        ctx.startActivity(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        return false
    }
}

/** A new app on its way: the site was read, its icon made, then it is installed ([ManagerController.creating]). */
class Creating(val packageName: String, val label: String, val icon: Bitmap?) {
    enum class Phase { BUILDING, INSTALLING, READY, FAILED }
    var phase by mutableStateOf(Phase.BUILDING)
    var error by mutableStateOf<String?>(null)
}
