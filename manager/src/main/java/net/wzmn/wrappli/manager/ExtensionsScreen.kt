@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package net.wzmn.wrappli.manager

import androidx.compose.foundation.layout.FlowRow
import android.webkit.WebView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** "1 of 3 on" for an app's settings list. */
@Composable
internal fun extensionsSummary(m: ExtensionsModel, pkg: String): String {
    val list = remember(m.version, pkg) { m.list().map { m.isOn(pkg, it.id) } }
    return if (list.isEmpty()) stringResource(R.string.us_summary_none) else stringResource(R.string.us_summary, list.count { it }, list.size)
}

@Composable
private fun ExtensionIcon(id: String, version: Int) {
    val ctx = LocalContext.current
    val icon by produceState<ImageBitmap?>(null, id, version) { value = ExtensionStore.icon(ctx, id)?.asImageBitmap() }
    icon?.let { Image(it, contentDescription = null, modifier = Modifier.size(32.dp)) } ?: androidx.compose.foundation.layout.Spacer(Modifier.size(32.dp))
}

@Composable
private fun sites(e: Extension): String =
    if (e.hosts.isEmpty() || "*" in e.hosts) stringResource(R.string.ext_every_site) else stringResource(R.string.us_runs_on, e.hosts.take(6).joinToString(", "))

/**
 * The extensions. From Wrappli's settings ([app] null): the list, each with a page where it is
 * turned on per app. From an app's settings: the same list with that app's switches.
 */
