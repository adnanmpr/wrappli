package net.wzmn.wrappli.shell

import android.app.AlertDialog
import android.app.PendingIntent
import android.app.Activity
import net.wzmn.wrappli.webmanifest.LinkHandler
import net.wzmn.wrappli.webmanifest.PlainHttp
import android.app.assist.AssistContent
import android.content.ClipData
import android.content.ClipboardManager
import android.widget.Toast
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.WindowInsets
import android.os.Message
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.ServiceWorkerClient
import android.webkit.ServiceWorkerController
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher

open class MainActivity : Activity(), PageFeatures {
    /** This screen is a new window of the site ([WindowActivity]), not the app's main screen. */
    private val isWindow get() = this is WindowActivity


    companion object {
        /** Wrappli opened this app from its list. */
        const val EXTRA_FROM_WRAPPLI = "net.wzmn.wrappli.extra.FROM_WRAPPLI"
        /** The remote's arrows, and the edge each leads to. */
        private val EDGES = mapOf("u" to MenuTab.Edge.TOP, "d" to MenuTab.Edge.BOTTOM, "l" to MenuTab.Edge.LEFT, "r" to MenuTab.Edge.RIGHT)
        private const val ACTION_COPY = "net.wzmn.wrappli.action.COPY_LINK"
        /** Where Wrappli is published (its releases; Obtainium installs from there). */
        private const val WRAPPLI_PAGE = "https://github.com/arikw/wrappli"
        private const val ACTION_SHARE = "net.wzmn.wrappli.action.SHARE_PAGE"
        private const val ACTION_BROWSER = "net.wzmn.wrappli.action.OPEN_IN_BROWSER"
        private const val CLOSE_SCHEME = "wrappli-close"
        private const val KEY_PULL_TO_REFRESH = "pullToRefresh"
        private const val KEY_HEADER = "headerShown"
        private const val REQUEST_FILES = 41
        private const val REQUEST_READER = 42
        private const val REQUEST_SIGN_IN = 43
        private const val KEY_SIGN_IN = "signInUrl"
        /** A sign-in the site starts by itself this soon after the last one ended goes on here: no endless trips. */
        private const val SIGN_IN_AGAIN_MS = 15_000L
        private const val ACTION_MANAGE = "net.wzmn.wrappli.action.MANAGE"
        private const val EXTRA_PACKAGE = "net.wzmn.wrappli.extra.PACKAGE"
        private const val EXTRA_URL = "net.wzmn.wrappli.extra.URL"
        /** The address a [WindowActivity] opens. */
        const val EXTRA_WINDOW_URL = "net.wzmn.wrappli.extra.WINDOW_URL"
    }

