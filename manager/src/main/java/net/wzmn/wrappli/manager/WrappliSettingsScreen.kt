package net.wzmn.wrappli.manager

import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material3.OutlinedTextField
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

/** Wrappli's own settings, from the gear on its home screen. Each app's are on its own screen ([EditScreen]). */
@Composable
internal fun WrappliSettingsScreen(c: ManagerController, onBack: () -> Unit) {
    val ctx = LocalContext.current
    var themeDialog by remember { mutableStateOf(false) }
    var languageDialog by remember { mutableStateOf(false) }
    if (themeDialog) ThemeDialog { themeDialog = false }
    if (languageDialog) LanguageDialog(hasApps = c.apps.isNotEmpty(), forAll = c::setLanguageForAll) { languageDialog = false }

    // Backup: a password first, then where to save (picking a place creates the file, so a
    // cancelled password must not come after it: it left an empty file). Restore: pick the file,
    // then its password.
    var askBackupPassword by remember { mutableStateOf(false) }
    var backupPassword by remember { mutableStateOf<CharArray?>(null) }
    var restoreFrom by remember { mutableStateOf<android.net.Uri?>(null) }
    val saveTo = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val pw = backupPassword
        backupPassword = null
        if (uri != null && pw != null) c.backup(uri, pw) else pw?.fill(' ')
    }
    val openFrom = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) restoreFrom = uri
    }
    if (askBackupPassword) {
        PasswordDialog(
            true,
            onDismiss = { askBackupPassword = false },
            onDone = { pw ->
                askBackupPassword = false
                backupPassword = pw
                saveTo.launch("wrappli-backup-${java.time.LocalDate.now()}.wrappli")
            },
        )
    }
    restoreFrom?.let { uri ->
        PasswordDialog(
            false,
            onDismiss = { restoreFrom = null },
            // What comes back is on the home screen, with "Install all".
            onDone = { pw -> restoreFrom = null; c.restore(uri, pw); onBack() },
        )
    }

    val updates by SelfUpdate.state.collectAsState()
    SettingsFrame(stringResource(R.string.main_settings), onBack) {
        StatusLine(c)
        var search by rememberSaveable { mutableStateOf("") }
        val theme = stringResource(when (ThemeSetting.onTv(ctx, ThemeSetting.value)) {
            ThemeSetting.LIGHT -> R.string.main_theme_light
            ThemeSetting.DARK -> R.string.main_theme_dark
            else -> R.string.main_theme_system
        })
        val tag = LanguageSetting.current(ctx)
        fun more(vararg ids: Int) = ids.map { ctx.getString(it) }
        // Groups apart by a line; each entry with words from its own screen, so the search finds what is inside.
        val groups = listOf(
            listOf(
                Item(UiIcons.Theme, stringResource(R.string.main_theme), theme, more = more(R.string.main_theme_light, R.string.main_theme_dark, R.string.main_theme_system)) { themeDialog = true },
                Item(UiIcons.Language, stringResource(R.string.lang_title), if (tag.isEmpty()) stringResource(R.string.lang_system) else LanguageSetting.name(tag)) { languageDialog = true },
            ),
            listOfNotNull(
                Item(UiIcons.Bell, stringResource(R.string.main_notifications), more = more(R.string.scr_notif_listen, R.string.core_listen_title)) { c.showNotifications = true },
                Item(UiIcons.Shield, plain(stringResource(R.string.main_menu_ad_blocking)), more = more(R.string.scr_adblock_lists, R.string.scr_adblock_choose_title, R.string.scr_adblock_update_now)) { c.showAdBlock = true },
                Item(UiIcons.Extension, stringResource(R.string.ext_title), stringResource(R.string.ext_experimental), more = more(R.string.ext_find, R.string.ext_chrome_store, R.string.ext_firefox_store)) { c.extensions.home(); c.showExtensions = true },
                Item(UiIcons.Link, stringResource(R.string.oal_title), more = more(R.string.oal_mode_ask)) { c.showOtherApps = true },
                if (c.apps.size > 1) Item(UiIcons.DragHandle, stringResource(R.string.main_reorder_apps)) { c.arrangeApps = true; onBack() } else null,
                Item(UiIcons.Tune, stringResource(R.string.def_title), stringResource(R.string.def_summary),
                    more = more(R.string.screen_menu, R.string.bars_title, R.string.refresh_auto, R.string.main_block_ads)) { c.showDefaults = true },
            ),
            listOf(
                Item(UiIcons.Save, plain(stringResource(R.string.main_menu_backup)), enabled = !c.busy) { askBackupPassword = true },
                Item(UiIcons.Restore, plain(stringResource(R.string.main_menu_restore)), enabled = !c.busy) { openFrom.launch(arrayOf("*/*")) },
            ),
            listOf(
                Item(UiIcons.Download, stringResource(R.string.upd_menu),
                    updates.available?.let { stringResource(R.string.upd_available, SelfUpdate.ltr(it.version)) }
                        ?: stringResource(R.string.upd_installed, SelfUpdate.ltr(SelfUpdate.installedVersion(ctx))),
                    more = more(R.string.upd_switch, R.string.upd_pre, R.string.upd_check)) { c.showUpdates = true },
            ),
        )
        OutlinedTextField(
            value = search, onValueChange = { search = it }, singleLine = true,
            placeholder = { Text(stringResource(R.string.search_settings)) },
            leadingIcon = { Icon(UiIcons.Search, contentDescription = null) },
            modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp).remoteLeavesField(),
            keyboardOptions = remoteKeyboard(KeyboardOptions(imeAction = ImeAction.Search)),
        )
        Column {
            if (search.isBlank()) groups.forEachIndexed { i, g ->
                if (i > 0) HorizontalDivider()
                g.forEach { Entry(it.icon, it.title, it.summary, it.enabled, it.onClick) }
            } else {
                val words = search.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
                fun has(t: String) = t.lowercase().let { l -> words.all { it in l } }
                val found = groups.flatten().mapNotNull { e ->
                    when {
                        has("${e.title} ${e.summary.orEmpty()}") -> e
                        else -> e.more.firstOrNull(::has)?.let { e.copy(summary = it) }
                            ?: e.takeIf { has("${e.title} ${e.more.joinToString(" ")}") }
                    }
                }
                if (found.isEmpty()) Text(stringResource(R.string.search_settings_none), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 16.dp))
                found.forEach { Entry(it.icon, it.title, it.summary, it.enabled, it.onClick) }
            }
        }
    }
}

private data class Item(val icon: ImageVector, val title: String, val summary: String? = null, val enabled: Boolean = true,
    val more: List<String> = emptyList(), val onClick: () -> Unit)

/** A menu's name for something, without the "…" that fits a menu only. */
private fun plain(menuText: String) = menuText.trimEnd('…', ' ', ' ')

@Composable
private fun Entry(icon: ImageVector, title: String, summary: String? = null, enabled: Boolean = true, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().wideRow().clickable(enabled = enabled, onClick = onClick).alpha(if (enabled) 1f else .5f)
            .heightIn(min = 60.dp).padding(horizontal = ROW_INSET, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f).padding(start = 20.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (summary != null) Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