@Composable
internal fun ExtensionsPage(m: ExtensionsModel, app: AppRecord?, apps: List<AppRecord>, supported: (AppRecord) -> Boolean, onUpdate: (() -> Unit)?, onBack: () -> Unit) {
    val list = remember(m.version) { m.list() }
    val open = list.firstOrNull { it.id == m.open }
    // Once: the feature is experimental.
    val prefs = androidx.compose.ui.platform.LocalContext.current.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE)
    var note by remember { mutableStateOf(!prefs.getBoolean("extExperimentalSeen", false)) }
    if (note) AlertDialog(
        onDismissRequest = { note = false; prefs.edit().putBoolean("extExperimentalSeen", true).apply() },
        title = { Text(stringResource(R.string.ext_experimental_title)) },
        text = { Text(stringResource(R.string.ext_experimental_text)) },
        confirmButton = { TextButton(onClick = { note = false; prefs.edit().putBoolean("extExperimentalSeen", true).apply() }) { Text(stringResource(android.R.string.ok)) } },
    )
    if (open != null) {
        ExtensionPage(m, open, app, apps, supported) { m.open = null }
        if (app != null) m.offer?.takeIf { it.forPackage == app.packageName }?.let { ExtensionOfferDialog(m, it, app.label) }
        return
    }
    m.store?.let { store ->
        ExtensionStorePage(m, store, list.flatMap { e -> listOfNotNull(e.id, e.source?.let(ExtensionsModel::storeKey)) }.toSet(), app) { m.store = null }
        if (app != null) m.offer?.takeIf { it.forPackage == app.packageName }?.let { ExtensionOfferDialog(m, it, app.label) }
        return
    }
    var askLink by remember { mutableStateOf(false) }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) m.offerFile(uri, app?.packageName) }
    SettingsFrame(stringResource(R.string.ext_title), onBack = onBack) {
        Text(stringResource(if (app == null) R.string.ext_intro else R.string.ext_intro_app), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        EngineTooOld()
        if (app != null && !supported(app)) NeedsUpdateRow(stringResource(R.string.ext_title), onUpdate)
        if (list.isEmpty()) Text(stringResource(R.string.ext_none), style = MaterialTheme.typography.bodyLarge)
        for (e in list) {
            Row(
                Modifier.fillMaxWidth().wideRow().clickable { m.open = e.id }.padding(horizontal = ROW_INSET).padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                ExtensionIcon(e.id, m.version)
                Column(Modifier.weight(1f)) {
                    Text(e.name, style = MaterialTheme.typography.bodyLarge)
                    val on = if (app == null) apps.filter { m.isOn(it.packageName, e.id) }.joinToString(", ") { it.label } else ""
                    Text(
                        if (app == null) on.ifEmpty { stringResource(R.string.ext_off_everywhere) }
                        else if (!e.runsOn(app.startUrl)) stringResource(R.string.ext_not_this_site) else e.description,
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2,
                    )
                }
                if (app != null) SplitSwitch(m.isOn(app.packageName, e.id)) { m.setOn(app.packageName, e.id, it) }
                else androidx.compose.material3.Icon(UiIcons.Next, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Text(stringResource(R.string.ext_find), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
        for (st in Store.entries) androidx.compose.material3.Button(modifier = Modifier.fillMaxWidth(), onClick = { m.store = st }) { Text(stringResource(st.title)) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { askLink = true }) { Text(stringResource(R.string.us_add_link)) }
            OutlinedButton(onClick = { pickFile.launch(arrayOf("*/*")) }) { Text(stringResource(R.string.us_add_file)) }
        }
    }
    if (askLink) LinkDialog({ askLink = false }) { m.offerUrl(it, app?.packageName) }
    if (app != null) m.offer?.takeIf { it.forPackage == app.packageName }?.let { ExtensionOfferDialog(m, it, app.label) }
}

/** Says so when the device's browser engine cannot run extensions: the apps then leave them out (`Extensions.supported` in the shell, the same three). */
@Composable
private fun EngineTooOld() {
    val ctx = LocalContext.current
    val engine by produceState<Pair<String, String>?>(null) {
        value = withContext(Dispatchers.Default) {
            val runs = listOf(WebViewFeature.JS_INJECTION_IN_FRAME_AND_WORLD, WebViewFeature.WEB_MESSAGE_LISTENER, WebViewFeature.SERVICE_WORKER_BASIC_USAGE)
                .all(WebViewFeature::isFeatureSupported)
            val p = if (runs) null else WebView.getCurrentWebViewPackage()
            p?.let { (it.applicationInfo?.loadLabel(ctx.packageManager)?.toString() ?: it.packageName) to it.versionName.orEmpty().substringBefore('.') }
        }
    }
    engine?.let { (name, version) ->
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
            Text(stringResource(R.string.ext_engine_old, name, version), modifier = Modifier.fillMaxWidth().padding(16.dp), color = MaterialTheme.colorScheme.onErrorContainer)
        }
    }
}

@Composable
private fun LinkDialog(onDismiss: () -> Unit, onAdd: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.ext_link_title)) },
        text = {
            OutlinedTextField(
                text, { text = it }, singleLine = true, modifier = Modifier.fillMaxWidth().remoteLeavesField(),
                placeholder = { Text("https://chromewebstore.google.com/…") }, keyboardOptions = remoteKeyboard(KeyboardOptions(keyboardType = KeyboardType.Uri)),
            )
        },
        confirmButton = {
            TextButton(enabled = text.trim().let { it.startsWith("https://") || ExtensionStore.isValidId(it) }, onClick = { onDismiss(); onAdd(text) }) { Text(stringResource(R.string.us_add)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.main_cancel)) } },
    )
}

