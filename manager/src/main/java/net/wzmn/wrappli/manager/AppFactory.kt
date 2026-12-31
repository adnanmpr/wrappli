package net.wzmn.wrappli.manager

import net.wzmn.wrappli.webmanifest.PlainHttp
import net.wzmn.wrappli.webmanifest.LinkHandler
import android.content.Context
import android.content.pm.PackageManager
import net.wzmn.wrappli.apkengine.ApkEngine
import net.wzmn.wrappli.apkengine.ShellSpec
import net.wzmn.wrappli.webmanifest.CssColor
import net.wzmn.wrappli.webmanifest.Json
import java.io.File
import java.security.MessageDigest

/** Builds the APK for one app on the device, from the template embedded in the manager. */
object AppFactory {
    private const val TEMPLATE_ASSET = "template.apk"

    @Volatile private var version: String? = null

    /**
     * Identifies the embedded template: a hash of its bytes, so any change to the shell counts as
     * a new version without anyone bumping a number.
     */
    fun templateVersion(context: Context): String = version ?: context.assets.open(TEMPLATE_ASSET).use { input ->
        val md = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(64 * 1024)
        while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        md.digest().take(8).joinToString("") { "%02x".format(it) }
    }.also { version = it }

    @Volatile private var placeholder: net.wzmn.wrappli.apkengine.LauncherIcon? = null

    /** The icon an app without one of its own gets: the template's (as the launcher shows it). */
    fun placeholderIcon(context: Context): net.wzmn.wrappli.apkengine.LauncherIcon? = placeholder ?: try {
        val f = File(context.cacheDir, "template-icon.apk")
        context.assets.open(TEMPLATE_ASSET).use { input -> f.outputStream().use { input.copyTo(it) } }
        try { ApkEngine.placeholderIcon(f) } finally { f.delete() }
    } catch (_: Exception) {
        null
    }?.also { placeholder = it }

    fun build(context: Context, record: AppRecord, iconPng: ByteArray?): File {
        val dir = File(context.cacheDir, "build").apply { mkdirs() }
        // One per app: several are built at the same time ("Update all").
        val template = File(dir, "${record.packageName}.template")
        context.assets.open(TEMPLATE_ASSET).use { input -> template.outputStream().use { input.copyTo(it) } }

        val config = config(context, record)
        val icon = iconPng?.let { Icons.launcherIcon(it, record.iconMaskable, record.effectiveIconBackground, record.iconShape, record.iconBackground != null, record.iconScale, record.iconCutout, record.iconTint, record.iconTintMode) }?.let { i ->
            // The logo in one color: the user's choice, or for launchers that paint all icons so, when it is clear.
            val shape = runCatching { ThemedIcon.of(i, record.minimalLook?.flat == true) }.getOrNull()
            if (shape == null || !(record.iconWallpaper || shape.clear)) i
            else if (record.iconWallpaper && record.iconPlate != null && record.iconInk != null) {
                // The user's own colors are painted into the icon itself; the wallpaper's are read by Android from the one-color layer.
                val own = ThemedIcon.shown(context, i, record.minimalLook)
                net.wzmn.wrappli.apkengine.LauncherIcon(own.foregroundPng, own.backgroundPng, shape.png)
            } else net.wzmn.wrappli.apkengine.LauncherIcon(i.foregroundPng, i.backgroundPng, shape.png, alwaysWallpaper = record.iconWallpaper)
        }
        val spec = ShellSpec(
            packageName = record.packageName,
            label = record.label,
            versionCode = record.versionCode,
            configJson = Json.write(config).toByteArray(),
            linkHost = android.net.Uri.parse(record.startUrl).host!!,
            linkSchemes = record.linkSchemes,
            extraHosts = record.filterHosts,
            fileTypes = record.fileHandlers.flatMap { h -> h.androidTypes { android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(it) } },
            cleartext = record.plainHttp != PlainHttp.OFF,
            assets = record.localFile?.let { AppStore.html(context, record.packageName) }?.let { mapOf("site/index.html" to it) }.orEmpty(),
            icon = icon,
            splashIconBackground = icon?.let { solidColor(it.backgroundPng) },
        )
        val out = File(dir, "${record.packageName}.apk")
        try { ApkEngine.build(template, spec, KeyRepository.getOrCreate(context), out) } finally { template.delete() }
        return out
    }

    /**
     * The icon background's color when it is one color, for Android's opening screen: told it, Android shows the whole icon
     * there. Left to itself it drops a background near the screen's color (a dark red on the dark screen) and shows the bare logo.
     * A picture as background (several colors) is drawn whole anyway; a see-through one is left as it is.
     */
    private fun solidColor(png: ByteArray): Int? {
        val bmp = android.graphics.BitmapFactory.decodeByteArray(png, 0, png.size) ?: return null
        val n = 24
        val small = android.graphics.Bitmap.createScaledBitmap(bmp, n, n, true)
        val px = IntArray(n * n).also { small.getPixels(it, 0, n, 0, 0, n, n) }
        if (small !== bmp) small.recycle()
        bmp.recycle()
        val first = px[n * n / 2]
        if (first ushr 24 < 250) return null
        fun near(c: Int) = c ushr 24 >= 250 && listOf(16, 8, 0).all { sh -> kotlin.math.abs((c shr sh and 255) - (first shr sh and 255)) <= 12 }
        return if (px.all(::near)) first or 0xff000000.toInt() else null
    }

