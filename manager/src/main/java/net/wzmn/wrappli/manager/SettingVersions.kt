package net.wzmn.wrappli.manager

/**
 * Which apps take which settings from Wrappli without being built again, by the number of the
 * last [TemplateNotes] note their build had ([AppRecord.notesSeen]). An app too old for a setting
 * (or for one value of it) shows it as needing an update; it never gets a value it would ignore.
 *
 * When the apps learn a new setting, or a new value of one: add a note in [TemplateNotes], and
 * record its number here. `SettingVersionsTest` fails when a setting has no number here, or one
 * past the last note.
 */
object SettingVersions {
    /** From this note on, the apps take settings from Wrappli at all. */
    const val LIVE = 19

    /** Settings the apps take without a new APK: the keys of their live config. */
    val LIVE_KEYS = setOf(
        "startUrl", "scope", "themeColor", "backgroundColor", "needsMetadata", "menuStyle", "desktop",
        "userAgentMode", "userAgentCustom", "blockedPermissions", "theme", "darkenSites",
        "backgroundPlay", "pictureInPicture", "videoTurn", "screenOrientation", "headerShown", "showAddress", "pullAction", "blockAds", "pullKind",
        "fullScreen", "safeBrowsing", "keepNavigationBar", "cameraSpace", "cameraSpaceTall", "appLock", "appLockAfter", "language",
        "userScripts", "readerAlways", "readerLinks", "askDownload", "tvLinks", "clearOnOpen", "autoRefresh", "autoRefreshEvery", "autoRefreshBackground", "autoRefreshSaver", "autoRefreshHidden", "headerTap", "headerPull", "menuHidden", "extensions", "offlineCopy", "offlineOnly", "otherSitesBrowser", "otherSubdomains", "linkExceptions", "incognito", "passkeys", "passwords", "passwordsAuto",
    )

    /** What the app keeps itself (site permissions, certificates, text size) is shown in Wrappli. */
    const val SITE_DATA = "siteData"

    /** Wrappli can allow or block a site's permission in the app (not only forget it). */
    const val SET_PERMISSION = "setPermission"

    /** The menu and the system bars are separate choices: the header bar or the two-finger tap also in full screen. */
    const val SCREEN_COMBOS = "screenCombos"

    /** Since which note: settings (and features) newer than [LIVE]. */
    val SINCE = mapOf(
        "headerShown" to 20, "showAddress" to 20, "pullAction" to 20, "blockAds" to 20, "pullKind" to 22, "fullScreen" to 37, "safeBrowsing" to 41, "keepNavigationBar" to 42, "cameraSpace" to 52, "cameraSpaceTall" to 52, "appLock" to 43, "appLockAfter" to 43, "language" to 44, "userScripts" to 46, "readerAlways" to 53, "readerLinks" to 53, "tvLinks" to 54, "autoRefresh" to 54, "autoRefreshEvery" to 54, "autoRefreshBackground" to 54, "clearOnOpen" to 55, "autoRefreshSaver" to 58, "extensions" to 61, "offlineCopy" to 73, "offlineOnly" to 73, "autoRefreshHidden" to 76, "headerTap" to 78, "headerPull" to 81, "menuHidden" to 82, "otherSitesBrowser" to 84, "incognito" to 85, "passkeys" to 88, "passwords" to 89, "passwordsAuto" to 91, "videoTurn" to 93, "otherSubdomains" to 95, "linkExceptions" to 95, "askDownload" to 105, "screenOrientation" to 107,
        SITE_DATA to 21, SET_PERMISSION to 24, SCREEN_COMBOS to 79,
    )

    /** Since which note: values added to a setting later than the setting itself ("key:value"). */
    val VALUE_SINCE = mapOf<String, Int>()

    fun supported(notesSeen: Int, key: String, value: String? = null): Boolean {
        if (notesSeen < LIVE) return false
        if (notesSeen < (SINCE[key] ?: LIVE)) return false
        if (value != null && notesSeen < (VALUE_SINCE["$key:$value"] ?: 0)) return false
        return true
    }
}
