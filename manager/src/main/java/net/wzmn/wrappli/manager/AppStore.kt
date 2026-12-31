package net.wzmn.wrappli.manager

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import net.wzmn.wrappli.webmanifest.UserAgents
import net.wzmn.wrappli.webmanifest.PlainHttp
import net.wzmn.wrappli.apkengine.PackageNames
import net.wzmn.wrappli.webmanifest.CssColor
import net.wzmn.wrappli.webmanifest.LinkHandler
import net.wzmn.wrappli.webmanifest.Json
import java.io.File

/** What the site itself last said. Kept apart from the user's own choices, to tell real changes from edits. */
data class SiteSnapshot(
    val label: String?,
    val iconUrl: String?,
    val themeColor: Int?,
    val backgroundColor: Int?,
)

/** Shape of the launcher icon's background, see [Icons.launcherIcon]. */
object IconShape {
    const val FULL = "full"
    const val CIRCLE = "circle"
    const val ROUNDED = "rounded"
}

/** "Icon image background removal": whether and how the background drawn inside the image is cleared ([Icons.removeBackground]). */
object IconCutout {
    /** Not chosen (apps made before): automatic once the user picks an icon background, else off. */
    const val UNSET = ""
    /** The whole border if it is one color, else the middle of each side. */
    const val AUTO = "auto"
    /** The whole border, corners included. */
    const val EDGES = "edges"
    /** The middle of each side, looking inward (an image with its own rounded shape). */
    const val SIDES = "sides"
    /** Keep the image as it is. */
    const val NONE = "none"

    /** What [value] means for an icon whose background the user did or did not choose. */
    fun effective(value: String, backgroundChosen: Boolean) = if (value == UNSET) (if (backgroundChosen) AUTO else NONE) else value
}

/** How the "Icon image color overlay" combines with the image, as Photoshop's blend modes. */
object IconTintMode {
    /** The whole image in the color, its shape kept. */
    const val FILL = "fill"
    /** Light parts take the color, dark ones stay (Multiply). */
    const val MULTIPLY = "multiply"
    /** Dark parts take the color, light ones stay (Screen). */
    const val SCREEN = "screen"
    /** Contrast kept, the color mixed in (Overlay). */
    const val OVERLAY = "overlay"
    /** The color's hue and saturation, the image's light and shade (Color). */
    const val COLOR = "color"
    /** Everything in the color except the image's lightest color (a white logo stays white). */
    const val NOT_LIGHTEST = "notLightest"
    /** Everything in the color except the image's darkest color. */
    const val NOT_DARKEST = "notDarkest"
    /**
     * Everything in the color except one color of the image the user picked. Kept in the mode
     * itself, as "keep:#rrggbb", so it travels wherever the mode does.
     */
    const val KEEP = "keep"
    fun keep(color: Int) = "$KEEP:" + String.format("#%06x", color and 0xffffff)
    /** The color kept by a [KEEP] mode, else null. */
    fun kept(mode: String): Int? = mode.takeIf { it.startsWith("$KEEP:#") }?.substring(KEEP.length + 2)?.toIntOrNull(16)?.or(0xff000000.toInt())
    /** The mode without its color ("keep:#ffffff" → "keep"). */
    fun base(mode: String) = mode.substringBefore(':')
}

/** Values of the shell's `menuStyle` setting. */
object MenuStyle {
    const val HEADER = "header"
    const val NONE = "none"
    /** A floating half-circle button on the top / bottom edge of the page. */
    const val TAB_TOP = "tabTop"
    const val TAB_BOTTOM = "tabBottom"
}

/** Fields the user can set by hand. Once set, reports from the site no longer change them. */
object Field {
    const val LABEL = "label"
    const val COLOR = "themeColor"
    const val ICON = "icon"
    const val START = "startUrl"
}

