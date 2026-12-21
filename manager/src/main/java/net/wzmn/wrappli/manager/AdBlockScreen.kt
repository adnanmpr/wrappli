@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package net.wzmn.wrappli.manager

import androidx.compose.foundation.layout.FlowRow
import android.text.format.DateUtils
import androidx.annotation.StringRes
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

/** Asks for the ad blocking screen from an app's settings (its switch, while off in Wrappli). */
internal object AdBlockNav {
    var open by androidx.compose.runtime.mutableStateOf(false)
}

/** Ad and tracker blocking for all apps: the switch, the lists (RethinkDNS's), and page rules. */
@Composable
internal fun AdBlockScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { AdBlock.load(ctx) }
    val s by AdBlock.state.collectAsState()
    var choosing by rememberSaveable { mutableStateOf(false) }
    if (choosing) { ListChoice(s) { choosing = false }; return }
    BackHandler(onBack = onBack)
    val uri = LocalUriHandler.current

    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        TopBar(stringResource(R.string.scr_adblock_title), onBack)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Card(Modifier.fillMaxWidth()) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Icon(UiIcons.Shield, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.scr_adblock_block), style = MaterialTheme.typography.titleMedium)
                        Text(
                            when {
                                !s.enabled -> stringResource(R.string.scr_adblock_off)
                                s.updatedAt == 0L -> stringResource(R.string.scr_adblock_on_pending)
                                else -> stringResource(R.string.scr_adblock_on)
                            },
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = s.enabled, onCheckedChange = { AdBlock.setEnabled(ctx, it) })
                }
            }

            s.busy?.let { busy ->
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Text(busy, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            s.error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }

            SectionLabel(stringResource(R.string.scr_adblock_lists))
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        when (val n = s.chosen.size) {
                            0 -> stringResource(R.string.scr_adblock_recommended_lists)
                            else -> pluralStringResource(R.plurals.scr_adblock_lists_from, n, n)
                        },
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        if (s.updatedAt > 0) stringResource(R.string.scr_adblock_updated, s.domains, ago(s.updatedAt)) else stringResource(R.string.scr_adblock_not_downloaded),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val names = s.chosen.ifEmpty { AdBlock.defaults(s.catalog) }.sorted()
                    if (names.isNotEmpty()) Text(names.joinToString(" · "), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 4.dp))
                    if (s.stale && s.updatedAt > 0) Text(stringResource(R.string.scr_adblock_stale), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(enabled = s.busy == null, onClick = { choosing = true }) { Text(stringResource(R.string.scr_adblock_choose_lists)) }
                        Button(enabled = s.busy == null, onClick = { AdBlock.update(ctx) }) { Text(stringResource(R.string.scr_adblock_update_now)) }
                    }
                }
            }

            Text(
                stringResource(R.string.scr_adblock_footer),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
            TextButton(onClick = { uri.openUri(AdBlock.CATALOG_PAGE) }, modifier = Modifier.padding(bottom = 24.dp)) { Text(stringResource(R.string.scr_adblock_catalog)) }
        }
    }
}

private enum class Preset(@StringRes val label: Int, val packs: Set<String>) {
    RECOMMENDED(R.string.scr_adblock_preset_recommended, setOf("recommended")),
    LIGHT(R.string.scr_adblock_preset_light, setOf("liteprivacy")),
    AGGRESSIVE(R.string.scr_adblock_preset_aggressive, setOf("liteprivacy", "aggressiveprivacy")),
    EXTREME(R.string.scr_adblock_preset_extreme, setOf("liteprivacy", "aggressiveprivacy", "extremeprivacy")),
}

private val GROUPS = listOf("Privacy" to R.string.scr_adblock_group_privacy, "Security" to R.string.scr_adblock_group_security, "ParentalControl" to R.string.scr_adblock_group_parental)

