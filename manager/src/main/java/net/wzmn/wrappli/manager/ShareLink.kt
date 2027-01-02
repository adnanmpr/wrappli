package net.wzmn.wrappli.manager

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import net.wzmn.wrappli.webmanifest.Json
import net.wzmn.wrappli.webmanifest.PlainHttp
import net.wzmn.wrappli.webmanifest.UserAgents
import java.util.Base64

/**
 * An app as a link: its name, address and settings, for someone else's Wrappli to make the same app,
 * signed with their own key (an APK of ours would never be updated or managed there).
 *
 * Android opens these links in Wrappli itself, without asking (the site's `assetlinks.json` names
 * it). Without Wrappli the page at [PAGE] opens and leads to installing it. The details are after
 * the `#`, which browsers do not send to the server. [SCHEME]: the page's way in where Android did not.
 *
 * A link can come from anyone: only [KEYS] are read, odd values become the defaults, and the
 * new-app form shows the address before anything is made.
 */
object ShareLink {
    const val PAGE = "https://wrappli.wzmn.net/app/"
    const val SCHEME = "wrappli"
    private const val MAX = 16 * 1024

    /**
     * What goes into a link. Not: link schemes the app takes (a stranger's site could ask for `otpauth:`
     * or another app's sign-in links; those the site itself names are read from it), the app lock and the language (personal) and unencrypted connections (only as the address itself needs them).
     */
    private val KEYS = listOf(
        "label", "startUrl", "scope", "display", "themeColor",
        "iconBackground", "iconShape", "iconScale", "iconCutout", "iconTint", "iconTintMode", "iconWallpaper", "iconPlate", "iconInk", "iconFlat",
        "desktop", "userAgentMode", "userAgentCustom", "blockedPermissions", "theme", "darkenSites",
        "backgroundPlay", "pictureInPicture", "videoTurn", "screenOrientation", "fullScreen", "safeBrowsing", "keepNavigationBar",
        "readerAlways", "readerLinks", "askDownload", "tvLinks", "clearOnOpen", "otherSitesBrowser", "otherSubdomains", "linkExceptions", "incognito", "autoRefresh", "autoRefreshEvery", "autoRefreshBackground", "autoRefreshHidden", "headerTap", "headerPull", "menuHidden", "screen2",
        "cameraSpace", "cameraSpaceTall", "headerShown", "showAddress", "pullAction", "pullOn", "blockAds",
        "userHosts",
    )
    /** Fitted to the picture itself: on another one they only spoil it. */
    private val PICTURE = setOf("iconBackground", "iconScale", "iconCutout", "iconTint", "iconTintMode", "iconWallpaper", "iconPlate", "iconInk", "iconFlat")
    private val ALWAYS = setOf("label", "startUrl", "scope")

    /** A record with only the needed fields: every other at its default. */
    private fun record(m: Map<String, Any?>) = AppStore.fromJson(
        m + mapOf("packageName" to "", "versionCode" to 1.0, "createdAt" to 0.0, "updatedAt" to 0.0, AppStore.SIZING to AppStore.SIZING_ALL),
    )

    /**
     * @param scripts the addresses of user scripts to send along ([scriptAddresses]).
     * @param ownPicture the icon is the user's own picture: it stays here, with the settings made for it, and the site's icon goes instead.
     * @param login the user name and password written in the app's address go along: only when the sender chose it.
     */
    fun of(r: AppRecord, scripts: List<String> = emptyList(), ownPicture: Boolean = false, login: Boolean = false): String {
        val defaults = AppStore.toJson(record(ALWAYS.associateWith { "" }))
        val all = AppStore.toJson(r)
        val m = KEYS.filter { !(ownPicture && it in PICTURE) }.filter { it in ALWAYS || (all[it] != null && all[it] != defaults[it]) }.associateWith { k ->
            all[k].let { if (!login && it is String && (k == "startUrl" || k == "scope")) withoutLogin(it) else it }
        }
        val more = buildMap {
            // The very picture this app has: read from outside, a site often gives another one or none.
            r.site.iconUrl?.takeIf(::isIconAddress)?.let { put("icon", it); if (r.iconMaskable && !ownPicture) put("iconMaskable", true) }
            if (scripts.isNotEmpty()) put("scripts", scripts)
            // Full screen with the menu chosen apart from it: without this a receiver takes it as from before (round button).
            if (r.fullScreen) put("screen2", true)
        }
        return PAGE + "#" + Base64.getUrlEncoder().withoutPadding().encodeToString(Json.write(mapOf("v" to 1) + m + more).toByteArray())
    }

    /** The addresses of the app's scripts that are on and came from one (not from a file). */
    fun scriptAddresses(ctx: Context, r: AppRecord): List<String> =
        AppStore.userScripts(ctx, r.packageName).filter { it.enabled }.mapNotNull { it.source }.filter(::isScriptAddress).take(MAX_SCRIPTS)