data class AppRecord(
    val packageName: String,
    val label: String,
    val startUrl: String,
    val scope: String,
    val display: String,
    val themeColor: Int?,
    val backgroundColor: Int?,
    val iconMaskable: Boolean,
    /** Background of the launcher icon, chosen by the user; null = the site's background color, else white. */
    val iconBackground: Int? = null,
    val iconShape: String = IconShape.FULL,
    /** Size of the image in the launcher icon; 1 = the usual size. */
    val iconScale: Float = 1f,
    /** [IconCutout]. */
    val iconCutout: String = IconCutout.UNSET,
    /** The icon is a picture chosen from the phone; null = made before this was kept. */
    val iconFromFile: Boolean? = null,
    /** "Icon image color": the image drawn in this one color (after background removal); null = its own colors. */
    val iconTint: Int? = null,
    /** [IconTintMode]. */
    val iconTintMode: String = IconTintMode.FILL,
    /** The icon is always its logo in the wallpaper's colors ([ThemedIcon]); false = its own colors, and the wallpaper's only where the launcher paints all icons so. */
    val iconWallpaper: Boolean = false,
    /** With [iconWallpaper]: the user's own colors for it, the plate's and the logo's; both null = the wallpaper's. */
    val iconPlate: Int? = null,
    val iconInk: Int? = null,
    /** With [iconWallpaper]: one even color, with no shades of it. */
    val iconFlat: Boolean = false,
    /** Where the app shows its page menu (copy link, share…): [MenuStyle]. */
    val menuStyle: String = MenuStyle.HEADER,
    /** Show the site as on a computer: desktop user agent, wide page. */
    val desktop: Boolean = false,
    /** Unencrypted connections the pages may make: [PlainHttp]. */
    val plainHttp: String = PlainHttp.OFF,
    /** How the app presents itself to sites: `UserAgents.MODE_*`; [userAgentCustom] for custom. */
    val userAgentMode: String = UserAgents.MODE_CHROME,
    val userAgentCustom: String? = null,
    /** Kinds of site permission sites in this app may not even ask for ("camera", "microphone", "location", "drm"). */
    val blockedPermissions: Set<String> = emptySet(),
    /** The app's look: "system", "light" or "dark". */
    val theme: String = "system",
    /** Darken sites that have no dark design (WebView algorithmic darkening). */
    val darkenSites: Boolean = false,
    /** Keep the page playing when the app is left. */
    val backgroundPlay: Boolean = false,
    /** A full-screen video goes on in a small floating window when the app is left. */
    val pictureInPicture: Boolean = false,
    /** How the screen turns for a video in full screen, one of [VideoTurn.ALL]. */
    val videoTurn: String = VideoTurn.VIDEO,
    /** How the app's screen turns, one of [ScreenOrientation.ALL]. */
    val screenOrientation: String = ScreenOrientation.SITE,
    /** What the site's manifest asked for when the app was made; the app itself follows later changes. */
    val siteOrientation: String? = null,
    /** The app covers the whole screen: Android's bars hidden, no header bar, the floating menu button. */
    val fullScreen: Boolean = false,
    /** Google Safe Browsing in the app's pages: warns before dangerous sites, checking addresses with Google. */
    val safeBrowsing: Boolean = false,
    /** In full screen, Android's navigation bar stays; only the status bar is hidden. */
    val keepNavigationBar: Boolean = false,
    val readerAlways: Boolean = false,
    val autoRefresh: Boolean = false,
    val autoRefreshBackground: Boolean = false,
    /** The refresh in the background also with the battery saver on ([SaverRefresh]). */
    val autoRefreshSaver: Boolean = false,
    /** Auto refresh only while the app is not on the screen: never under the user's eyes. */
    val autoRefreshHidden: Boolean = false,
    val headerTap: Boolean = false,
    /** Header bar hidden: a long pull down from the top of the page shows it (past the refresh). */
    val headerPull: Boolean = false,
    /** Header bar hidden and no floating menu button: only [headerTap] / [headerPull], or neither (settings from the icon's long press). */
    val menuHidden: Boolean = false,
    /** Made from an HTML file (its name, as picked), kept as `apps/<pkg>.html`; null for a site. */
    val localFile: String? = null,
    val autoRefreshEvery: Int = 60,
    val readerLinks: Boolean = true,
    /** The app asks before it downloads a file. */
    val askDownload: Boolean = true,
    /** On a TV: the remote's arrows jump between links; off, they move a pointer. */
    val tvLinks: Boolean = true,
    /** Opening the app from its icon takes its notifications away. */
    val clearOnOpen: Boolean = false,
    /** Tapped links to other sites open in the browser (when no other app takes them), not inside the app. */
    val otherSitesBrowser: Boolean = false,
    /** With [otherSitesBrowser]: other addresses of the site's own domain leave the app as well. */
    val otherSubdomains: Boolean = false,
    /** Addresses whose links always open in the app, or always outside it. */
    val linkExceptions: List<net.wzmn.wrappli.webmanifest.LinkException> = emptyList(),
    /** Nothing the sites keep (cookies, storage, cache) outlives a run of the app. */
    val incognito: Boolean = false,
    /** Sites may keep passkeys in the app itself, behind the phone's fingerprint or screen lock. */
    val passkeys: Boolean = false,
    /** The app offers to save passwords and to fill them, kept in the app itself as well. */
    val passwords: Boolean = false,
    /** With one account kept for the site, the unlock question opens by itself at a sign-in form. */
    val passwordsAuto: Boolean = false,
    /** Without a connection the app opens from what it loaded before (the engine's own cache). */
    val offlineCopy: Boolean = false,
    /** The app never goes online: only what it loaded before. */
    val offlineOnly: Boolean = false,
    /** In full screen, a strip keeps the page clear of the camera cut-out, and its color ([CameraSpace]). */
    val cameraSpace: String = CameraSpace.OFF,
    /** The strip as tall as Android gives the cut-out (the status bar's height), not just past the camera. */
    val cameraSpaceTall: Boolean = false,
    /** App lock: the app opens only after the phone's fingerprint, face or screen lock. */
    val appLock: Boolean = false,
    /** App lock: seconds away from the app before it locks again (0 = as soon as it is left). */
    val appLockAfter: Int = 0,
    /** The app's language (BCP 47, one of [LanguageSetting.TAGS]); "" = like the phone. */
    val language: String = "",
    /**
     * Settings the apps kept themselves before they moved here (null: not known yet, the app
     * sends its own value): the header bar, the address in it, what pulling the page down does
     * ([PullAction]) and ad blocking in this app.
     */
    val headerShown: Boolean? = null,
    val showAddress: Boolean? = null,
    val pullAction: String? = null,
    /** Pulling down does something at all; [pullAction] is what ("none" from before: off). */
    val pullOn: Boolean? = null,
    val blockAds: Boolean? = null,
    /** Other kinds of links the app opens (`tg:`…) and the site address each goes to. */
    val linkHandlers: List<LinkHandler> = emptyList(),
    /**
     * Other addresses of the site the app also opens (t.me for Telegram), found in the site's own
     * code and confirmed by their own files ([net.wzmn.wrappli.webmanifest.LinkDomains]); gathered
     * quietly, never dropped, written into the app at its next build. Android opens their links in
     * the app only once the user turns them on in its "Open by default" page: that is the approval.
     */
    val extraHosts: List<String> = emptyList(),
    /** Addresses the user added for the app to open as its own: hosts or `*.domain` ([net.wzmn.wrappli.webmanifest.HostPatterns]). */
    val userHosts: List<String> = emptyList(),
    /**
     * Addresses the site says are part of its app (manifest `scope_extensions`), as last reported.
     * The app opens one as its own only after that host's own file names the app.
     */
    val siteHosts: List<String> = emptyList(),
    /** Kinds of files the site opens (manifest `file_handlers`), as last read or reported. */
    val siteFiles: List<net.wzmn.wrappli.webmanifest.FileHandler> = emptyList(),
    /** Those the user chose for the app to be offered for in "Open with" ([net.wzmn.wrappli.webmanifest.FileHandler.key]); none until chosen. */
    val openFiles: List<String> = emptyList(),
    /** The hosts written into the installed build's link filter ([filterHosts] at its build); null before this existed. */
    val builtHosts: List<String>? = null,
    /** App links learned from approved addresses ([LinkPattern]): tg://resolve?domain={} ↔ https://t.me/{}. */
    val linkPatterns: List<net.wzmn.wrappli.webmanifest.LinkPattern> = emptyList(),
    val versionCode: Int,
    /** The manager could not read the site; the app sends its details on first open. */
    val needsMetadata: Boolean,
    val site: SiteSnapshot,
    /** Which template (app shell) the installed app was built from; null = before this was tracked. */
    val templateVersion: String? = null,
    /** The last [TemplateNotes] note the installed app was built with; 0 = before notes existed. */
    val notesSeen: Int = 0,
    /** Icons of the site the user said no to (their address, and the picture's hash): never offered again. The latest few. */
    val declinedIcons: List<String> = emptyList(),
    /** [Field]s the user set by hand. */
    val overrides: Set<String> = emptySet(),
    val createdAt: Long,
    val updatedAt: Long,
)

