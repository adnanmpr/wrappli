package net.wzmn.wrappli.manager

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
        Column {
            Entry(UiIcons.Theme, stringResource(R.string.main_theme), stringResource(
                when (ThemeSetting.value) {
                    ThemeSetting.LIGHT -> R.string.main_theme_light
                    ThemeSetting.DARK -> R.string.main_theme_dark
                    else -> R.string.main_theme_system
                },
            )) { themeDialog = true }
            val tag = LanguageSetting.current(ctx)
            Entry(UiIcons.Language, stringResource(R.string.lang_title),
                if (tag.isEmpty()) stringResource(R.string.lang_system) else LanguageSetting.name(tag)) { languageDialog = true }
            HorizontalDivider()
            Entry(UiIcons.Bell, stringResource(R.string.main_notifications)) { c.showNotifications = true }
            Entry(UiIcons.Shield, plain(stringResource(R.string.main_menu_ad_blocking))) { c.showAdBlock = true }
            Entry(UiIcons.Extension, stringResource(R.string.ext_title), stringResource(R.string.ext_experimental)) { c.extensions.home(); c.showExtensions = true }
            Entry(UiIcons.Link, stringResource(R.string.oal_title)) { c.showOtherApps = true }
            if (c.apps.size > 1) Entry(UiIcons.DragHandle, stringResource(R.string.main_reorder_apps)) { c.arrangeApps = true; onBack() }
            HorizontalDivider()
            Entry(UiIcons.Save, plain(stringResource(R.string.main_menu_backup)), enabled = !c.busy) { askBackupPassword = true }
            Entry(UiIcons.Restore, plain(stringResource(R.string.main_menu_restore)), enabled = !c.busy) { openFrom.launch(arrayOf("*/*")) }
            HorizontalDivider()
            Entry(UiIcons.Download, stringResource(R.string.upd_menu),
                updates.available?.let { stringResource(R.string.upd_available, it.version) }
                    ?: stringResource(R.string.upd_installed, SelfUpdate.installedVersion(ctx))) { c.showUpdates = true }
        }
    }
}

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
