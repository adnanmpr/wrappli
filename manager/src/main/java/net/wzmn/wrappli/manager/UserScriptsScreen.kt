@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package net.wzmn.wrappli.manager

import androidx.compose.foundation.layout.FlowRow
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.wzmn.wrappli.webmanifest.UserScript
import net.wzmn.wrappli.webmanifest.UserScripts

/** "On, 2 of 3" for the settings list. */
@Composable
internal fun userScriptsSummary(m: UserScriptsModel, pkg: String): String {
    val list = remember(m.version, pkg) { m.list(pkg) }
    return if (list.isEmpty()) stringResource(R.string.us_summary_none)
    else stringResource(R.string.us_summary, list.count { it.enabled }, list.size)
}

/** Where a script runs, in words. */
@Composable
private fun sitesText(s: UserScript): String {
    val sites = UserScripts.sitesOf(s.meta)
    return if (sites.isEmpty()) stringResource(R.string.us_runs_everywhere)
    else stringResource(R.string.us_runs_on, sites.joinToString(", ") { if (it == "*") "*" else it })
}

/** One app's user scripts: the list, adding from a link or a file, and one script's page. */
@Composable
internal fun UserScriptsPage(
    m: UserScriptsModel, pkg: String, appName: String, supported: Boolean, onUpdate: (() -> Unit)?, onBack: () -> Unit,
) {
    var openId by rememberSaveable { mutableStateOf<String?>(null) }
    val list = remember(m.version, pkg) { m.list(pkg) }
    val open = list.firstOrNull { it.id == openId }
    if (open != null) {
        ScriptPage(m, pkg, open) { openId = null }
        return
    }
    var askLink by remember { mutableStateOf(false) }
    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) m.offerFile(uri, pkg)
    }
    SettingsFrame(stringResource(R.string.us_title), onBack = onBack) {
        Text(stringResource(R.string.us_intro), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (!supported) NeedsUpdateRow(stringResource(R.string.us_title), onUpdate)
        m.added?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
            LaunchedEffect(it) { kotlinx.coroutines.delay(6000); m.added = null }
        }
        if (list.isEmpty()) Text(stringResource(R.string.us_none), style = MaterialTheme.typography.bodyLarge)
        for (s in list) {
            Row(
                Modifier.fillMaxWidth().wideRow().clickable { openId = s.id }.padding(horizontal = ROW_INSET).padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).padding(end = 16.dp)) {
                    Text(s.meta.name.ifEmpty { "?" }, style = MaterialTheme.typography.bodyLarge)
                    Text(
                        listOfNotNull(s.meta.version.takeIf { it.isNotEmpty() }?.let { "v$it" }, s.meta.description.takeIf { it.isNotEmpty() }).joinToString(" · ")
                            .ifEmpty { sitesText(s) },
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2,
                    )
                }
                SplitSwitch(s.enabled) { m.setEnabled(pkg, s.id, it) }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { askLink = true }) { Text(stringResource(R.string.us_add_link)) }
            OutlinedButton(onClick = { pickFile.launch(arrayOf("*/*")) }) { Text(stringResource(R.string.us_add_file)) }
        }
        Text(stringResource(R.string.us_tip), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (askLink) LinkDialog(onDismiss = { askLink = false }) { m.offerUrl(it, pkg) }
    m.offer?.takeIf { it.forPackage == pkg }?.let { ScriptOfferDialog(m, it, listOf(pkg to appName)) }
}

@Composable
private fun LinkDialog(onDismiss: () -> Unit, onAdd: (String) -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.us_link_title)) },
        text = {
            OutlinedTextField(
                text, { text = it }, singleLine = true, modifier = Modifier.fillMaxWidth().remoteLeavesField(),
                placeholder = { Text(stringResource(R.string.us_link_hint)) },
                keyboardOptions = remoteKeyboard(KeyboardOptions(keyboardType = KeyboardType.Uri)),
            )
        },
        confirmButton = {
            TextButton(enabled = text.trim().startsWith("https://"), onClick = { onDismiss(); onAdd(text.trim()) }) { Text(stringResource(R.string.us_add)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.main_cancel)) } },
    )
}