/** How the icon in one color is painted; null = the icon's own colors. */
val AppRecord.minimalLook: MinimalLook? get() = if (iconWallpaper) MinimalLook(iconPlate, iconInk, iconFlat) else null

/** The user chose the icon or changed how it looks (its background, size, shape, colors…): the site's icons are never offered instead. */
val AppRecord.iconIsUsers: Boolean get() = Field.ICON in overrides || iconBackground != null || iconShape != IconShape.FULL || iconScale != 1f ||
    iconCutout != IconCutout.UNSET || iconTint != null || iconWallpaper

/** The site's background color changed where it is seen: behind the icon, or as the app color. */
fun backgroundShows(r: AppRecord, s: SiteSnapshot): Boolean =
    s.backgroundColor != null && s.backgroundColor != r.backgroundColor &&
        (!r.iconIsUsers || (r.themeColor == null && Field.COLOR !in r.overrides))

/**
 * What a site report would change in the app, in words; empty = nothing visible (then it is
 * not worth asking the user). Fields the user set by hand are left out.
 */
/**
 * What a site's report would change in the app. [sameIcon]: the reported icon is the very image
 * the app already has from the site (only its address is new, or was not known: an app made while
 * Wrappli could not read the site), so it is not a new icon.
 */
fun siteChanges(ctx: android.content.Context, r: AppRecord, s: SiteSnapshot, sameIcon: Boolean = false): List<String> = buildList {
    val o = r.overrides
    if (s.label != null && s.label != r.label && !justHost(s.label, r) && Field.LABEL !in o) add(ctx.getString(R.string.core_change_name, s.label))
    if (!sameIcon && s.iconUrl != r.site.iconUrl && !r.iconIsUsers) add(ctx.getString(R.string.core_change_icon))
    if (s.themeColor != null && s.themeColor != r.themeColor && Field.COLOR !in o) add(ctx.getString(R.string.core_change_color, "\u2066${CssColor.toHex(s.themeColor)}\u2069"))
    else if (backgroundShows(r, s)) add(ctx.getString(R.string.core_change_background, "\u2066${CssColor.toHex(s.backgroundColor!!)}\u2069"))
}

/**
 * The name is only the address of the app's site: what the app sends when the page it read had no name of its
 * own. Never a new name (Gmail's page, fetched by the app for extensions, had none: "mail.google.com", 2026-12-20).
 */
fun justHost(label: String, r: AppRecord): Boolean {
    fun bare(h: String) = h.lowercase().trim().trimEnd('.').removePrefix("www.")
    val l = bare(label)
    return (listOfNotNull(runCatching { java.net.URI(r.startUrl).host }.getOrNull()) + r.siteHosts).any { bare(it) == l }
}

/** The color behind the launcher icon. */
val AppRecord.effectiveIconBackground: Int? get() = iconBackground ?: backgroundColor

/** A change the app reported and the user has not applied or dismissed yet. */
data class PendingUpdate(
    val packageName: String,
    val site: SiteSnapshot,
    val iconMaskable: Boolean,
)

/**
 * Generated apps, as JSON files under `files/apps/`. STAGE 2: replaced by a Room database in stage 3.
 * Icons are stored next to the records as normalized PNGs.
 */
object AppStore {
    private val _version = MutableStateFlow(0)
    /** Bumped on every change, so the UI can reload. */
    val version: StateFlow<Int> = _version

    private fun dir(ctx: Context) = File(ctx.filesDir, "apps").apply { mkdirs() }
    private fun pendingDir(ctx: Context) = File(ctx.filesDir, "pending").apply { mkdirs() }

    @Synchronized fun all(ctx: Context): List<AppRecord> =
        dir(ctx).listFiles { f -> f.extension == "json" }.orEmpty()
            .mapNotNull { runCatching { fromJson(Json.parseObject(it.readText())) }.getOrNull() }
            .sortedBy { it.label.lowercase() }

    @Synchronized fun get(ctx: Context, pkg: String): AppRecord? =
        File(dir(ctx), "$pkg.json").takeIf { it.exists() }?.let { runCatching { fromJson(Json.parseObject(it.readText())) }.getOrNull() }

    /**
     * @param iconPng the icon the app uses now.
     * @param siteIconPng the site's own icon, kept to go back to after a custom one.
     */
    @Synchronized fun save(ctx: Context, r: AppRecord, iconPng: ByteArray? = null, siteIconPng: ByteArray? = null) {
        iconPng?.let { writeAtomic(File(dir(ctx), "${r.packageName}.png"), it) }
        siteIconPng?.let { writeAtomic(File(dir(ctx), "${r.packageName}.site.png"), it) }
        writeAtomic(File(dir(ctx), "${r.packageName}.json"), Json.write(toJson(r)).toByteArray())
        _version.value++
        runCatching { LegacyPushNames.update(ctx) }
        runCatching { SaverRefresh.schedule(ctx) }
    }

    fun icon(ctx: Context, pkg: String): ByteArray? = File(dir(ctx), "$pkg.png").takeIf { it.exists() }?.readBytes()

    fun siteIcon(ctx: Context, pkg: String): ByteArray? =
        File(dir(ctx), "$pkg.site.png").takeIf { it.exists() }?.readBytes() ?: icon(ctx, pkg)

    /**
     * The app's icon is a picture the user chose from the phone, not one from the site. Records from before
     * [AppRecord.iconFromFile]: only when the icon differs from the site's own, where that was kept.
     */
    fun hasOwnPicture(ctx: Context, r: AppRecord): Boolean {
        if (Field.ICON !in r.overrides) return false
        r.iconFromFile?.let { return it }
        val site = File(dir(ctx), "${r.packageName}.site.png").takeIf { it.exists() }?.readBytes() ?: return false
        return icon(ctx, r.packageName)?.contentEquals(site) == false
    }

