package net.wzmn.wrappli.manager

import android.content.Context
import java.io.File
import net.wzmn.wrappli.webmanifest.Json
import net.wzmn.wrappli.webmanifest.UserAgents

/**
 * The settings new apps start with, chosen in Wrappli's settings ("Default settings for apps"), and the
 * changes made there since they were last applied, so they can be applied to the apps that exist.
 *
 * Kept next to the app records (in the backup, and in Android's backup), as a record of its own
 * ([AppRecord]: the same settings, the same JSON) plus the extensions turned on in new apps. Its file
 * names do not end in `.json`, so it is never taken for an app.
 */
object AppDefaults {
    private const val FILE = "_defaults.settings"
    private const val BASE = "_defaults-base.settings"
    private const val EXTENSIONS = "defaultExtensions"

    /** The defaults: the settings as a record, and the extensions on in new apps. */
    data class Defaults(val record: AppRecord, val extensions: Set<String>)

    /**
     * What one line of the changes stands for: the settings it covers (record keys), changed and
     * applied together. Extensions are lines of their own: `ext:<id>`.
     */
    val GROUPS: Map<String, List<String>> = linkedMapOf(
        "menu" to listOf("headerShown", "headerTap", "headerPull", "menuHidden"),
        "bars" to listOf("fullScreen", "keepNavigationBar"),
        "showAddress" to listOf("showAddress"),
        "cameraSpace" to listOf("cameraSpace", "cameraSpaceTall"),
        "tvLinks" to listOf("tvLinks"),
        "pull" to listOf("pullOn", "pullAction"),
        "readerAlways" to listOf("readerAlways"),
        "readerLinks" to listOf("readerLinks"),
        "askDownload" to listOf("askDownload"),
        "autoRefresh" to listOf("autoRefresh", "autoRefreshEvery", "autoRefreshBackground", "autoRefreshHidden"),
        "autoRefreshSaver" to listOf("autoRefreshSaver"),
        "theme" to listOf("theme"),
        "language" to listOf("language"),
        "darkenSites" to listOf("darkenSites"),
        "backgroundPlay" to listOf("backgroundPlay"),
        "pictureInPicture" to listOf("pictureInPicture"),
        "videoTurn" to listOf("videoTurn"),
        "screenOrientation" to listOf("screenOrientation"),
        "blockedPermissions" to listOf("blockedPermissions"),
        "clearOnOpen" to listOf("clearOnOpen"),
        "otherSitesBrowser" to listOf("otherSitesBrowser", "otherSubdomains"),
        "incognito" to listOf("incognito"),
        "passkeys" to listOf("passkeys"),
        "passwords" to listOf("passwords", "passwordsAuto"),
        "blockAds" to listOf("blockAds"),
        "safeBrowsing" to listOf("safeBrowsing"),
        "appLock" to listOf("appLock", "appLockAfter"),
        "userAgent" to listOf("userAgentMode", "userAgentCustom"),
        "offline" to listOf("offlineCopy", "offlineOnly"),
    )

    const val EXT = "ext:"

    private fun dir(ctx: Context) = File(ctx.filesDir, "apps").apply { mkdirs() }

    /** A record that is no app: only its settings mean something. */
    private fun blank() = AppRecord(
        packageName = "defaults", label = "", startUrl = "", scope = "", display = "standalone",
        themeColor = null, backgroundColor = null, iconMaskable = false, versionCode = 0,
        needsMetadata = false, site = SiteSnapshot(null, null, null, null), createdAt = 0, updatedAt = 0,
    )

    /** Before anything was chosen here: what a new app has always started with ([Draft]); ad blocking follows Wrappli's. */
    private fun initial() = Defaults(blank().withSettings(Draft("")).copy(blockAds = null), emptySet())

    @Synchronized fun current(ctx: Context): Defaults = read(File(dir(ctx), FILE)) ?: initial()

    /** The defaults as they were when last applied (or when the changes were let go): what the changes are counted from. */
    @Synchronized fun base(ctx: Context): Defaults = read(File(dir(ctx), BASE)) ?: current(ctx)