/** One extension: what it is, the apps it is on in, update, remove. */
@Composable
private fun ExtensionPage(m: ExtensionsModel, e: Extension, app: AppRecord?, apps: List<AppRecord>, supported: (AppRecord) -> Boolean, onBack: () -> Unit) {
    var confirmRemove by remember { mutableStateOf(false) }
    val small = MaterialTheme.typography.bodySmall
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    SettingsFrame(e.name, onBack = onBack) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            ExtensionIcon(e.id, m.version)
            Column {
                Text(stringResource(R.string.us_version, e.version), style = small, color = dim)
                Text(sites(e), style = small, color = dim)
            }
        }
        if (e.description.isNotEmpty()) Text(e.description, style = MaterialTheme.typography.bodyMedium)
        val ctx = androidx.compose.ui.platform.LocalContext.current
        val hasPage = remember(m.version, e.id) { ExtensionStore.hasPage(ctx, e.id) }
        val shared = remember(m.version, e.id) { m.isShared(e.id) }
        // Shared: one button, the same settings in any app. Else each app's own, from its row below (name ›).
        if (hasPage && shared) {
            val on = apps.filter { supported(it) && m.isOn(it.packageName, e.id) }
            androidx.compose.material3.Button(modifier = Modifier.fillMaxWidth(), enabled = on.isNotEmpty(), onClick = {
                ExtensionStore.openSettings(ctx, (on.firstOrNull { it.packageName == app?.packageName } ?: on[0]).packageName, e.id)
            }) { Text(stringResource(R.string.ext_settings)) }
            Text(stringResource(if (on.isEmpty()) R.string.ext_settings_off else R.string.ext_limits_shared), style = small, color = dim)
        }
        var confirmShare by remember { mutableStateOf(false) }
        var confirmApart by remember { mutableStateOf(false) }
        SwitchRow(stringResource(R.string.ext_shared), null, remember(m.version, e.id) { m.isShared(e.id) }) {
            // On: settings of all but one app are about to be dropped. Off: each app keeps a copy, which takes space. Asked first.
            when {
                !it -> confirmApart = true
                apps.count { a -> m.isOn(a.packageName, e.id) } > 1 -> confirmShare = true
                else -> m.setShared(e.id, true)
            }
        }
        if (confirmApart) AlertDialog(
            onDismissRequest = { confirmApart = false },
            title = { Text(stringResource(R.string.ext_apart_title)) },
            text = { Text(stringResource(R.string.ext_apart_text, e.name)) },
            confirmButton = { TextButton(onClick = { confirmApart = false; m.setShared(e.id, false) }) { Text(stringResource(R.string.ext_apart_yes)) } },
            dismissButton = { TextButton(onClick = { confirmApart = false }) { Text(stringResource(R.string.main_cancel)) } },
        )
        if (confirmShare) AlertDialog(
            onDismissRequest = { confirmShare = false },
            title = { Text(stringResource(R.string.ext_shared_confirm_title)) },
            text = { Text(stringResource(R.string.ext_shared_confirm_text, e.name)) },
            confirmButton = { TextButton(onClick = { confirmShare = false; m.setShared(e.id, true) }) { Text(stringResource(R.string.ext_shared_confirm_yes)) } },
            dismissButton = { TextButton(onClick = { confirmShare = false }) { Text(stringResource(R.string.main_cancel)) } },
        )
        Text(stringResource(R.string.ext_on_in), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
        // The sites it is for come first.
        for (a in if (app != null) listOf(app) else remember(apps, e.id) { apps.sortedByDescending { e.runsOn(it.startUrl) } }) {
            val note = when {
                !supported(a) -> R.string.main_needs_update
                !e.runsOn(a.startUrl) -> R.string.ext_not_this_site
                else -> null
            }
            val isOn = remember(m.version, a.packageName) { m.isOn(a.packageName, e.id) }
            // Its own settings in this app: the name opens them, the switch beside it turns it on and off (as Android's settings).
            if (hasPage && !shared && isOn && supported(a)) Row(
                Modifier.fillMaxWidth().wideRow().padding(end = ROW_INSET),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).clickable { ExtensionStore.openSettings(ctx, a.packageName, e.id) }.padding(start = ROW_INSET).padding(vertical = 8.dp)) {
                    Text(a.label, style = MaterialTheme.typography.bodyLarge)
                    Text(stringResource(note ?: R.string.ext_own_settings), style = small, color = dim)
                }
                SplitSwitch(true) { m.setOn(a.packageName, e.id, it) }
            } else SwitchRow(a.label, note?.let { stringResource(it) }, isOn) { m.setOn(a.packageName, e.id, it) }
        }
        Text(stringResource(R.string.ext_permissions), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
        AsksList(e.asks)
        e.source?.let { from ->
            val state = m.updates[e.id]
            Text(stringResource(R.string.us_from_link, from), style = small, color = dim)
            OutlinedButton(enabled = state?.first != UpdateState.CHECKING, onClick = { m.checkUpdate(e, app?.packageName) }) { Text(stringResource(R.string.us_check_update)) }
            when (state?.first) {
                UpdateState.CHECKING -> CircularProgressIndicator(Modifier.size(24.dp))
                UpdateState.LATEST -> Text(stringResource(R.string.us_up_to_date), style = small)
                UpdateState.UPDATED -> Text(stringResource(R.string.us_updated, state.second), style = small, color = MaterialTheme.colorScheme.primary)
                UpdateState.FAILED -> Text(state.second, style = small, color = MaterialTheme.colorScheme.error)
                null -> {}
            }
        } ?: Text(stringResource(R.string.us_from_file), style = small, color = dim)
        OutlinedButton(onClick = { confirmRemove = true }) { Text(stringResource(R.string.us_remove)) }
    }
    if (confirmRemove) AlertDialog(
        onDismissRequest = { confirmRemove = false },
        title = { Text(stringResource(R.string.ext_remove_title)) },
        text = { Text(stringResource(R.string.ext_remove_text)) },
        confirmButton = { TextButton(onClick = { confirmRemove = false; m.remove(e.id) }) { Text(stringResource(R.string.us_remove)) } },
        dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text(stringResource(R.string.main_cancel)) } },
    )
}