    /**
     * [png] (a normalized icon) is the site icon the app already has: byte for byte, or drawn as an icon it looks the
     * same ([IconRules.looksSame]: the same picture saved again or moved to another address is no new icon).
     */
    fun sameAsSiteIcon(ctx: Context, pkg: String, png: ByteArray?): Boolean {
        if (png == null) return false
        val have = siteIcon(ctx, pkg) ?: return false
        return have.contentEquals(png) || runCatching { IconRules.looksSame(have, png) }.getOrDefault(false)
    }

    /** The addresses of every picture the app last saw on its site (signed in), for "Icons from the site". */
    fun saveIconRefs(ctx: Context, pkg: String, icons: List<net.wzmn.wrappli.webmanifest.IconRef>) {
        if (icons.isEmpty()) return
        val json = Json.write(icons.map { mapOf("url" to it.url, "size" to it.size, "maskable" to it.maskable, "source" to it.source.name) })
        runCatching { writeAtomic(File(dir(ctx), "$pkg$ICON_REFS"), json.toByteArray()) }
    }

    fun iconRefs(ctx: Context, pkg: String): List<net.wzmn.wrappli.webmanifest.IconRef> = runCatching {
        val f = File(dir(ctx), "$pkg$ICON_REFS").takeIf { it.exists() } ?: return emptyList()
        (Json.parse(f.readText()) as? List<*>).orEmpty().mapNotNull { i ->
            val o = i as? Map<*, *> ?: return@mapNotNull null
            net.wzmn.wrappli.webmanifest.IconRef(o["url"] as? String ?: return@mapNotNull null, (o["size"] as? Number)?.toInt() ?: 0, null, o["maskable"] == true,
                runCatching { net.wzmn.wrappli.webmanifest.IconSource.valueOf(o["source"] as? String ?: "") }.getOrDefault(net.wzmn.wrappli.webmanifest.IconSource.LINK))
        }
    }.getOrDefault(emptyList())

    private const val ICON_REFS = ".icons.json"
    private const val HTML = ".html"
    private const val HTML_PREVIOUS = ".previous.html"

    /** The HTML file an app was made from ([AppRecord.localFile]). */
    fun html(ctx: Context, pkg: String): ByteArray? = File(dir(ctx), "$pkg$HTML").takeIf { it.exists() }?.readBytes()

    /** The file before the last "Replace the file", to go back to. */
    fun previousHtml(ctx: Context, pkg: String): ByteArray? = File(dir(ctx), "$pkg$HTML_PREVIOUS").takeIf { it.exists() }?.readBytes()

    /**
     * Which of the two files an app shows, their names and when each was loaded. "Previous" is always the one shown
     * before the last change: going back to it and then loading a new file keeps the one gone back to (owner, 2026-12-21).
     */
    data class HtmlVersions(val currentName: String, val currentAt: Long, val previousName: String?, val previousAt: Long?, val onOlder: Boolean)

    /**
     * Saved before the menu and the system bars were separate choices: full screen came with the round button,
     * whatever the header choice said. Kept so: the header bar does not appear in such an app by surprise.
     */
    private fun oldFullScreen(m: Map<String, Any?>) = m["fullScreen"] == true && m["screen2"] != true

    private const val HTML_META = ".html.json"

    fun htmlVersions(ctx: Context, pkg: String): HtmlVersions? = runCatching {
        val m = Json.parseObject(File(dir(ctx), "$pkg$HTML_META").readText())
        HtmlVersions(m["currentName"] as String, (m["currentAt"] as Number).toLong(), m["previousName"] as? String,
            (m["previousAt"] as? Number)?.toLong(), m["onOlder"] == true)
    }.getOrNull()?.takeIf { File(dir(ctx), "$pkg$HTML_PREVIOUS").exists() || it.previousName == null }

    private fun writeVersions(ctx: Context, pkg: String, v: HtmlVersions) = writeAtomic(File(dir(ctx), "$pkg$HTML_META"), Json.write(mapOf(
        "currentName" to v.currentName, "currentAt" to v.currentAt, "previousName" to v.previousName, "previousAt" to v.previousAt, "onOlder" to v.onOlder,
    )).toByteArray())

    /** A new file for the app; [keepPrevious]: the one shown until now is kept to go back to. */
    @Synchronized fun saveHtml(ctx: Context, pkg: String, data: ByteArray, keepPrevious: Boolean, name: String = "page.html") {
        val now = File(dir(ctx), "$pkg$HTML")
        val was = htmlVersions(ctx, pkg)
        val kept = keepPrevious && now.exists()
        if (kept) writeAtomic(File(dir(ctx), "$pkg$HTML_PREVIOUS"), now.readBytes()) else File(dir(ctx), "$pkg$HTML_PREVIOUS").delete()
        writeAtomic(now, data)
        writeVersions(ctx, pkg, HtmlVersions(name, System.currentTimeMillis(),
            if (kept) was?.currentName ?: name else null, if (kept) was?.currentAt ?: 0L else null, onOlder = false))
    }

    /** The other file: back to the previous one, or again to the newer one. */
    @Synchronized fun swapHtml(ctx: Context, pkg: String, shownName: String? = null): HtmlVersions? {
        val now = File(dir(ctx), "$pkg$HTML")
        val prev = File(dir(ctx), "$pkg$HTML_PREVIOUS")
        val a = now.takeIf { it.exists() }?.readBytes() ?: return null
        val b = prev.takeIf { it.exists() }?.readBytes() ?: return null
        val v = htmlVersions(ctx, pkg)
        writeAtomic(now, b); writeAtomic(prev, a)
        val next = HtmlVersions(v?.previousName ?: "page.html", v?.previousAt ?: 0L, v?.currentName ?: shownName, v?.currentAt, onOlder = !(v?.onOlder ?: false))
        writeVersions(ctx, pkg, next)
        return next
    }

