package net.wzmn.wrappli.shell

import android.content.Context
import android.net.Uri
import net.wzmn.wrappli.webmanifest.PlainHttp
import net.wzmn.wrappli.webmanifest.SiteLogin
import net.wzmn.wrappli.webmanifest.CssColor
import net.wzmn.wrappli.webmanifest.Json
import net.wzmn.wrappli.webmanifest.LinkHandler

/**
 * Per-app settings. Read from the APK's own `assets/wrapp.json`, written by the manager, and
 * then from the settings the manager sent since ([LIVE_FILE]): those that need no new APK
 * ([LIVE_KEYS]), so changing them does not reinstall the app.
 */
data class ShellConfig(
    val name: String,
    /** Without the login it may have been written with: that is [login]. */
    val startUrl: Uri,
    val scope: Uri,
    val themeColor: Int?,
    val backgroundColor: Int?,
    /** The manager that built this app, and the SHA-256 of its signing certificate (hex). */
    val managerPackage: String?,
    val managerCertSha256: String?,
    /** The manager could not read the site when it built this app (e.g. behind a VPN or a login). */
    val needsMetadata: Boolean,
    /** Where the page menu lives: [MENU_HEADER], [MENU_TAB_TOP], [MENU_TAB_BOTTOM] or [MENU_NONE]. */
    val menuStyle: String,
    /** Present the app as a desktop browser: user agent and a wide page. */
    val desktop: Boolean = false,
    /** Unencrypted connections the pages may make: [PlainHttp] (local only: [LocalNetwork]). */
    val plainHttp: String = PlainHttp.OFF,
    /** [net.wzmn.wrappli.webmanifest.UserAgents] mode, and the custom string for MODE_CUSTOM. */
    val userAgentMode: String = net.wzmn.wrappli.webmanifest.UserAgents.MODE_CHROME,
    val userAgentCustom: String? = null,
    /** Kinds of site permission turned off for this app in Wrappli ("camera", "microphone", "location", "drm"). */
    val blockedPermissions: Set<String> = emptySet(),
    /** "system", "light" or "dark": the app's look, and what sites see as the preferred color scheme. */
    val theme: String = "system",
    /** Let the WebView darken sites that have no dark design of their own (when the theme is dark). */
    val darkenSites: Boolean = false,
    /** Keep the page running when the app is left: audio and video go on. */
    val backgroundPlay: Boolean = false,
    /** A full-screen video goes on in a floating window (picture-in-picture) when the app is left. */
    val pictureInPicture: Boolean = true,
    /** How the screen turns for a video in full screen: [Fullscreen.BY_VIDEO], [Fullscreen.BY_TILT] or [Fullscreen.BY_PHONE]. */
    val videoTurn: String = Fullscreen.BY_VIDEO,
    /** [ScreenTurn]: by the site, by the phone's auto-rotate, or always one way. */
    val screenOrientation: String = ScreenTurn.SITE,
    /** The manifest's `orientation` when the app was made; the app's own later reading comes before it. */
    val siteOrientation: String? = null,
    /** The app covers the whole screen: Android's bars hidden, the floating menu button instead of the header bar. */
    val fullScreen: Boolean = false,
    /** In full screen, keep Android's navigation bar (only the status bar is hidden). */
    val keepNavigationBar: Boolean = false,
    /** In full screen, a strip keeps the page clear of the camera cut-out: "" none, or its color ("page", "app", "black"). */
    val cameraSpace: String = "",
    /** The strip as tall as the status bar, not just past the camera. */
    val cameraSpaceTall: Boolean = false,
    /** App lock ([AppLock]): the app opens only after the phone's biometrics or screen lock. */
    val appLock: Boolean = false,
    /** Seconds away from the app before it locks again; 0 = as soon as it is left. */
    val appLockAfter: Int = 0,
    /** The app's language chosen in Wrappli ([AppLanguage]); "" = like the phone. */
    val language: String = "",
    /** Google Safe Browsing in the app's pages (it checks addresses with Google; needs Google Play services). */
    val safeBrowsing: Boolean = false,
    /** Sites may keep passkeys in the app ([Passkeys]). */
    val passkeys: Boolean = false,
    /** The app offers to save and fill passwords ([Passwords]). */
    val passwords: Boolean = false,
    /** With one account kept for the site, the unlock question opens by itself at its sign-in form. */
    val passwordsAuto: Boolean = false,
    /** Other kinds of links the app opens, and the site address each one goes to. */
    val linkHandlers: List<LinkHandler> = emptyList(),
    /** Other hosts of the site this build opens links of ([OtherAddresses]). */
    val extraHosts: List<String> = emptyList(),
    /** Addresses the user added in Wrappli: opened as the app's own ([AppHosts]). */
    val userHosts: List<String> = emptyList(),
    /** Addresses the site names in its manifest: the app's own once each confirms it ([AppHosts]). */
    val siteHosts: List<String> = emptyList(),
    /** The kinds of files this build opens: those the site takes and the user chose. */
    val fileHandlers: List<net.wzmn.wrappli.webmanifest.FileHandler> = emptyList(),
    /** App links learned from those hosts' pages, each back to its web address ([OtherAddresses]). */
    val linkPatterns: List<net.wzmn.wrappli.webmanifest.LinkPattern> = emptyList(),
    /**
     * Set in Wrappli's settings for this app; null: not set there yet, the app's own earlier choice
     * (its prefs) holds. The header bar, the address in it, what pulling down does ([PULL_REFRESH]…),
     * ad blocking in this app.
     */
    val headerShown: Boolean? = null,
    val showAddress: Boolean? = null,
    val pullAction: String? = null,
    val blockAds: Boolean? = null,
    /** Reader view by itself ([AutoReader]): on every page; on pages reached from a link in it. */
    val readerAlways: Boolean = false,
    val readerLinks: Boolean = true,
    /** [Downloads]: asks before a file the site offers is downloaded. */
    val askDownload: Boolean = true,
    /** [TvRemote]: the arrows jump between links, or move a pointer. */
    val tvLinks: Boolean = true,
    /** Opening the app from its icon takes its notifications away ([WebPush.clearShown]). */
    val clearOnOpen: Boolean = false,
    /** Tapped links to other sites open in the browser when no other app takes them. */
    val otherSitesBrowser: Boolean = false,
    /** With [otherSitesBrowser]: other addresses of this site's own domain count as other sites too. */
    val otherSubdomains: Boolean = false,
    /** Addresses whose links always open outside the app, or always in it. */
    val linkExceptions: List<net.wzmn.wrappli.webmanifest.LinkException> = emptyList(),
    /** Nothing the sites keep outlives a run of the app (Incognito). */
    val incognito: Boolean = false,
    /** [Offline]: without a connection, what was loaded before. */
    val offlineCopy: Boolean = false,
    /** [Offline]: never to the network. */
    val offlineOnly: Boolean = false,
    /** [AutoRefresh]: every this many seconds; also while the app is closed. */
    val autoRefresh: Boolean = false,
    val autoRefreshEvery: Int = 60,
    val autoRefreshBackground: Boolean = false,
    val autoRefreshSaver: Boolean = false,
    /** Only while the app is not on the screen ([AutoRefresh]). */
    val autoRefreshHidden: Boolean = false,
    /** Header bar hidden, with no menu button: a quick two-finger tap brings it over the page. */
    val headerTap: Boolean = false,
    /** Header bar hidden, with no menu button: a long pull down at the top of the page brings it ([PageRefreshLayout.headerPull]). */
    val headerPull: Boolean = false,
    /** Header bar hidden and no menu button: [headerTap] and [headerPull] each on or off (neither: settings from the icon's long press). */
    val menuHidden: Boolean = false,
    /** Made from an HTML file inside the app ([LocalFile]), not a site. */
    val localFile: Boolean = false,
    /** What pulling down does when it is on (refresh or reader), also while it is off. */
    val pullKind: String? = null,
    /** SHA-256 of the app's user scripts as Wrappli keeps them ([UserScriptRunner]); "" = none. */
    val userScripts: String = "",
    /** The app's extensions ([Extensions]): `id:sha256` of each package, `id:` for one turned off, separated by commas. */
    val extensions: String = "",
    /** The user name and password written in the app's address, for when the site asks ([PageClient]). */
    val login: SiteLogin? = null,
    /** The live settings this config was read with (raw text, "" for none): to notice a change. */
    val live: String = "",
) {
    /** Whether sites in this app may ask for this kind at all. */
    fun permissionAllowed(kind: String) = kind !in blockedPermissions

    /**
     * A URL is in scope when it has the same origin as [scope] and its path starts with the
     * scope's path, like the Web App Manifest's "navigation scope". The host with and without
     * `www.` counts as the same (yad2.co.il sends to www.yad2.co.il: the app never read its site).
     */
    fun inScope(url: Uri): Boolean {
        // https, or http for an app whose own address is http (a device at home).
        if (!url.scheme.equals("https", ignoreCase = true) && !url.scheme.equals(scope.scheme, ignoreCase = true)) return false
        fun bare(h: String?) = h?.lowercase()?.removePrefix("www.")
        if (bare(url.host) != bare(scope.host)) return false
        if (url.effectivePort() != scope.effectivePort()) return false
        val scopePath = scope.path.orEmpty().ifEmpty { "/" }
        return url.path.orEmpty().ifEmpty { "/" }.startsWith(scopePath)
    }

    companion object {
        private const val ASSET = "wrapp.json"
        const val MENU_HEADER = "header"
        const val PULL_REFRESH = "refresh"
        const val PULL_READER = "reader"
        const val PULL_NONE = "none"
        const val MENU_NONE = "none"
        /** A floating half-circle button on the top / bottom edge of the page ([MenuTab]). */
        const val MENU_TAB_TOP = "tabTop"
        const val MENU_TAB_BOTTOM = "tabBottom"

        private const val LIVE_FILE = "live-config.json"

        /**
         * What the manager may change without a new APK. Not the name, icon, the kinds of links
         * opened, or unencrypted connections: Android reads those from the APK itself. The address
         * may change only within the same host (the "open links" filter names the host).
         */
        val LIVE_KEYS = setOf(
            "startUrl", "scope", "themeColor", "backgroundColor", "needsMetadata", "menuStyle", "desktop",
            "userAgentMode", "userAgentCustom", "blockedPermissions", "theme", "darkenSites",
            "backgroundPlay", "pictureInPicture", "videoTurn", "screenOrientation", "headerShown", "showAddress", "pullAction", "blockAds", "pullKind",
            "fullScreen", "safeBrowsing", "keepNavigationBar", "cameraSpace", "cameraSpaceTall", "appLock", "appLockAfter", "language",
            "userScripts", "readerAlways", "readerLinks", "askDownload", "tvLinks", "clearOnOpen", "autoRefresh", "autoRefreshEvery", "autoRefreshBackground", "autoRefreshSaver", "autoRefreshHidden", "headerTap", "headerPull", "menuHidden", "extensions", "offlineCopy", "offlineOnly", "otherSitesBrowser", "otherSubdomains", "linkExceptions", "incognito", "passkeys", "passwords", "passwordsAuto",
        )

        private fun liveFile(context: Context) = java.io.File(context.filesDir, LIVE_FILE)

        /**
         * The live settings as stored now ("" for none). Ones kept from before the app was last
         * installed are older than what the new APK was built with: not used.
         */
        fun liveText(context: Context): String = runCatching {
            val f = liveFile(context).takeIf { it.isFile } ?: return@runCatching null
            @Suppress("DEPRECATION")
            val installed = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
            if (f.lastModified() < installed) null else f.readText()
        }.getOrNull().orEmpty()

        /** Keeps the settings the manager sent. @return true if they differ from the ones kept. */
        fun storeLive(context: Context, text: String): Boolean {
            if (text.length > 64 * 1024 || runCatching { Json.parseObject(text) }.isFailure) return false
            if (text == liveText(context)) return false
            // Already what the APK says (no live settings yet): nothing to keep.
            if (liveText(context).isEmpty() && same(context, text)) return false
            val f = liveFile(context)
            val tmp = java.io.File(f.path + ".tmp")
            tmp.writeText(text)
            return tmp.renameTo(f)
        }

        /** [text]'s settings are those the APK already has. */
        private fun same(context: Context, text: String): Boolean = runCatching {
            val base = context.assets.open(ASSET).use { Json.parseObject(it.readBytes().decodeToString()) }
            Json.parseObject(text).all { (k, v) -> k !in LIVE_KEYS || base[k] == v }
        }.getOrDefault(false)

        fun load(context: Context): ShellConfig {
            val base = context.assets.open(ASSET).use { Json.parseObject(it.readBytes().decodeToString()) }
            val liveText = liveText(context)
            val json = base.toMutableMap()
            runCatching { Json.parseObject(liveText) }.getOrNull()?.let { live ->
                val host = Uri.parse(base["startUrl"] as String).host
                fun sameHost(v: Any?) = (v as? String)?.let { Uri.parse(it).host.equals(host, ignoreCase = true) } == true
                for ((k, v) in live) {
                    if (k !in LIVE_KEYS) continue
                    if ((k == "startUrl" || k == "scope") && !sameHost(v)) continue
                    json[k] = v
                }
            }
            val (address, login) = SiteLogin.split(json["startUrl"] as String)
            val start = Uri.parse(address)
            val scope = (json["scope"] as? String)?.takeIf { it.isNotEmpty() }?.let(Uri::parse)
                ?: start.buildUpon().path("/").clearQuery().fragment(null).build()
            return ShellConfig(
                name = json["name"] as? String ?: "",
                startUrl = start,
                login = login,
                scope = scope,
                themeColor = CssColor.parse(json["themeColor"] as? String),
                backgroundColor = CssColor.parse(json["backgroundColor"] as? String),
                managerPackage = json["managerPackage"] as? String,
                managerCertSha256 = json["managerCertSha256"] as? String,
                needsMetadata = json["needsMetadata"] == true,
                // "button" (a floating button, removed) and older configs get the header.
                menuStyle = when {
                    json["menuStyle"] in listOf(MENU_NONE, MENU_TAB_TOP, MENU_TAB_BOTTOM) -> json["menuStyle"] as String
                    json["menuButton"] == false -> MENU_NONE
                    else -> MENU_HEADER
                },
                desktop = json["desktop"] == true,
                plainHttp = PlainHttp.fromJson(json),
                theme = (json["theme"] as? String)?.takeIf { it in listOf("system", "light", "dark") } ?: "system",
                darkenSites = json["darkenSites"] == true,
                backgroundPlay = json["backgroundPlay"] == true,
                pictureInPicture = json["pictureInPicture"] != false,
                videoTurn = (json["videoTurn"] as? String)?.takeIf { it == Fullscreen.BY_TILT || it == Fullscreen.BY_PHONE } ?: Fullscreen.BY_VIDEO,
                screenOrientation = (json["screenOrientation"] as? String)?.takeIf { it in listOf(ScreenTurn.SYSTEM, ScreenTurn.PORTRAIT, ScreenTurn.LANDSCAPE) } ?: ScreenTurn.SITE,
                siteOrientation = json["siteOrientation"] as? String,
                blockedPermissions = (json["blockedPermissions"] as? List<*>).orEmpty().filterIsInstance<String>().toSet(),
                userAgentMode = json["userAgentMode"] as? String ?: net.wzmn.wrappli.webmanifest.UserAgents.MODE_CHROME,
                userAgentCustom = (json["userAgentCustom"] as? String)?.takeIf { it.isNotBlank() && it.length < 1024 && it.none { c -> c < ' ' } },
                linkHandlers = LinkHandler.fromJson(json["linkHandlers"]),
                extraHosts = (json["extraHosts"] as? List<*>).orEmpty().filterIsInstance<String>().map { it.lowercase() },
                userHosts = (json["userHosts"] as? List<*>).orEmpty().filterIsInstance<String>().mapNotNull(net.wzmn.wrappli.webmanifest.HostPatterns::normalize),
                fileHandlers = net.wzmn.wrappli.webmanifest.FileHandler.fromJson(json["fileHandlers"]),
                siteHosts = (json["siteHosts"] as? List<*>).orEmpty().filterIsInstance<String>().mapNotNull(net.wzmn.wrappli.webmanifest.HostPatterns::normalize),
                linkPatterns = net.wzmn.wrappli.webmanifest.LinkPattern.fromJson(json["linkPatterns"]),
                headerShown = json["headerShown"] as? Boolean,
                fullScreen = json["fullScreen"] == true,
                safeBrowsing = json["safeBrowsing"] == true,
                passkeys = json["passkeys"] == true,
                passwords = json["passwords"] == true,
                passwordsAuto = json["passwordsAuto"] == true,
                keepNavigationBar = json["keepNavigationBar"] == true,
                cameraSpace = json["cameraSpace"] as? String ?: "",
                cameraSpaceTall = json["cameraSpaceTall"] == true,
                appLock = json["appLock"] == true,
                appLockAfter = (json["appLockAfter"] as? Number)?.toInt() ?: 0,
                language = json["language"] as? String ?: "",
                showAddress = json["showAddress"] as? Boolean,
                // A value this version does not know (from a newer Wrappli): as if unset.
                pullAction = (json["pullAction"] as? String)?.takeIf { it in listOf(PULL_REFRESH, PULL_READER, PULL_NONE) },
                blockAds = json["blockAds"] as? Boolean,
                readerAlways = json["readerAlways"] == true,
                readerLinks = json["readerLinks"] != false,
                askDownload = json["askDownload"] != false,
                tvLinks = json["tvLinks"] != false,
                clearOnOpen = json["clearOnOpen"] == true,
                otherSitesBrowser = json["otherSitesBrowser"] == true,
                otherSubdomains = json["otherSubdomains"] == true,
                linkExceptions = net.wzmn.wrappli.webmanifest.LinkException.fromJson(json["linkExceptions"]),
                incognito = json["incognito"] == true,
                offlineCopy = json["offlineCopy"] == true || json["offlineOnly"] == true,
                offlineOnly = json["offlineOnly"] == true,
                autoRefresh = json["autoRefresh"] == true,
                autoRefreshEvery = ((json["autoRefreshEvery"] as? Number)?.toInt() ?: 60).coerceAtLeast(10),
                autoRefreshBackground = json["autoRefreshBackground"] == true,
                autoRefreshSaver = json["autoRefreshSaver"] == true,
                autoRefreshHidden = json["autoRefreshHidden"] == true,
                headerTap = json["headerTap"] == true,
                headerPull = json["headerPull"] == true,
                menuHidden = json["menuHidden"] == true,
                localFile = json["localFile"] == true,
                pullKind = (json["pullKind"] as? String)?.takeIf { it == PULL_REFRESH || it == PULL_READER },
                userScripts = (json["userScripts"] as? String)?.takeIf { it.matches(Regex("[0-9a-f]{64}")) } ?: "",
                extensions = json["extensions"] as? String ?: "",
                live = liveText,
            )
        }

        private fun Uri.effectivePort(): Int = if (port != -1) port else 443
    }
}