/** Before adding: what it is, and all it may do, as browsers show. [appName]: the app it will be on in at once. */
@Composable
internal fun ExtensionOfferDialog(m: ExtensionsModel, offer: ExtensionOffer, appName: String?) {
    val e = offer.extension
    val dismiss = { m.offer = null }
    val ctx = LocalContext.current
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(if (offer.before != null) R.string.ext_update_title else R.string.ext_offer_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when {
                    offer.error != null -> Text(offer.error, color = MaterialTheme.colorScheme.error)
                    e == null -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        CircularProgressIndicator()
                        Text(stringResource(R.string.ext_loading))
                    }
                    else -> {
                        val icon by produceState<ImageBitmap?>(null, offer) { value = offer.zip?.let { ExtensionStore.icon(ctx, it) }?.asImageBitmap() }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            icon?.let { Image(it, contentDescription = null, modifier = Modifier.size(40.dp)) }
                            Column {
                                Text(e.name, style = MaterialTheme.typography.titleMedium)
                                Text(stringResource(R.string.us_version, e.version), style = MaterialTheme.typography.bodySmall, color = dim)
                                Text(stringResource(ExtensionsModel.storeOf(e.source)?.title ?: R.string.ext_from_elsewhere), style = MaterialTheme.typography.bodySmall, color = dim)
                            }
                        }
                        // The same id, which a file says of itself: it would take over in every app where that one is on.
                        offer.replaces?.let { Text(stringResource(R.string.ext_replaces, it.name, it.version), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
                        if (e.description.isNotEmpty() && offer.before == null) Text(e.description, style = MaterialTheme.typography.bodyMedium)
                        AsksList(e.asks, offer.before)
                        androidx.compose.material3.HorizontalDivider()
                        Text(stringResource(R.string.ext_only_there), style = MaterialTheme.typography.bodySmall, color = dim)
                        Text(stringResource(R.string.ext_warning), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        if (offer.before == null) Text(if (appName != null) stringResource(R.string.ext_will_be_on, appName) else stringResource(R.string.ext_choose_next), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        },
        confirmButton = { if (e != null) TextButton(onClick = { m.add(offer); dismiss() }) { Text(stringResource(if (offer.before != null) R.string.ext_update else R.string.us_add)) } },
        dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.main_cancel)) } },
    )
}