    @Synchronized fun delete(ctx: Context, pkg: String) {
        File(dir(ctx), "$pkg.json").delete()
        File(dir(ctx), "$pkg.png").delete()
        File(dir(ctx), "$pkg.site.png").delete()
        File(dir(ctx), "$pkg$SCRIPTS").delete()
        File(dir(ctx), "$pkg$ICON_REFS").delete()
        File(dir(ctx), "$pkg$HTML").delete()
        File(dir(ctx), "$pkg$HTML_PREVIOUS").delete()
        File(dir(ctx), "$pkg$HTML_META").delete()
        runCatching { ExtensionStore.forgetApp(ctx, pkg) }
        deletePending(ctx, pkg)
        runCatching { LegacyPushNames.update(ctx) }
        runCatching { SaverRefresh.schedule(ctx) }
    }

    @Synchronized fun savePending(ctx: Context, p: PendingUpdate, iconPng: ByteArray?) {
        val d = pendingDir(ctx)
        val iconFile = File(d, "${p.packageName}.png")
        if (iconPng != null) writeAtomic(iconFile, iconPng) else iconFile.delete()
        val json = mapOf("packageName" to p.packageName, "site" to snapshotJson(p.site), "iconMaskable" to p.iconMaskable)
        writeAtomic(File(d, "${p.packageName}.json"), Json.write(json).toByteArray())
        _version.value++
    }

    @Synchronized fun pending(ctx: Context): List<PendingUpdate> =
        pendingDir(ctx).listFiles { f -> f.extension == "json" }.orEmpty().mapNotNull { f ->
            // Offered before pictures had to be shaped like icons (a site's wide share picture): dropped. The app
            // reports its site again on its next start, so a new name or color comes back by itself.
            val png = File(f.parentFile, f.nameWithoutExtension + ".png")
            if (png.exists() && !SiteFetcher.iconShaped(png.readBytes())) { f.delete(); png.delete(); return@mapNotNull null }
            runCatching {
                val m = Json.parseObject(f.readText())
                PendingUpdate(m["packageName"] as String, snapshot(m["site"]), m["iconMaskable"] == true)
            }.getOrNull()?.takeUnless { p ->
                // Waiting from before guessed icons were left out: dropped the same way.
                (get(ctx, p.packageName)?.let { onlyGuessed(ctx, it, p.site.iconUrl) } == true).also { if (it) { f.delete(); png.delete() } }
            }
        }

    fun pendingIcon(ctx: Context, pkg: String): ByteArray? =
        File(pendingDir(ctx), "$pkg.png").takeIf { it.exists() }?.readBytes()

    private const val MAX_DECLINED = 20
    private fun iconHash(png: ByteArray) = "sha256:" + java.security.MessageDigest.getInstance("SHA-256").digest(png).take(16).joinToString("") { "%02x".format(it) }

    /**
     * [offered] is only the guessed `/favicon.ico` that the site's page does not name, while the app already has an icon
     * of the site ([current]): never offered in its place. The guess can be another site's (www.n12.co.il's leads to
     * mako.co.il's), and an app built before it learned to check that still reports it. [refs]: what the page named.
     */
    fun onlyGuessed(current: String?, offered: String?, refs: List<net.wzmn.wrappli.webmanifest.IconRef>): Boolean {
        if (current == null || offered == null || offered == current) return false
        if (runCatching { java.net.URI(offered).path }.getOrNull() != "/favicon.ico") return false
        return refs.none { it.url == offered && it.source != net.wzmn.wrappli.webmanifest.IconSource.FAVICON }
    }

    fun onlyGuessed(ctx: Context, r: AppRecord, offered: String?) = onlyGuessed(r.site.iconUrl, offered, iconRefs(ctx, r.packageName))

    /** The user said no to this icon before. */
    fun declined(r: AppRecord, url: String?, png: ByteArray?): Boolean =
        (url != null && url in r.declinedIcons) || (png != null && iconHash(png) in r.declinedIcons)

    /**
     * "Ignore" on the site's new details. The site's details are kept as seen, and an icon also in a list of its own:
     * a site's icons can come and go (the app reports one, Wrappli's daily look for a larger one finds another), and
     * remembering only the last one brought the other back every day (N12, 2026-12-26).
     */
    @Synchronized fun decline(ctx: Context, p: PendingUpdate) {
        get(ctx, p.packageName)?.let { r ->
            val icon = if (p.site.iconUrl != r.site.iconUrl) listOfNotNull(p.site.iconUrl, pendingIcon(ctx, p.packageName)?.let(::iconHash)) else emptyList()
            save(ctx, r.copy(site = p.site, declinedIcons = (r.declinedIcons - icon.toSet() + icon).takeLast(MAX_DECLINED)))
        }
        deletePending(ctx, p.packageName)
    }

    @Synchronized fun deletePending(ctx: Context, pkg: String) {
        File(pendingDir(ctx), "$pkg.json").delete()
        File(pendingDir(ctx), "$pkg.png").delete()
        _version.value++
    }

    // ---- user scripts, one file per app (in the backup with the records) ----

    private const val SCRIPTS = ".userscripts"

    @Synchronized fun userScripts(ctx: Context, pkg: String): List<net.wzmn.wrappli.webmanifest.UserScript> =
        File(dir(ctx), "$pkg$SCRIPTS").takeIf { it.isFile }?.let { net.wzmn.wrappli.webmanifest.UserScripts.read(it.readText()) }.orEmpty()

    @Synchronized fun saveUserScripts(ctx: Context, pkg: String, list: List<net.wzmn.wrappli.webmanifest.UserScript>) {
        val f = File(dir(ctx), "$pkg$SCRIPTS")
        if (list.isEmpty()) f.delete() else writeAtomic(f, net.wzmn.wrappli.webmanifest.UserScripts.write(list).toByteArray())
        _version.value++
    }

    /** SHA-256 of the app's scripts file, "" without one: in the config, so the app knows when to fetch it. */
    fun userScriptsHash(ctx: Context, pkg: String): String =
        File(dir(ctx), "$pkg$SCRIPTS").takeIf { it.isFile }?.readBytes()?.let { b ->
            java.security.MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
        }.orEmpty()

    fun userScriptsFile(ctx: Context, pkg: String): File = File(dir(ctx), "$pkg$SCRIPTS")

    /** Every file kept about the apps (records, icons, user scripts), by file name: what a backup holds. */
    @Synchronized fun exportFiles(ctx: Context): Map<String, ByteArray> =
        dir(ctx).listFiles { f -> f.isFile && (f.extension == "json" || f.extension == "png" || f.extension == "html" || f.name.endsWith(SCRIPTS) || AppDefaults.isFile(f.name)) }.orEmpty()
            .associate { it.name to it.readBytes() }

