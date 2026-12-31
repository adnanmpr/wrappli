package net.wzmn.wrappli.manager

import android.content.ContentProvider
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import net.wzmn.wrappli.apkengine.PackageNames
import net.wzmn.wrappli.webmanifest.Json
import net.wzmn.wrappli.webmanifest.SiteMetadata
import java.security.MessageDigest

/**
 * The channel through which generated apps talk to the manager.
 *
 * Exported without a permission on purpose: a `signature` permission would require the manager and
 * the apps to share a signing key, and they do not. Instead every call is checked here: the caller
 * must be one of our apps (package name and record) and be signed with the on-device key.
 */
class ShellLinkProvider : ContentProvider() {
    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val ctx = context ?: return null
        val caller = verifiedCaller() ?: return null
        val record = AppStore.get(ctx, caller) ?: return null
        return when (method) {
            "report" -> extras?.let { report(ctx, caller, record, it) }
            "largerIcon" -> { LargerIcons.answer(ctx, caller, extras ?: Bundle()); Bundle() }
            "status" -> {
                AppUsage.opened(ctx, record.packageName)
                val r = takeLocalSettings(ctx, record, extras)
                status(ctx, r).apply { putString("config", AppFactory.liveConfig(ctx, r)); OtherAppLinks.putInto(ctx, this) }
            }
            "prepareSettings" -> prepareSettings(ctx, record, extras?.getString("url"), extras?.getBoolean("adBlock") == true, extras?.getString("page"))
            "setSetting" -> setSetting(ctx, record, extras)
            // Settings that need no new APK, after Wrappli told the app they changed.
            "config" -> Bundle().apply { putString("config", AppFactory.liveConfig(ctx, record)) }
            "prepareUpdate" -> prepareUpdate(ctx, record, extras?.getString("url"))
            "ignore" -> ignore(ctx, record)
            "adblock" -> adBlock(ctx)
            "userScripts" -> Bundle().apply {
                AppStore.userScriptsFile(ctx, record.packageName).takeIf { it.isFile }?.let {
                    runCatching { android.os.ParcelFileDescriptor.open(it, android.os.ParcelFileDescriptor.MODE_READ_ONLY) }.getOrNull()
                }?.let { putParcelable("file", it) }
            }
            // Only one that is on in the calling app.
            "extension" -> Bundle().apply {
                val id = extras?.getString("id").orEmpty()
                if (ExtensionStore.isValidId(id) && ExtensionStore.isOn(ctx, record.packageName, id)) {
                    runCatching { android.os.ParcelFileDescriptor.open(ExtensionStore.file(ctx, id), android.os.ParcelFileDescriptor.MODE_READ_ONLY) }.getOrNull()?.let { putParcelable("file", it) }
                }
            }
            "extData" -> extras?.let { runCatching { ExtensionData.call(ctx, caller, it) }.getOrNull() }
            "otherAddresses" -> otherAddresses(ctx, record, extras)
            "linkPattern" -> linkPattern(ctx, record, extras)
            "pushResult" -> {
                extras?.getString("token")?.let { MozillaPush.result(ctx, caller, it, extras.getBoolean("shown"), extras.getString("detail").orEmpty()) }
                null
            }
            "refreshed" -> { SaverRefresh.finished(caller); null }
            "offline" -> OfflineCopy.answer(caller)
            "offlineInfo" -> { extras?.let { OfflineCopy.report(caller, it) }; null }
            // The list as it is now: an app may have been made or updated since this one was opened.
            "otherApps" -> Bundle().apply { OtherAppLinks.putInto(ctx, this) }
            "otherAppChoice" -> OtherAppLinks.fromApp(ctx, extras)
            "otherSiteChoice" -> OtherAppLinks.siteFromApp(ctx, extras)
            else -> null
        }
    }

    /**
     * The app found more addresses of its site and checked them itself
     * ([net.wzmn.wrappli.webmanifest.LinkDomains]): kept quietly and written into the app at its
     * next build; Android opens their links only once the user turns them on there. Answers with
     * every address Wrappli knows for the app, so it does not check them again.
     */
    private fun otherAddresses(ctx: Context, record: AppRecord, extras: Bundle?): Bundle {
        val host = android.net.Uri.parse(record.startUrl).host.orEmpty().lowercase()
        val got = extras?.getStringArrayList("hosts").orEmpty()
            .map { it.lowercase().trim() }
            .filter { it.matches(Regex("[a-z0-9-]+(\\.[a-z0-9-]+)+")) && it != host && it.length < 200 }
        val all = (record.extraHosts + got).distinct().take(net.wzmn.wrappli.apkengine.ApkEngine.HOST_SLOTS)
        if (all != record.extraHosts) AppStore.save(ctx, record.copy(extraHosts = all))
        return Bundle().apply { putStringArrayList("hosts", ArrayList((all + got).distinct())) }
    }

    /**
     * An app link the app learned from a page of an approved address
     * ([net.wzmn.wrappli.webmanifest.LinkPattern]). Taken only for an address the user approved;
     * the app registers its scheme at its next build.
     */
    private fun linkPattern(ctx: Context, record: AppRecord, extras: Bundle?): Bundle? {
        val p = net.wzmn.wrappli.webmanifest.LinkPattern(extras?.getString("app") ?: return null, extras.getString("web") ?: return null)
        if (!p.valid() || p.host !in record.extraHosts) return null
        if (record.linkPatterns.any { it == p } || record.linkPatterns.size >= 16) return Bundle()
        AppStore.save(ctx, record.copy(linkPatterns = record.linkPatterns + p))
        return Bundle()
    }

    /**
     * Ad blocking for the calling app: "version" (0 = off), and the files themselves, read-only:
     * "domains" (blocked domains, [net.wzmn.wrappli.webmanifest.DomainSet]) and "filters" (page
     * rules). The app maps them; it keeps no copy.
     */
    private fun adBlock(ctx: Context): Bundle {
        val out = Bundle()
        val version = AdBlock.version(ctx)
        out.putLong("version", version)
        if (version != 0L) {
            fun open(f: java.io.File) = f.takeIf { it.isFile }?.let {
                runCatching { android.os.ParcelFileDescriptor.open(it, android.os.ParcelFileDescriptor.MODE_READ_ONLY) }.getOrNull()
            }
            open(AdBlock.domainsFile(ctx))?.let { out.putParcelable("domains", it) }
            open(AdBlock.rulesFile(ctx))?.let { out.putParcelable("rules", it) } ?: AdBlock.makeRules(ctx)
            open(AdBlock.filtersFile(ctx))?.let { out.putParcelable("filters", it) }
        }
        return out
    }

    /**
     * What the manager can update in the calling app: the site's new details (waiting for the
     * user's OK), else a newer template. Empty bundle = nothing.
     */
    private fun status(ctx: Context, record: AppRecord): Bundle {
        val out = Bundle()
        var p = AppStore.pending(ctx).firstOrNull { it.packageName == record.packageName }
        // Waiting from before, and changing nothing visible (the same icon at a new address): take it quietly.
        if (p != null && siteChanges(ctx, record, p.site, AppStore.sameAsSiteIcon(ctx, record.packageName, AppStore.pendingIcon(ctx, record.packageName))).isEmpty()) {
            AppStore.save(ctx, record.copy(site = p.site), siteIconPng = AppStore.pendingIcon(ctx, record.packageName))
            AppStore.deletePending(ctx, record.packageName)
            p = null
        }
        if (p != null) {
            val o = record.overrides
            out.putString("kind", "site")
            out.putString("id", "site")
            p.site.label?.takeIf { it != record.label && Field.LABEL !in o }?.let { out.putString("newLabel", it) }
            val newIcon = p.site.iconUrl != record.site.iconUrl && !record.iconIsUsers &&
                !AppStore.sameAsSiteIcon(ctx, record.packageName, AppStore.pendingIcon(ctx, record.packageName))
            out.putBoolean("newIcon", newIcon)
            // Before and after, to show (launcher previews as drawn now).
            if (newIcon) {
                val bg = record.iconBackground ?: p.site.backgroundColor
                preview(AppStore.icon(ctx, record.packageName), record.iconMaskable, record.effectiveIconBackground, record)?.let { out.putByteArray("iconBefore", it) }
                preview(AppStore.pendingIcon(ctx, record.packageName), p.iconMaskable, bg, record)?.let { out.putByteArray("iconAfter", it) }
            }
            val theme = p.site.themeColor?.takeIf { it != record.themeColor && Field.COLOR !in o }
            if (theme != null) {
                out.putInt("colorAfter", theme)
                record.themeColor?.let { c -> out.putInt("colorBefore", c) }
            } else if (backgroundShows(record, p.site)) {
                p.site.backgroundColor?.let { out.putInt("colorAfter", it) }
                record.backgroundColor?.let { c -> out.putInt("colorBefore", c) }
            }
        } else {
            val current = AppFactory.templateVersion(ctx)
            if (record.templateVersion != current || AppStore.isBehind(ctx, record)) {
                out.putString("kind", "template")
                out.putString("id", current)
                out.putStringArrayList("notes", ArrayList(TemplateNotes.since(ctx, record.notesSeen)))
            } else if (record.hostsUnbuilt) {
                // New addresses to open (the site's or the user's): only a new build's link filter has them.
                out.putString("kind", "template")
                out.putString("id", current + ":" + record.filterHosts.joinToString(",").hashCode())
                out.putStringArrayList("notes", ArrayList())
            }
        }
        return out
    }


    private fun preview(png: ByteArray?, maskable: Boolean, bg: Int?, r: AppRecord): ByteArray? = try {
        png?.let { Icons.launcherIcon(it, maskable, bg, r.iconShape, r.iconBackground != null, r.iconScale, r.iconCutout, r.iconTint, r.iconTintMode) }
            ?.let { l -> context?.let { ThemedIcon.shown(it, l, r.minimalLook) } ?: l }
            ?.let { Icons.preview(it, 144) }
            ?.let { b -> java.io.ByteArrayOutputStream().also { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }.toByteArray() }
    } catch (_: Exception) {
        null
    }

    /**
     * The app's own earlier choices of settings that now live here (header bar, address, pull
     * down, ad blocking), sent until Wrappli has them: kept for those Wrappli has no value for.
     */
    private fun takeLocalSettings(ctx: Context, record: AppRecord, extras: Bundle?): AppRecord {
        if (extras == null) return record
        val r = record.copy(
            headerShown = record.headerShown ?: extras.takeIf { it.containsKey("headerShown") }?.getBoolean("headerShown"),
            showAddress = record.showAddress ?: extras.takeIf { it.containsKey("showAddress") }?.getBoolean("showAddress"),
            pullAction = record.pullAction ?: extras.getString("pullAction")?.takeIf { it in PullAction.ALL }
                ?.let { if (it == PullAction.NONE) PullAction.REFRESH else it },
            pullOn = record.pullOn ?: extras.getString("pullAction")?.takeIf { record.pullAction == null }?.let { it != PullAction.NONE },
            blockAds = record.blockAds ?: extras.takeIf { it.containsKey("blockAds") }?.getBoolean("blockAds"),
        )
        if (r != record) AppStore.save(ctx, r)
        return r
    }

    /**
     * An on/off from the app's own menu (header bar, pulling down, ad blocking, desktop site): kept here like a
     * change in the settings screen. Answers with the app's settings as they are now.
     */
    private fun setSetting(ctx: Context, record: AppRecord, extras: Bundle?): Bundle? {
        val key = extras?.getString("key") ?: return null
        if (!extras.containsKey("on")) return null
        val on = extras.getBoolean("on")
        val r = when (key) {
            "headerShown" -> record.copy(headerShown = on)
            "pullOn" -> record.copy(pullOn = on, pullAction = record.pullAction?.takeIf { it != PullAction.NONE } ?: PullAction.REFRESH)
            "blockAds" -> record.copy(blockAds = on)
            "desktop" -> record.copy(desktop = on)
            "fullScreen" -> record.copy(fullScreen = on)
            "tvLinks" -> record.copy(tvLinks = on)
            // The app offers these two when its sound stopped because it was left.
            "backgroundPlay" -> record.copy(backgroundPlay = on)
            "pictureInPicture" -> record.copy(pictureInPicture = on)
            else -> return null
        }.copy(updatedAt = System.currentTimeMillis())
        AppStore.save(ctx, r)
        return Bundle().apply { putString("config", AppFactory.liveConfig(ctx, r)) }
    }

    /**
     * A one-time key to Wrappli's settings screen for this app only, opened over the app (not in
     * a new task: Back returns to it). The screen is not exported; this is the only way in.
     */
    private fun prepareSettings(ctx: Context, record: AppRecord, url: String?, adBlock: Boolean = false, page: String? = null): Bundle {
        val intent = Intent(ctx, AppSettingsActivity::class.java).putExtra(AppSettingsActivity.EXTRA_PKG, record.packageName)
            .putExtra(AppSettingsActivity.EXTRA_AD_BLOCK, adBlock).putExtra(AppSettingsActivity.EXTRA_PAGE, page)
            .putExtra(AppSettingsActivity.EXTRA_URL, url?.takeIf { it.startsWith("https://") && it.length < 8192 })
        val pi = PendingIntent.getActivity(
            ctx, record.packageName.hashCode() xor 0x5e77, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_ONE_SHOT,
        )
        return Bundle().apply { putParcelable("intent", pi) }
    }

    /**
     * A one-time key to the manager's update window for this app only. The window is not exported;
     * this intent, handed to the verified app, is the only way in.
     */
    private fun prepareUpdate(ctx: Context, record: AppRecord, url: String?): Bundle {
        val intent = Intent(ctx, UpdateActivity::class.java)
            .putExtra(UpdateActivity.EXTRA_PKG, record.packageName)
            .putExtra(UpdateActivity.EXTRA_URL, url?.takeIf { it.startsWith("https://") && it.length < 8192 })
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pi = PendingIntent.getActivity(
            ctx, record.packageName.hashCode(), intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_ONE_SHOT,
        )
        return Bundle().apply { putParcelable("intent", pi) }
    }

    /** The user said no to the site's new details: remember them, so they are not offered again. */
    private fun ignore(ctx: Context, record: AppRecord): Bundle {
        AppStore.pending(ctx).firstOrNull { it.packageName == record.packageName }?.let { p ->
            AppStore.decline(ctx, p)
        }
        return Bundle()
    }

    private fun report(ctx: Context, caller: String, record0: AppRecord, extras: Bundle): Bundle? {

        val json = extras.getString("metadata")?.takeIf { it.length <= 64 * 1024 } ?: return null
        val meta = runCatching { SiteMetadata.fromJson(Json.parseObject(json)) }.getOrNull() ?: return null
        // The site's own other addresses (manifest scope_extensions): kept as reported; the app asks
        // to be updated when they change its link filter (status).
        var record = record0
        if (meta.hasManifest && meta.scopeHosts != record.siteHosts) {
            record = record.copy(siteHosts = meta.scopeHosts)
            AppStore.save(ctx, record)
        }
        // The kinds of files it opens: for the choice in its settings; the ones chosen are part of the next build.
        meta.fileHandlers?.takeIf { meta.hasManifest && it != record.siteFiles }?.let {
            record = record.copy(siteFiles = it)
            AppStore.save(ctx, record)
        }
        // Every picture it saw, for "Icons from the site" (signed in, it may see others than Wrappli).
        AppStore.saveIconRefs(ctx, caller, meta.icons + meta.monochrome)
        // Only a picture shaped like an icon: a site with no icon but its share picture would offer that banner.
        var icon = extras.getByteArray("icon")?.takeIf { it.size <= 1024 * 1024 }?.let(Icons::normalize)?.takeIf(SiteFetcher::iconShaped)
        var iconUrl = extras.getString("iconUrl")?.takeIf { icon != null }
        SiteReports.publish(SiteReports.Report(caller, meta, icon, iconUrl, extras.getBoolean("iconMaskable")))
        if (AppStore.declined(record, iconUrl, icon) || AppStore.onlyGuessed(ctx, record, iconUrl)) { icon = null; iconUrl = null }
        val side = SiteFetcher.iconSide(icon)
        val kept = SiteFetcher.iconSide(AppStore.siteIcon(ctx, caller))
        // A larger one taken from the site's full site before stays: the app's small one is no news.
        if (icon != null && side < SiteFetcher.SMALL_ICON && kept > side) { icon = null; iconUrl = null }
        // Looked for whenever the icon Wrappli has is small, whatever the app sent (it sends one only when it read
        // one); not for an icon the user chose, which the site's are never offered in place of.
        val have = if (icon != null) maxOf(side, kept) else kept
        if (have in 1 until SiteFetcher.SMALL_ICON && !record.iconIsUsers) LargerIcons.lookLater(ctx, caller, record.startUrl, have)

        val reported = SiteSnapshot(meta.label?.takeUnless { justHost(it, record) } ?: record.site.label, iconUrl ?: record.site.iconUrl, meta.themeColor, meta.backgroundColor)
        if (reported == record.site) return Bundle().apply { putBoolean("changed", false) }

        // Only what would change in the app, and that the user did not set by hand, is worth asking
        // about. (A background color alone, under an icon background the user chose, changed
        // nothing visible, and the card said only "The site sent its details": math-center.org.)
        val worthAsking = siteChanges(ctx, record, reported, AppStore.sameAsSiteIcon(ctx, caller, icon)).isNotEmpty()
        if (worthAsking) {
            AppStore.savePending(ctx, PendingUpdate(caller, reported, extras.getBoolean("iconMaskable")), icon.takeIf { iconUrl != null })
        } else {
            // Remember what the site says now, quietly, so it is not reported again.
            AppStore.save(ctx, record.copy(site = reported), siteIconPng = icon.takeIf { iconUrl != null })
        }
        return Bundle().apply { putBoolean("changed", worthAsking) }
    }

    /** The calling package, if it is a generated app signed with our key; otherwise null. */
    private fun verifiedCaller(): String? {
        val ctx = context ?: return null
        val pkg = callingPackage ?: return null
        if (!PackageNames.isApp(pkg)) return null
        val uid = Binder.getCallingUid()
        val pm = ctx.packageManager
        val token = Binder.clearCallingIdentity()
        try {
            if (pm.getPackagesForUid(uid)?.contains(pkg) != true) return null
            val key = KeyRepository.existing(ctx) ?: return null
            val sha = MessageDigest.getInstance("SHA-256").digest(key.certificate.encoded)
            if (!pm.hasSigningCertificate(pkg, sha, PackageManager.CERT_INPUT_SHA256)) return null
        } finally {
            Binder.restoreCallingIdentity(token)
        }
        return pkg
    }

    override fun query(uri: Uri, p: Array<out String>?, s: String?, a: Array<out String>?, o: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0
}