/** RethinkDNS's catalog, by group, with its ready-made choices; the choice is kept on "Use". */
@Composable
private fun ListChoice(s: AdBlock.State, onDone: () -> Unit) {
    BackHandler(onBack = onDone)
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { if (s.catalog.isEmpty()) AdBlock.fetchCatalog(ctx) }
    val recommended = remember(s.catalog) { AdBlock.defaults(s.catalog) }
    var picked by remember(s.catalog) { mutableStateOf(s.chosen.ifEmpty { recommended }) }
    var query by rememberSaveable { mutableStateOf("") }
    val shown = remember(s.catalog, query) {
        val q = query.trim().lowercase()
        s.catalog.filter { q.isEmpty() || it.name.lowercase().contains(q) || it.project.lowercase().contains(q) || it.packs.any { p -> p.contains(q) } }
    }

    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        TopBar(stringResource(R.string.scr_adblock_choose_title), onDone)
        if (s.catalog.isEmpty()) {
            Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                if (s.busy != null) CircularProgressIndicator()
                Text(s.busy ?: s.error ?: "", style = MaterialTheme.typography.bodyMedium, color = if (s.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                if (s.busy == null) OutlinedButton(onClick = { AdBlock.fetchCatalog(ctx) }) { Text(stringResource(R.string.scr_adblock_try_again)) }
            }
            return@Column
        }
        LazyColumn(Modifier.weight(1f).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            item {
                Text(
                    stringResource(R.string.scr_adblock_choice_intro),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (p in Preset.entries) {
                        val set = if (p == Preset.RECOMMENDED) recommended else s.catalog.filter { e -> e.packs.any { it in p.packs } }.map { it.name }.toSet()
                        FilterChip(selected = picked == set, onClick = { picked = set }, label = { Text(stringResource(R.string.scr_adblock_preset_count, stringResource(p.label), set.size)) })
                    }
                }
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().remoteLeavesField(), singleLine = true, keyboardOptions = remoteKeyboard(), placeholder = { Text(stringResource(R.string.scr_adblock_search)) })
            }
            for ((key, labelRes) in GROUPS + listOf("" to R.string.scr_adblock_group_other)) {
                val inGroup = shown.filter { if (key.isEmpty()) GROUPS.none { g -> g.first == it.group } else it.group == key }
                if (inGroup.isEmpty()) continue
                item(key = "h$key") {
                    val n = inGroup.count { it.name in picked }
                    val label = stringResource(labelRes)
                    SectionLabel(if (n > 0) stringResource(R.string.scr_adblock_group_chosen, label, n) else label)
                }
                items(inGroup, key = { it.name }) { e ->
                    Row(
                        Modifier.fillMaxWidth().wideRow().clickable { picked = if (e.name in picked) picked - e.name else picked + e.name }.padding(horizontal = ROW_INSET).padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = e.name in picked, onCheckedChange = { on -> picked = if (on) picked + e.name else picked - e.name })
                        Column(Modifier.weight(1f)) {
                            Text(e.name, style = MaterialTheme.typography.bodyLarge)
                            val about = listOfNotNull(e.project.takeIf { it.isNotBlank() && !e.name.contains(it) }) + e.packs.map { packLabel(ctx, it) }
                            if (about.isNotEmpty()) Text(about.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        Button(
            enabled = true,
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            onClick = {
                AdBlock.setChosen(ctx, picked)
                if (s.enabled) AdBlock.update(ctx)
                onDone()
            },
        ) { Text(pluralStringResource(if (s.enabled) R.plurals.scr_adblock_use_download else R.plurals.scr_adblock_use, picked.size, picked.size)) }
    }
}

private fun packLabel(ctx: android.content.Context, p: String) = when (p) {
    "liteprivacy" -> ctx.getString(R.string.scr_adblock_pack_light)
    "aggressiveprivacy" -> ctx.getString(R.string.scr_adblock_pack_aggressive)
    "extremeprivacy" -> ctx.getString(R.string.scr_adblock_pack_extreme)
    else -> p
}

private fun ago(t: Long) = DateUtils.getRelativeTimeSpanString(t, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString().lowercase()