    /**
     * Writes records and icons from a backup, replacing those of the same apps. Only files that
     * belong to a valid record in [files] are taken.
     * @return the records written.
     */
    /** The app on the phone is older than its record, which is written before it is built: an update that did not get through. */
    fun isBehind(ctx: Context, r: AppRecord): Boolean =
        runCatching { ctx.packageManager.getPackageInfo(r.packageName, 0).longVersionCode < r.versionCode }.getOrDefault(false)

    @Synchronized fun importFiles(ctx: Context, files: Map<String, ByteArray>): List<AppRecord> {
        val records = files.filterKeys { it.endsWith(".json") }.mapNotNull { (name, data) ->
            runCatching { fromJson(Json.parseObject(data.decodeToString())) }.getOrNull()
                ?.takeIf { name == "${it.packageName}.json" && PackageNames.isApp(it.packageName) }
        }
        for (r in records) {
            for (suffix in listOf(".png", ".site.png", SCRIPTS, HTML, HTML_PREVIOUS, HTML_META)) {
                val f = File(dir(ctx), r.packageName + suffix)
                val data = files[r.packageName + suffix]
                if (data != null) writeAtomic(f, data)
                // Backups made before 0.1.14 name an app's HTML file but do not hold it: the one here stays.
                else if (!(suffix.endsWith(HTML) && r.packageName + HTML_META in files)) f.delete()
            }
            writeAtomic(File(dir(ctx), "${r.packageName}.json"), Json.write(toJson(r)).toByteArray())
            deletePending(ctx, r.packageName)
        }
        // The default settings for new apps, when the backup has them (the first file is the defaults, the other what their changes are counted from).
        for ((name, data) in files) if (AppDefaults.isFile(name)) writeAtomic(File(dir(ctx), name), data)
        _version.value++
        SaverRefresh.schedule(ctx)
        return records
    }

    private fun writeAtomic(f: File, data: ByteArray) {
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeBytes(data)
        check(tmp.renameTo(f)) { "could not write ${f.name}" }
    }

    private fun color(v: Int?) = v?.let(CssColor::toHex)

    private fun snapshotJson(s: SiteSnapshot) = mapOf(
        "label" to s.label, "iconUrl" to s.iconUrl, "themeColor" to color(s.themeColor), "backgroundColor" to color(s.backgroundColor),
    )

    private fun snapshot(v: Any?): SiteSnapshot {
        val m = v as? Map<*, *> ?: return SiteSnapshot(null, null, null, null)
        return SiteSnapshot(
            m["label"] as? String, m["iconUrl"] as? String,
            CssColor.parse(m["themeColor"] as? String), CssColor.parse(m["backgroundColor"] as? String),
        )
    }

    /** Which choices about the icon keep the background [IconRules] gives it: none when missing, [SIZING_SIZE], or [SIZING_ALL]. */
    internal const val SIZING = "iconSizing"
    /** Only the size. */
    internal const val SIZING_SIZE = "rule"
    /** The size, the shape and the color overlay. */
    internal const val SIZING_ALL = "all"

    /** Before, another size, a shape or a color overlay put the picture on a plain plate, and was chosen for that look: such an app keeps it. */
    private fun keepOldSizing(r: AppRecord, sizing: Any?): AppRecord {
        val plain = r.iconShape != IconShape.FULL || r.iconTint != null || (r.iconScale != 1f && sizing != SIZING_SIZE)
        if (sizing == SIZING_ALL || !plain || r.iconMaskable || r.iconBackground != null || IconCutout.effective(r.iconCutout, false) != IconCutout.NONE) return r
        return r.copy(iconBackground = r.effectiveIconBackground ?: 0xffffffff.toInt(), iconCutout = IconCutout.NONE)
    }

    internal fun fromJson(m: Map<String, Any?>): AppRecord = keepOldSizing(parsed(m), m[SIZING])

    internal fun toJson(r: AppRecord) = mapOf(
        "packageName" to r.packageName, "label" to r.label, "startUrl" to r.startUrl, "scope" to r.scope,
        "display" to r.display, "themeColor" to color(r.themeColor), "backgroundColor" to color(r.backgroundColor),
        "iconMaskable" to r.iconMaskable, "iconBackground" to color(r.iconBackground), "iconShape" to r.iconShape, "iconScale" to r.iconScale, SIZING to SIZING_ALL, "iconCutout" to r.iconCutout, "iconFromFile" to r.iconFromFile, "iconTint" to color(r.iconTint), "iconTintMode" to r.iconTintMode, "iconWallpaper" to r.iconWallpaper, "iconPlate" to color(r.iconPlate), "iconInk" to color(r.iconInk), "iconFlat" to r.iconFlat,
        "menuStyle" to r.menuStyle, "desktop" to r.desktop, "plainHttp" to r.plainHttp, "userAgentMode" to r.userAgentMode, "userAgentCustom" to r.userAgentCustom, "blockedPermissions" to r.blockedPermissions.sorted(), "theme" to r.theme, "darkenSites" to r.darkenSites, "backgroundPlay" to r.backgroundPlay, "pictureInPicture" to r.pictureInPicture, "videoTurn" to r.videoTurn, "screenOrientation" to r.screenOrientation, "siteOrientation" to r.siteOrientation, "fullScreen" to r.fullScreen, "safeBrowsing" to r.safeBrowsing, "keepNavigationBar" to r.keepNavigationBar, "readerAlways" to r.readerAlways, "readerLinks" to r.readerLinks, "askDownload" to r.askDownload, "tvLinks" to r.tvLinks, "clearOnOpen" to r.clearOnOpen, "otherSitesBrowser" to r.otherSitesBrowser, "otherSubdomains" to r.otherSubdomains, "linkExceptions" to net.wzmn.wrappli.webmanifest.LinkException.toJson(r.linkExceptions), "siteFiles" to net.wzmn.wrappli.webmanifest.FileHandler.toJson(r.siteFiles), "openFiles" to r.openFiles, "incognito" to r.incognito, "passkeys" to r.passkeys, "passwords" to r.passwords, "passwordsAuto" to r.passwordsAuto, "offlineCopy" to r.offlineCopy, "offlineOnly" to r.offlineOnly, "autoRefresh" to r.autoRefresh, "autoRefreshEvery" to r.autoRefreshEvery, "autoRefreshBackground" to r.autoRefreshBackground, "autoRefreshSaver" to r.autoRefreshSaver, "autoRefreshHidden" to r.autoRefreshHidden, "headerTap" to r.headerTap, "headerPull" to r.headerPull, "menuHidden" to r.menuHidden, "screen2" to true, "localFile" to r.localFile, "cameraSpace" to r.cameraSpace, "cameraSpaceTall" to r.cameraSpaceTall, "appLock" to r.appLock, "appLockAfter" to r.appLockAfter, "language" to r.language, "headerShown" to r.headerShown, "showAddress" to r.showAddress, "pullAction" to r.pullAction, "pullOn" to r.pullOn, "blockAds" to r.blockAds, "linkHandlers" to LinkHandler.toJson(r.linkHandlers), "extraHosts" to r.extraHosts, "userHosts" to r.userHosts, "siteHosts" to r.siteHosts, "builtHosts" to r.builtHosts, "linkPatterns" to net.wzmn.wrappli.webmanifest.LinkPattern.toJson(r.linkPatterns), "versionCode" to r.versionCode, "needsMetadata" to r.needsMetadata,
        "site" to snapshotJson(r.site), "templateVersion" to r.templateVersion, "notesSeen" to r.notesSeen, "declinedIcons" to r.declinedIcons, "overrides" to r.overrides.sorted(), "createdAt" to r.createdAt, "updatedAt" to r.updatedAt,
    )