    private fun isScriptAddress(url: String) = origin(url)?.startsWith("https://") == true && url.length <= 1000
    private const val MAX_SCRIPTS = 20

    private fun isIconAddress(url: String) = origin(url)?.startsWith("https://") == true && url.length <= 500

    /** The address of the app's picture in a link, and whether it is a "maskable" one. */
    fun icon(link: String): Pair<String, Boolean>? = runCatching {
        val m = content(link)
        (m["icon"] as? String)?.takeIf(::isIconAddress)?.let { it to (m["iconMaskable"] == true) }
    }.getOrNull()

    /** The scripts a link names; nothing is downloaded until the user asks for them. */
    fun scripts(link: String): List<String> = runCatching {
        (content(link)["scripts"] as? List<*>).orEmpty().filterIsInstance<String>().filter(::isScriptAddress).distinct().take(MAX_SCRIPTS)
    }.getOrDefault(emptyList())

    /** The page's link, or the one its button opens. */
    fun isOne(link: String?) = link != null && (link.trim().startsWith("$PAGE#") || link.trim().startsWith("$SCHEME:"))

    private val LOGIN = Regex("""^(https?://)[^/?#\\]*@""", RegexOption.IGNORE_CASE)

    /** [url] without the user name and password it may be written with (`https://name:password@host/`). */
    fun withoutLogin(url: String): String = LOGIN.replace(url, "$1")
    fun hasLogin(url: String): Boolean = LOGIN.containsMatchIn(url)

    private fun origin(url: String): String? = runCatching {
        val u = java.net.URL(url)
        if (u.host.isEmpty() || u.userInfo != null) null
        else "${u.protocol.lowercase()}://${u.host.lowercase()}" + if (u.port == -1 || u.port == u.defaultPort) "" else ":${u.port}"
    }.getOrNull()

    private fun content(link: String): Map<String, Any?> {
        val data = link.trim().substringAfter('#', "")
        require(data.isNotEmpty() && data.length <= MAX)
        return Json.parseObject(String(Base64.getUrlDecoder().decode(data), Charsets.UTF_8))
    }

    /** The app in a link, or null if it is cut or not ours. */
    fun read(link: String): AppRecord? = runCatching {
        val got = content(link)
        val r = record(got.filterKeys { it in KEYS })
        // The address may carry a login; the form names the host itself, so it cannot pass for another site.
        val address = withoutLogin(r.startUrl)
        val origin = requireNotNull(origin(address))
        require(origin.startsWith("https://") || origin.startsWith("http://"))
        val d = record(ALWAYS.associateWith { "" })
        val home = java.net.URL(origin).host.removePrefix("www.")
        r.copy(
            // No line breaks, invisible or direction-changing characters: they can make a name read as another.
            label = r.label.filter { it >= ' ' && it.category != CharCategory.FORMAT && it.category != CharCategory.CONTROL }.trim().take(60),
            scope = r.scope.takeIf { address.startsWith(it) && origin(it) == origin }.orEmpty(),
            display = r.display.takeIf { it in listOf("standalone", "fullscreen", "minimal-ui", "browser") } ?: d.display,
            theme = r.theme.takeIf { it in listOf("system", "light", "dark") } ?: d.theme,
            iconScale = if (r.iconScale.isNaN()) 1f else r.iconScale.coerceIn(0.5f, 2.5f),
            autoRefreshEvery = r.autoRefreshEvery.coerceIn(1, 24 * 60 * 60),
            userAgentCustom = r.userAgentCustom?.filter { it >= ' ' }?.take(500),
            // Only other addresses of the same site: an app must not take another site's links as its own.
            userHosts = r.userHosts.filter { Regex("(\\*\\.)?[a-z0-9-]+(\\.[a-z0-9-]+)+").matches(it) && (it.removePrefix("*.") == home || it.endsWith(".$home")) }.take(50),
            iconShape = r.iconShape.takeIf { it in listOf(IconShape.FULL, IconShape.CIRCLE, IconShape.ROUNDED) } ?: d.iconShape,
            userAgentMode = r.userAgentMode.takeIf { it in listOf(UserAgents.MODE_CHROME, UserAgents.MODE_WEBVIEW, UserAgents.MODE_CUSTOM) } ?: d.userAgentMode,
            plainHttp = if (origin.startsWith("http://")) (if (PlainHttp.isLocal(java.net.URI(origin).host)) PlainHttp.LOCAL else PlainHttp.ALL) else PlainHttp.OFF,
        )
    }.getOrNull()