    /** The app's settings, as written into its `assets/wrapp.json`. */
    private fun config(context: Context, record: AppRecord): Map<String, Any?> = mapOf(
        "name" to record.label,
        "startUrl" to record.startUrl,
        "scope" to record.scope,
        "display" to record.display,
        "themeColor" to record.themeColor?.let(CssColor::toHex),
        "backgroundColor" to record.backgroundColor?.let(CssColor::toHex),
        "managerPackage" to context.packageName,
        "managerCertSha256" to ownCertSha256(context),
        "needsMetadata" to record.needsMetadata,
        "menuStyle" to record.menuStyle,
        "desktop" to record.desktop,
        "plainHttp" to record.plainHttp,
        "userAgentMode" to record.userAgentMode,
        "userAgentCustom" to record.userAgentCustom,
        "blockedPermissions" to record.blockedPermissions.sorted(),
        "theme" to record.theme,
        "darkenSites" to record.darkenSites,
        "backgroundPlay" to record.backgroundPlay,
        "pictureInPicture" to record.pictureInPicture,
        "videoTurn" to record.videoTurn,
        "screenOrientation" to record.screenOrientation,
        "siteOrientation" to record.siteOrientation,
        "fullScreen" to record.fullScreen,
        "safeBrowsing" to record.safeBrowsing,
        "keepNavigationBar" to record.keepNavigationBar,
        "readerAlways" to record.readerAlways,
        "autoRefresh" to record.autoRefresh,
        "autoRefreshBackground" to record.autoRefreshBackground,
        "autoRefreshSaver" to record.autoRefreshSaver,
        "autoRefreshHidden" to record.autoRefreshHidden,
        "headerTap" to record.headerTap,
        "headerPull" to record.headerPull,
        "menuHidden" to record.menuHidden,
        "localFile" to (record.localFile != null),
        "autoRefreshEvery" to record.autoRefreshEvery,
        "readerLinks" to record.readerLinks,
        "askDownload" to record.askDownload,
        "tvLinks" to record.tvLinks,
        "clearOnOpen" to record.clearOnOpen,
        "otherSitesBrowser" to record.otherSitesBrowser,
        "otherSubdomains" to record.otherSubdomains,
        "linkExceptions" to net.wzmn.wrappli.webmanifest.LinkException.toJson(record.linkExceptions),
        "incognito" to record.incognito,
        "passkeys" to record.passkeys,
        "passwords" to record.passwords,
        "passwordsAuto" to record.passwordsAuto,
        "offlineCopy" to record.offlineCopy,
        "offlineOnly" to record.offlineOnly,
        "cameraSpace" to record.cameraSpace,
        "cameraSpaceTall" to record.cameraSpaceTall,
        "appLock" to record.appLock,
        "appLockAfter" to record.appLockAfter,
        "language" to record.language,
        // Only the scripts' hash: the app fetches the list itself when it changed (ShellLinkProvider "userScripts").
        "userScripts" to AppStore.userScriptsHash(context, record.packageName),
        // Apps from before note 70 cannot read a shared one's mark, and would drop it.
        "extensions" to ExtensionStore.configOf(context, record.packageName, sharedKnown = record.notesSeen >= 70),
        "headerShown" to record.headerShown,
        "showAddress" to record.showAddress,
        "pullAction" to record.effectivePull,
        // What pulling down does when on (also while off): the menu names its switch after it.
        "pullKind" to record.pullAction?.takeIf { it != PullAction.NONE },
        "blockAds" to record.blockAds,
        "linkHandlers" to LinkHandler.toJson(record.linkHandlers),
        // The hosts written into this build's manifest (the app opens their links).
        "extraHosts" to record.extraHosts.filter { it in record.filterHosts },
        // Addresses opened as the app's own (the user's, and the site's once each host confirms it).
        "userHosts" to record.userHosts,
        "siteHosts" to record.siteHosts,
        "fileHandlers" to net.wzmn.wrappli.webmanifest.FileHandler.toJson(record.fileHandlers),
        // Only patterns this build registered the scheme of, on hosts it opens.
        "linkPatterns" to net.wzmn.wrappli.webmanifest.LinkPattern.toJson(record.registeredPatterns),
    )

    /**
     * The settings an app built from the current template takes without a new APK (its
     * `ShellConfig.LIVE_KEYS`), as sent through [ShellLinkProvider].
     */
    fun liveConfig(context: Context, record: AppRecord): String =
        Json.write(config(context, record).filterKeys { it in SettingVersions.LIVE_KEYS })


    /** The certificate the manager itself is signed with, so the apps can check who they talk to. */
    private fun ownCertSha256(context: Context): String {
        val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        val signer = info.signingInfo!!.apkContentsSigners.first()
        return MessageDigest.getInstance("SHA-256").digest(signer.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}