    private fun parsed(m: Map<String, Any?>) = AppRecord(
        packageName = m["packageName"] as String,
        label = m["label"] as String,
        startUrl = m["startUrl"] as String,
        scope = m["scope"] as String,
        display = m["display"] as? String ?: "standalone",
        themeColor = CssColor.parse(m["themeColor"] as? String),
        backgroundColor = CssColor.parse(m["backgroundColor"] as? String),
        iconMaskable = m["iconMaskable"] == true,
        iconBackground = CssColor.parse(m["iconBackground"] as? String),
        iconShape = m["iconShape"] as? String ?: IconShape.FULL,
        iconScale = (m["iconScale"] as? Number)?.toFloat() ?: 1f,
        iconCutout = m["iconCutout"] as? String ?: IconCutout.UNSET,
        iconFromFile = m["iconFromFile"] as? Boolean,
        iconTint = CssColor.parse(m["iconTint"] as? String),
        iconTintMode = m["iconTintMode"] as? String ?: IconTintMode.FILL,
        iconWallpaper = m["iconWallpaper"] == true,
        iconPlate = CssColor.parse(m["iconPlate"] as? String),
        iconInk = CssColor.parse(m["iconInk"] as? String),
        iconFlat = m["iconFlat"] == true,
        // "button" was a floating button, since removed: those apps get the header.
        menuStyle = when {
            m["menuStyle"] in listOf(MenuStyle.NONE, MenuStyle.TAB_TOP, MenuStyle.TAB_BOTTOM) -> m["menuStyle"] as String
            m["showMenuButton"] == false -> MenuStyle.NONE
            else -> MenuStyle.HEADER
        },
        desktop = m["desktop"] == true,
        plainHttp = PlainHttp.fromJson(m),
        userAgentMode = m["userAgentMode"] as? String ?: UserAgents.MODE_CHROME,
        userAgentCustom = m["userAgentCustom"] as? String,
        blockedPermissions = (m["blockedPermissions"] as? List<*>).orEmpty().filterIsInstance<String>().toSet(),
        theme = m["theme"] as? String ?: "system",
        darkenSites = m["darkenSites"] == true,
        backgroundPlay = m["backgroundPlay"] == true,
        pictureInPicture = m["pictureInPicture"] != false,
        videoTurn = (m["videoTurn"] as? String)?.takeIf { it in VideoTurn.ALL } ?: VideoTurn.VIDEO,
        screenOrientation = (m["screenOrientation"] as? String)?.takeIf { it in ScreenOrientation.ALL } ?: ScreenOrientation.SITE,
        siteOrientation = m["siteOrientation"] as? String,
        fullScreen = m["fullScreen"] == true,
        safeBrowsing = m["safeBrowsing"] == true,
        keepNavigationBar = m["keepNavigationBar"] == true,
        readerAlways = m["readerAlways"] == true,
        autoRefresh = m["autoRefresh"] == true,
        autoRefreshBackground = m["autoRefreshBackground"] == true,
        autoRefreshSaver = m["autoRefreshSaver"] == true,
        autoRefreshHidden = m["autoRefreshHidden"] == true,
        headerTap = m["headerTap"] == true && !oldFullScreen(m),
        headerPull = m["headerPull"] == true,
        menuHidden = m["menuHidden"] == true,
        localFile = m["localFile"] as? String,
        autoRefreshEvery = (m["autoRefreshEvery"] as? Number)?.toInt() ?: 60,
        readerLinks = m["readerLinks"] != false,
        askDownload = m["askDownload"] != false,
        tvLinks = m["tvLinks"] != false,
        clearOnOpen = m["clearOnOpen"] == true,
        otherSitesBrowser = m["otherSitesBrowser"] == true,
        otherSubdomains = m["otherSubdomains"] == true,
        linkExceptions = net.wzmn.wrappli.webmanifest.LinkException.fromJson(m["linkExceptions"]),
        siteFiles = net.wzmn.wrappli.webmanifest.FileHandler.fromJson(m["siteFiles"]),
        openFiles = (m["openFiles"] as? List<*>).orEmpty().filterIsInstance<String>(),
        incognito = m["incognito"] == true,
        passkeys = m["passkeys"] == true,
        passwords = m["passwords"] == true,
        passwordsAuto = m["passwordsAuto"] == true,
        offlineCopy = m["offlineCopy"] == true,
        offlineOnly = m["offlineOnly"] == true,
        cameraSpace = (m["cameraSpace"] as? String)?.takeIf { it in CameraSpace.ALL } ?: CameraSpace.OFF,
        cameraSpaceTall = m["cameraSpaceTall"] == true,
        appLock = m["appLock"] == true,
        appLockAfter = (m["appLockAfter"] as? Number)?.toInt() ?: 0,
        language = m["language"] as? String ?: "",
        headerShown = if (oldFullScreen(m)) false else m["headerShown"] as? Boolean,
        showAddress = m["showAddress"] as? Boolean,
        pullAction = (m["pullAction"] as? String)?.takeIf { it in PullAction.ALL },
        pullOn = m["pullOn"] as? Boolean,
        blockAds = m["blockAds"] as? Boolean,
        linkHandlers = LinkHandler.fromJson(m["linkHandlers"]),
        // "suggestedHosts": kept for a day of builds that asked first (2026-12-01); now all are in.
        extraHosts = ((m["extraHosts"] as? List<*>).orEmpty() + (m["suggestedHosts"] as? List<*>).orEmpty()).filterIsInstance<String>().distinct(),
        declinedIcons = (m["declinedIcons"] as? List<*>).orEmpty().filterIsInstance<String>(),
        userHosts = (m["userHosts"] as? List<*>).orEmpty().filterIsInstance<String>(),
        siteHosts = (m["siteHosts"] as? List<*>).orEmpty().filterIsInstance<String>(),
        builtHosts = (m["builtHosts"] as? List<*>)?.filterIsInstance<String>(),
        linkPatterns = net.wzmn.wrappli.webmanifest.LinkPattern.fromJson(m["linkPatterns"]),
        versionCode = (m["versionCode"] as Double).toInt(),
        needsMetadata = m["needsMetadata"] == true,
        site = snapshot(m["site"]),
        templateVersion = m["templateVersion"] as? String,
        notesSeen = (m["notesSeen"] as? Number)?.toInt() ?: 0,
        overrides = (m["overrides"] as? List<*>).orEmpty().filterIsInstance<String>().toSet(),
        createdAt = (m["createdAt"] as Double).toLong(),
        updatedAt = (m["updatedAt"] as Double).toLong(),
    )
}