    private lateinit var config: ShellConfig
    private var siteDataSeen = SiteDataProvider.changes.get()
    private lateinit var web: ShellWebView
    private lateinit var refresh: PageRefreshLayout
    /** Thin line at the top of the page while it loads. */
    private val loading by lazy {
        android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progressTintList = android.content.res.ColorStateList.valueOf(appColor)
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(0)
            visibility = android.view.View.GONE
        }
    }
    private lateinit var reporter: MetadataReporter
    private lateinit var otherAddresses: OtherAddresses
    private lateinit var appHosts: AppHosts
    private lateinit var actions: SiteActions
    private lateinit var popups: PopupHost
    private lateinit var updates: AppUpdates
    private lateinit var link: ManagerLink
    private lateinit var otherApps: OtherApps
    private lateinit var files: FileLaunch
    private var header: HeaderBar? = null
    /** The floating menu button, shown while the header bar is hidden. */
    private var tab: MenuTab? = null
    /** On a TV: the pointer the remote moves ([TvRemote]). */
    private var tv: TvRemote? = null
    private lateinit var autoReader: AutoReader
    private lateinit var autoRefresh: AutoRefresh
    /** On a TV: when Back was last pressed with nowhere left to go back to. */
    private var backToLeave = 0L
    private var headerShown = true
    /** The header bar is on screen (also with the system bars hidden: the menu and the bars are separate choices). */
    private val showHeader get() = headerShown
    /** No bar and no button: a quick two-finger tap brings the header bar over the page ([TwoFingerTap]). */
    private val tapMode get() = (config.headerTap || config.headerPull || config.menuHidden) && !headerShown
    /** The ways the hidden bar comes (two-finger tap, pull down), as when the screen was made. */
    private var overlayWays = 0
    private val ways get() = (if (config.headerTap) 1 else 0) or (if (config.headerPull) 2 else 0)
    /** The header bar was placed over the page (tap mode) when the screen was made; a change of mode makes the screen again. */
    private var overlayHeader = false
    private var twoTap: TwoFingerTap? = null
    /** The header bar is over the page now. */
    private var headerOut = false
    /** What the page plays now (audible), for the "now playing" card and the floating window. */
    private var media: MediaWatch.State? = null
    private val mediaWatch = MediaWatch({ at, inPage -> if (floats && (inPage || fullscreen.isOn)) floating?.show(at) }, { w, h -> fullscreen.onSize(w, h) }) { s -> onMedia(s) }
    private val downloads by lazy { Downloads(this) { config.askDownload } }
    private val sitePermissions by lazy { SitePermissions(this, config) }
    private val problems by lazy { ConnectionProblems(this, config, ::openExternally, ::openManager) }
    /** A plain-http address being tried as https; a failure there means the site has no https. */
    private var upgradedFrom: Uri? = null
    /** Our own screen in place of the engine's error pages. */
    private lateinit var errors: ErrorScreen
    private val offline = Offline(this) { config }
    /** Host of the page loading or shown: certificate questions are asked only for it. */
    @Volatile private var pageHost: String? = null
    /** The host of the page being opened (a certificate error comes before it starts). */
    @Volatile private var requestedHost: String? = null
    /** Reader view was opened from the pop-up: a link in the article opens there. */
    private var readerInPopup = false
    private lateinit var find: FindInPage
    private lateinit var cameraStrip: CameraStrip
    private var blankPage: BlankPage? = null
    private val findOpen: Boolean get() = ::find.isInitialized && find.isOpen
    /** The page waiting for files the user is picking (`<input type=file>`). */
    private var fileCallback: android.webkit.ValueCallback<Array<Uri>>? = null
    private val fullscreen: Fullscreen by lazy { Fullscreen(this, { config.fullScreen }, { config.keepNavigationBar }, { config.backgroundPlay }, { config.videoTurn }, { popups.webView ?: web }) {
        updateBackCallback(); updatePip(); updateMenuTab()
        fullscreen.shown?.let { floating?.watch(it) }
        // Full screen began or ended inside the floating window: it shows the other view from now on.
        if (floats) { floating?.show(if (fullscreen.isOn) null else media?.place); mediaWatch.float(mediaWatch.playingView ?: web, true) }
    } }
    private var scrollWatch: ScrollWatch? = null
    private val loginWatch = LoginWatch(this)

    // Android 13+ back handling. Registered only while the WebView has history, so that when it
    // has none the system handles back (closing the app, with the predictive-back animation).
    private var backCallback: OnBackInvokedCallback? = null

    override fun attachBaseContext(base: android.content.Context) = super.attachBaseContext(Appearance.wrap(AppLanguage.wrap(base)))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppLock.install(application)
        AppFront.install(application)
        config = ShellConfig.load(this)
        // A new language from Wrappli: Android makes the screen again in it (Android 13+).
        AppLanguage.apply(this, config)
        Appearance.applyTheme(this, config)
        ScreenTurn.apply(this, config)
        title = config.name
        actions = SiteActions(applicationContext)
        // Long-press actions of earlier versions (copy, share, open in browser); only the site's own stay.
        getSystemService(android.content.pm.ShortcutManager::class.java)
            ?.removeDynamicShortcuts(listOf(ACTION_COPY, ACTION_SHARE, ACTION_BROWSER))
        link = ManagerLink(applicationContext, config)
        otherApps = OtherApps(this, link)
        files = FileLaunch(this, config)
        // Before the first page: the user scripts added in Wrappli (fetched only when they changed).
        UserScriptRunner.sync(applicationContext, config, link)
        Extensions.sync(applicationContext, config, link)
        // A report that changed something means the manager now has an update to offer.
        reporter = MetadataReporter(applicationContext, config, actions, link, { applyOrientation() }) { updates.check() }
        otherAddresses = OtherAddresses(applicationContext, config, link)
        appHosts = AppHosts(applicationContext) { config }
        config.backgroundColor?.let { window.decorView.setBackgroundColor(it) }

        PageMenu.localFile = config.localFile
        PageMenu.secrets = config.passkeys || config.passwords
        web = ShellWebView(this).apply { keepVisible = config.backgroundPlay }
        val prefs = getSharedPreferences("wrappli", MODE_PRIVATE)
        refresh = PageRefreshLayout(this, web).apply {
            setOnRefreshListener {
                if (pullAction() == ShellConfig.PULL_READER) { isRefreshing = false; onPageMenu(R.string.reader_view) } else web.reload()
            }
            // The arrow in the app's color, readable on the circle (light gray).
            setColorSchemeColors(LineColor.readable(appColor, 0xfffafafa.toInt()))
            isEnabled = pullAction() != ShellConfig.PULL_NONE
        }
        // "Show address" moved to the settings screen; it stays in the menu only when Wrappli is
        // not there to open it.
        val localToggles = !link.isGenuine()
        val root = FrameLayout(this)
        // Header (optional) above the page; pop-ups and the floating button go on top in root.
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        // The header bar or, while it is hidden, the floating menu button: chosen in the app's own
        // menu and kept per app. The manager's setting is only where a new app starts.
        val barColor = config.themeColor ?: config.backgroundColor
        headerShown = config.headerShown ?: prefs.getBoolean(KEY_HEADER, config.menuStyle == ShellConfig.MENU_HEADER)
        // Quick on/off in the menu: they take effect here at once and are kept in Wrappli, like
        // the same switches in the settings screen.
        // Named after what pulling down does: "Pull to refresh" or "Pull for reader view".
        val pullToggle = {
            val reader = (config.pullKind ?: pullAction()) == ShellConfig.PULL_READER
            HeaderBar.Toggle(if (reader) PageMenu.PULL_TO_READER else PageMenu.PULL_TO_REFRESH, { refresh.isEnabled }) { on ->
                refresh.isEnabled = on
                prefs.edit().putBoolean(KEY_PULL_TO_REFRESH, on).apply()
                keepInWrappli("pullOn", on)
            }
        }
        val headerToggle = HeaderBar.Toggle(PageMenu.HEADER_BAR, { headerShown }) { on -> setHeaderShown(on); keepInWrappli("headerShown", on) }
        // Full screen: kept in Wrappli, which only it can do (an app without Wrappli has no such setting).
        val fullToggle = HeaderBar.Toggle(PageMenu.FULL_SCREEN, { config.fullScreen }) { on ->
            keepInWrappli("fullScreen", on) { applyScreen() }
        }
        // Checked here but off in Wrappli: greyed, so the check mark is not mistaken for working.
        // While off in Wrappli any tap explains and leads to its ad blocking screen (lists chosen there).
        val adsToggle = HeaderBar.Toggle(PageMenu.BLOCK_ADS, { AdBlocker.wanted }, { AdBlocker.wanted && !AdBlocker.available }) { on ->
            if (!AdBlocker.available) { adBlockingOff(); return@Toggle }
            AdBlocker.setSiteOn(this, on)
            AdBlocker.install(web)
            web.reload()
            keepInWrappli("blockAds", on)
        }
        // Desktop site: Wrappli keeps it (the app has no say of its own); the page loads again as
        // the new kind of browser. Only with Wrappli there to keep it.
        val desktopToggle = HeaderBar.Toggle(PageMenu.DESKTOP, { config.desktop }) { on ->
            keepInWrappli("desktop", on) {
                listOfNotNull(web, popups.webView).forEach { applyDesktop(it); it.reload() }
            }
        }
        val refreshToggle = HeaderBar.Toggle(PageMenu.AUTO_REFRESH, { autoRefresh.isOn }) { on -> autoRefresh.setOn(on) }
        val remoteToggle = HeaderBar.Toggle(PageMenu.TV_LINKS, { tv?.links == true }) { on -> tv?.links = on; keepInWrappli("tvLinks", on) }
        val toggles = { listOfNotNull(remoteToggle.takeIf { tv != null }, refreshToggle.takeIf { config.autoRefresh }, headerToggle, fullToggle.takeIf { !localToggles }, pullToggle(), adsToggle.takeIf { AdBlocker.available || !localToggles }, desktopToggle.takeIf { !localToggles && !config.localFile }) }
        // The site's main color, else its background color, so the bar matches the page.
        val h = HeaderBar(this, config.name, barColor, ::onPageMenu, toggles, config.showAddress, addressInMenu = localToggles,
            lead = ::menuLead)
        h.topItems = ::topItems
        overlayHeader = tapMode
        if (!overlayHeader) column.addView(h.view, LinearLayout.LayoutParams(MATCH_PARENT, (64 * resources.displayMetrics.density).toInt()))
        header = h
        h.canGoForward = { (popups.webView ?: web).canGoForward() }
        h.quick = ::quickShare
        // The page inside Android's pull-to-refresh, with the loading line over its top edge.
        val pageBox = FrameLayout(this)
        refresh.addView(web, android.view.ViewGroup.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        pageBox.addView(refresh, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        pageBox.addView(loading, FrameLayout.LayoutParams(MATCH_PARENT, (4 * resources.displayMetrics.density).toInt(), android.view.Gravity.TOP))
        // Over everything else in the page's box (the opening cover, the header bar over the page): it was hidden under them.
        loading.elevation = 12 * resources.displayMetrics.density
        autoRefresh = AutoRefresh(this, web, { config }, busy = { fullscreen.isOn || findOpen || popups.isOpen || errors.isShown }, beforeReload = { autoReader.onReload() })
        AutoRefresh.schedule(this, config)
        autoReader = AutoReader(this, pageBox, web, { config.readerAlways }, { config.readerLinks }, REQUEST_READER)
        errors = ErrorScreen(this, pageBox, retry = { web.reload() },
            home = { web.loadUrl(config.startUrl.toString()) },
            isStart = { it.host.equals(config.startUrl.host, true) && it.path.orEmpty().trimEnd('/') == config.startUrl.path.orEmpty().trimEnd('/') },
            titleChanged = { header?.setPageTitle(it) },
            loadOnline = { offline.loadOnline(web) },
            offlineOnly = { config.offlineOnly })
        offline.box = pageBox
        // Under the floating menu button: a page that does not come can still be left for another, or for the settings.
        // Only when the app opens: a screen made again (settings changed in Wrappli, the language) keeps its page, and
        // covered it in the site's color until the page drew again.
        if (savedInstanceState == null) {
            cover = LoadingCover(this, web, config, withIcon = !isWindow, appColor) { errors.isShown || popups.isOpen || findOpen }
            pageBox.addView(cover, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        }
        // Opened from Wrappli's list: Android lets only the home screen choose how another app opens, but an app may choose
        // for itself. It grows from the middle, as from the home screen.
        if (savedInstanceState == null && intent?.getBooleanExtra(EXTRA_FROM_WRAPPLI, false) == true) {
            @Suppress("DEPRECATION")
            if (Build.VERSION.SDK_INT >= 34) overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, R.anim.open_from_wrappli, R.anim.stay)
            else overridePendingTransition(R.anim.open_from_wrappli, R.anim.stay)
        }
        // Android's opening screen, when it showed one (its choice): its icon goes on in the cover, as it was drawn.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) splashScreen.setOnExitAnimationListener(::takeSplash)
        val t = MenuTab(this, barColor, prefs) { anchor ->
            val toggles = toggles()
            val rows = PageMenu.rows(menuLead(), toggles.map { it.item })
            PageMenuPopup(this).show(anchor, rows, isOn = { item -> toggles.firstOrNull { it.item === item }?.isOn?.invoke() == true },
                dimmed = { item -> toggles.firstOrNull { it.item === item }?.dimmed?.invoke() == true },
                alignEnd = tab?.edge == MenuTab.Edge.RIGHT, top = topItems(), enabled = ::menuEnabled, quick = ::quickShare) { item ->
                val toggle = toggles.firstOrNull { it.item === item }
                if (toggle != null) toggle.set(!toggle.isOn()) else onPageMenu(item.label)
            }
        }
        // Top-left, also in right-to-left languages: the button is placed by offsets from the left
        // (in Hebrew it started at the right edge and was pushed off the screen).
        pageBox.addView(t.view, FrameLayout.LayoutParams(t.size, t.size, android.view.Gravity.TOP or android.view.Gravity.LEFT))
        tab = t
        scrollWatch = ScrollWatch { up -> t.onScroll(up); cameraStrip.sampleSoon() }
        h.view.visibility = if (showHeader) android.view.View.VISIBLE else android.view.View.GONE
        t.setActive(!showHeader && !overlayHeader)
        if (overlayHeader) {
            // Over the page, not above it: it comes and goes without moving the page.
            h.view.elevation = 8 * resources.displayMetrics.density
            pageBox.addView(h.view, FrameLayout.LayoutParams(MATCH_PARENT, (64 * resources.displayMetrics.density).toInt(), android.view.Gravity.TOP))
            overlayWays = ways
            if (config.headerTap) twoTap = TwoFingerTap(TwoFingerTap.slopOf(this), ::passTouch) { showOverlayHeader() }
            if (config.headerPull) {
                refresh.headerPull = HeaderPull()
                // The refresh comes only after the bar is all out: its circle starts from under the bar, not behind it.
                val d = resources.displayMetrics.density
                refresh.setProgressViewOffset(false, ((64 - 40) * d).toInt(), ((64 + 64) * d).toInt())
            }
            // Once for each way: nothing on the screen says how to reach the menu.
            val (told, hint) = when {
                config.headerPull -> "toldHeaderPull" to R.string.header_pull_hint
                config.headerTap -> "toldHeaderTap" to R.string.header_tap_hint
                else -> "toldHeaderNone" to R.string.header_none_hint
            }
            if (!prefs.getBoolean(told, false)) {
                prefs.edit().putBoolean(told, true).apply()
                Toast.makeText(this, hint, Toast.LENGTH_LONG).show()
            }
        }
        column.addView(pageBox, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        root.addView(column, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        root.setOnApplyWindowInsetsListener { v, insets -> applyInsets(v, insets) }
        // The system bars are transparent (edge-to-edge); the padding area behind them shows the theme color.
        config.themeColor?.let { color ->
            root.setBackgroundColor(color or 0xff000000.toInt())
            setLightBars(isLight(color))
        }
        // The strip kept clear of the camera: black, the app's color or the page's.
        cameraStrip = CameraStrip(this, root, config, barColor ?: MenuTab.DEFAULT_COLOR).also { it.start() }
        setContentView(root)
        // Only on a return: while the app opens, the cover is over the page.
        blankPage = BlankPage(this, root, web) { !started || fullscreen.isOn || popups.isOpen || errors.isShown || isInPictureInPictureMode || AppLock.isCovered(this) }
        floating = FloatingVideo(this, root, { mediaWatch.playingView?.takeIf { it === popups.webView } ?: web }) { fullscreen.shown }
        useCutout()
        // Always, also when not full screen: after full screen was turned off in Wrappli the screen
        // is made again, and Android keeps the bars hidden for the new one unless told otherwise.
        fullscreen.setBars(visible = !config.fullScreen, keepNavigation = config.keepNavigationBar)
        find = FindInPage(this, root, ::updateBackCallback)
        if (TvRemote.isTv(this)) tv = TvRemote(this, { popups.webView ?: web }, ::openMenu, passKeys = { fullscreen.isOn }, covered = { findOpen || errors.isShown },
            floating = { tab?.view?.takeIf { it.visibility == android.view.View.VISIBLE } },
            toFloating = { dir ->
                val t = tab?.takeIf { it.view.visibility == android.view.View.VISIBLE && it.edge == EDGES[dir] }
                t?.reveal()
                t != null && tv?.goTo(t.view) == true
            },
            startWithLinks = config.tvLinks,
        ).also {
            // Once: without the header bar nothing on the screen says how to reach the menu.
            if (!showHeader && !prefs.getBoolean("toldHoldBack", false)) {
                prefs.edit().putBoolean("toldHoldBack", true).apply()
                Toast.makeText(this, R.string.tv_hold_back, Toast.LENGTH_LONG).show()
            }
        }

        updates = AppUpdates(this, config, link, { on -> header?.setUpdateAvailable(on); tab?.setUpdateAvailable(on) }, ::currentUrl, { reloadConfig() })
        popups = PopupHost(this, root, config.themeColor, this, ::openExternally, {
                // The pop-up that played closed: its sound ended with it.
                if (mediaWatch.playingView.let { it != null && it !== web && it !== popups.webView }) mediaWatch.onPageStarted(media)
                updateBackCallback(); updatePip(); Extensions.inFront(popups.webView ?: web); Passwords.inFront(this, popups.webView ?: web)
            },
            openAsScreen = ::openWindowScreen,
            httpAllowed = { problems.httpAllowed(it) },
            httpOnly = { problems.httpOnly(null, it) },
            sslError = { v, h, e, host -> problems.onSslError(v, h, e, host) },
            pullToRefresh = { pullAction() == ShellConfig.PULL_REFRESH },
            onNavigated = { v, url -> noteKind(v); if (findOpen) find.onNavigated(v, url) },
            otherApp = { u, from, stay, left, cancel -> !staysHere(u) && !isOwnSignIn(u) && otherApps.handle(u, from, stay, left, cancel, toBrowser = config.otherSitesBrowser || linkLeaves(u) == true, ownDomain = linkLeaves(u) == true) },
            showMenu = { anchor ->
                // The same menu as the main page, without the switches that change the main screen (header bar, address, pull…).
                PageMenuPopup(this).show(anchor, PageMenu.rows(menuLead()), isOn = { false }, alignEnd = true, top = topItems(), enabled = ::menuEnabled, overAnchor = true, quick = ::quickShare) { onPageMenu(it.label) }
            })
        // Requests made by the site's service worker do not pass through the WebViewClient: the
        // home-network filter, and the app's part of push notifications (WebPush).
        WebPush.installServiceWorkerClient(this, config)
        configureWebView()
        AdBlocker.changed = { if (!isFinishing && !isDestroyed) AdBlocker.recheck(this, config, link) { AdBlocker.install(web); web.reload() } }
        AdBlocker.start(this, config, link) {
            AdBlocker.install(web)
            popups.webView?.let(AdBlocker::install)
        }

        // Incognito: a new run starts with nothing the sites kept.
        if (savedInstanceState == null && !isWindow && config.incognito) Incognito.wipe(web)
        signInAsked = savedInstanceState?.getString(KEY_SIGN_IN)?.let(Uri::parse)
        if (this is SignInActivity) {
            // Open to other apps: only for one made by the same Wrappli, and only at this app's own site.
            val url = intent.getStringExtra(SignIn.EXTRA_URL)?.let(Uri::parse)
            val back = url?.let(SignIn::returnAddress)
            if (url == null || back == null || !leavesForOwn(url) || !SignIn.isSibling(this, callingPackage)) {
                setResult(SignIn.RESULT_REFUSED)
                finish()
                return
            }
            signInReturn = back
            // Only once an app lock is open (onResume): a site already signed in answers by itself, at once.
            signInStart = { if (savedInstanceState == null || !KeptPage.restore(web, savedInstanceState)) web.loadUrl(url.toString()) }
            return
        }
        AfterUpdate.opened(web, isWindow)
        if (isWindow) {
            val url = intent.getStringExtra(EXTRA_WINDOW_URL)?.takeIf { it.startsWith("https://") }
            if (if (savedInstanceState == null) !AfterUpdate.restoreWindow(web, intent.getIntExtra(AfterUpdate.EXTRA_INDEX, 0)) else !KeptPage.restore(web, savedInstanceState)) {
                if (url != null) web.loadUrl(url) else finish()
            }
            return
        }
        Thread { SiteActions.ensureManageShortcut(this) }.start()
        // Notifications turned off for this app in Wrappli: no subscription stays behind.
        if (!config.permissionAllowed("notifications")) WebPush.unsubscribeAll(this)
        WebPush.openWindow = ::openFromServiceWorker
        if (savedInstanceState == null) clearNotifications(intent)
        val opened = linkFrom(intent) ?: notificationClick(intent)
        // The icon's "Settings" shortcut: the same settings screen as the menu's (Wrappli's own form if that is not available).
        if (savedInstanceState == null && intent?.action == SiteActions.ACTION_MANAGE_SELF) updates.openSettings(::openManager)
        if (savedInstanceState == null && intent?.action == Extensions.ACTION_SETTINGS) intent.getStringExtra(Extensions.EXTRA_EXTENSION)?.let { Extensions.openSettings(this, it) }
        if (AfterUpdate.restore(web, intent, again = savedInstanceState != null)) {
            // The page from before the update, with its history, and the windows that were over it.
            if (savedInstanceState == null) for ((i, u) in AfterUpdate.windows()) startActivity(Intent(this, WindowActivity::class.java).putExtra(EXTRA_WINDOW_URL, u).putExtra(AfterUpdate.EXTRA_INDEX, i))
        } else if (savedInstanceState == null && files.takes(intent)) {
            files.open(intent) { web.loadUrl(it.toString()) }
        } else if (savedInstanceState == null && handleShare(intent)) {
            // Loaded by handleShare.
        } else if (savedInstanceState != null && KeptPage.restore(web, savedInstanceState)) {
            // Made again: the page as it was, not the link it once began with.
        } else if (opened != null && otherAddresses.isOther(opened)) {
            otherAddresses.open(opened) { web.loadUrl(it.toString()) }
        } else if (opened != null) {
            web.loadUrl(opened.toString())
        } else {
            web.loadUrl(config.startUrl.toString())
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        clearNotifications(intent)
        if (intent.action == SiteActions.ACTION_MANAGE_SELF) { updates.openSettings(::openManager); return }
        if (intent.action == Extensions.ACTION_SETTINGS) {
            // It may have been turned on just now, while this screen was open.
            Extensions.sync(applicationContext, ShellConfig.load(this), link)
            intent.getStringExtra(Extensions.EXTRA_EXTENSION)?.let { Extensions.openSettings(this, it) }
            return
        }
        if (files.takes(intent)) { popups.close(); files.open(intent) { openIncoming(it) }; return }
        if (handleShare(intent)) return
        if (intent.action == WebPush.ACTION_NOTIFICATION_CLICK) {
            val target = notificationClick(intent)
            if (target != null) { popups.close(); web.loadUrl(target.toString()) }
            else web.url?.let { url -> if (config.inScope(Uri.parse(url))) dispatchPendingClick() }
            return
        }
        linkFrom(intent)?.let {
            popups.close()
            if (otherAddresses.isOther(it)) otherAddresses.open(it) { u -> openIncoming(u) } else openIncoming(it)
        }
    }

    /** Address of what the user is looking at: the pop-up window if one is open, else the page. */
    private fun currentUrl(): String? = popups.currentUrl ?: web.url

    /** @return true if [action] was one of the page menu's actions. */
    private fun handlePageAction(action: String?): Boolean {
        if (action !in listOf(ACTION_COPY, ACTION_SHARE, ACTION_BROWSER)) return false
        val url = currentUrl()?.takeIf { it.startsWith("https://") } ?: run {
            Toast.makeText(this, R.string.no_page, Toast.LENGTH_SHORT).show()
            return true
        }
        when (action) {
            ACTION_COPY -> {
                // Plain text: a "raw URI" clip pastes as nothing in many text fields.
                getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(title, url))
                // Android 13+ shows its own confirmation.
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) Toast.makeText(this, R.string.link_copied, Toast.LENGTH_SHORT).show()
            }
            ACTION_SHARE -> {
                // Android tells ShareChosen which app was picked: the menu's quick button.
                val told = PendingIntent.getBroadcast(this, 0, Intent(this, ShareChosen::class.java), PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                startActivity(Intent.createChooser(shareIntent(url), null, told.intentSender))
            }
            ACTION_BROWSER -> openExternally(Uri.parse(url))
        }
        return true
    }

    private fun shareIntent(url: String) = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, url)

    /** The Share row's quick button: the app the page was last shared to, if it is still there. */
    private fun quickShare(item: PageMenu.Item): PageMenu.Quick? {
        if (item !== PageMenu.SHARE) return null
        val c = getSharedPreferences("wrappli", MODE_PRIVATE).getString(ShareChosen.KEY, null)?.let(android.content.ComponentName::unflattenFromString) ?: return null
        return try {
            val info = packageManager.getActivityInfo(c, 0)
            PageMenu.Quick(info.loadIcon(packageManager), getString(R.string.share_to, info.loadLabel(packageManager))) {
                val url = currentUrl()?.takeIf { it.startsWith("https://") }
                if (url == null) Toast.makeText(this, R.string.no_page, Toast.LENGTH_SHORT).show()
                else try { startActivity(shareIntent(url).setComponent(c)) } catch (_: Exception) { handlePageAction(ACTION_SHARE) }
            }
        } catch (_: Exception) {
            null
        }
    }

    /** Lets the system (e.g. the recents screen) offer the current page's link. */
    override fun onProvideAssistContent(outContent: AssistContent) {
        super.onProvideAssistContent(outContent)
        currentUrl()?.takeIf { it.startsWith("https://") }?.let { outContent.webUri = Uri.parse(it) }
    }

    /**
     * Something shared to the app (its ShareTarget alias, on when the site has a share_target):
     * open the site's share address, as GET or as a form POST. Files are not passed yet.
     */
    private fun handleShare(intent: Intent?): Boolean {
        if (intent?.action != Intent.ACTION_SEND) return false
        val target = actions.shareTarget() ?: return false
        val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT)
        val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
        popups.close()
        fun share() {
            // A POST goes as a url-encoded body even when the site asks for multipart (the only
            // kind WebView's postUrl sends): request.formData() reads both, and a form submitted
            // from the page instead is refused by a site's "form-action 'none'" (Telegram Web).
            if (target.method == "POST") {
                web.postUrl(target.action, target.query(subject, text).toByteArray())
            } else {
                web.loadUrl(target.getUrl(subject, text))
            }
        }
        // Just a link to this site or one of its other addresses (t.me/x shared to Telegram from
        // the browser): the user may want to open it here, not send it in a chat. Asked.
        val own = text?.trim()?.takeIf { it.startsWith("https://") && it.none(Char::isWhitespace) }?.let(Uri::parse)
            ?.takeIf { it.host.equals(config.startUrl.host, true) || otherAddresses.isOther(it) || appHosts.named(it.host) }
        if (own == null) { share(); return true }
        if (web.url == null) web.loadUrl(config.startUrl.toString())
        ChoiceDialog.show(this, null, android.text.Html.escapeHtml(own.toString()), listOf(
            ChoiceDialog.Choice(R.string.share_open) {
                if (otherAddresses.isOther(own)) otherAddresses.open(own) { openIncoming(it) } else openIncoming(own)
            },
            ChoiceDialog.Choice(R.string.share_send) { share() },
        ))
        return true
    }

    /**
     * A link opened from another app (see the VIEW intent filters in the manifest): a link to the
     * site itself, or another kind of link the site takes (`tg:`…), turned into its site address.
     */
    /** Opened from the icon (home screen, Wrappli, its widget), not from a link or a notification: what it showed is seen now. */
    private fun clearNotifications(intent: Intent?) {
        if (intent?.action != Intent.ACTION_MAIN || intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        if (!intent.hasCategory(Intent.CATEGORY_LAUNCHER) && !intent.hasCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)) return
        if (ShellConfig.load(this).clearOnOpen) WebPush.clearShown(this)
    }

    /** A notification of the site was tapped: the service worker hears of it once a page of the site is up. */
    private var pendingClick: String? = null

    /** The page a tapped notification names (on the app's site), or null to stay where the app is. */
    private fun notificationClick(intent: Intent?): Uri? {
        if (intent?.action != WebPush.ACTION_NOTIFICATION_CLICK) return null
        pendingClick = intent.getStringExtra(WebPush.EXTRA_NOTIFICATION)
        return intent.data?.takeIf { config.inScope(it) }
    }

    /**
     * A link from outside the app opens as a browser opens one: a fresh page load. When only its
     * #part differs from the page shown, WebView would just change the #part, and a site that
     * reads it at start does nothing (Telegram Web's #?tgaddr=…: a tg: link opened the app but
     * not the channel, 2026-12-01). Then the address is put in place and the page reloaded.
     */
    private fun openIncoming(url: Uri) {
        val now = web.url
        val target = url.toString()
        if (now != null && now != target && now.substringBefore('#') == target.substringBefore('#')) {
            web.evaluateJavascript("history.replaceState(history.state, '', ${org.json.JSONObject.quote(target)}); location.reload();", null)
        } else {
            web.loadUrl(target)
        }
    }

    private fun dispatchPendingClick() {
        val n = pendingClick ?: return
        pendingClick = null
        WebPush.dispatchClick(web, n)
    }

    /** clients.openWindow() from the service worker: the page, unless it is the one already shown. */
    private fun openFromServiceWorker(url: String) = runOnUiThread {
        if (isDestroyed) return@runOnUiThread
        val now = web.url?.substringBefore('#')
        if (now == url.substringBefore('#')) return@runOnUiThread
        popups.close()
        web.loadUrl(url)
    }

    private fun linkFrom(intent: Intent?): Uri? {
        if (intent?.action != Intent.ACTION_VIEW) return null
        val url = intent.data ?: return null
        val scheme = url.scheme?.lowercase() ?: return null
        val target = if (scheme == "https") url else {
            val link = LinkHandler.withSlashes(url.toString())
            val handler = config.linkHandlers.firstOrNull { it.scheme == scheme }
            // A learned app link (tg://resolve?domain=x): its web address on one of the site's
            // other hosts, which then opens like any link there.
            if (handler == null) return config.linkPatterns.firstNotNullOfOrNull { it.webFor(link) }
                ?.let(Uri::parse)?.takeIf { it.scheme == "https" && config.extraHosts.any { h -> h.equals(it.host, true) } }
            Uri.parse(handler.target(link))
        }
        if (scheme == "https" && (config.extraHosts.any { it.equals(url.host, true) } || appHosts.named(url.host))) return url
        if (!target.scheme.equals("https", true) || !target.host.equals(config.startUrl.host, true)) return null
        return target
    }

    /**
     * Room for the camera: down to just past the camera hole itself, not the whole height Android
     * gives the cut-out (the status bar's: the strip looked twice as tall as needed).
     */
    private fun cameraRoom(v: android.view.View, c: android.view.DisplayCutout?): android.graphics.Rect? {
        if (c == null) return null
        if (config.cameraSpaceTall) return android.graphics.Rect(c.safeInsetLeft, c.safeInsetTop, c.safeInsetRight, c.safeInsetBottom)
        // Android 9 does not say on which side each cut-out is.
        if (Build.VERSION.SDK_INT < 29) return android.graphics.Rect(c.safeInsetLeft, c.safeInsetTop, c.safeInsetRight, c.safeInsetBottom)
        val gap = (4 * resources.displayMetrics.density).toInt()
        val w = v.rootView.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        val h = v.rootView.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
        fun side(r: android.graphics.Rect, inset: Int, extent: Int) = if (r.isEmpty) inset else minOf(inset, extent + gap)
        // The rectangles reach the status bar's height on some phones (a Pixel 7: 136 px for a hole
        // about half that); the hole's own outline (Android 12+) gives where it really ends.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) c.cutoutPath?.let { path ->
            val b = android.graphics.RectF().also { path.computeBounds(it, true) }
            if (!b.isEmpty && b.top <= 0f + c.safeInsetTop && b.bottom < c.safeInsetTop && c.safeInsetTop > 0 && c.safeInsetLeft == 0 && c.safeInsetRight == 0) {
                return android.graphics.Rect(0, minOf(c.safeInsetTop, b.bottom.toInt() + gap), 0, 0)
            }
        }
        return android.graphics.Rect(
            side(c.boundingRectLeft, c.safeInsetLeft, c.boundingRectLeft.right),
            side(c.boundingRectTop, c.safeInsetTop, c.boundingRectTop.bottom),
            side(c.boundingRectRight, c.safeInsetRight, w - c.boundingRectRight.left),
            side(c.boundingRectBottom, c.safeInsetBottom, h - c.boundingRectBottom.top),
        )
    }

    @Suppress("DEPRECATION")
    private fun applyInsets(v: android.view.View, insets: WindowInsets): WindowInsets {
        // The floating window has no bars; the screen under it keeps the place it had.
        if (isInPictureInPictureMode) return insets
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // Full screen: the page goes up to the edges, around the camera too, as a full-screen
            // video does (keeping the camera's strip free left a bar the height of the status bar).
            var bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
            // Unless the user asked to keep the page clear of the camera (black strip there).
            if (config.fullScreen && config.cameraSpace.isNotEmpty()) cameraRoom(v, insets.displayCutout)?.let { bars = android.graphics.Insets.max(bars, android.graphics.Insets.of(it)) }
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            return WindowInsets.CONSUMED
        }
        // Android 10: the hidden bars still report their size (stable layout); the page takes the room.
        if (config.fullScreen) {
            // Only the status bar hidden: the navigation bar keeps its room at the bottom (or side).
            val c = if (config.cameraSpace.isNotEmpty()) cameraRoom(v, insets.displayCutout) else null
            if (config.keepNavigationBar) v.setPadding(maxOf(insets.systemWindowInsetLeft, c?.left ?: 0), c?.top ?: 0, maxOf(insets.systemWindowInsetRight, c?.right ?: 0), insets.systemWindowInsetBottom)
            else v.setPadding(c?.left ?: 0, c?.top ?: 0, c?.right ?: 0, c?.bottom ?: 0)
            return insets.consumeSystemWindowInsets()
        }
        v.setPadding(
            insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
            insets.systemWindowInsetRight, insets.systemWindowInsetBottom,
        )
        return insets.consumeSystemWindowInsets()
    }

    private fun configureWebView() {
        CookieManager.getInstance().setAcceptCookie(true)
        prepare(web)
        web.webViewClient = ShellClient()
        web.webChromeClient = object : PageChrome(this@MainActivity) {
            override fun onReceivedTitle(view: WebView, title: String?) { header?.setPageTitle(errors.title ?: title) }

            override fun onProgressChanged(view: WebView, newProgress: Int) {
                loading.progress = newProgress
                val show = newProgress in 1..99
                if (show && loading.visibility != android.view.View.VISIBLE) tintLoading()
                loading.visibility = if (show) android.view.View.VISIBLE else android.view.View.GONE
            }

            override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
                // Only a tapped link may become another screen. A window a script opens (a
                // "Sign in with…" button) stays a pop-up, connected to the page that opened it,
                // even when its first address is on this site (Firebase's /__/auth/handler).
                val t = view.hitTestResult.type
                val isLink = t == WebView.HitTestResult.SRC_ANCHOR_TYPE || t == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE
                // The tapped link's address, so the pop-up's "Open in browser" works at once.
                val link = view.hitTestResult.extra?.takeIf { t == WebView.HitTestResult.SRC_ANCHOR_TYPE }?.let(Uri::parse)
                return popups.create(resultMsg, mayBeScreen = isLink, link = link)
            }
        }
    }

    // ---- What every page gets, the app's own and a pop-up's (PageFeatures) ----

    override fun prepare(web: WebView) {
        applySettings(web)
        mediaWatch.install(web)
        (web as? ShellWebView)?.keepVisible = config.backgroundPlay
        // Once the user has started sound in the app, the card's play button may start it again (see onMedia).
        if (playedHere) web.settings.mediaPlaybackRequiresUserGesture = false
    }

    override val permissions: SitePermissions get() = sitePermissions
    override val login get() = config.login
    override fun showFullScreen(view: android.view.View, callback: WebChromeClient.CustomViewCallback) = fullscreen.show(view, callback)
    override fun hideFullScreen() = fullscreen.hide()

    override fun intercept(view: WebView, request: WebResourceRequest): WebResourceResponse? {
        val main = view === web
        return LocalFile.serve(applicationContext, config, request)
            ?: Extensions.forSite(request, page = view)
            ?: (if (main) WebPush.intercept(this, config, request) else null)
            ?: AdBlocker.intercept(request, if (main) pageHost ?: config.startUrl.host else null)
            ?: Extensions.filter(view, request)
            ?: ExtensionFrames.intercept(applicationContext, request, Identity.userAgent)
            ?: if (config.plainHttp == PlainHttp.LOCAL) LocalNetwork.filter(request) else null
    }

    override fun pageShown(view: WebView) {
        if (view === web) installWindowClose(view)
        VideoPosters.install(view)
        DownloadHooks.install(view)
    }

    /**
     * Play from the card (or the lock screen) while the app is not seen, without "keep playing in the background": the
     * user asked for sound now, so until the next pause (or the app is opened) the engine is told the page is seen.
     * Else the page knew it was hidden and the site stopped at once (Instagram on the lock screen, 2026-12-19).
     */
    private var cardPlay = false

    private fun playFromCard(on: Boolean) {
        cardPlay = on
        listOfNotNull(web, popups.webView).forEach { w ->
            (w as? ShellWebView)?.let { it.keepVisible = on || config.backgroundPlay; it.tellEngine() }
            if (on) w.onResume() else if (!started) w.onPause()
        }
    }

    /** The user has played sound in this app: from then on the card may start it again in any of its pages. */
    private var playedHere = false

    /**
     * A middle tone of the wallpaper palette: visible on white pages and on dark ones alike
     * (the theme's accent is too pale on white in dark mode, too dark on black in light mode).
     */
    /** Until the first page has drawn something. */
    private var cover: LoadingCover? = null

    /**
     * The icon of Android's opening screen, copied pixel for pixel (it may be drawn on a surface of its own, which only a
     * pixel copy sees) and given to the cover; then Android's screen goes. On any failure the cover keeps its own drawing.
     */
    @android.annotation.TargetApi(Build.VERSION_CODES.S)
    private fun takeSplash(splash: android.window.SplashScreenView) {
        val icon = splash.iconView
        val c = cover
        if (icon == null || c == null || icon.width <= 0 || icon.height <= 0 || !c.isAttachedToWindow) { splash.remove(); return }
        val at = IntArray(2).also(icon::getLocationInWindow)
        val rect = android.graphics.Rect(at[0], at[1], at[0] + icon.width, at[1] + icon.height)
        val picture = android.graphics.Bitmap.createBitmap(icon.width, icon.height, android.graphics.Bitmap.Config.ARGB_8888)
        val done = android.view.PixelCopy.OnPixelCopyFinishedListener { result ->
            if (result == android.view.PixelCopy.SUCCESS) c.adopt(picture, rect)
            splash.remove()
        }
        val main = android.os.Handler(mainLooper)
        runCatching {
            if (icon is android.view.SurfaceView) android.view.PixelCopy.request(icon, picture, done, main)
            else android.view.PixelCopy.request(window, rect, picture, done, main)
        }.onFailure { splash.remove() }
    }

    /** What holds the page up, or null: nothing any more. False: nothing here to say it on. */
    fun sayLoading(text: String?): Boolean = cover?.say(text) == true

    /**
     * The loading line in the app's color, made darker or lighter when the top of the page under it is too
     * close; read when the line shows and once more a moment later (the new page may have painted by then).
     */
    private fun tintLoading() {
        val app = appColor
        val read = {
            LineColor.sampleTop(this, web, (4 * resources.displayMetrics.density).toInt()) { under ->
                loading.progressTintList = android.content.res.ColorStateList.valueOf(LineColor.readable(app, under))
            }
        }
        read()
        web.removeCallbacks(tintAgain)
        tintAgain = Runnable { if (loading.visibility == android.view.View.VISIBLE) read() }
        web.postDelayed(tintAgain, 700)
    }
    private var tintAgain = Runnable {}

    /** The color of the loading signs: the site's, else its icon's main color (the phone's accent color has nothing to do with the app). */
    private val appColor by lazy { config.themeColor?.let { it or 0xff000000.toInt() } ?: LineColor.ofIcon(this) }

    /** Forward only when the page (the pop-up's, when one is open) has somewhere to go. */
    /** The first rows of every page menu ([PageMenu.rows]). */
    private fun menuLead(): List<PageMenu.Item> =
        listOfNotNull(PageMenu.UPDATE.takeIf { updates.current != null }, PageMenu.LOAD_LIVE.takeIf { config.offlineOnly })

    private fun menuEnabled(item: PageMenu.Item): Boolean = item.label != R.string.forward || (popups.webView ?: web).canGoForward()

    /** What each page is when it is not a site's page but a file shown alone: "image/png", "video/mp4"… */
    private val kinds = java.util.WeakHashMap<WebView, String>()

    private fun noteKind(w: WebView) {
        kinds.remove(w)
        w.evaluateJavascript("document.contentType") { kinds[w] = it.orEmpty().trim('"') }
    }

    /** The row of round buttons: [PageMenu.PRINT], and [PageMenu.DOWNLOAD] when the page is a file. */
    private fun topItems(): List<PageMenu.Item> {
        val kind = kinds[popups.webView ?: web].orEmpty()
        val file = '/' in kind && kind != "text/html" && kind != "application/xhtml+xml"
        // No printing from a TV, nor of a video or a sound.
        val prints = !TvRemote.isTv(this) && !kind.startsWith("video/") && !kind.startsWith("audio/")
        // The file's own private address: nothing to copy or to open in a browser (the pop-up is another site's).
        val own = config.localFile && popups.webView == null
        val top = if (own) PageMenu.TOP.filter { it.label != R.string.copy_link && it.label != R.string.open_in_browser } else PageMenu.TOP
        return top + listOfNotNull(PageMenu.PRINT.takeIf { prints }, PageMenu.DOWNLOAD.takeIf { file })
    }

    private fun onPageMenu(item: Int) {
        when (item) {
            R.string.forward -> (popups.webView ?: web).goForward()
            R.string.copy_link -> handlePageAction(ACTION_COPY)
            R.string.share_page -> handlePageAction(ACTION_SHARE)
            R.string.open_in_browser -> handlePageAction(ACTION_BROWSER)
            R.string.reload -> if (popups.isOpen) popups.reload() else web.reload()
            R.string.err_load_online -> popups.webView?.let { offline.loadOnline(it) } ?: errors.loadAgain { offline.loadOnline(web) }
            R.string.home -> { popups.close(); web.loadUrl(config.startUrl.toString()) }
            R.string.print -> (popups.webView ?: web).let { w ->
                val name = w.title?.takeIf { it.isNotBlank() } ?: config.name
                runCatching { getSystemService(android.print.PrintManager::class.java)?.print(name, w.createPrintDocumentAdapter(name), null) }
            }
            R.string.download -> (popups.webView ?: web).let { w -> w.url?.let { downloads.start(w, it, w.settings.userAgentString, null, null, chosen = true) } }
            R.string.update_app -> updates.confirmFromMenu()
            R.string.app_settings -> updates.openSettings(::openManager)
            R.string.extensions -> Extensions.openFrom(this)
            R.string.sec_title -> startActivity(Intent(this, SecretsActivity::class.java))
            R.string.site_permissions -> sitePermissions.showList { web.clearSslPreferences(); popups.webView?.clearSslPreferences() }
            R.string.text_and_zoom -> TextAndZoom.show(this) { listOfNotNull(web, popups.webView) }
            // In the pop-up when one is open (its page), else the main page.
            R.string.find_in_page -> find.open(popups.webView ?: web)
            R.string.reader_view -> { readerInPopup = popups.webView != null; autoReader.openedByHand(); Reader.open(this, popups.webView ?: web, REQUEST_READER) }
        }
    }

    /**
     * A new window the site opened: on the site itself, another screen of the app with the same
     * settings; elsewhere (a sign-in page that answers the page that opened it) the in-app
     * pop-up stays. @return true if it became a screen.
     */
    private fun openWindowScreen(url: Uri, anyHost: Boolean = false): Boolean {
        val u = if (url.scheme.equals("http", true)) url.buildUpon().scheme("https").build() else url
        if (!u.scheme.equals("https", true)) return false
        if (!anyHost && !appHosts.isOwn(u.host)) return false
        startActivity(Intent(this, WindowActivity::class.java).putExtra(EXTRA_WINDOW_URL, u.toString()))
        return true
    }

    /**
     * `<input type=file>`: Android's own picker (photos, files, other apps' documents), with the
     * kinds of files the page accepts; several when the page allows it.
     */
    override fun chooseFiles(callback: android.webkit.ValueCallback<Array<Uri>>, params: WebChromeClient.FileChooserParams): Boolean {
        fileCallback?.onReceiveValue(null)
        fileCallback = callback
        val intent = params.createIntent().addCategory(Intent.CATEGORY_OPENABLE)
        if (params.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE) intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        return try {
            AppLock.expectReturn()
            @Suppress("DEPRECATION") startActivityForResult(intent, REQUEST_FILES)
            true
        } catch (_: ActivityNotFoundException) {
            AppLock.expectReturn(false)
            fileCallback = null
            Toast.makeText(this, R.string.no_file_picker, Toast.LENGTH_SHORT).show()
            false
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        sitePermissions.onAndroidResult(requestCode)
    }

    @Deprecated("Activity result API is AndroidX; the shell has no AndroidX activity")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
        WebPush.onActivityResult(requestCode, resultCode)
        if (requestCode == REQUEST_SIGN_IN) { onSignInResult(resultCode, data); return }
        if (requestCode == REQUEST_READER) {
            val inPage = !(readerInPopup && popups.webView != null)
            if (resultCode == ReaderActivity.RESULT_BACK) { autoReader.onBack(); return }
            if (resultCode != RESULT_OK) autoReader.onClosed() else if (inPage) autoReader.onLink()
            // A link tapped in the article.
            data?.getStringExtra(ReaderActivity.EXTRA_URL)?.takeIf { resultCode == RESULT_OK && it.startsWith("http") }?.let {
                (popups.webView?.takeIf { readerInPopup } ?: web).loadUrl(it)
            }
            return
        }
        if (requestCode != REQUEST_FILES) return
        val cb = fileCallback ?: return
        fileCallback = null
        val uris: Array<Uri>? = if (resultCode != RESULT_OK || data == null) null else {
            val clip = data.clipData
            if (clip != null && clip.itemCount > 0) Array(clip.itemCount) { clip.getItemAt(it).uri }
            else WebChromeClient.FileChooserParams.parseResult(resultCode, data)
        }
        cb.onReceiveValue(uris)
    }

    /** What pulling down does: set in Wrappli's settings, else the app's own earlier on/off. */
    private fun pullAction(): String = config.pullAction
        ?: if (getSharedPreferences("wrappli", MODE_PRIVATE).getBoolean(KEY_PULL_TO_REFRESH, true)) ShellConfig.PULL_REFRESH else ShellConfig.PULL_NONE

    /**
     * An on/off from the menu, kept in Wrappli (its settings screen and backup). Its answer is the
     * app's settings as they are now: kept without making the screen again, since the change is
     * already on screen. With pulling down turned on, Wrappli also says what it does.
     */
    /** "Block ads" while ad blocking is off in Wrappli: say so, and offer Wrappli's ad blocking screen. */
    private fun adBlockingOff() {
        android.app.AlertDialog.Builder(this)
            .setTitle(R.string.ab_off_title)
            .setMessage(R.string.ab_off_text)
            .setPositiveButton(R.string.ab_off_open) { _, _ ->
                // The user wants it here: kept, so it works as soon as it is on in Wrappli.
                AdBlocker.setSiteOn(this, true)
                keepInWrappli("blockAds", true)
                updates.openSettings(::openManager, adBlock = true)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun keepInWrappli(key: String, on: Boolean, then: () -> Unit = {}) {
        val app = applicationContext
        kotlin.concurrent.thread(name = "wrappli-setting") {
            val live = link.call("setSetting", Bundle().apply { putString("key", key); putBoolean("on", on) })?.getString("config")
                ?: return@thread
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                ShellConfig.storeLive(app, live)
                config = ShellConfig.load(app)
                refresh.isEnabled = pullAction() != ShellConfig.PULL_NONE
                then()
            }
        }
    }

    /**
     * Settings from Wrappli changed: the screen is made again with them, the page and its history
     * kept (onSaveInstanceState). The same settings in another form (an app's own earlier choices
     * now kept by Wrappli) change nothing. @return true if the screen is being made again.
     */
    private fun reloadConfig(): Boolean {
        val fresh = ShellConfig.load(this)
        if (fresh.copy(live = "") == config.copy(live = "")) { config = fresh; return false }
        recreate()
        return true
    }

    /** Header bar on, or off with the floating menu button in its place. Kept per app. */
    private fun setHeaderShown(on: Boolean) {
        headerShown = on
        getSharedPreferences("wrappli", MODE_PRIVATE).edit().putBoolean(KEY_HEADER, on).apply()
        // Into or out of tap mode: the bar moves between above the page and over it.
        if (tapMode != overlayHeader || (overlayHeader && ways != overlayWays)) { recreate(); return }
        headerOut = false
        header?.view?.visibility = if (showHeader) android.view.View.VISIBLE else android.view.View.GONE
        updateMenuTab()
    }

    /** Full screen turned on or off from the menu: the bars, the header bar and the menu button follow at once. */
    private fun applyScreen() {
        useCutout()
        if (!fullscreen.isOn) fullscreen.setBars(visible = !config.fullScreen, keepNavigation = config.keepNavigationBar)
        if (tapMode != overlayHeader || (overlayHeader && ways != overlayWays)) { recreate(); return }
        headerOut = false
        header?.view?.visibility = if (showHeader) android.view.View.VISIBLE else android.view.View.GONE
        updateMenuTab()
        window.decorView.requestApplyInsets()
    }

    /** The site was read and asks for another orientation: at once, or when the full-screen video ends. */
    private fun applyOrientation() {
        if (isDestroyed) return
        if (fullscreen.isOn) fullscreen.turnAfter(ScreenTurn.of(this, config)) else ScreenTurn.apply(this, config)
    }

    /** In full screen the page may use the strip beside the camera (Android 9–14; later ones always let it). */
    private fun useCutout() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P || !config.fullScreen) return
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = android.view.WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // Back from another app or a dialog: Android may have shown the bars again.
        if (hasFocus && config.fullScreen && !fullscreen.isOn) fullscreen.setBars(visible = false, keepNavigation = config.keepNavigationBar)
    }

    /** This app's page in the manager: name, address, colors, icon… Back there returns here. */
    private fun openManager() {
        val manager = config.managerPackage
        if (manager == null || !link.isGenuine()) { managerMissing(); return }
        // Its own task, so Back there returns here and an update of this app does not take it along.
        val intent = Intent(ACTION_MANAGE).setPackage(manager).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(EXTRA_PACKAGE, packageName)
            .putExtra(EXTRA_URL, currentUrl()?.takeIf { it.startsWith("https://") })
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            managerMissing()
        }
    }

    /**
     * Wrappli is not on the phone (removed, or another one): say what that means for this app,
     * and where to get it. A new Wrappli without the backup has another signing key and cannot
     * update this app; the backup brings the key back.
     */
    private fun managerMissing() {
        AlertDialog.Builder(this)
            .setTitle(R.string.manager_missing)
            .setMessage(R.string.manager_missing_text)
            .setPositiveButton(R.string.manager_get) { _, _ -> openExternally(Uri.parse(WRAPPLI_PAGE)) }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    /**
     * Browsers ignore `window.close()` in a window no script opened, so the main page could never
     * close itself. Replace it with a navigation to a private scheme, which closes the app.
     * Pop-up windows keep the real one (they were opened by script, see PopupHost).
     */
    private fun installWindowClose(view: WebView) {
        view.evaluateJavascript(
            "window.close=function(){location.href='$CLOSE_SCHEME:';};",
            null,
        )
    }

    /** Same settings for the main page and for pop-up windows. */
    private fun applySettings(w: WebView) {
        w.setOnLongClickListener { longPress.onLongPress(w) }
        (w as? ShellWebView)?.selectionItems = { menu, mode -> longPress.selectionItems(w, menu, mode) }
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, false)
        w.setDownloadListener { url, userAgent, contentDisposition, mimeType, size ->
            downloads.start(w, url, userAgent, contentDisposition, mimeType, size)
        }
        Appearance.applyTo(w, config)
        TextAndZoom.applyTo(w)
        DownloadHooks.prepare(w)
        offline.attach(w)
        WorkerMessages.install(w)
        DisplayMode.install(w, config)
        files.install(w)
        AdBlocker.install(w)
        UserScriptRunner.install(w)
        Extensions.install(w)
        Passkeys.install(w, this, config)
        Passwords.install(w, this, config)
        WebPush.installPage(w, this, config, config.name, sitePermissions::notificationState, sitePermissions::askNotifications)
        w.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            // With "home network over http", http is let through here and filtered per request
            // (LocalNetwork), since the WebView has no home-network-only mode.
            mixedContentMode = if (config.plainHttp != PlainHttp.OFF) WebSettings.MIXED_CONTENT_ALWAYS_ALLOW else WebSettings.MIXED_CONTENT_NEVER_ALLOW
            // Safe Browsing checks addresses with Google: off unless the user turns it on.
            safeBrowsingEnabled = config.safeBrowsing
            // New windows open in PopupHost; scripts may open one only from a tap.
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = false
            mediaPlaybackRequiresUserGesture = true
        }
        applyDesktop(w)
    }

    /** Desktop site on or off: the user agent (as Chrome, not as an in-app WebView) and the page's width. */
    private fun applyDesktop(w: WebView) {
        // Android's own user agent: back to it, in case the desktop one was set before.
        if (config.userAgentMode == net.wzmn.wrappli.webmanifest.UserAgents.MODE_WEBVIEW) w.settings.userAgentString = null
        Identity.apply(w, config)
        w.settings.apply {
            if (config.desktop) {
                // The user's own string wins over the desktop one.
                if (config.userAgentMode != net.wzmn.wrappli.webmanifest.UserAgents.MODE_CUSTOM) userAgentString = desktopUserAgent(WebSettings.getDefaultUserAgent(this@MainActivity))
                Identity.remember(w)
                // Lay the page out at its desktop width and fit it to the screen; pinch to zoom.
                useWideViewPort = true
                loadWithOverviewMode = true
                setSupportZoom(true)
                builtInZoomControls = true
                displayZoomControls = false
            } else {
                useWideViewPort = false
                loadWithOverviewMode = false
            }
        }
    }

    /**
     * Chrome on Linux, with the WebView's own Chrome version (sites check it). Not hidden: touch
     * support and the screen size, which some sites also look at.
     */
    private fun desktopUserAgent(default: String): String {
        val chrome = Regex("""Chrome/([\d.]+)""").find(default)?.groupValues?.get(1)?.substringBefore('.') ?: "143"
        return "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$chrome.0.0.0 Safari/537.36"
    }

    private inner class ShellClient : PageClient(this@MainActivity) {
        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: android.webkit.WebResourceError) {
            val from = upgradedFrom
            if (from == null) {
                if (request.isForMainFrame && !offline.onLoadError(view, request.url, error.description?.toString())) errors.onLoadError(request.url, error.description?.toString())
                return
            }
            if (request.isForMainFrame && request.url.host.equals(from.host, ignoreCase = true)) {
                upgradedFrom = null
                problems.httpOnly(view, from)
            }
        }

        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: android.webkit.WebResourceResponse) {
            if (request.isForMainFrame) errors.onHttpError(request.url, response.statusCode)
        }

        override fun onReceivedSslError(view: WebView, handler: android.webkit.SslErrorHandler, error: android.net.http.SslError) =
            problems.onSslError(view, handler, error, pageHost, requestedHost)

        override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
            super.onPageStarted(view, url, favicon)
            pageHost = url?.let { Uri.parse(it).host }
            if (view === web) loginWatch.onPageStarted()
            if (view === web) mediaWatch.onPageStarted(media)
            // Back on this site: its next sign-in may be asked about again.
            if (signInHere != null && url?.let { leavesForOwn(Uri.parse(it)) } == true) signInHere = null
            errors.onPageStarted(url)
            if (findOpen) find.onNavigated(view)
            tv?.pageChanged()
            autoReader.onPageStarted(url)
            autoRefresh.onPageStarted()
        }

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            if (!request.isForMainFrame) return false
            val url = request.url
            requestedHost = url.host
            gate.redirect(url.toString())
            when (url.scheme?.lowercase()) {
                // Every web page stays in the app, as in an installed web app: sign-in through
                // another site ("Login with GitHub") must keep its cookies here, and the browser
                // may not be on this app's VPN. Outside the scope, the header shows the address.
                // The menu's "Open in browser" is the way out.
                "https" -> {
                    // Signing in for another app: the answer is that app's to open (SignInActivity).
                    if (signInReturn?.let { SignIn.isAnswer(url, it) } == true) {
                        // Not from behind the app lock: the answer lets the other app in as this account.
                        AppLock.whenOpen(this@MainActivity) {
                            setResult(RESULT_OK, Intent().putExtra(SignIn.EXTRA_URL, url.toString()))
                            finish()
                        }
                        return true
                    }
                    // This site signs in with another site's account: through that site's app, if there is one.
                    if (isOwnSignIn(url)) return signInElsewhere(url, request.hasGesture())
                    // A tapped link to another site that an app on the phone opens: ask (OtherApps).
                    if (!request.hasGesture() || staysHere(url)) return false
                    return otherApps.handle(url, pageHost, stay = { view.loadUrl(url.toString()) }, toBrowser = config.otherSitesBrowser || linkLeaves(url) == true, ownDomain = linkLeaves(url) == true)
                }
                // Cleartext is not allowed; try the same page over https.
                // Plain http: as is where the app allows unencrypted connections; otherwise its
                // secure version, and a clear message if that fails too.
                "http" -> {
                    if (problems.httpAllowed(url)) return false
                    // A listed site, or one an app opens, is asked about by its secure address.
                    val safe = url.buildUpon().scheme("https").build()
                    if (request.hasGesture() && !staysHere(safe) && otherApps.handle(safe, pageHost, stay = { upgradedFrom = url; view.loadUrl(safe.toString()) }, toBrowser = config.otherSitesBrowser || linkLeaves(safe) == true, ownDomain = linkLeaves(safe) == true)) return true
                    upgradedFrom = url
                    // Not from inside this callback: WebView crashes (native CHECK) when a new
                    // load starts while it is still deciding about this one (an http link on a home dashboard).
                    view.post { view.loadUrl(safe.toString()) }
                }
                "mailto", "tel", "sms", "geo" -> openExternally(url)
                // A site sending to its own Android app: its web fallback, here.
                "intent" -> IntentLinks.fallback(url)?.let { view.post { view.loadUrl(it) } }
                CLOSE_SCHEME -> finish()
                // Another app's kind of link, when tapped (AppLinks); file:, content:, javascript:… never.
                else -> if (AppLinks.mayOpen(url, request.hasGesture())) openExternally(url)
            }
            return true
        }

        override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
            if (!RendererGone.survive()) return false
            view.post { if (!isFinishing && !isDestroyed) recreate() }
            return true
        }

        override fun onPageCommitVisible(view: WebView, url: String?) {
            super.onPageCommitVisible(view, url)
            if (view === web) cameraStrip.sampleSoon()
        }

        override fun onPageFinished(view: WebView, url: String?) {
            refresh.isRefreshing = false
            errors.onPageFinished(view, url)
            offline.onPageFinished(view, url)
            if (view === web) cover?.onPageFinished()
            super.onPageFinished(view, url)
            // A new page starts at its top: the button shows until the user scrolls down.
            tab?.onScroll(up = true)
            scrollWatch?.attach(view)
            if (view === web) loginWatch.attach(view)
            mediaWatch.attach(view)
            if (view === web) cameraStrip.sampleSoon()
            appHosts.visited(url?.let { Uri.parse(it).host })
            if (url != null && !isWindow) reporter.maybeReport(view, url)
            if (url != null && !isWindow) otherAddresses.maybeCheck(view, url)
            if (url != null && !isWindow && config.inScope(Uri.parse(url))) dispatchPendingClick()
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
            noteKind(view)
            if (findOpen) find.onNavigated(view, url)
            if (url != null) Extensions.wentTo(view, url)
            updateBackCallback()
            header?.setPageUrl(url, outsideScope = url != null && !config.inScope(Uri.parse(url)))
        }
    }

    private fun isLight(color: Int): Boolean {
        val r = (color shr 16) and 0xff
        val g = (color shr 8) and 0xff
        val b = color and 0xff
        return (0.299 * r + 0.587 * g + 0.114 * b) > 160
    }

    /** Dark status and navigation bar icons on a light theme color, light icons on a dark one. */
    @Suppress("DEPRECATION")
    private fun setLightBars(light: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val mask = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.decorView.post { window.insetsController?.setSystemBarsAppearance(if (light) mask else 0, mask) }
        } else {
            val flags = android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            window.decorView.systemUiVisibility = if (light) window.decorView.systemUiVisibility or flags
            else window.decorView.systemUiVisibility and flags.inv()
        }
    }

    /** A link to this app's own site (its hosts, or the start page's site): never another app's. */
    private fun leavesForOwn(url: Uri): Boolean {
        val host = url.host ?: return true
        return appHosts.isOwn(host) || config.startUrl.host?.let { OtherApps.sameSite(host, it) } == true
    }

    /**
     * What the app's own "Link handling" says of a tapped link to [url]: true, out of the app; false,
     * in it; null, nothing in particular. The app's own address always stays; then the user's
     * exceptions; then, when chosen so, the other addresses of the site's own domain leave as well,
     * except for a sign-in there, which must come back with its cookies.
     */
    private fun linkLeaves(url: Uri): Boolean? {
        val host = url.host ?: return false
        val own = config.startUrl.host ?: return null
        if (OtherApps.sameHost(host, own)) return false
        net.wzmn.wrappli.webmanifest.LinkException.outside(config.linkExceptions, host)?.let { return it }
        if (appHosts.isOwn(host)) return false
        if (!config.otherSitesBrowser || !config.otherSubdomains || !OtherApps.sameSite(host, own)) return null
        return SignIn.returnAddress(url) == null
    }

    /** A link that is not another app's or browser's to open: this site's, unless the user listed its address in Wrappli. */
    private fun staysHere(url: Uri): Boolean = linkLeaves(url)?.not() ?: (leavesForOwn(url) && (appHosts.isOwn(url.host ?: return true) || !otherApps.isListed(url, config.startUrl.host)))

    // ---- signing in with another site's account, through its own app (SignIn) ----

    /** In [SignInActivity]: the address whose loading is the answer to the app that asked. */
    private var signInReturn: Uri? = null
    /** The sign-in another app is busy with. */
    private var signInAsked: Uri? = null
    private var signInEnded = 0L
    /** The last touch or key in this screen. */
    private var touchedAt = 0L
    /** In [SignInActivity]: what opens its page, once the app is unlocked. */
    private var signInStart: (() -> Unit)? = null
    /** The user chose to sign in here: the address this sign-in comes back to. Its steps on the way are not asked about. */
    private var signInHere: Uri? = null

    private fun signInInside(url: Uri) { signInHere = SignIn.returnAddress(url); web.loadUrl(url.toString()) }

    /** An OAuth request of this site to another one: its answer comes back to this site. */
    private fun isOwnSignIn(url: Uri): Boolean = !leavesForOwn(url) && SignIn.returnAddress(url)?.let(::leavesForOwn) == true

    private fun signInElsewhere(url: Uri, tapped: Boolean): Boolean {
        if (signInHere != null && signInHere == SignIn.returnAddress(url)) return false
        // The site went on to its sign-in by itself right after one ended: not over and over. A tap since
        // then is the user's own new try, also when the site's button gets here through a redirect or a script.
        val byItself = !tapped && signInEnded != 0L && touchedAt <= signInEnded
        if (byItself && android.os.SystemClock.elapsedRealtime() - signInEnded < SIGN_IN_AGAIN_MS) {
            signInHere = SignIn.returnAddress(url)
            return false
        }
        if (otherApps.knowsSignInApp(url)) return askSignIn(url)
        if (config.managerPackage == null) return false
        // The other app may have been made or updated after this one was opened: ask Wrappli before going on.
        otherApps.refresh { if (!askSignIn(url)) signInInside(url) }
        return true
    }

    private fun askSignIn(url: Uri): Boolean {
        return otherApps.signIn(url, open = { pkg ->
            if (!SignIn.isSibling(this, pkg)) return@signIn false
            AppLock.expectReturn()
            try {
                @Suppress("DEPRECATION") startActivityForResult(SignIn.request(pkg, url), REQUEST_SIGN_IN)
                signInAsked = url
                true
            } catch (_: Exception) {
                AppLock.expectReturn(false)
                false
            }
        }, stay = { signInInside(url) })
    }

    private fun onSignInResult(resultCode: Int, data: Intent?) {
        val asked = signInAsked ?: return
        signInAsked = null
        signInEnded = android.os.SystemClock.elapsedRealtime()
        val answer = data?.getStringExtra(SignIn.EXTRA_URL)?.let(Uri::parse)
        val back = SignIn.returnAddress(asked)
        when {
            resultCode == RESULT_OK && answer != null && back != null && SignIn.isAnswer(answer, back) -> web.loadUrl(answer.toString())
            resultCode == SignIn.RESULT_REFUSED -> signInInside(asked)
            // Left with Back: the page with the sign-in button is still here, unless the app began with the sign-in.
            web.url == null -> web.loadUrl(asked.toString())
        }
    }

    private fun openExternally(url: Uri) {
        val intent = Intent(Intent.ACTION_VIEW, url)
            .addCategory(Intent.CATEGORY_BROWSABLE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        // With "open links in this app" on, Android gives the site's address to this app alone: then
        // its list of browsers (a selector: whoever opens any web address).
        val here = (url.scheme == "https" || url.scheme == "http") &&
            packageManager.queryIntentActivities(intent, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY).any { it.activityInfo.packageName == packageName }
        if (here) intent.selector = Intent(Intent.ACTION_VIEW, Uri.fromParts("https", "", null)).addCategory(Intent.CATEGORY_BROWSABLE)
        val open = if (here) Intent.createChooser(intent, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) else intent
        try {
            startActivity(open)
        } catch (_: ActivityNotFoundException) {
            // Nothing can open it; ignore.
        }
    }

    private fun updateBackCallback() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val dispatcher = onBackInvokedDispatcher
        if (fullscreen.isOn || findOpen || headerOut || web.canGoBack() || popups.isOpen || TvRemote.isTv(this)) {
            if (backCallback == null) {
                backCallback = OnBackInvokedCallback { goBack() }.also {
                    dispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, it)
                }
            }
        } else {
            backCallback?.let(dispatcher::unregisterOnBackInvokedCallback)
            backCallback = null
        }
    }

    private fun goBack() {
        if (headerOut) hideOverlayHeader()
        else if (fullscreen.isOn) fullscreen.hide()
        else if (findOpen) find.close()
        else if (!popups.back()) { if (web.canGoBack()) web.goBack() else leaveOnSecondBack() }
        updateBackCallback()
    }

    /**
     * On a TV, Back is pressed over and over to go back through pages, so it never closes the app by
     * surprise. With no page left it leads to the header's ⋮, or brings back the floating menu button
     * (which may have slid away): the menu is one press away, and one more Back leaves. A message says so.
     */
    private fun leaveOnSecondBack() {
        val button = header?.menuButton?.takeIf { showHeader }
            ?: tab?.view?.takeIf { it.visibility == android.view.View.VISIBLE }?.also { if (!it.isFocused) tab?.reveal() }
        if (button != null) {
            if (tv?.goTo(button) == true) Toast.makeText(this, R.string.back_again_to_leave, Toast.LENGTH_SHORT).show()
            else finish()
            return
        }
        val now = android.os.SystemClock.uptimeMillis()
        if (now - backToLeave < 3000) { finish(); return }
        backToLeave = now
        Toast.makeText(this, R.string.back_again_to_leave, Toast.LENGTH_SHORT).show()
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        autoRefresh.onUsed()
        return tv?.onKey(event) == true || super.dispatchKeyEvent(event)
    }

    override fun dispatchTouchEvent(event: android.view.MotionEvent): Boolean {
        autoRefresh.onUsed()
        if (overlayHeader && !fullscreen.isOn) {
            // A touch on the page while the bar is out still reaches the page. A tap, or a drag any way but down, hides
            // the bar; a drag down (pulling again) keeps it (owner, 2026-12-22; before, any touch hid it).
            if (headerOut) headerTouch(event)
            if (!headerOut && twoTap?.onTouch(event) == true) return true
        }
        return super.dispatchTouchEvent(event)
    }

    private fun passTouch(e: android.view.MotionEvent) = super.dispatchTouchEvent(e)

    /** Where a touch on the page began while the bar was out; NaN when it is decided (or began on the bar). */
    private var headerTouchX = Float.NaN
    private var headerTouchY = Float.NaN

    private fun headerTouch(e: android.view.MotionEvent) {
        when (e.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> if (onHeader(e)) headerTouchX = Float.NaN else { headerTouchX = e.rawX; headerTouchY = e.rawY }
            android.view.MotionEvent.ACTION_MOVE -> if (!headerTouchX.isNaN()) {
                val dx = e.rawX - headerTouchX
                val dy = e.rawY - headerTouchY
                val slop = android.view.ViewConfiguration.get(this).scaledTouchSlop
                if (dx * dx + dy * dy > slop * slop) {
                    headerTouchX = Float.NaN
                    if (!(dy > 0 && dy >= kotlin.math.abs(dx))) hideOverlayHeader()
                }
            }
            android.view.MotionEvent.ACTION_UP -> if (!headerTouchX.isNaN()) { headerTouchX = Float.NaN; hideOverlayHeader() }
            android.view.MotionEvent.ACTION_POINTER_DOWN, android.view.MotionEvent.ACTION_CANCEL -> headerTouchX = Float.NaN
        }
    }

    private fun onHeader(e: android.view.MotionEvent): Boolean {
        val r = android.graphics.Rect()
        return header?.view?.getGlobalVisibleRect(r) == true && r.contains(e.rawX.toInt(), e.rawY.toInt())
    }

    /** Tap mode: the header bar slides down over the page. */
    private fun showOverlayHeader() {
        val v = header?.view ?: return
        headerOut = true
        v.animate().cancel()
        // From where a pull left it peeking, else from above the screen.
        if (v.visibility != android.view.View.VISIBLE) v.translationY = -(64 * resources.displayMetrics.density)
        v.visibility = android.view.View.VISIBLE
        v.animate().translationY(0f).setDuration(180).setInterpolator(android.view.animation.DecelerateInterpolator()).setUpdateListener { placeLoading() }.start()
        // The strip beside the camera takes the color under it: now the bar's.
        cameraStrip.sampleSoon()
        updateBackCallback()
    }

    /** …and slides up again. */
    private fun hideOverlayHeader() {
        val v = header?.view ?: return
        if (!headerOut) return
        headerOut = false
        v.animate().cancel()
        v.animate().translationY(-v.height.toFloat()).setDuration(160).setInterpolator(android.view.animation.AccelerateInterpolator()).setUpdateListener { placeLoading() }
            .withEndAction { if (!headerOut) v.visibility = android.view.View.GONE; placeLoading() }.start()
        cameraStrip.sampleSoon()
        updateBackCallback()
    }

    /** The loading line just under the header bar while that bar is over the page (it would cover the line). */
    private fun placeLoading() {
        val v = header?.view
        loading.translationY = if (overlayHeader && v != null && v.visibility == android.view.View.VISIBLE) (v.translationY + v.height).coerceAtLeast(0f) else 0f
    }

    /** The header bar following a pull at the top of the page ([PageRefreshLayout.headerPull]). */
    private inner class HeaderPull : PageRefreshLayout.HeaderPull {
        override val isOut get() = headerOut
        override val isSettled get() = headerOut && header?.view?.translationY == 0f
        override fun peek(fraction: Float) {
            val v = header?.view ?: return
            if (headerOut) return
            v.animate().cancel()
            if (fraction <= 0f) {
                // Let go before the bar came: it slides back up.
                if (v.visibility == android.view.View.VISIBLE)
                    v.animate().translationY(-v.height.toFloat()).setDuration(120).setUpdateListener { placeLoading() }.withEndAction { if (!headerOut) v.visibility = android.view.View.GONE; placeLoading() }.start()
                return
            }
            val h = if (v.height > 0) v.height.toFloat() else 64 * resources.displayMetrics.density
            v.visibility = android.view.View.VISIBLE
            v.translationY = -h * (1f - fraction)
            placeLoading()
        }

        override fun reveal(on: Boolean) {
            if (on) showOverlayHeader() else if (headerOut) {
                headerOut = false
                cameraStrip.sampleSoon()
                updateBackCallback()
            }
        }
    }

    /** The page menu, from the header bar's ⋮ or the round button (the remote's menu key). */
    private fun openMenu() {
        if (overlayHeader) { showOverlayHeader(); header?.openMenu() } else if (showHeader) header?.openMenu() else tab?.view?.performClick()
    }

    @Deprecated("Used only below Android 13")
    override fun onBackPressed() {
        if (AppLock.isCovered(this)) { moveTaskToBack(true); return }
        if (fullscreen.isOn || findOpen || headerOut || popups.isOpen || web.canGoBack() || TvRemote.isTv(this)) goBack() else @Suppress("DEPRECATION") super.onBackPressed()
    }

    // ---- long press on a link or an image: a menu, as in a browser ----

    private val longPress by lazy {
        LongPressMenu(this, downloads, { openWindowScreen(it, anyHost = true) }, ::openExternally, ::copyText, ::shareText)
    }

    private fun copyText(text: String) {
        getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(title, text))
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) Toast.makeText(this, R.string.link_copied, Toast.LENGTH_SHORT).show()
    }

    private fun shareText(text: String) =
        startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))

    override fun onResume() {
        super.onResume()
        AfterUpdate.forget(this)
        Passwords.onBack(this)
        signInStart?.let { signInStart = null; AppLock.whenOpen(this, then = it) }
        // A window over this page had the "now playing" card; this page still plays.
        if (media?.playing == true && !MediaService.isOf(this)) mediaWatch.control(web, "say")
        web.onResume()
        errors.onResume()
        Extensions.inFront(popups.webView ?: web); Passwords.inFront(this, popups.webView ?: web)
        // Settings changed in Wrappli while the app was away: make the screen again with them (the
        // page and its history are kept, through onSaveInstanceState).
        if (ShellConfig.liveText(this) != config.live && reloadConfig()) return
        // Changed in Wrappli's settings meanwhile: text size and zoom, forgotten certificates.
        val changes = SiteDataProvider.changes.get()
        if (changes != siteDataSeen) {
            siteDataSeen = changes
            listOfNotNull(web, popups.webView).forEach { TextAndZoom.applyTo(it); it.clearSslPreferences() }
        }
        autoRefresh.onResume()
        if (offerPlaying != null) AppLock.whenOpen(this, then = ::offerToKeepPlaying)
        updates.check()
        // Ad blocking may have been turned on or off in Wrappli meanwhile, or its lists updated.
        AdBlocker.recheck(this, config, link) { AdBlocker.install(web); web.reload() }
    }

    /** Between onStart and onStop. */
    private var started = false
    /** Stopped at least once: the next start is a return. */
    private var left = false

    override fun onStart() {
        super.onStart()
        started = true
        if (left) blankPage?.onStart()
        if (cardPlay) playFromCard(false)
        // The phone's screen is on again with the floating window open: it starts again but does not resume.
        if (isInPictureInPictureMode) web.onResume()
    }

    override fun onPause() {
        autoRefresh.onPause()
        errors.onPause()
        twoTap?.reset()
        // With background play the page keeps running (and playing) when the app is left; in the
        // floating window it goes on too.
        // About to float: Android may say so only after this. If it does not, onStop stops it.
        if (!config.backgroundPlay && !isInPictureInPictureMode && !wantsPip()) web.onPause()
        if (isInPictureInPictureMode) float(true)
        CookieManager.getInstance().flush()
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        runCatching { KeptPage.save(web, outState) }
        signInAsked?.let { outState.putString(KEY_SIGN_IN, it.toString()) }
    }

    override fun onStop() {
        started = false
        left = true
        blankPage?.stop()
        Passkeys.onLeft(this)
        Passwords.onLeft(this)
        // The floating window was closed, or the app left without background play: stop playing.
        if (!config.backgroundPlay) {
            offerPlaying = media?.takeIf { it.playing && !isChangingConfigurations && !isFinishing }?.let { if (it.video && (fullscreen.isOn || it.place != null) && !config.pictureInPicture) "pictureInPicture" else "backgroundPlay" }
            web.onPause()
        } else offerPlaying = null
        super.onStop()
    }

    // ---- what the page plays: "now playing" card and the floating window ----

    private fun onMedia(s: MediaWatch.State) {
        media = s
        // Once the user has started sound here, the play button of the "now playing" card (and the
        // lock screen) may start it again; that comes with no touch on the page, and WebView would
        // refuse it. Chrome likewise lets a page play once the user has interacted with it.
        if (s.playing && !playedHere) {
            playedHere = true
            listOfNotNull(web, popups.webView).forEach { it.settings.mediaPlaybackRequiresUserGesture = false }
        }
        MediaService.control = { a ->
            if (a == "play" && !started && !config.backgroundPlay) playFromCard(true)
            if (a == "pause" && cardPlay) playFromCard(false)
            mediaWatch.control(web, a)
        }
        // The page that plays may have changed (the pop-up's): where it is, for the floating window.
        if (s.playing) floating?.remember()
        MediaService.update(this, s)
        updatePip()
    }

    private fun pipParams(): android.app.PictureInPictureParams? {
        val m = media ?: return null
        val b = android.app.PictureInPictureParams.Builder()
        if (m.width > 0 && m.height > 0) {
            // Android takes ratios between 1:2.39 and 2.39:1 only.
            val r = (m.width.toFloat() / m.height).coerceIn(1 / 2.3f, 2.3f)
            android.util.Log.i("Wrappli", "floating: video ${m.width}x${m.height}, window ratio $r")
            b.setAspectRatio(android.util.Rational((r * 1000).toInt(), 1000))
        }
        // The window grows out of the video, not out of the whole screen.
        floating?.onScreen(m.place)?.let { android.util.Log.i("Wrappli", "floating: grows from $it"); b.setSourceRectHint(it) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) b.setAutoEnterEnabled(wantsPip())
        return b.build()
    }

    /** A video playing with sound, in full screen or in sight on the page. */
    private fun wantsPip(): Boolean {
        val m = media ?: return false
        // On the page in front: the pop-up's when one is open, else the app's own.
        val front = popups.webView ?: web
        return config.pictureInPicture && m.playing && m.video && (fullscreen.isOn || (m.place != null && (mediaWatch.playingView ?: web) === front && !errors.isShown))
    }

    /** The setting that would have kept the sound or video going when the app was left just now; null: none. */
    private var offerPlaying: String? = null

    /**
     * Back in the app after its sound stopped because it was left: offers to keep it going next time.
     * Asked here, not while leaving: by then Android is already showing the home screen. Once per setting.
     */
    private fun offerToKeepPlaying() {
        val key = offerPlaying ?: return
        offerPlaying = null
        val prefs = getSharedPreferences("wrappli", MODE_PRIVATE)
        if (prefs.getBoolean("offered:$key", false) || !link.isGenuine() || isInPictureInPictureMode) return
        prefs.edit().putBoolean("offered:$key", true).apply()
        val video = key == "pictureInPicture"
        offerShown = key
        offerDialog = android.app.AlertDialog.Builder(this)
            .setTitle(if (video) R.string.keep_video_title else R.string.keep_playing_title)
            .setMessage(R.string.keep_playing_text)
            // The switch itself, so the user knows where it is the next time.
            .setPositiveButton(R.string.app_settings) { _, _ -> updates.openSettings(::openManager, page = "media") }
            .setNegativeButton(R.string.keep_playing_no, null)
            .show()
    }

    /** The question on screen, and its setting. */
    private var offerDialog: android.app.Dialog? = null
    private var offerShown: String? = null

    /**
     * The window floats while the question is up (the user went home right after coming back): it went into the small
     * window with the video (2026-12-19). Closed, and asked again the next time the app is in front.
     */
    private fun putOfferAway() {
        val d = offerDialog?.takeIf { it.isShowing } ?: return
        d.dismiss()
        offerShown?.let { key -> getSharedPreferences("wrappli", MODE_PRIVATE).edit().remove("offered:$key").apply(); offerPlaying = key }
        offerDialog = null
    }

    private var floating: FloatingVideo? = null
    private var floats = false

    private fun float(on: Boolean) {
        if (on == floats) return
        floats = on
        if (on) web.onResume()
        if (on) floating?.show(if (fullscreen.isOn) null else media?.place) else floating?.end()
        mediaWatch.float(mediaWatch.playingView ?: web, on)
    }

    /** With gesture navigation (Android 12+) the window shrinks smoothly on its own. */
    private fun updatePip() {
        // The page still reports its video for a moment after the app was closed; Android then throws.
        if (isFinishing || isDestroyed) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && config.pictureInPicture) pipParams()?.let { runCatching { setPictureInPictureParams(it) } }
    }

    private var startedOther = -10_000L

    @Deprecated("Every way to start a screen from here passes through it")
    override fun startActivityForResult(intent: Intent, requestCode: Int, options: Bundle?) {
        startedOther = android.os.SystemClock.uptimeMillis()
        @Suppress("DEPRECATION") super.startActivityForResult(intent, requestCode, options)
    }

    @Deprecated("The same, for what Wrappli gives to open")
    override fun startIntentSenderForResult(intent: android.content.IntentSender, requestCode: Int, fillInIntent: Intent?, flagsMask: Int, flagsValues: Int, extraFlags: Int, options: Bundle?) {
        startedOther = android.os.SystemClock.uptimeMillis()
        @Suppress("DEPRECATION") super.startIntentSenderForResult(intent, requestCode, fillInIntent, flagsMask, flagsValues, extraFlags, options)
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        touchedAt = android.os.SystemClock.elapsedRealtime()
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // Told also when the app opens a screen itself (sharing, its settings): not leaving.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && android.os.SystemClock.uptimeMillis() - startedOther > 1000 && wantsPip()) {
            pipParams()?.let { runCatching { enterPictureInPictureMode(it) } }
        }
    }

    /** The floating menu button: only without the header bar, and never over a full-screen video or in the small window. */
    private fun updateMenuTab() {
        tab?.setActive(!showHeader && !overlayHeader && !fullscreen.isOn && !isInPictureInPictureMode)
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (isInPictureInPictureMode) putOfferAway()
        // Closed (dragged to the X) rather than opened again: the app is already stopped then. The video stops, as
        // other players do, also with "keep playing in the background" (owner, 2026-12-19).
        if (!isInPictureInPictureMode && !started && media?.playing == true) mediaWatch.control(web, "pause")
        float(isInPictureInPictureMode)
        if (!isInPictureInPictureMode) window.decorView.requestApplyInsets()
        updateMenuTab()
    }

    override fun onDestroy() {
        Passwords.closed(this)
        AdBlocker.changed = null
        if (::errors.isInitialized) errors.hide()
        offline.close()
        if (::files.isInitialized) files.close()
        if (WebPush.openWindow == ::openFromServiceWorker) WebPush.openWindow = null
        if (MediaService.isOf(this)) MediaService.stop(this)
        if (isFinishing) KeptPage.closed(web)
        if (isFinishing && !isWindow && config.incognito) Incognito.wipe(web)
        popups.close()
        updates.close()
        AfterUpdate.closed(web)
        Extensions.closed(web)
        if (::autoRefresh.isInitialized) autoRefresh.closed()
        web.destroy()
        super.onDestroy()
    }
}
