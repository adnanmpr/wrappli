package net.wzmn.wrappli.manager

import android.content.Context
import android.os.Bundle
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.LifecycleResumeEffect
import org.json.JSONObject

/**
 * Links in other apps, for every app at once: a tapped link to another site that an app on the
 * phone opens (not only browsers). A general mode, and the apps the user already decided about,
 * from an app's question ("Always do this for …"). The apps get it with their status
 * ([ShellLinkProvider]); the app asks and opens ([net.wzmn.wrappli.shell.OtherApps]).
 */
object OtherAppLinks {
    const val ASK = "ask"
    const val OPEN = "open"
    const val STAY = "stay"

    class Choice(val pkg: String, val label: String, val open: Boolean)

    /** The first note ([TemplateNotes]) of apps that other apps can sign in through. */
    private const val SIGN_IN_SINCE = 57

    /** Two separate questions with the same answers: links to a site, and signing in with its account. */
    enum class Kind(val modeKey: String, val appsKey: String) { LINKS("mode", "apps"), SIGN_IN("signInMode", "signInApps") }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("otherApps", Context.MODE_PRIVATE)

    /** All of it, for Wrappli's backup. */
    fun forBackup(ctx: Context): Map<String, Any?> = prefs(ctx).all.filterValues { it is String }
    fun fromBackup(ctx: Context, m: Map<*, *>) = prefs(ctx).edit().apply { for ((k, v) in m) if (k is String && v is String) putString(k, v) }.apply()

    fun mode(ctx: Context, kind: Kind): String = prefs(ctx).getString(kind.modeKey, ASK).takeIf { it in listOf(ASK, OPEN, STAY) } ?: ASK

    fun setMode(ctx: Context, kind: Kind, mode: String) = prefs(ctx).edit().putString(kind.modeKey, mode).apply()

    fun choices(ctx: Context, kind: Kind): List<Choice> {
        val o = runCatching { JSONObject(prefs(ctx).getString(kind.appsKey, "{}")!!) }.getOrNull() ?: return emptyList()
        return o.keys().asSequence().mapNotNull { k ->
            o.optJSONObject(k)?.let { Choice(k, it.optString("label", k), it.optBoolean("open")) }
        }.sortedBy { it.label.lowercase() }.toList()
    }

    @Synchronized
    fun set(ctx: Context, kind: Kind, pkg: String, label: String?, open: Boolean?) {
        val o = runCatching { JSONObject(prefs(ctx).getString(kind.appsKey, "{}")!!) }.getOrNull() ?: JSONObject()
        if (open == null) o.remove(pkg)
        else o.put(pkg, JSONObject().put("label", label ?: o.optJSONObject(pkg)?.optString("label") ?: pkg).put("open", open))
        prefs(ctx).edit().putString(kind.appsKey, o.toString()).apply()
    }

    /** A site whose links go to one app or browser, chosen by the user: [mode] as above. */
    class Site(val host: String, val pkg: String, val label: String, val mode: String)

    fun sites(ctx: Context): List<Site> {
        val o = runCatching { JSONObject(prefs(ctx).getString("sites", "{}")!!) }.getOrNull() ?: return emptyList()
        return o.keys().asSequence().mapNotNull { h ->
            o.optJSONObject(h)?.let { Site(h, it.optString("app"), it.optString("label"), it.optString("mode", ASK)) }
        }.filter { it.pkg.isNotEmpty() }.sortedBy { it.host }.toList()
    }

    /** Sets [site], in place of [old] (its address may have changed). */
    @Synchronized
    fun setSite(ctx: Context, old: String?, site: Site?) {
        val o = runCatching { JSONObject(prefs(ctx).getString("sites", "{}")!!) }.getOrNull() ?: JSONObject()
        if (old != null) o.remove(old)
        if (site != null) o.put(site.host, JSONObject().put("app", site.pkg).put("label", site.label).put("mode", site.mode))
        prefs(ctx).edit().putString("sites", o.toString()).apply()
    }

    /** "Remember my choice" in an app's question about a listed site: only its mode changes. */
    fun siteFromApp(ctx: Context, extras: Bundle?): Bundle? {
        val mode = extras?.getString("mode")?.takeIf { it == OPEN || it == STAY } ?: return null
        val s = sites(ctx).firstOrNull { it.host == extras.getString("site") } ?: return null
        setSite(ctx, s.host, Site(s.host, s.pkg, s.label, mode))
        return Bundle()
    }

    /** A typed site, or a pasted address of one of its pages, as its host without "www."; null if it is not one. */
    fun siteHost(typed: String): String? {
        val host = UrlInput.normalize(typed.trim().removePrefix("*."))?.host?.lowercase()?.trimEnd('.')?.removePrefix("www.") ?: return null
        return host.takeIf { it.length <= 253 && it.matches(Regex("[\\p{L}\\p{N}_-]+(\\.[\\p{L}\\p{N}_-]+)+")) }?.let { runCatching { java.net.IDN.toASCII(it) }.getOrNull() }
    }