    /** The sender's choices on the new app's form, over what was read from the site. */
    fun applyTo(d: Draft, r: AppRecord, adBlockOn: Boolean) {
        if (r.label.isNotEmpty()) d.label = r.label
        d.startUrl = r.startUrl
        if (r.scope.isNotEmpty()) d.scope = r.scope
        d.display = r.display
        r.themeColor?.let { d.themeHex = net.wzmn.wrappli.webmanifest.CssColor.toHex(it) }
        r.iconBackground?.let { d.iconBgHex = net.wzmn.wrappli.webmanifest.CssColor.toHex(it) }
        d.iconShape = r.iconShape; d.iconScale = r.iconScale; d.iconCutout = r.iconCutout
        r.iconTint?.let { d.iconTintHex = net.wzmn.wrappli.webmanifest.CssColor.toHex(it) }
        d.iconTintMode = r.iconTintMode
        d.iconWallpaper = r.iconWallpaper
        d.minimal.take(r)
        d.desktop = r.desktop; d.plainHttp = r.plainHttp
        d.userAgentMode = r.userAgentMode; d.userAgentCustom = r.userAgentCustom.orEmpty()
        d.blockedPermissions = r.blockedPermissions
        d.theme = r.theme; d.darkenSites = r.darkenSites
        d.backgroundPlay = r.backgroundPlay; d.pictureInPicture = r.pictureInPicture; d.videoTurn = r.videoTurn
        d.screenOrientation = r.screenOrientation
        d.fullScreen = r.fullScreen; d.safeBrowsing = r.safeBrowsing; d.keepNavigationBar = r.keepNavigationBar
        d.readerAlways = r.readerAlways; d.readerLinks = r.readerLinks; d.askDownload = r.askDownload; d.tvLinks = r.tvLinks
        d.clearOnOpen = r.clearOnOpen
        d.otherSitesBrowser = r.otherSitesBrowser; d.otherSubdomains = r.otherSubdomains; d.linkExceptions = r.linkExceptions; d.incognito = r.incognito
        d.autoRefresh = r.autoRefresh; d.autoRefreshEvery = r.autoRefreshEvery; d.autoRefreshBackground = r.autoRefreshBackground; d.autoRefreshHidden = r.autoRefreshHidden; d.headerTap = r.headerTap; d.headerPull = r.headerPull; d.menuHidden = r.menuHidden
        d.cameraSpace = r.cameraSpace; d.cameraSpaceTall = r.cameraSpaceTall
        r.headerShown?.let { d.headerShown = it }
        r.showAddress?.let { d.showAddress = it }
        r.pullAction?.takeIf { it != PullAction.NONE }?.let { d.pullAction = it }
        d.pullOn = r.pullOn ?: (r.pullAction != PullAction.NONE)
        // Only where the receiver blocks ads at all.
        r.blockAds?.let { d.blockAds = it && adBlockOn }
        d.userHosts = r.userHosts
    }

    fun send(ctx: Context, r: AppRecord, scripts: List<String>, ownPicture: Boolean, login: Boolean) {
        val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, r.label).putExtra(Intent.EXTRA_TEXT, of(r, scripts, ownPicture, login))
        ctx.startActivity(Intent.createChooser(i, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

/** Before sharing: what the link holds and what it does not. */
@Composable
internal fun ShareDialog(r: AppRecord, close: () -> Unit) {
    val ctx = LocalContext.current
    val scripts = remember { ShareLink.scriptAddresses(ctx, r) }
    val ownPicture = remember { AppStore.hasOwnPicture(ctx, r) }
    var withScripts by remember { mutableStateOf(false) }
    val hasLogin = remember { ShareLink.hasLogin(r.startUrl) }
    var withLogin by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.share_title, r.label)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.share_text))
                Text("\u2066${if (withLogin) r.startUrl else ShareLink.withoutLogin(r.startUrl)}\u2069", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, maxLines = 4, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                if (ownPicture) Text(stringResource(R.string.share_icon))
                if (hasLogin) ShareCheck(withLogin, stringResource(R.string.share_login), stringResource(R.string.share_login_desc), emptyList()) { withLogin = it }
                if (scripts.isNotEmpty()) ShareCheck(withScripts, stringResource(R.string.share_scripts), stringResource(R.string.share_scripts_desc), scripts) { withScripts = it }
            }
        },
        confirmButton = { TextButton(onClick = { close(); ShareLink.send(ctx, r, if (withScripts) scripts else emptyList(), ownPicture, withLogin) }) { Text(stringResource(R.string.share_menu)) } },
        dismissButton = { TextButton(onClick = close) { Text(stringResource(R.string.scr_cancel)) } },
    )
}

/** "Also the user scripts" with their [addresses] (the same for the sender and for who gets the link), or the login. */
@Composable
internal fun ShareCheck(on: Boolean, title: String, desc: String, addresses: List<String>, set: (Boolean) -> Unit) {
    Column(Modifier.fillMaxWidth().toggleable(on, role = Role.Checkbox, onValueChange = set)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = on, onCheckedChange = null, modifier = Modifier.padding(end = 12.dp, top = 8.dp, bottom = 8.dp))
            Text(title, style = MaterialTheme.typography.bodyLarge)
        }
        Text(desc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        for (a in addresses) Text("\u2066$a\u2069", Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}