    private fun read(f: File): Defaults? = runCatching {
        val m = Json.parseObject(f.readText())
        Defaults(AppStore.fromJson(m), (m[EXTENSIONS] as? List<*>).orEmpty().filterIsInstance<String>().toSet())
    }.getOrNull()

    private fun bytes(d: Defaults) = Json.write(AppStore.toJson(d.record) + (EXTENSIONS to d.extensions.sorted())).toByteArray()

    private fun write(ctx: Context, name: String, d: Defaults) {
        val f = File(dir(ctx), name)
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeBytes(bytes(d))
        check(tmp.renameTo(f)) { "could not write ${f.name}" }
    }

    /** A change on the defaults screen. The first change keeps what was there before, to count the changes from. */
    @Synchronized fun save(ctx: Context, d: Defaults) {
        if (!File(dir(ctx), BASE).exists()) write(ctx, BASE, current(ctx))
        write(ctx, FILE, d)
    }

    /** The changes are undone: the defaults go back to what they were when last applied. */
    @Synchronized fun discard(ctx: Context) {
        val was = read(File(dir(ctx), BASE)) ?: return
        write(ctx, FILE, was)
    }

    /** The changes are applied, or let go: counted from now on. */
    @Synchronized fun settle(ctx: Context) = write(ctx, BASE, current(ctx))

    private fun values(r: AppRecord) = AppStore.toJson(r)

    /** The lines that changed since [base], in the order of the pages; extensions last. */
    @Synchronized fun changes(ctx: Context): List<String> {
        val now = current(ctx)
        val was = base(ctx)
        val a = values(now.record)
        val b = values(was.record)
        val settings = GROUPS.filter { (_, keys) -> keys.any { a[it] != b[it] } }.keys
        val ext = (now.extensions + was.extensions).filter { (it in now.extensions) != (it in was.extensions) }.sorted().map { EXT + it }
        return settings.toList() + ext
    }

    /** Every line there is: for "all the default settings". */
    fun everything(ctx: Context): List<String> = GROUPS.keys.toList() + ExtensionStore.list(ctx).map { EXT + it.id }

    /**
     * [r] with the settings of [lines] taken from [d]. Ad blocking left to Wrappli's own setting in the
     * defaults is not forced on the app.
     */
    fun applyTo(r: AppRecord, d: Defaults, lines: Collection<String>, was: Defaults? = null): AppRecord {
        val m = values(r).toMutableMap()
        val dm = values(d.record)
        for (line in lines) for (k in GROUPS[line].orEmpty()) {
            if (k == "blockAds" && dm[k] == null) continue
            // Applying the changes: only the kinds blocked or allowed since, the app's own others stay.
            if (k == "blockedPermissions" && was != null) {
                val now = d.record.blockedPermissions
                val before = was.record.blockedPermissions
                m[k] = ((r.blockedPermissions - (before - now)) + (now - before)).sorted()
                continue
            }
            m[k] = dm[k]
        }
        // Through JSON, as a record read from its file: the same types fromJson expects.
        return AppStore.fromJson(Json.parseObject(Json.write(m)))
    }