    /** The browsers on the phone and the apps that open [host], for choosing one. */
    fun openers(ctx: Context, host: String?): List<android.content.pm.ApplicationInfo> {
        val pm = ctx.packageManager
        fun query(url: String) = pm.queryIntentActivities(
            android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url)).addCategory(android.content.Intent.CATEGORY_BROWSABLE),
            android.content.pm.PackageManager.MATCH_ALL,
        ).map { it.activityInfo.applicationInfo }
        val browsers = query("https://any-site.wrappli.invalid/")
        val others = if (host == null) emptyList() else query("https://$host/")
        return (others + browsers).distinctBy { it.packageName }.filter { it.packageName != ctx.packageName }
            .sortedBy { it.loadLabel(pm).toString().lowercase() }
    }

    /** An app's "Always do this for …". */
    fun fromApp(ctx: Context, extras: Bundle?): Bundle? {
        val pkg = extras?.getString("package")?.takeIf { it.length < 256 && it.matches(Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+")) } ?: return null
        val label = extras.getString("label")?.trim()?.take(100)?.takeIf { it.isNotEmpty() } ?: pkg
        set(ctx, if (extras.getBoolean("signIn")) Kind.SIGN_IN else Kind.LINKS, pkg, label, extras.getBoolean("open"))
        return Bundle()
    }

    /** Into the app's status answer. */
    fun putInto(ctx: Context, out: Bundle) {
        val all = choices(ctx, Kind.LINKS)
        out.putString("otherAppsMode", mode(ctx, Kind.LINKS))
        out.putStringArrayList("otherAppsOpen", ArrayList(all.filter { it.open }.map { it.pkg }))
        out.putStringArrayList("otherAppsStay", ArrayList(all.filter { !it.open }.map { it.pkg }))
        out.putStringArrayList("otherAppsSites", ArrayList(sites(ctx).map { "${it.host}\n${it.pkg}\n${it.mode}\n${it.label.replace('\n', ' ')}" }))
        val signIn = choices(ctx, Kind.SIGN_IN)
        out.putString("signInMode", mode(ctx, Kind.SIGN_IN))
        out.putStringArrayList("signInOpen", ArrayList(signIn.filter { it.open }.map { it.pkg }))
        out.putStringArrayList("signInStay", ArrayList(signIn.filter { !it.open }.map { it.pkg }))
        // The apps that can do it, with their site: package, host, name.
        out.putStringArrayList("signInApps", ArrayList(AppStore.all(ctx)
            .filter { it.notesSeen >= SIGN_IN_SINCE && PushListenerService.isInstalled(ctx, it.packageName) }
            .mapNotNull { r ->
                android.net.Uri.parse(r.startUrl).host?.lowercase()?.let { "${r.packageName}\n$it\n${r.label.replace('\n', ' ')}" }
            }))
    }
}

@Composable
internal fun OtherAppLinksScreen(onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        TopBar(stringResource(R.string.oal_title), onBack)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // In the order they decide about a link: a listed site first, then an app made for it.
            Sites()
            HorizontalDivider()
            Text(stringResource(R.string.oal_installed), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
            KindChoices(OtherAppLinks.Kind.LINKS, stringResource(R.string.oal_intro))
            HorizontalDivider()
            Text(stringResource(R.string.oal_sign_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
            KindChoices(OtherAppLinks.Kind.SIGN_IN, stringResource(R.string.oal_sign_intro))
            Text(stringResource(R.string.oal_mode_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp, bottom = 16.dp))
        }
    }
}

/** The general choice for one [kind], and the apps already decided about. */
@Composable
private fun KindChoices(kind: OtherAppLinks.Kind, intro: String) {
    val ctx = LocalContext.current
    var mode by remember { mutableStateOf(OtherAppLinks.mode(ctx, kind)) }
    var apps by remember { mutableStateOf(OtherAppLinks.choices(ctx, kind)) }
    // An app's question may have been answered while this screen was behind it.
    LifecycleResumeEffect(Unit) { mode = OtherAppLinks.mode(ctx, kind); apps = OtherAppLinks.choices(ctx, kind); onPauseOrDispose { } }
    Text(intro, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Column(Modifier.selectableGroup()) {
        for ((value, label) in listOf(
            OtherAppLinks.ASK to R.string.oal_mode_ask,
            OtherAppLinks.OPEN to R.string.oal_mode_open,
            OtherAppLinks.STAY to R.string.oal_mode_stay,
        )) RadioRow(stringResource(label), mode == value) { mode = value; OtherAppLinks.setMode(ctx, kind, value) }
    }
    Text(stringResource(R.string.oal_apps), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
    if (apps.isEmpty()) {
        Text(stringResource(R.string.oal_apps_none), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    for (a in apps) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(a.label, style = MaterialTheme.typography.bodyLarge)
                Text(
                    stringResource(if (a.open) R.string.oal_app_open else R.string.oal_app_stay),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = { OtherAppLinks.set(ctx, kind, a.pkg, a.label, !a.open); apps = OtherAppLinks.choices(ctx, kind) }) {
                Text(stringResource(R.string.oal_change))
            }
            IconButton(onClick = { OtherAppLinks.set(ctx, kind, a.pkg, null, null); apps = OtherAppLinks.choices(ctx, kind) }) {
                Icon(UiIcons.Delete, contentDescription = stringResource(R.string.oal_forget, a.label))
            }
        }
    }
}

@Composable
private fun RadioRow(label: String, selected: Boolean, icon: android.graphics.drawable.Drawable? = null, onPick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().wideRow().heightIn(min = 52.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onPick).padding(horizontal = ROW_INSET),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        if (icon != null) {
            val picture = remember(icon) { runCatching { icon.toBitmap(96, 96).asImageBitmap() }.getOrNull() }
            if (picture != null) Image(picture, contentDescription = null, Modifier.padding(start = 16.dp).size(28.dp))
        }
        Text(label, Modifier.padding(start = 16.dp), style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun modeLabel(mode: String) = stringResource(
    when (mode) { OtherAppLinks.OPEN -> R.string.oal_mode_open; OtherAppLinks.STAY -> R.string.oal_mode_stay; else -> R.string.oal_mode_ask },
)

/** The sites whose links go to an app or browser the user chose. */
@Composable
private fun Sites() {
    val ctx = LocalContext.current
    var sites by remember { mutableStateOf(OtherAppLinks.sites(ctx)) }
    LifecycleResumeEffect(Unit) { sites = OtherAppLinks.sites(ctx); onPauseOrDispose { } }
    var editing by remember { mutableStateOf<OtherAppLinks.Site?>(null) }
    var adding by remember { mutableStateOf(false) }
    if (adding || editing != null) {
        SiteDialog(editing, onDismiss = { adding = false; editing = null }) { site ->
            OtherAppLinks.setSite(ctx, editing?.host, site)
            sites = OtherAppLinks.sites(ctx)
            adding = false
            editing = null
        }
    }
    Text(stringResource(R.string.oal_sites), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
    Text(stringResource(R.string.oal_sites_help), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    for (s in sites) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).clickable { editing = s }.padding(vertical = 8.dp)) {
                Text(s.host, style = MaterialTheme.typography.bodyLarge)
                Text("${s.label} · ${modeLabel(s.mode)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = { OtherAppLinks.setSite(ctx, s.host, null); sites = OtherAppLinks.sites(ctx) }) {
                Icon(UiIcons.Delete, contentDescription = stringResource(R.string.hosts_remove, s.host))
            }
        }
    }
    TextButton(onClick = { adding = true }) { Text(stringResource(R.string.oal_site_add)) }
}

@Composable
private fun SiteDialog(old: OtherAppLinks.Site?, onDismiss: () -> Unit, onSave: (OtherAppLinks.Site) -> Unit) {
    val ctx = LocalContext.current
    val pm = ctx.packageManager
    var typed by remember { mutableStateOf(old?.host.orEmpty()) }
    val host = OtherAppLinks.siteHost(typed)
    val openers = remember(host) { OtherAppLinks.openers(ctx, host) }
    var pkg by remember { mutableStateOf(old?.pkg) }
    var mode by remember { mutableStateOf(old?.mode ?: OtherAppLinks.ASK) }
    val app = openers.firstOrNull { it.packageName == pkg }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(old?.host ?: stringResource(R.string.oal_site_add)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                OutlinedTextField(
                    typed, { typed = it }, Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text(stringResource(R.string.main_website_address)) }, placeholder = { Text("example.com") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                )
                Text(stringResource(R.string.oal_site_app), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 16.dp))
                Column(Modifier.selectableGroup()) {
                    for (a in openers) RadioRow(a.loadLabel(pm).toString(), a.packageName == pkg, remember(a.packageName) { a.loadIcon(pm) }) { pkg = a.packageName }
                }
                HorizontalDivider()
                Column(Modifier.selectableGroup()) {
                    for (m in listOf(OtherAppLinks.ASK, OtherAppLinks.OPEN, OtherAppLinks.STAY)) RadioRow(modeLabel(m), m == mode) { mode = m }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = host != null && app != null, onClick = {
                onSave(OtherAppLinks.Site(host!!, app!!.packageName, app.loadLabel(pm).toString(), mode))
            }) { Text(stringResource(R.string.main_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.main_cancel)) } },
    )
}