/**
 * An app reported a small icon (its site's mobile pages name only a favicon): Wrappli looks for a larger one on the
 * site's full site ([SiteFetcher.largerIcon]), at most once a day per app, and offers it as any new icon of the site.
 */
object LargerIcons {
    private const val DAY_MS = 24 * 60 * 60 * 1000L
    private val busy = java.util.Collections.synchronizedSet(HashSet<String>())

    /** What an app found when asked ([ask]); null: nothing. Waited for by the icon screen's button. */
    class Found(val pkg: String, val icon: SiteFetcher.LargerIcon?)
    private val flow = kotlinx.coroutines.flow.MutableSharedFlow<Found>(extraBufferCapacity = 8)
    val found: kotlinx.coroutines.flow.SharedFlow<Found> = flow

    /** Once a day for a small icon: Wrappli looks itself, and when it finds none asks the app (signed in, its own network), which answers through the provider ([answer]). */
    fun lookLater(ctx: Context, pkg: String, url: String, side: Int) {
        val prefs = ctx.getSharedPreferences("largerIcon", Context.MODE_PRIVATE)
        if (System.currentTimeMillis() - prefs.getLong(pkg, 0) < DAY_MS || !busy.add(pkg)) return
        prefs.edit().putLong(pkg, System.currentTimeMillis()).apply()
        kotlin.concurrent.thread(name = "wrappli-larger-icon") {
            try {
                val found = runCatching { kotlinx.coroutines.runBlocking { SiteFetcher.largerIcon(ctx, url, side) } }.getOrNull()
                if (found != null) offer(ctx, pkg, found) else ask(ctx, pkg, side, auto = true)
            } catch (e: Exception) {
                android.util.Log.w("Wrappli", "$pkg: no larger icon: $e")
            } finally { busy.remove(pkg) }
        }
    }