    /** The starting values of a new app ([Draft], or any form of the same settings). */
    fun fill(ctx: Context, s: AppSettingsState) {
        val r = current(ctx).record
        s.theme = r.theme; s.darkenSites = r.darkenSites; s.backgroundPlay = r.backgroundPlay; s.pictureInPicture = r.pictureInPicture; s.videoTurn = r.videoTurn
        s.screenOrientation = r.screenOrientation
        s.fullScreen = r.fullScreen; s.safeBrowsing = r.safeBrowsing; s.keepNavigationBar = r.keepNavigationBar
        s.readerAlways = r.readerAlways; s.readerLinks = r.readerLinks; s.askDownload = r.askDownload; s.tvLinks = r.tvLinks; s.clearOnOpen = r.clearOnOpen
        s.otherSitesBrowser = r.otherSitesBrowser; s.otherSubdomains = r.otherSubdomains; s.incognito = r.incognito; s.passkeys = r.passkeys; s.passwords = r.passwords; s.passwordsAuto = r.passwordsAuto
        s.autoRefresh = r.autoRefresh; s.autoRefreshEvery = r.autoRefreshEvery; s.autoRefreshBackground = r.autoRefreshBackground
        s.autoRefreshHidden = r.autoRefreshHidden; s.autoRefreshSaver = r.autoRefreshSaver; s.headerTap = r.headerTap; s.headerPull = r.headerPull; s.menuHidden = r.menuHidden
        s.offlineCopy = r.offlineCopy; s.offlineOnly = r.offlineOnly; s.cameraSpace = r.cameraSpace; s.cameraSpaceTall = r.cameraSpaceTall
        s.appLock = r.appLock; s.appLockAfter = r.appLockAfter; s.language = r.language; s.blockedPermissions = r.blockedPermissions
        s.userAgentMode = r.userAgentMode; s.userAgentCustom = r.userAgentCustom.orEmpty()
        r.headerShown?.let { s.headerShown = it }
        r.showAddress?.let { s.showAddress = it }
        r.pullAction?.let { s.pullAction = it }
        r.pullOn?.let { s.pullOn = it }
        // On only while Wrappli blocks ads at all, as a new app's switch always starts.
        r.blockAds?.let { s.blockAds = it && AdBlock.isOn(ctx) }
    }

    /** The extensions to turn on in a new app. Only those still added to Wrappli. */
    fun extensionsFor(ctx: Context): Set<String> {
        val have = ExtensionStore.list(ctx).map { it.id }.toSet()
        return current(ctx).extensions.filter { it in have }.toSet()
    }

    /** For the backup: the defaults' files by name ([AppStore.exportFiles] keeps them by the same names). */
    fun isFile(name: String) = name == FILE || name == BASE
}

/** [this] record with the settings of [s] (a form of them: a new app's, an app's, the defaults'). */
internal fun AppRecord.withSettings(s: AppSettingsState): AppRecord = copy(
    theme = s.theme, darkenSites = s.darkenSites, backgroundPlay = s.backgroundPlay, pictureInPicture = s.pictureInPicture, videoTurn = s.videoTurn,
    screenOrientation = s.screenOrientation,
    fullScreen = s.fullScreen, safeBrowsing = s.safeBrowsing, keepNavigationBar = s.keepNavigationBar,
    readerAlways = s.readerAlways, readerLinks = s.readerLinks, askDownload = s.askDownload, tvLinks = s.tvLinks, clearOnOpen = s.clearOnOpen,
    otherSitesBrowser = s.otherSitesBrowser, otherSubdomains = s.otherSubdomains, incognito = s.incognito, passkeys = s.passkeys, passwords = s.passwords, passwordsAuto = s.passwordsAuto,
    autoRefresh = s.autoRefresh, autoRefreshEvery = s.autoRefreshEvery, autoRefreshBackground = s.autoRefreshBackground,
    autoRefreshHidden = s.autoRefreshHidden, autoRefreshSaver = s.autoRefreshSaver, headerTap = s.headerTap, headerPull = s.headerPull, menuHidden = s.menuHidden,
    offlineCopy = s.offlineCopy, offlineOnly = s.offlineOnly, cameraSpace = s.cameraSpace, cameraSpaceTall = s.cameraSpaceTall,
    appLock = s.appLock, appLockAfter = s.appLockAfter, language = s.language, blockedPermissions = s.blockedPermissions,
    userAgentMode = if (s.userAgentMode == UserAgents.MODE_CUSTOM && s.userAgentCustom.isBlank()) UserAgents.MODE_CHROME else s.userAgentMode,
    userAgentCustom = s.userAgentCustom.trim().takeIf { s.userAgentMode == UserAgents.MODE_CUSTOM && it.isNotEmpty() },
    headerShown = s.headerShown, showAddress = s.showAddress, pullAction = s.pullAction, pullOn = s.pullOn, blockAds = s.blockAds,
)