/** One script: what it is, where it runs, on/off, update, its code, remove. */
@Composable
private fun ScriptPage(m: UserScriptsModel, pkg: String, s: UserScript, onBack: () -> Unit) {
    val meta = s.meta
    var showCode by rememberSaveable { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }
    val small = MaterialTheme.typography.bodySmall
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    SettingsFrame(meta.name.ifEmpty { "?" }, onBack = onBack) {
        val about = listOfNotNull(
            meta.version.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.us_version, it) },
            meta.author.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.us_by, it) },
        ).joinToString(" · ")
        if (about.isNotEmpty()) Text(about, style = small, color = dim)
        if (meta.description.isNotEmpty()) Text(meta.description, style = MaterialTheme.typography.bodyMedium)
        SwitchRow(stringResource(R.string.us_on), sitesText(s), s.enabled) { m.setEnabled(pkg, s.id, it) }
        if (meta.grants.any { it == "GM_xmlhttpRequest" || it == "GM.xmlHttpRequest" }) {
            Text(stringResource(R.string.us_xhr), style = small, color = dim)
        }
        Text(s.source?.let { stringResource(R.string.us_from_link, it) } ?: stringResource(R.string.us_from_file), style = small, color = dim)
        if (meta.updateFrom(s.source) != null) {
            val state = m.updates[s.id]
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(enabled = state?.first != UpdateState.CHECKING, onClick = { m.checkUpdate(pkg, s.id) }) {
                    Text(stringResource(R.string.us_check_update))
                }
                if (state?.first == UpdateState.CHECKING) CircularProgressIndicator(Modifier.padding(4.dp))
            }
            when (state?.first) {
                UpdateState.LATEST -> Text(stringResource(R.string.us_up_to_date), style = small)
                UpdateState.UPDATED -> Text(stringResource(R.string.us_updated, state.second), style = small, color = MaterialTheme.colorScheme.primary)
                UpdateState.FAILED -> Text(state.second, style = small, color = MaterialTheme.colorScheme.error)
                else -> {}
            }
        }
        TextButton(onClick = { showCode = !showCode }) { Text(stringResource(if (showCode) R.string.us_hide_code else R.string.us_show_code)) }
        if (showCode) {
            Card(Modifier.fillMaxWidth()) {
                Text(
                    s.code.take(60_000), fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 14.sp,
                    modifier = Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState()).padding(8.dp),
                )
            }
        }
        OutlinedButton(onClick = { confirmRemove = true }) { Text(stringResource(R.string.us_remove)) }
    }
    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text(stringResource(R.string.us_remove_title)) },
            text = { Text(stringResource(R.string.us_remove_text)) },
            confirmButton = { TextButton(onClick = { confirmRemove = false; m.remove(pkg, s.id); onBack() }) { Text(stringResource(R.string.us_remove)) } },
            dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text(stringResource(R.string.main_cancel)) } },
        )
    }
}

/**
 * Adding a script: reading it, what it is and where it runs, the warning, and which app it goes
 * into ([apps]: package and name; those whose site the script is for first).
 */
@Composable
internal fun ScriptOfferDialog(m: UserScriptsModel, offer: ScriptOffer, apps: List<Pair<String, String>>, startUrls: Map<String, String> = emptyMap()) {
    val s = offer.script
    val context = androidx.compose.ui.platform.LocalContext.current
    val dismiss = { m.offer = null }
    val ordered = remember(s, apps) {
        if (s == null) apps else apps.sortedByDescending { (pkg, _) -> startUrls[pkg]?.let { UserScripts.runsOn(s.meta, it) } == true }
    }
    var chosen by remember(offer) { mutableStateOf(offer.forPackage ?: ordered.firstOrNull()?.first) }
    val existing = remember(s, chosen) { chosen?.let { p -> s?.let { m.list(p).firstOrNull { it.meta.key == s.meta.key } } } }
    val addedText = apps.firstOrNull { it.first == chosen }?.second?.let { stringResource(R.string.us_added, it) }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.us_offer_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    offer.error != null -> Text(offer.error, color = MaterialTheme.colorScheme.error)
                    s == null -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        CircularProgressIndicator()
                        Text(stringResource(R.string.us_loading))
                    }
                    else -> {
                        Text(
                            s.meta.name + (s.meta.version.takeIf { it.isNotEmpty() }?.let { "  v$it" } ?: ""),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        if (s.meta.description.isNotEmpty()) Text(s.meta.description, style = MaterialTheme.typography.bodyMedium)
                        Text(sitesText(s), style = MaterialTheme.typography.bodySmall)
                        if (s.requires.isNotEmpty()) Text(stringResource(R.string.us_requires, s.requires.size), style = MaterialTheme.typography.bodySmall)
                        existing?.let { Text(stringResource(R.string.us_replaces, it.meta.version.ifEmpty { "?" }), style = MaterialTheme.typography.bodySmall) }
                        Text(stringResource(R.string.us_warning), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        if (offer.forPackage == null) {
                            if (apps.isEmpty()) Text(stringResource(R.string.us_no_apps))
                            else {
                                Text(stringResource(R.string.us_choose_app), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 4.dp))
                                for ((pkg, name) in ordered) {
                                    val matches = startUrls[pkg]?.let { UserScripts.runsOn(s.meta, it) } == true
                                    Row(
                                        Modifier.fillMaxWidth().wideRow().selectable(selected = chosen == pkg, onClick = { chosen = pkg }).padding(horizontal = ROW_INSET),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        RadioButton(selected = chosen == pkg, onClick = { chosen = pkg })
                                        Column {
                                            Text(name)
                                            if (matches) Text(stringResource(R.string.us_matches), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (s != null) TextButton(enabled = chosen != null, onClick = {
                chosen?.let { m.add(it, s); m.added = addedText }
                // From a share, over the home screen: said there.
                if (offer.forPackage == null && addedText != null) android.widget.Toast.makeText(context, addedText, android.widget.Toast.LENGTH_LONG).show()
                dismiss()
            }) { Text(stringResource(R.string.us_add)) }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.main_cancel)) } },
    )
}