    /** Asks the app to look, from its own network and with its sign-in. */
    fun ask(ctx: Context, pkg: String, than: Int, auto: Boolean) {
        ctx.sendBroadcast(android.content.Intent("net.wzmn.wrappli.shell.action.FIND_ICON").setClassName(pkg, SiteReports.READ_SITE_RECEIVER)
            .addFlags(android.content.Intent.FLAG_INCLUDE_STOPPED_PACKAGES).putExtra("than", than).putExtra("auto", auto))
    }

    /** An app's answer: offered as the site's new icon when Wrappli looked by itself; else for the waiting icon screen. */
    fun answer(ctx: Context, pkg: String, extras: android.os.Bundle) {
        // Apps before this sent any larger picture, the site's wide share picture too.
        val png = extras.getByteArray("icon")?.takeIf { it.size <= 1024 * 1024 }?.let(Icons::normalize)?.takeIf(SiteFetcher::iconShaped)
        val url = extras.getString("iconUrl")
        val icon = if (png != null && url != null) SiteFetcher.LargerIcon(url, png, extras.getBoolean("iconMaskable")) else null
        if (extras.getBoolean("auto")) { if (icon != null) offer(ctx, pkg, icon) } else flow.tryEmit(Found(pkg, icon))
    }

    private fun offer(ctx: Context, pkg: String, found: SiteFetcher.LargerIcon) {
        val r = AppStore.get(ctx, pkg) ?: return
        // An icon the user chose stays: the site's are not offered in its place.
        if (found.url == r.site.iconUrl || r.iconIsUsers || AppStore.declined(r, found.url, found.png) || AppStore.onlyGuessed(ctx, r, found.url)) return
        val reported = r.site.copy(iconUrl = found.url)
        if (siteChanges(ctx, r, reported, AppStore.sameAsSiteIcon(ctx, pkg, found.png)).isNotEmpty()) AppStore.savePending(ctx, PendingUpdate(pkg, reported, found.maskable), found.png)
        else AppStore.save(ctx, r.copy(site = reported), siteIconPng = found.png)
    }
}