/** What pulling the page down does in an app. */
/** How the screen turns for a video in full screen. */
object VideoTurn {
    /** Wide videos in landscape, tall ones upright. */
    const val VIDEO = "video"
    /** With the phone, also while Android's auto-rotate is off. */
    const val TILT = "tilt"
    /** As everywhere on the phone. */
    const val PHONE = "phone"
    val ALL = listOf(VIDEO, TILT, PHONE)
}

/** How an app's screen turns. */
object ScreenOrientation {
    /** As the site's manifest asks; one that asks for nothing turns as the phone does. */
    const val SITE = "site"
    /** By Android's auto-rotate, whatever the site asks for. */
    const val SYSTEM = "system"
    const val PORTRAIT = "portrait"
    const val LANDSCAPE = "landscape"
    val ALL = listOf(SITE, SYSTEM, PORTRAIT, LANDSCAPE)
}

/** In full screen, the strip by the camera cut-out: none, or its color. */
object CameraSpace {
    const val OFF = ""
    /** The color at the top of the page, followed as it changes. */
    const val PAGE = "page"
    const val APP = "app"
    const val BLACK = "black"
    val ALL = listOf(OFF, PAGE, APP, BLACK)
}

object PullAction {
    const val REFRESH = "refresh"
    const val READER = "reader"
    /** Sent to the apps when pulling down is off. */
    const val NONE = "none"
    val ALL = listOf(REFRESH, READER, NONE)
    /** What can be chosen while it is on. */
    val ACTIONS = listOf(REFRESH, READER)
}

/** What the app is told pulling down does: "none" when off; null when Wrappli does not know yet. */
val AppRecord.effectivePull: String?
    get() = when {
        pullOn == false || pullAction == PullAction.NONE -> PullAction.NONE
        pullOn == null && pullAction == null -> null
        else -> pullAction ?: PullAction.REFRESH
    }

/**
 * The hosts written into the app's link filter: the user's addresses, the site's own
 * (`scope_extensions`), then the other addresses found ([AppRecord.extraHosts]), as many as fit.
 */
val AppRecord.filterHosts: List<String>
    get() = (userHosts + listOfNotNull(wwwTwin) + siteHosts + extraHosts).distinct().take(net.wzmn.wrappli.apkengine.ApkEngine.HOST_SLOTS)

/** The kinds of files the app opens: those the site takes and the user chose. */
val AppRecord.fileHandlers: List<net.wzmn.wrappli.webmanifest.FileHandler>
    get() = siteFiles.filter { it.key in openFiles }

/** The installed build's link filter lacks addresses the app now has (the site's or the user's): a new build is due. */
val AppRecord.hostsUnbuilt: Boolean
    get() = (builtHosts ?: extraHosts.take(net.wzmn.wrappli.apkengine.ApkEngine.HOST_SLOTS)) != filterHosts

/** Learned app links on approved addresses, whose schemes fit in the app's places next to its own. */
val AppRecord.registeredPatterns: List<net.wzmn.wrappli.webmanifest.LinkPattern>
    get() {
        val hosts = filterHosts.toSet()
        val own = linkHandlers.map { it.scheme }.toSet()
        val schemes = (own + linkPatterns.filter { it.host in hosts && it.valid() }.map { it.scheme }).toList()
            .take(net.wzmn.wrappli.apkengine.ApkEngine.SCHEME_SLOTS).toSet()
        // A scheme the app sends to its site itself ([linkHandlers]) is not taken over by a pattern.
        return linkPatterns.filter { it.host in hosts && it.valid() && it.scheme in schemes && it.scheme !in own }
    }

/** The schemes written into the app: its own kinds of links, then those of learned patterns. */
val AppRecord.linkSchemes: List<String>
    get() = (linkHandlers.map { it.scheme } + registeredPatterns.map { it.scheme }).distinct()
        .take(net.wzmn.wrappli.apkengine.ApkEngine.SCHEME_SLOTS)

/** The app's own address with or without `www.`: registered with it. */
val AppRecord.wwwTwin: String?
    get() = net.wzmn.wrappli.webmanifest.LinkDomains.wwwTwin(runCatching { java.net.URI(startUrl).host }.getOrNull())?.takeIf { it !in userHosts }
