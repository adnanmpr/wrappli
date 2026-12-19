package net.wzmn.wrappli.manager

import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.ui.composed
import androidx.compose.animation.core.VectorConverter
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.onPlaced
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.runtime.DisposableEffect
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.Slider
import androidx.compose.material3.RadioButton
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.FilterChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableIntStateOf
import kotlinx.coroutines.withContext
import android.graphics.Bitmap
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.annotation.StringRes
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import net.wzmn.wrappli.webmanifest.UserAgents
import net.wzmn.wrappli.webmanifest.PlainHttp
import net.wzmn.wrappli.webmanifest.CssColor
import net.wzmn.wrappli.webmanifest.LinkHandler

class MainActivity : ComponentActivity() {
    override fun attachBaseContext(base: android.content.Context) = super.attachBaseContext(LanguageSetting.wrap(base))

    companion object {
        /** From an app's "Manage in Wrappli": open its edit screen. */
        const val ACTION_MANAGE = "net.wzmn.wrappli.action.MANAGE"
        const val EXTRA_PACKAGE = "net.wzmn.wrappli.extra.PACKAGE"
        const val EXTRA_URL = "net.wzmn.wrappli.extra.URL"
        /** The listener's notification: open the Notifications screen. */
        const val ACTION_NOTIFICATIONS = "net.wzmn.wrappli.action.NOTIFICATIONS"
        /** The notification about a new Wrappli: open its screen. */
        const val ACTION_UPDATES = "net.wzmn.wrappli.action.UPDATES"
        private const val KEY_SETTINGS = "showSettings"
    }

    private lateinit var controller: ManagerController

    /** Notices apps installed or removed outside the manager while it is on screen. */
    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = controller.refresh()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        ThemeSetting.load(applicationContext)
        controller = ManagerController.forMainScreen(applicationContext)
        runCatching { AdBlock.clearIdleSwitches(applicationContext) }
        runCatching { SelfUpdate.schedule(applicationContext); SelfUpdate.load(applicationContext) }
        // Made again (a new language, chosen in these very settings): stay in them.
        controller.showSettings = savedInstanceState?.getBoolean(KEY_SETTINGS) == true
        handleShare(intent)
        setContent {
            val context = LocalContext.current
            val dark = ThemeSetting.isDark()
            WrappliTheme(colorScheme = appColors(context, dark)) {
                Surface(Modifier.fillMaxSize()) {
                    val draft = controller.draft
                    val edit = controller.edit
                    if (controller.showNotifications) {
                        NotificationsScreen(controller) { controller.showNotifications = false }
                    } else if (controller.showUpdates) {
                        SelfUpdateScreen { controller.showUpdates = false }
                    } else if (controller.showExtensions) {
                        ExtensionsPage(controller.extensions, null, controller.apps.map { it.record }, { controller.takesLive(it, "extensions") }, null) { controller.showExtensions = false; controller.extensions.home() }
                    } else if (controller.showOtherApps) {
                        OtherAppLinksScreen { controller.showOtherApps = false }
                    } else if (controller.showAdBlock || AdBlockNav.open) {
                        AdBlockScreen { controller.showAdBlock = false; AdBlockNav.open = false }
                    } else if (controller.showSettings && draft == null && edit == null) {
                        WrappliSettingsScreen(controller) { controller.showSettings = false }
                    } else if (controller.creating != null) {
                        CreatingScreen(controller, controller.creating!!)
                    } else if (draft != null) {
                        BackHandler { controller.cancelDraft() }
                        DraftScreen(controller, draft)
                    } else if (controller.showAdd) {
                        AddAppScreen(controller) { controller.showAdd = false }
                    } else if (edit != null) {
                        val leave = {
                            val fromApp = controller.returnTo != null
                            controller.cancelEdit()
                            // Opened from the app's menu: back to the app.
                            if (fromApp) moveTaskToBack(true)
                        }
                        BackHandler(onBack = leave)
                        EditScreen(controller, edit, leave)
                    } else {
                        HomeScreen(controller)
                    }
                    controller.sharedLink?.let { SharedLinkDialog(controller, it) }
                    // An extension added in Wrappli's settings, or shared with Wrappli: its page opens next.
                    controller.extensions.offer?.takeIf { it.forPackage == null }?.let { ExtensionOfferDialog(controller.extensions, it, null) }
                    // A script shared or opened with Wrappli: which app it goes into.
                    controller.userScripts.offer?.takeIf { it.forPackage == null }?.let { offer ->
                        val rows = controller.apps
                        ScriptOfferDialog(controller.userScripts, offer, rows.map { it.record.packageName to it.record.label }, rows.associate { it.record.packageName to it.record.startUrl })
                    }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_SETTINGS, controller.showSettings)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShare(intent)
    }

    private fun handleShare(intent: Intent?) {
        if (intent?.action == ACTION_NOTIFICATIONS) { controller.showNotifications = true; return }
        if (intent?.action == ACTION_UPDATES) { controller.showUpdates = true; return }
        if (intent?.action == Intent.ACTION_VIEW && (intent.data?.scheme == ShareLink.SCHEME || intent.data?.scheme == "https")) { controller.startFromLink(intent.dataString.orEmpty()); return }
        if (intent?.action == ACTION_MANAGE) {
            intent.getStringExtra(EXTRA_PACKAGE)?.let { controller.startEditFromApp(it, intent.getStringExtra(EXTRA_URL)) }
            return
        }
        // A user script file opened with Wrappli (from the files app or a download).
        if (intent?.action == Intent.ACTION_VIEW && intent.data?.scheme in listOf("content", "file")) {
            intent.data?.let { controller.userScripts.offerFile(it, null) }
            return
        }
        if (intent?.action != Intent.ACTION_SEND) return
        @Suppress("DEPRECATION") // the typed form is Android 13+
        val stream = intent.getParcelableExtra<android.net.Uri>(Intent.EXTRA_STREAM)
        // A file (a script) shared, not a link.
        if (intent.type?.startsWith("text/plain") != true || (intent.getStringExtra(Intent.EXTRA_TEXT) == null && stream != null)) {
            stream?.let { controller.userScripts.offerFile(it, null) }
            return
        }
        val url = UrlInput.extractFromShare(intent.getStringExtra(Intent.EXTRA_TEXT)) ?: return
        if (ShareLink.isOne(url)) { controller.startFromLink(url); return }
        if (ExtensionsModel.isStoreLink(url)) { controller.showExtensions = true; controller.extensions.offerUrl(url, null); return }
        // A user script's address, or its page on Greasy Fork: added to an app, not made into one.
        if (UserScriptsModel.isScriptLink(url)) { controller.userScripts.offerUrl(url, null); return }
        // What the sharing app says about the page: a title, and sometimes a preview picture
        // (Chrome's share sheet: the site's icon). Used only where the manager reads nothing better.
        val name = (intent.getStringExtra(Intent.EXTRA_TITLE) ?: intent.getStringExtra(Intent.EXTRA_SUBJECT))
            ?.trim()?.takeIf { it.isNotEmpty() && UrlInput.extractFromShare(it) != it }
        val picture = intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
            ?: @Suppress("DEPRECATION") intent.getParcelableExtra<android.net.Uri>(Intent.EXTRA_STREAM) // the typed form is Android 13+
        controller.onShared(url, Shared(name, picture))
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addDataScheme("package")
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(packageReceiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            registerReceiver(packageReceiver, filter)
        }
    }

    override fun onResume() {
        super.onResume()
        controller.refresh()
        // An app removed or updated meanwhile may change whether the standard push names are needed.
        runCatching { LegacyPushNames.update(this) }
    }

    override fun onStop() {
        unregisterReceiver(packageReceiver)
        super.onStop()
    }

    override fun onDestroy() {
        controller.leave()
        super.onDestroy()
    }
}

@Composable
private fun HomeScreen(c: ManagerController) {
    // With no apps yet, the way to add one is the whole point of the screen.
    val showInput = c.apps.isEmpty()
    val adding = false
    val list = androidx.compose.foundation.lazy.rememberLazyListState()

    // On a TV the remote starts on the first app: opening one is what most visits are for, and it was
    // several presses away, past the update cards and the rows/grid buttons.
    val firstApp = remember { androidx.compose.ui.focus.FocusRequester() }
    val tv = Tv.isTv(LocalContext.current)
    val hasApps = c.apps.isNotEmpty()
    if (tv) androidx.compose.runtime.LaunchedEffect(hasApps) {
        if (!hasApps || adding) return@LaunchedEffect
        // Cards above can push it out of view, where it does not exist yet: walk down to it.
        for (i in 0..30) {
            androidx.compose.runtime.withFrameNanos { }
            if (runCatching { firstApp.requestFocus() }.getOrDefault(false)) break
            if (i > 2 && list.canScrollForward) list.scroll { scrollBy(list.layoutInfo.viewportSize.height / 2f) }
        }
    }

    val drag = remember { AppDrag() }
    // Home as rows (the default) or a grid of icons; kept in Wrappli's settings.
    val homeCtx = LocalContext.current
    var grid by remember { mutableStateOf(homeCtx.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE).getBoolean("homeGrid", false)) }
    // "Reorder apps" (settings): every app card can be dragged until Done (or Back).
    var arranging by rememberSaveable { mutableStateOf(false) }
    if (c.arrangeApps) androidx.compose.runtime.LaunchedEffect(Unit) { arranging = true; c.arrangeApps = false }
    if (arranging) BackHandler { arranging = false }
    val haptics = LocalHapticFeedback.current
    Box(Modifier.fillMaxSize()) {
        val pushApps = livePushApps(c)
        val newVersion = SelfUpdate.state.collectAsState().value.available
        LazyColumn(
            Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp).onGloballyPositioned { drag.viewport = it.boundsInRoot() },
            state = list,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.main_app_name), style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
                        IconButton(onClick = { c.showSettings = true }) { Icon(UiIcons.Settings, contentDescription = stringResource(R.string.main_settings)) }
                    }
                    if (showInput) {
                        Text(stringResource(R.string.main_home_intro), style = MaterialTheme.typography.bodyMedium)
                        // Looks like the search field it opens.
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(MaterialTheme.colorScheme.surfaceVariant)
                                .clickable { c.showAdd = true }.padding(horizontal = 16.dp, vertical = 16.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(UiIcons.Search, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(stringResource(R.string.add_field), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    // Just made: its name and Open, until opened or another screen is visited.
                    c.newApp?.let { pkg -> c.apps.firstOrNull { it.record.packageName == pkg } }?.let { row ->
                        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                            Row(Modifier.padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                AppIcon(row.icon, 40)
                                Text(stringResource(R.string.add_ready, row.record.label), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                                TextButton(onClick = { c.newApp = null; c.open(row.record.packageName) }) { Text(stringResource(R.string.add_open)) }
                            }
                        }
                    }
                    StatusLine(c)
                }
            }

            newVersion?.let { r ->
                item(key = "newVersion") {
                    ActionCard(stringResource(R.string.upd_available, r.version), stringResource(R.string.main_whats_new), enabled = true, onClick = { c.showUpdates = true })
                }
            }

            if (c.missing.isNotEmpty()) {
                item(key = "missing") {
                    ActionCard(
                        pluralStringResource(R.plurals.main_missing_apps, c.missing.size, c.missing.size),
                        stringResource(R.string.main_install_all), enabled = !c.busy, onClick = c::installMissing,
                        secondary = stringResource(R.string.main_not_now), onSecondary = c::hideMissing,
                    )
                }
            }

            if (c.outdated.isNotEmpty()) {
                item(key = "outdated") {
                    Card(Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                pluralStringResource(R.plurals.main_outdated_apps, c.outdated.size, c.outdated.size),
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.width(12.dp))
                            Button(enabled = !c.busy, onClick = { c.updateAll() }) { Text(stringResource(R.string.main_update_all)) }
                        }
                        // What the update brings: the notes the oldest of these apps has not got.
                        val notesCtx = LocalContext.current
                        val notes = remember(c.outdated) { TemplateNotes.since(notesCtx, c.outdated.minOf { it.notesSeen }) }
                        if (notes.isNotEmpty()) Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(stringResource(R.string.main_whats_new), style = MaterialTheme.typography.labelLarge)
                            // Many notes (an app several versions behind): they scroll, in at most
                            // half the screen, so the list of apps stays in view.
                            val maxHeight = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp / 2).dp
                            Column(Modifier.heightIn(max = maxHeight).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                for (n in notes) Text(stringResource(R.string.main_bullet, n), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }

            // Counted again whenever a registration changes ("Stop" on the Notifications screen).
            if (pushApps > 0) {
                item(key = "push") { NotificationsCard(c) }
            }

            if (c.pending.isNotEmpty()) {
                item { Text(stringResource(R.string.main_updates_from_apps), style = MaterialTheme.typography.titleMedium) }
                items(c.pending, key = { "p:" + it.update.packageName }) { row -> PendingCard(c, row) }
            }

            if (c.apps.isNotEmpty()) {
                item {
                    if (arranging) Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(end = 16.dp)) {
                            Text(stringResource(R.string.main_reorder_apps), style = MaterialTheme.typography.titleMedium)
                            Text(stringResource(R.string.main_reorder_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Button(onClick = { arranging = false }) { Text(stringResource(R.string.main_done)) }
                    } else Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.main_your_apps), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        // Rows or a grid of icons; the one shown is highlighted.
                        fun show(asGrid: Boolean) {
                            grid = asGrid
                            homeCtx.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE).edit().putBoolean("homeGrid", asGrid).apply()
                        }
                        for ((asGrid, icon, label) in listOf(Triple(false, UiIcons.ListView, R.string.main_view_list), Triple(true, UiIcons.Grid, R.string.main_view_grid))) {
                            val on = grid == asGrid
                            IconButton(
                                onClick = { show(asGrid) },
                                colors = if (on) androidx.compose.material3.IconButtonDefaults.filledTonalIconButtonColors() else androidx.compose.material3.IconButtonDefaults.iconButtonColors(),
                            ) { Icon(icon, contentDescription = stringResource(label), tint = if (on) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                    }
                }
                // A long press and a move past a small distance drags an app: in the grid at once (the
                // others make room as it moves, and it ends when let go); in the rows it also starts
                // "Reorder apps", which stays until Done. A long press without moving opens its menu.
                // "Reorder apps" from ⋮ drags rows without the long press.
                val gesture: Modifier.(String, (Boolean) -> Unit) -> Modifier = { key, setMenu ->
                    appDragGesture(key, drag, list, c, haptics, { grid && !arranging }, { arranging && !grid }, onStart = { setMenu(false); if (!grid) arranging = true }, onLongPress = { setMenu(true) })
                }
                if (grid && !arranging) {
                    item(key = "grid") { AppGrid(c, drag, firstApp, gesture) }
                } else items(c.apps, key = { it.record.packageName }) { row ->
                    val key = row.record.packageName
                    val dragging = drag.key == key
                    DisposableEffect(key) { onDispose { drag.rects.remove(key) } }
                    AppCard(
                        c, row, arranging,
                        Modifier
                            .then(if (row === c.apps.firstOrNull()) Modifier.focusRequester(firstApp) else Modifier)
                            .zIndex(if (dragging) 1f else 0f)
                            .onGloballyPositioned { drag.rects[key] = it.boundsInRoot() }
                            .graphicsLayer { if (dragging) { translationX = drag.offset.x; translationY = drag.offset.y; scaleX = 1.03f; scaleY = 1.03f; shadowElevation = 16f } }
                            .let { if (dragging) it else it.animateItem() },
                        gesture = { setMenu -> gesture(key, setMenu) },
                    )
                }
                // Room so the last card is not hidden behind the add button.
                item { Box(Modifier.size(72.dp)) }
            }
        }
        if (!showInput && !arranging) {
            ExtendedFloatingActionButton(
                onClick = { c.showAdd = true },
                modifier = Modifier.align(Alignment.BottomEnd).safeDrawingPadding().padding(16.dp),
            ) { Icon(UiIcons.Add, contentDescription = null); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.main_add_app)) }
        }
    }
}

/** Apps whose sites send notifications: how many, and whether Wrappli is listening. Opens the screen. */
@Composable
private fun livePushApps(c: ManagerController): Int {
    val ctx = LocalContext.current
    val changes by MozillaPush.changes.collectAsState()
    return remember(changes, c.pushApps) { MozillaPush.registrations(ctx).filter { it.endpoint != null }.map { it.app }.distinct().size }
}

@Composable
private fun NotificationsCard(c: ManagerController) {
    val apps = livePushApps(c)
    val ctx = LocalContext.current
    val connection by MozillaPush.connection.collectAsState()
    val on = MozillaPush.enabled(ctx)
    // Shown only when something needs the user: a card there all the time looked like messages
    // waiting (owner, 2026-11-30). The Notifications screen is in the ⋮ menu.
    val trouble = !on || !PushListenerService.mayRunInBackground(ctx) || connection == MozillaPush.Connection.OFF
    if (!trouble) return
    Card(
        Modifier.fillMaxWidth().clip(CardDefaults.shape).clickable { c.showNotifications = true },
        colors = CardDefaults.cardColors(containerColor = if (trouble) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Icon(if (on) UiIcons.Bell else UiIcons.BellOff, contentDescription = null)
            Column(Modifier.weight(1f)) {
                Text(
                    pluralStringResource(R.plurals.main_notifications_from_apps, apps, apps),
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    when {
                        !on -> stringResource(R.string.main_listening_off)
                        !PushListenerService.mayRunInBackground(ctx) -> stringResource(R.string.main_listening_may_stop)
                        connection == MozillaPush.Connection.CONNECTED -> stringResource(R.string.main_listening)
                        connection == MozillaPush.Connection.OFF -> stringResource(R.string.main_not_listening)
                        else -> stringResource(R.string.main_connecting)
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

/** A card with a sentence and one button. */
@Composable
private fun ActionCard(
    text: String, button: String, enabled: Boolean, onClick: () -> Unit,
    secondary: String? = null, onSecondary: () -> Unit = {},
) {
    Card(Modifier.fillMaxWidth()) {
        if (secondary == null) {
            Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f).padding(end = 8.dp))
                Button(enabled = enabled, onClick = onClick) { Text(button) }
            }
        } else {
            Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp)) {
                Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(end = 8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onSecondary) { Text(secondary) }
                    Button(enabled = enabled, onClick = onClick) { Text(button) }
                }
            }
        }
    }
}

/** Password for a new backup (typed twice) or for restoring one. */
@Composable
internal fun PasswordDialog(isBackup: Boolean, onDismiss: () -> Unit, onDone: (CharArray) -> Unit) {
    var pw by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    val ok = if (isBackup) pw.length >= 8 && pw == again else pw.isNotEmpty()
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (isBackup) R.string.main_backup else R.string.main_restore)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(if (isBackup) R.string.main_backup_password_help else R.string.main_restore_password_help),
                    style = MaterialTheme.typography.bodyMedium,
                )
                PasswordField(stringResource(R.string.main_password), pw) { pw = it }
                if (isBackup) {
                    PasswordField(stringResource(R.string.main_password_again), again) { again = it }
                    if (again.isNotEmpty() && again != pw) Text(stringResource(R.string.main_passwords_differ), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = { TextButton(enabled = ok, onClick = { onDone(pw.toCharArray()) }) { Text(stringResource(if (isBackup) R.string.main_save_backup else R.string.main_restore)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.main_cancel)) } },
    )
}

/** A password field with an eye button that shows what was typed. */
@Composable
private fun PasswordField(label: String, value: String, onChange: (String) -> Unit) {
    var shown by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = value, onValueChange = onChange, label = { Text(label) }, singleLine = true,
        modifier = Modifier.fillMaxWidth().remoteLeavesField(),
        visualTransformation = if (shown) androidx.compose.ui.text.input.VisualTransformation.None
            else androidx.compose.ui.text.input.PasswordVisualTransformation(),
        keyboardOptions = remoteKeyboard(KeyboardOptions(keyboardType = KeyboardType.Password)),
        trailingIcon = {
            IconButton(onClick = { shown = !shown }) {
                Icon(if (shown) UiIcons.Hide else UiIcons.Show, contentDescription = stringResource(if (shown) R.string.main_hide_password else R.string.main_show_password))
            }
        },
    )
}

@Composable
internal fun StatusLine(c: ManagerController) {
    if (c.message.isNotEmpty()) Text(c.message, style = MaterialTheme.typography.bodyMedium)
    if (c.awaitingConfirmation) {
        OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = { c.showConfirmation() }) { Text(stringResource(R.string.main_confirm_install)) }
    }
    c.justInstalled?.let { pkg ->
        OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = { c.open(pkg) }) { Text(stringResource(R.string.main_open_app)) }
    }
}

/** A shared link an existing app can open: open it there (icon and name), or make a new app. */
@Composable
private fun SharedLinkDialog(c: ManagerController, s: SharedLink) {
    AlertDialog(
        onDismissRequest = { c.dismissShared() },
        title = { Text(stringResource(R.string.main_open_this_link)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(s.url, style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(12.dp))
                s.apps.forEach { (row, target) ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                            .clickable { c.openShared(row.record.packageName, target) }.padding(vertical = 8.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AppIcon(row.icon, 40)
                        Spacer(Modifier.width(12.dp))
                        Text(stringResource(R.string.main_open_in, row.record.label), style = MaterialTheme.typography.bodyLarge)
                    }
                }
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .clickable { c.newAppFromShared() }.padding(vertical = 8.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) { Text("+", style = MaterialTheme.typography.headlineMedium) }
                    Spacer(Modifier.width(12.dp))
                    Text(stringResource(R.string.main_make_new_app_from_link), style = MaterialTheme.typography.bodyLarge)
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = { c.dismissShared() }) { Text(stringResource(R.string.main_cancel)) } },
    )
}

@Composable
internal fun AppIcon(bitmap: android.graphics.Bitmap?, size: Int = 48) {
    if (bitmap != null) {
        // A white icon on a light screen has no edge: a thin grey line around it, of its own shape (a grey copy
        // slightly larger behind it).
        val pale = !ThemeSetting.isDark() && remember(bitmap) { Icons.paleEdge(bitmap) }
        Box(Modifier.size(size.dp), contentAlignment = Alignment.Center) {
            if (pale) Image(
                bitmap.asImageBitmap(), contentDescription = null, modifier = Modifier.size(size.dp),
                colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(MaterialTheme.colorScheme.outlineVariant),
            )
            Image(bitmap.asImageBitmap(), contentDescription = null, modifier = Modifier.size(if (pale) size.dp - 2.dp else size.dp))
        }
    } else {
        Box(Modifier.size(size.dp).clip(CircleShape).background(Color(0xFF37474F)))
    }
}

/** Tapping the card opens the app; everything else is in its ⋮ menu. */
@Composable
private fun AppCard(c: ManagerController, row: AppRow, arranging: Boolean, modifier: Modifier = Modifier, gesture: Modifier.((Boolean) -> Unit) -> Modifier = { this }) {
    val r = row.record
    var menu by remember { mutableStateOf(false) }
    // On a TV the arrows go from the row to its ⋮ and back: it is inside the row, where Compose's own
    // search for the next thing does not look.
    val tv = Tv.isTv(LocalContext.current)
    val card = remember { androidx.compose.ui.focus.FocusRequester() }
    val more = remember { androidx.compose.ui.focus.FocusRequester() }
    val view = androidx.compose.ui.platform.LocalView.current
    val from = remember { arrayOfNulls<androidx.compose.ui.geometry.Rect>(1) }
    Card(
        modifier.fillMaxWidth().clip(CardDefaults.shape)
            .then(if (tv && !arranging) Modifier.focusRequester(card).focusProperties { end = more } else Modifier)
            .onGloballyPositioned { from[0] = it.boundsInRoot() }
            .holdOk { menu = true }
            .clickable(enabled = !arranging && (row.installed || !c.locked(r.packageName))) { if (row.installed) c.open(r.packageName, view, from[0]) else c.reinstall(r) }
            .gesture { menu = it },
    ) {
        Row(
            Modifier.padding(start = 12.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box {
                AppIcon(row.icon)
                if (c.isUnopened(r.packageName)) NewDot(Modifier.align(Alignment.TopEnd))
            }
            Column(Modifier.weight(1f)) {
                Text(r.label, style = MaterialTheme.typography.titleMedium)
                if (row.installed) {
                    Text(android.net.Uri.parse(r.startUrl).host.orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else if (c.isInstalling(r.packageName)) {
                    Text(stringResource(R.string.main_installing), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    Text(stringResource(R.string.main_not_installed_tap), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
            if (arranging) Icon(UiIcons.DragHandle, contentDescription = stringResource(R.string.main_drag_to_move), tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(12.dp))
            else Box {
                val outdated = row.installed && c.outdated.any { it.packageName == r.packageName }
                IconButton(
                    onClick = { menu = true },
                    modifier = if (tv) Modifier.focusRequester(more).focusProperties { start = card } else Modifier,
                ) { Icon(UiIcons.More, contentDescription = stringResource(R.string.main_more_options)) }
                // An update waits: a dot on ⋮, and "Update the app" first in its menu.
                if (outdated) Box(Modifier.align(Alignment.TopEnd).padding(top = 10.dp, end = 10.dp).size(8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.error))
                AppMenu(c, row, outdated, menu) { menu = false }
            }
        }
    }
}

/** Made here and never opened: the color of "new", as the launcher marks a new app. */
@Composable
private fun NewDot(modifier: Modifier) {
    Box(modifier.size(12.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surface).padding(2.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
}

/** An app's actions: from ⋮ on its card, or a long press on its icon in the grid. */
@Composable
private fun AppMenu(c: ManagerController, row: AppRow, outdated: Boolean, expanded: Boolean, close: () -> Unit) {
    val r = row.record
    var sharing by remember { mutableStateOf(false) }
    if (sharing) ShareDialog(r) { sharing = false }
    val tv = Tv.isTv(LocalContext.current)
    DropdownMenu(expanded = expanded, onDismissRequest = close) {
                    if (outdated) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.main_update_the_app)) }, leadingIcon = { Icon(UiIcons.Download, null) },
                            enabled = !c.locked(r.packageName), onClick = { close(); c.reinstall(r) })
                    }
                    if (row.installed) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.main_settings)) }, leadingIcon = { Icon(UiIcons.Edit, null) },
                            enabled = !c.locked(r.packageName), onClick = { close(); c.startEdit(r) })
                        DropdownMenuItem(text = { Text(stringResource(R.string.main_make_copy)) }, leadingIcon = { Icon(UiIcons.Copy, null) },
                            enabled = !c.locked(r.packageName), onClick = { close(); c.startCopy(r) })
                        // A TV has nothing to send it with.
                        if (!tv) DropdownMenuItem(text = { Text(stringResource(R.string.share_menu)) }, leadingIcon = { Icon(UiIcons.Share, null) },
                            onClick = { close(); sharing = true })
                        if (c.homeScreenSupported) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.main_add_to_home_screen)) }, leadingIcon = { Icon(UiIcons.Home, null) },
                                onClick = { close(); c.addToHomeScreen(r) })
                        }
                        DropdownMenuItem(text = { Text(stringResource(R.string.main_remove)) }, leadingIcon = { Icon(UiIcons.Delete, null) },
                            enabled = !c.locked(r.packageName), onClick = { close(); c.remove(r.packageName) })
                    } else {
                        DropdownMenuItem(text = { Text(stringResource(R.string.main_install)) }, leadingIcon = { Icon(UiIcons.Download, null) },
                            enabled = !c.locked(r.packageName), onClick = { close(); c.reinstall(r) })
                        DropdownMenuItem(text = { Text(stringResource(R.string.main_forget)) }, leadingIcon = { Icon(UiIcons.Delete, null) },
                            onClick = { close(); c.forget(r.packageName) })
                    }
    }
}

/** The grid's app: its icon and name. Tap opens it; a long press shows its actions. */
@Composable
private fun AppTile(c: ManagerController, row: AppRow, modifier: Modifier = Modifier, gesture: Modifier.((Boolean) -> Unit) -> Modifier = { this }) {
    val r = row.record
    var menu by remember { mutableStateOf(false) }
    val outdated = row.installed && c.outdated.any { it.packageName == r.packageName }
    // On a TV a ⋮ under each app, for the remote to reach: that a press can be held is not seen there.
    val tv = Tv.isTv(LocalContext.current)
    Box(modifier) {
        if (tv) IconButton(onClick = { menu = true }, modifier = Modifier.align(Alignment.BottomCenter)) {
            Icon(UiIcons.More, contentDescription = stringResource(R.string.main_more_options), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val view = androidx.compose.ui.platform.LocalView.current
        val from = remember { arrayOfNulls<androidx.compose.ui.geometry.Rect>(1) }
        Column(
            Modifier.padding(bottom = if (tv) 48.dp else 0.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp))
                .onGloballyPositioned { from[0] = it.boundsInRoot() }
                .holdOk { menu = true }
                .clickable(enabled = row.installed || !c.locked(r.packageName)) { if (row.installed) c.open(r.packageName, view, from[0]) else c.reinstall(r) }
                .gesture { menu = it }
                .padding(vertical = 8.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box {
                Box(Modifier.graphicsLayer { alpha = if (row.installed) 1f else 0.4f }) { AppIcon(row.icon, size = 56) }
                // An update waits, as the dot on ⋮ in the rows.
                if (outdated) Box(Modifier.align(Alignment.TopEnd).size(10.dp).clip(CircleShape).background(MaterialTheme.colorScheme.error))
                else if (c.isUnopened(r.packageName)) NewDot(Modifier.align(Alignment.TopEnd))
            }
            Text(
                r.label, style = MaterialTheme.typography.bodySmall, maxLines = 2,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                color = if (row.installed) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error,
            )
        }
        AppMenu(c, row, outdated, menu) { menu = false }
    }
}

@Composable
private fun PendingCard(c: ManagerController, row: PendingRow) {
    val s = row.update.site
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                AppIcon(row.icon)
                Column(Modifier.weight(1f)) {
                    Text(row.record.label, style = MaterialTheme.typography.titleSmall)
                    val changes = row.changes
                    Text(
                        if (changes.isEmpty()) stringResource(R.string.main_site_sent_details) else stringResource(R.string.main_site_suggests, changes.joinToString(", ")),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(enabled = !c.locked(row.record.packageName), onClick = { c.applyPending(row) }) { Text(stringResource(R.string.main_update_app)) }
                TextButton(onClick = { c.dismissPending(row) }) { Text(stringResource(R.string.main_ignore)) }
            }
        }
    }
}

@Composable
private fun DraftScreen(c: ManagerController, d: Draft) {
    var iconScreen by rememberSaveable { mutableStateOf(false) }
    var draftPage by rememberSaveable { mutableStateOf<SettingsPage?>(null) }
    draftPage?.let { p ->
        SettingsFrame(p.title, onBack = { draftPage = null }, note = stringResource(R.string.main_draft_note)) {
            SettingsGroup(p, d, Gate.ALL, forNewApp = true, host = android.net.Uri.parse(d.startUrl).host, changed = {})
        }
        return
    }
    if (iconScreen && d.iconPng != null) {
        IconScreen(d.preview, onBack = { iconScreen = false }) {
            // As in an app's icon screen: a small icon is blurred on large screens; the site may have a sharper one.
            if (d.iconIsSmall || d.searchingIcon) OutlinedButton(onClick = { c.findLargerIcon(d) }, enabled = !d.searchingIcon, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text(stringResource(if (d.searchingIcon) R.string.main_larger_icon_searching else R.string.main_larger_icon))
            }
            d.iconNote?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.align(Alignment.CenterHorizontally)) }
            val siteColors = listOfNotNull(d.siteTheme, d.backgroundColor)
            val logo = remember(d.iconPng) { d.iconPng?.let(Icons::logoColors).orEmpty() }
            ColorField(stringResource(R.string.main_icon_background), d.iconBgHex.ifEmpty { CssColor.toHex(d.backgroundColor ?: Icons.DEFAULT_BACKGROUND) },
                { d.iconBgHex = it; c.updateDraftPreview(d) }, siteColors, logoColors = logo,
                icon = iconOnColor(d.iconPng, d.iconMaskable, d.iconShape, d.iconScale, d.backgroundColor, d.iconCutout, CssColor.parse(d.iconTintHex), d.iconTintMode))
            IconSizeSlider(d.iconScale, { d.iconScale = it }) { c.updateDraftPreview(d) }
            IconShapeChoice(d.iconShape) { d.iconShape = it; c.updateDraftPreview(d) }
            IconCutoutChoice(d.iconCutout, d.iconBgHex.isNotEmpty()) { d.iconCutout = it; c.updateDraftPreview(d) }
            val imageColors by produceState(emptyList<Int>(), d.iconPng, d.iconCutout, d.iconBgHex.isNotEmpty()) {
                value = d.iconPng?.let { png -> withContext(Dispatchers.Default) { Icons.imageColors(png, d.iconCutout, d.iconBgHex.isNotEmpty()) } }.orEmpty()
            }
            IconTintField(d.iconTintHex, d.iconTintMode, logo, imageColors, { t, m -> iconOnColor(d.iconPng, d.iconMaskable, d.iconShape, d.iconScale, CssColor.parse(d.iconBgHex) ?: d.backgroundColor, d.iconCutout, t, m) }, { d.iconTintMode = it; c.updateDraftPreview(d) }) { d.iconTintHex = it; c.updateDraftPreview(d) }
        }
        return
    }
    // The reading, then the site's icon turning up, before the form.
    if (d.fetching || !d.revealed) { ReadingScreen(c, d); return }
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        TopBar(stringResource(R.string.main_new_app), onBack = { c.cancelDraft() })
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (d.fetching) {
                ReadingProgress(d)
                return@Column
            }
            if (d.fromLink) {
                Card(Modifier.fillMaxWidth()) {
                    Text(
                        // In its plain form (xn--…), so letters of another alphabet cannot pass for a known address.
                        stringResource(R.string.share_from, android.net.Uri.parse(d.startUrl).host.orEmpty().let { h -> runCatching { java.net.IDN.toASCII(h) }.getOrDefault(h) }),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }
            if (d.redirectedAway && d.fetchError == null) {
                Card(Modifier.fillMaxWidth()) {
                    Text(
                        stringResource(R.string.main_redirected_note),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }
            d.fetchError?.let {
                Card(Modifier.fillMaxWidth()) {
                    Text(
                        stringResource(R.string.main_fetch_error_note),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(12.dp),
                    )
                }
            }
            IconAndName(d.preview, d.label, { d.label = it }, onIconClick = if (d.iconPng != null) ({ iconScreen = true }) else null)
            OutlinedTextField(
                value = d.startUrl, onValueChange = { d.startUrl = it }, label = { Text(stringResource(R.string.main_address)) },
                singleLine = true, modifier = Modifier.fillMaxWidth().remoteLeavesField(),
                keyboardOptions = remoteKeyboard(KeyboardOptions(keyboardType = KeyboardType.Uri)),
            )
            SectionLabel(stringResource(R.string.main_appearance))
            val siteColors = listOfNotNull(d.siteTheme, d.backgroundColor)
            val logo = remember(d.iconPng) { d.iconPng?.let(Icons::logoColors).orEmpty() }
            // Without its own color the app shows the background color there; show what the user sees.
            ColorField(stringResource(R.string.main_app_color), d.themeHex.ifEmpty { d.backgroundColor?.let(CssColor::toHex).orEmpty() }, { d.themeHex = it }, siteColors, logoColors = logo)
            if (d.iconPng != null) IconRow(d.preview) { iconScreen = true }
            // Everything else, folded away so a new app is not a wall of settings: the same groups
            // as the app's settings, as starting values.
            var more by rememberSaveable { mutableStateOf(false) }
            Row(
                Modifier.fillMaxWidth().wideRow().clickable { more = !more }.padding(horizontal = ROW_INSET).padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).padding(end = 16.dp)) {
                    Text(stringResource(R.string.main_more_settings), style = MaterialTheme.typography.bodyLarge)
                    Text(stringResource(R.string.main_more_settings_summary), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Icon(if (more) UiIcons.ExpandLess else UiIcons.ExpandMore, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (more) {
                for (p in listOf(SettingsPage.BEHAVIOR, SettingsPage.LOOK, SettingsPage.MEDIA, SettingsPage.NOTIFICATIONS, SettingsPage.PRIVACY, SettingsPage.OPEN_LINKS, SettingsPage.ADVANCED)) {
                    NavRow(p.title, summary(p, d)) { draftPage = p }
                }
            }
            if (d.scriptAddresses.isNotEmpty()) {
                ScriptsCheck(d.addScripts, stringResource(R.string.share_add_scripts), stringResource(R.string.share_add_scripts_desc), d.scriptAddresses) { c.setSharedScripts(d, it) }
                if (d.scriptsLoading) Text(stringResource(R.string.upd_checking), style = MaterialTheme.typography.bodySmall)
                if (d.scripts.isNotEmpty()) Text(d.scripts.joinToString(" · ") { "✓ " + it.meta.name }, style = MaterialTheme.typography.bodyMedium)
                d.scriptError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            }
        }
        if (!d.fetching) {
            Button(
                enabled = !c.busy && d.label.isNotBlank() && !d.scriptsLoading,
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                onClick = { c.createFromDraft() },
            ) { Text(stringResource(R.string.main_create_app)) }
        }
    }
}

/** The pages of an app's settings: the list, and one page per group. */
private enum class SettingsPage(@StringRes val titleRes: Int) {
    MAIN(R.string.main_settings), DETAILS(R.string.main_page_details), BEHAVIOR(R.string.main_page_behavior), LOOK(R.string.main_appearance),
    MEDIA(R.string.main_page_media), NOTIFICATIONS(R.string.main_notifications), PRIVACY(R.string.main_page_privacy), ADVANCED(R.string.main_page_advanced), ICON(R.string.main_icon), OPEN_LINKS(R.string.main_page_link_handling),
    USER_SCRIPTS(R.string.us_title), EXTENSIONS(R.string.ext_title),
    ;

    val title: String @Composable get() = stringResource(titleRes)
}

/**
 * Whether the app takes a setting (or one value of it) without being built again; when it does
 * not, the setting shows "needs an update" and [onUpdate] rebuilds it.
 */
private class Gate(val supported: (key: String, value: String?) -> Boolean, val onUpdate: (() -> Unit)?) {
    companion object { val ALL = Gate({ _, _ -> true }, null) }
}

@Composable
private fun Gated(g: Gate, key: String, label: String, content: @Composable () -> Unit) {
    if (g.supported(key, null)) content() else NeedsUpdateRow(label, g.onUpdate)
}

@Composable
internal fun NeedsUpdateRow(label: String, onUpdate: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Text(label, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(stringResource(R.string.main_needs_update), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (onUpdate != null) TextButton(onClick = onUpdate) { Text(stringResource(R.string.main_update)) }
    }
}

/** A line of the settings list: a group, with what is set in it now. */
@Composable
private fun NavRow(title: String, summary: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().wideRow().clickable(onClick = onClick).padding(horizontal = ROW_INSET).padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(UiIcons.Next, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** One page of settings, with its own Back. */
@Composable
internal fun SettingsFrame(
    title: String, onBack: () -> Unit, note: String? = null,
    menu: (@Composable (close: () -> Unit) -> Unit)? = null,
    bottom: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        TopBar(title, onBack, menu)
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (note != null) Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            content()
            Spacer(Modifier.height(16.dp))
        }
        bottom?.invoke()
    }
}

@Composable
private fun pullLabel(v: String) = when (v) {
    PullAction.READER -> stringResource(R.string.main_pull_reader)
    PullAction.NONE -> stringResource(R.string.main_pull_none)
    else -> stringResource(R.string.main_pull_refresh)
}

/** The ways an app's screen can look: header bar, floating menu button, full screen (with the button), with or without the navigation bar. */
private enum class ScreenKind { HEADER, BUTTON, FULL_NAV, FULL }

private fun screenOf(s: AppSettingsState) = when {
    s.fullScreen && s.keepNavigationBar -> ScreenKind.FULL_NAV
    s.fullScreen -> ScreenKind.FULL
    s.headerShown -> ScreenKind.HEADER
    else -> ScreenKind.BUTTON
}

@Composable
private fun screenLabel(k: ScreenKind) = when (k) {
    ScreenKind.HEADER -> stringResource(R.string.main_screen_header)
    ScreenKind.BUTTON -> stringResource(R.string.main_screen_button)
    ScreenKind.FULL_NAV -> stringResource(R.string.main_screen_full_nav)
    ScreenKind.FULL -> stringResource(R.string.main_screen_full)
}

@Composable
private fun screenDetail(k: ScreenKind) = when (k) {
    ScreenKind.HEADER -> stringResource(R.string.main_screen_header_detail)
    ScreenKind.BUTTON -> stringResource(R.string.main_screen_button_detail)
    ScreenKind.FULL_NAV -> stringResource(R.string.main_screen_full_nav_detail)
    ScreenKind.FULL -> stringResource(R.string.main_screen_full_detail)
}

/**
 * Header bar, menu button or full screen: one choice. Full screen always comes with the menu
 * button, so the menu is never out of reach. Leaving full screen goes back to the header choice
 * made before.
 */
@Composable
private fun ScreenChoice(s: AppSettingsState, g: Gate, changed: (String) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.main_screen), style = MaterialTheme.typography.bodyLarge)
        var missing = false
        Column(Modifier.selectableGroup().padding(start = 8.dp)) {
            for (k in ScreenKind.entries) {
                val ok = when (k) {
                    ScreenKind.FULL -> g.supported("fullScreen", null)
                    ScreenKind.FULL_NAV -> g.supported("keepNavigationBar", null)
                    else -> true
                }
                if (!ok) missing = true
                val selected = screenOf(s) == k
                Row(
                    Modifier.fillMaxWidth().wideRow().heightIn(min = 56.dp)
                        .selectable(selected = selected, enabled = ok, role = androidx.compose.ui.semantics.Role.RadioButton) {
                            if (k == ScreenKind.FULL || k == ScreenKind.FULL_NAV) {
                                if (!s.fullScreen) { s.fullScreen = true; changed("fullScreen") }
                                val keep = k == ScreenKind.FULL_NAV
                                if (s.keepNavigationBar != keep) { s.keepNavigationBar = keep; changed("keepNavigationBar") }
                            } else {
                                if (s.fullScreen) { s.fullScreen = false; changed("fullScreen") }
                                val header = k == ScreenKind.HEADER
                                if (s.headerShown != header) { s.headerShown = header; changed("headerShown") }
                            }
                        }.padding(horizontal = ROW_INSET),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = selected, onClick = null, enabled = ok)
                    Column(Modifier.padding(start = 16.dp)) {
                        Text(screenLabel(k), style = MaterialTheme.typography.bodyLarge,
                            color = if (ok) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(screenDetail(k), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
        if (missing) NeedsUpdateRow(stringResource(R.string.main_screen_full), g.onUpdate)
    }
}

@Composable
private fun themeLabel(v: String) = stringResource(when (ThemeSetting.onTv(LocalContext.current, v)) { "light" -> R.string.main_theme_light; "dark" -> R.string.main_theme_dark; else -> R.string.main_theme_system })

private val PERMISSION_KINDS = listOf("camera" to R.string.main_perm_camera, "microphone" to R.string.main_perm_microphone, "location" to R.string.main_perm_location, "notifications" to R.string.main_notifications, "drm" to R.string.main_perm_drm)

/** The kinds on the Privacy page: notifications have their own page. */
private val PRIVACY_KINDS = PERMISSION_KINDS.filter { it.first != "notifications" }

private fun contents(vararg parts: String) = parts.joinToString(" · ")

/** What each group's line in the list says. */
@Composable
private fun summary(page: SettingsPage, s: AppSettingsState): String = when (page) {
    SettingsPage.DETAILS -> stringResource(R.string.main_summary_details)
    SettingsPage.OPEN_LINKS -> openingLinksSummary(s)
    // What is inside: a few things that stand for the page, not all of it.
    SettingsPage.BEHAVIOR -> contents(stringResource(if (Tv.isTv(LocalContext.current)) R.string.tv_links else R.string.main_pull_gesture), stringResource(R.string.reader_view), stringResource(R.string.refresh_auto))
    SettingsPage.LOOK -> contents(stringResource(R.string.main_screen), stringResource(R.string.main_theme), stringResource(R.string.lang_title))
    SettingsPage.MEDIA -> contents(stringResource(R.string.main_bg_play), stringResource(R.string.main_floating_video))
    SettingsPage.PRIVACY -> contents(stringResource(R.string.main_site_permissions), stringResource(R.string.main_ads), stringResource(R.string.lock_section))
    SettingsPage.NOTIFICATIONS -> stringResource(if ("notifications" in s.blockedPermissions) R.string.main_summary_notif_off else R.string.main_summary_notif_on)
    SettingsPage.ADVANCED -> stringResource(R.string.main_summary_advanced)
    else -> ""
}

/**
 * The settings of one group, for an app being made ([forNewApp]: starting values) or one that
 * exists. [changed] runs after each change, with the setting's key.
 */
@Composable
private fun SettingsGroup(
    page: SettingsPage, s: AppSettingsState, g: Gate, forNewApp: Boolean, host: String?,
    changed: (String) -> Unit, color: (@Composable () -> Unit)? = null, appId: String? = null,
    /** An app that exists: http is part of the app itself, so a change is confirmed and installs it again. */
    onPlainHttp: ((String) -> Unit)? = null,
) {
    when (page) {
        SettingsPage.BEHAVIOR -> {
            if (Tv.isTv(LocalContext.current)) Gated(g, "tvLinks", stringResource(R.string.tv_links)) {
                SwitchRow(stringResource(R.string.tv_links), stringResource(if (s.tvLinks) R.string.tv_links_on else R.string.tv_links_off), s.tvLinks) { s.tvLinks = it; changed("tvLinks") }
            }
            // No finger to pull with on a TV.
            if (!Tv.isTv(LocalContext.current)) Gated(g, "pullAction", stringResource(R.string.main_pull_gesture)) {
                Column(Modifier.fillMaxWidth()) {
                    // A neutral name, and the choices always in view: named after one action, a
                    // switch that is off looked like a feature the user did not want.
                    SwitchRow(stringResource(R.string.main_pull_gesture), if (s.pullOn) stringResource(R.string.main_pull_on, pullLabel(s.pullAction).lowercase()) else stringResource(R.string.main_pull_off), s.pullOn) { s.pullOn = it; changed("pullOn") }
                    run {
                        Text(stringResource(R.string.main_what_pulling_does), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                        var missing = false
                        Column(Modifier.selectableGroup().padding(start = 8.dp)) {
                            for (v in PullAction.ACTIONS) {
                                val ok = g.supported("pullAction", v)
                                if (!ok) missing = true
                                Row(
                                    Modifier.fillMaxWidth().wideRow().heightIn(min = 48.dp)
                                        .selectable(selected = s.pullAction == v, enabled = ok, role = androidx.compose.ui.semantics.Role.RadioButton) {
                                            // Choosing what it does means wanting it: on, too.
                                            s.pullAction = v; if (!s.pullOn) { s.pullOn = true }; changed("pullOn"); changed("pullAction")
                                        }.padding(horizontal = ROW_INSET),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    RadioButton(selected = s.pullAction == v, onClick = null, enabled = ok)
                                    Text(pullLabel(v), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 16.dp),
                                        color = if (ok) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                        if (missing) NeedsUpdateRow(stringResource(R.string.main_greyed_out), g.onUpdate)
                    }
                }
            }
            Gated(g, "readerAlways", stringResource(R.string.reader_always)) {
                SwitchRow(stringResource(R.string.reader_always), stringResource(R.string.reader_always_desc), s.readerAlways) { s.readerAlways = it; changed("readerAlways") }
            }
            // Every page already opens in it: nothing left to choose.
            if (!s.readerAlways) Gated(g, "readerLinks", stringResource(R.string.reader_links)) {
                SwitchRow(stringResource(R.string.reader_links), stringResource(R.string.reader_links_desc), s.readerLinks) { s.readerLinks = it; changed("readerLinks") }
            }
            Gated(g, "autoRefresh", stringResource(R.string.refresh_auto)) { AutoRefreshRows(s, g, changed) }
        }
        SettingsPage.LOOK -> {
            Gated(g, "headerShown", stringResource(R.string.main_screen)) { ScreenChoice(s, g, changed) }
            if (s.fullScreen) Gated(g, "cameraSpace", stringResource(R.string.main_camera_space)) { CameraSpaceRow(s, changed) }
            Gated(g, "showAddress", stringResource(R.string.main_show_address)) {
                SwitchRow(stringResource(R.string.main_show_address), stringResource(R.string.main_show_address_desc), s.showAddress) { s.showAddress = it; changed("showAddress") }
            }
            color?.invoke()
            Gated(g, "theme", stringResource(R.string.main_theme)) { AppThemeChoice(s.theme) { s.theme = it; changed("theme") } }
            Gated(g, "language", stringResource(R.string.lang_title)) {
                var open by remember { mutableStateOf(false) }
                if (open) LanguageDialog(s.language, onChoose = { s.language = it; changed("language") }) { open = false }
                Column(Modifier.fillMaxWidth().wideRow().clickable { open = true }.padding(horizontal = ROW_INSET).padding(vertical = 8.dp)) {
                    Text(stringResource(R.string.lang_title), style = MaterialTheme.typography.bodyLarge)
                    Text(if (s.language.isEmpty()) stringResource(R.string.lang_system) else LanguageSetting.name(s.language),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Gated(g, "darkenSites", stringResource(R.string.main_darken_sites)) {
                SwitchRow(stringResource(R.string.main_darken_sites), stringResource(R.string.main_darken_sites_desc), s.darkenSites) { s.darkenSites = it; changed("darkenSites") }
            }
        }
        SettingsPage.MEDIA -> {
            Gated(g, "backgroundPlay", stringResource(R.string.main_bg_play)) {
                SwitchRow(stringResource(R.string.main_bg_play), stringResource(R.string.main_bg_play_desc), s.backgroundPlay) { s.backgroundPlay = it; changed("backgroundPlay") }
            }
            Gated(g, "pictureInPicture", stringResource(R.string.main_floating_video)) {
                SwitchRow(stringResource(R.string.main_floating_video), stringResource(R.string.main_floating_video_desc), s.pictureInPicture) { s.pictureInPicture = it; changed("pictureInPicture") }
            }
        }
        SettingsPage.NOTIFICATIONS -> {
            Gated(g, "blockedPermissions", stringResource(R.string.main_notifications)) {
                val mayAsk = "notifications" !in s.blockedPermissions
                SwitchRow(stringResource(R.string.main_notifications), stringResource(if (mayAsk) R.string.main_notif_ask else R.string.main_notif_off_desc), mayAsk) { on ->
                    s.blockedPermissions = if (on) s.blockedPermissions - "notifications" else s.blockedPermissions + "notifications"
                    changed("blockedPermissions")
                }
            }
            if ("notifications" !in s.blockedPermissions) Gated(g, "clearOnOpen", stringResource(R.string.notif_clear)) {
                SwitchRow(stringResource(R.string.notif_clear), stringResource(R.string.notif_clear_desc), s.clearOnOpen) { s.clearOnOpen = it; changed("clearOnOpen") }
            }
        }
        SettingsPage.PRIVACY -> {
            SectionLabel(stringResource(R.string.main_site_permissions))
            Gated(g, "blockedPermissions", stringResource(R.string.main_site_permissions)) {
                Column {
                    Text(
                        stringResource(if (forNewApp) R.string.main_site_permissions_help else R.string.main_site_permissions_help_list),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    for ((kind, label) in PRIVACY_KINDS) {
                        val mayAsk = kind !in s.blockedPermissions
                        SwitchRow(stringResource(label), stringResource(if (mayAsk) R.string.main_perm_ask else R.string.main_perm_blocked), mayAsk) { on ->
                            s.blockedPermissions = if (on) s.blockedPermissions - kind else s.blockedPermissions + kind
                            changed("blockedPermissions")
                        }
                    }
                }
            }
            SectionLabel(stringResource(R.string.main_ads))
            Gated(g, "blockAds", stringResource(R.string.main_block_ads)) {
                BlockAdsRow(s.blockAds) { s.blockAds = it; changed("blockAds") }
            }
            SectionLabel(stringResource(R.string.main_dangerous_sites))
            Gated(g, "safeBrowsing", stringResource(R.string.main_safe_browsing)) {
                SwitchRow(
                    stringResource(R.string.main_safe_browsing),
                    stringResource(R.string.main_safe_browsing_desc),
                    s.safeBrowsing,
                ) { s.safeBrowsing = it; changed("safeBrowsing") }
            }
            SectionLabel(stringResource(R.string.lock_section))
            Gated(g, "appLock", stringResource(R.string.lock_switch)) {
                val ctx = LocalContext.current
                val secure = remember { ctx.getSystemService(android.app.KeyguardManager::class.java)?.isDeviceSecure == true }
                // Weakening the lock of an app whose lock is on (saved) needs the phone's own
                // unlock first, once per visit of this screen (ConfirmIdentity).
                var confirmed by remember { mutableStateOf(false) }
                val askTitle = stringResource(R.string.lock_confirm_title)
                val askText = stringResource(R.string.lock_confirm_desc)
                fun weakenLock(weaker: Boolean, apply: () -> Unit) {
                    val locked = (s as? EditState)?.record?.appLock == true
                    val activity = ctx as? android.app.Activity
                    if (!weaker || !locked || confirmed || activity == null) { apply(); return }
                    ConfirmIdentity.ask(activity, askTitle, askText) { confirmed = true; apply() }
                }
                SwitchRow(
                    stringResource(R.string.lock_switch),
                    stringResource(if (secure) R.string.lock_switch_desc else R.string.lock_no_screen_lock),
                    s.appLock,
                ) { on -> weakenLock(!on) { s.appLock = on; changed("appLock") } }
                if (s.appLock) AppLockAfterChoice(s.appLockAfter) { v -> weakenLock(v > s.appLockAfter) { s.appLockAfter = v; changed("appLockAfter") } }
            }
            SectionLabel(stringResource(R.string.main_connections))
            PlainHttpChoice(s.plainHttp) { v -> if (onPlainHttp != null) onPlainHttp(v) else { s.plainHttp = v; changed("plainHttp") } }
        }
        SettingsPage.ADVANCED -> {
            if (!forNewApp) Gated(g, "desktop", stringResource(R.string.main_desktop_site)) { DesktopSwitch(s.desktop) { s.desktop = it; changed("desktop") } }
            Gated(g, "userAgentMode", stringResource(R.string.main_user_agent)) {
                UserAgentChoice(s.userAgentMode, s.userAgentCustom, { s.userAgentMode = it; changed("userAgentMode") }, { s.userAgentCustom = it; changed("userAgentCustom") })
            }
            appId?.let { AppIdRow(it) }
        }
        SettingsPage.OPEN_LINKS -> {
            OpeningLinks(s, host, states = null, patterns = emptyList()) { changed("linkHandlers") }
        }
        else -> {}
    }
}

/**
 * What the app keeps itself, read from it ([AppSiteData]): text size and zoom (Appearance), what
 * was allowed for each site and the certificates trusted (Privacy), each with a way to undo.
 */
@Composable
private fun AppDataSection(page: SettingsPage, pkg: String) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var data by remember { mutableStateOf<AppSiteData.Data?>(null) }
    var loaded by remember { mutableStateOf(false) }
    var version by remember { mutableIntStateOf(0) }
    LaunchedEffect(version) {
        data = withContext(Dispatchers.IO) { AppSiteData.load(ctx, pkg) }
        loaded = true
    }
    if (!loaded) return
    val d = data
    if (d == null) {
        Text(stringResource(R.string.main_app_no_answer), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    fun change(block: () -> Unit) = scope.launch { withContext(Dispatchers.IO) { block() }; version++ }
    val small = MaterialTheme.typography.bodySmall
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    when (page) {
        SettingsPage.LOOK -> {
            SectionLabel(stringResource(R.string.main_text_and_zoom))
            var zoom by remember(d) { mutableFloatStateOf(d.textZoom.toFloat()) }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.main_text_size), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                Text(stringResource(R.string.main_percent, Math.round(zoom)), style = MaterialTheme.typography.bodyMedium, color = dim)
            }
            Slider(
                value = zoom, onValueChange = { zoom = it }, valueRange = 50f..200f, steps = 14,
                onValueChangeFinished = { val z = Math.round(zoom); change { AppSiteData.setText(ctx, pkg, textZoom = z) } },
            )
            SwitchRow(stringResource(R.string.main_force_zoom), stringResource(R.string.main_force_zoom_desc), d.forceZoom) { on -> change { AppSiteData.setText(ctx, pkg, forceZoom = on) } }
        }
        SettingsPage.PRIVACY -> {
            SectionLabel(stringResource(R.string.main_per_site_decisions))
            val decisions = d.permissions.filter { it.kind != "notifications" }
            if (decisions.isEmpty()) Text(stringResource(R.string.main_no_site_asked), style = small, color = dim)
            for (p in decisions) {
                val kind = PERMISSION_KINDS.firstOrNull { it.first == p.kind }?.second?.let { stringResource(it) } ?: p.kind
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = 16.dp)) {
                        Text(android.net.Uri.parse(p.origin).host ?: p.origin, style = MaterialTheme.typography.bodyLarge)
                        Text(stringResource(if (p.allowed) R.string.main_kind_allowed else R.string.main_kind_not_allowed, kind), style = small, color = dim)
                    }
                    TextButton(onClick = {
                        change {
                            AppSiteData.forgetPermission(ctx, pkg, p.key)
                            if (p.kind == "notifications") MozillaPush.endSite(ctx, pkg, p.origin)
                        }
                    }) { Text(stringResource(R.string.main_forget)) }
                }
            }
            SectionLabel(stringResource(R.string.main_trusted_certificates))
            if (d.certs.isEmpty()) Text(stringResource(R.string.main_no_certs), style = small, color = dim)
            val dates = java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM)
            for (c in d.certs) {
                val lines = buildList {
                    add(if (c.thisTimeOnly) stringResource(R.string.main_cert_until_close) else if (c.until > 0) stringResource(R.string.main_cert_until, dates.format(java.util.Date(c.until))) else stringResource(R.string.main_cert_trusted))
                    if (c.issuer.isNotBlank()) add(stringResource(R.string.main_cert_issued_by, c.issuer))
                }.joinToString(", ")
                val seen = when {
                    c.replaced -> stringResource(R.string.main_cert_replaced)
                    c.lastSeen > 0 -> stringResource(R.string.main_last_shown, android.text.format.DateUtils.getRelativeTimeSpanString(c.lastSeen, System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS))
                    else -> null
                }
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = 16.dp)) {
                        Text(c.host, style = MaterialTheme.typography.bodyLarge)
                        Text(lines, style = small, color = dim)
                        seen?.let { Text(it, style = small, color = if (c.replaced) MaterialTheme.colorScheme.primary else dim) }
                    }
                    TextButton(onClick = { change { AppSiteData.forgetCert(ctx, pkg, c.host) } }) { Text(stringResource(R.string.main_stop_trusting)) }
                }
            }
        }
        else -> {}
    }
}

/**
 * The app's notifications as they are: the sites that send them (and when last), each site's
 * decision with a way to undo it, and, while no site sends any, the desktop-site tip.
 */
@Composable
private fun NotificationsStatus(r: AppRecord, gate: Gate) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val pkg = r.packageName
    val pushChanges by MozillaPush.changes.collectAsState()
    var version by remember { mutableIntStateOf(0) }
    val subs = remember(pushChanges, version) { MozillaPush.registrations(ctx).filter { it.app == pkg } }
    var decisions by remember { mutableStateOf<List<AppSiteData.Permission>?>(null) }
    val canRead = gate.supported(SettingVersions.SITE_DATA, null)
    val canSet = gate.supported(SettingVersions.SET_PERMISSION, null)
    LaunchedEffect(version, pushChanges) {
        if (canRead) decisions = withContext(Dispatchers.IO) { AppSiteData.load(ctx, pkg) }?.permissions?.filter { it.kind == "notifications" }
    }
    fun change(block: () -> Unit) = scope.launch { withContext(Dispatchers.IO) { block() }; version++ }
    val small = MaterialTheme.typography.bodySmall
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    fun host(origin: String) = android.net.Uri.parse(origin).host ?: origin
    // A subscription names its site by name ("Yahoo"); its scope is the address.
    fun subHost(r: MozillaPush.Registration) = r.scope?.let { android.net.Uri.parse(it).host } ?: r.site
    SectionLabel(stringResource(R.string.main_sites))
    val sites = (decisions.orEmpty().map { host(it.origin) } + subs.map(::subHost)).filter { it.isNotEmpty() }.distinct()
    if (sites.isEmpty()) Text(stringResource(R.string.main_no_site_notif), style = small, color = dim)
    for (site in sites) {
        val perm = decisions?.firstOrNull { host(it.origin) == site }
        val sub = subs.firstOrNull { subHost(it) == site }
        val state = when {
            sub != null -> MozillaPush.stateText(LocalContext.current, sub.lastMessage, sub.result, android.text.format.DateUtils.getRelativeTimeSpanString(sub.lastMessage, System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS).toString())
            perm?.allowed == true -> stringResource(R.string.main_allowed_subscribes)
            perm != null -> stringResource(R.string.main_not_allowed)
            else -> stringResource(R.string.main_sends_notif)
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 8.dp)) {
                Text(site, style = MaterialTheme.typography.bodyLarge)
                Text(state, style = small, color = dim)
            }
            if (perm != null && perm.allowed && canSet) TextButton(onClick = { change { AppSiteData.setPermission(ctx, pkg, perm.key, false); MozillaPush.endSite(ctx, pkg, perm.origin) } }) { Text(stringResource(R.string.main_block)) }
            if (perm != null && !perm.allowed && canSet) TextButton(onClick = { change { AppSiteData.setPermission(ctx, pkg, perm.key, true) } }) { Text(stringResource(R.string.main_allow)) }
            if (perm != null) TextButton(onClick = { change { AppSiteData.forgetPermission(ctx, pkg, perm.key); MozillaPush.endSite(ctx, pkg, perm.origin) } }) { Text(stringResource(R.string.main_forget)) }
            else if (sub != null) TextButton(onClick = { change { MozillaPush.stopApp(ctx, sub) } }) { Text(stringResource(R.string.main_stop)) }
        }
    }
    if (subs.isNotEmpty() && !MozillaPush.enabled(ctx)) {
        Text(stringResource(R.string.main_not_listening_hint), style = small, color = MaterialTheme.colorScheme.error)
    }
    if (subs.isEmpty()) {
        SectionLabel(stringResource(R.string.main_site_no_offer_title))
        Text(
            stringResource(R.string.main_desktop_tip),
            style = small, color = dim,
        )
    }
}

private fun origin(url: String): String = android.net.Uri.parse(url).let { "${it.scheme}://${it.host?.lowercase()}:${it.port}" }

@Composable
internal fun EditScreen(c: ManagerController, e: EditState, onBack: () -> Unit, openOn: String? = null) {
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) c.setCustomIcon(e, uri)
    }
    val pickIcon = { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
    var page by rememberSaveable { mutableStateOf(if (openOn == "media") SettingsPage.MEDIA else SettingsPage.MAIN) }
    val r = e.record
    // A copy is made only on "Create copy"; an app that exists takes each change at once.
    val live = !e.isNewCopy
    val installed = live && c.apps.any { it.record.packageName == r.packageName && it.installed }
    val gate = if (!live) Gate.ALL else Gate({ k, v -> c.takesLive(e.record, k, v) }, { c.reinstall(e.record) })
    val changed: (String) -> Unit = { key -> if (live) { e.touched += key; c.applyLive(e) } }

    when (page) {
        SettingsPage.ICON -> {
            IconScreen(e.preview, onBack = { page = SettingsPage.DETAILS }, actions = {
                OutlinedButton(onClick = pickIcon) { Text(stringResource(R.string.main_choose_image)) }
                if (e.iconIsOwn) OutlinedButton(onClick = { c.resetIcon(e) }) { Text(stringResource(R.string.main_site_icon)) }
            }) {
                // A small icon is blurred on large screens: the site may have a sharper one.
                if (e.iconIsSmall || e.searchingIcon) OutlinedButton(onClick = { c.findLargerIcon(e) }, enabled = !e.searchingIcon, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                    Text(stringResource(if (e.searchingIcon) R.string.main_larger_icon_searching else R.string.main_larger_icon))
                }
                val siteColors = listOfNotNull(e.site.themeColor, e.site.backgroundColor, e.siteBackground)
                val logo = remember(e.iconPng) { e.iconPng?.let(Icons::logoColors).orEmpty() }
                // Show the color actually drawn behind the icon, default included.
                ColorField(stringResource(R.string.main_icon_background), e.iconBgHex.ifEmpty { CssColor.toHex(e.siteBackground ?: Icons.DEFAULT_BACKGROUND) },
                    { e.iconBgHex = it; c.updateEditPreview(e) }, siteColors, logoColors = logo,
                    onReset = if (e.iconBgIsOwn) ({ c.resetIconBackground(e) }) else null,
                    icon = iconOnColor(e.iconPng, e.iconMaskable, e.iconShape, e.iconScale, e.siteBackground, e.iconCutout, CssColor.parse(e.iconTintHex), e.iconTintMode))
                IconSizeSlider(e.iconScale, { e.iconScale = it }) { c.updateEditPreview(e) }
                IconShapeChoice(e.iconShape) { e.iconShape = it; c.updateEditPreview(e) }
                IconCutoutChoice(e.iconCutout, e.iconBgHex.isNotEmpty()) { e.iconCutout = it; c.updateEditPreview(e) }
                val imageColors by produceState(emptyList<Int>(), e.iconPng, e.iconCutout, e.iconBgHex.isNotEmpty()) {
                    value = e.iconPng?.let { png -> withContext(Dispatchers.Default) { Icons.imageColors(png, e.iconCutout, e.iconBgHex.isNotEmpty()) } }.orEmpty()
                }
                IconTintField(e.iconTintHex, e.iconTintMode, logo, imageColors, { t, m -> iconOnColor(e.iconPng, e.iconMaskable, e.iconShape, e.iconScale, CssColor.parse(e.iconBgHex) ?: e.siteBackground, e.iconCutout, t, m) }, { e.iconTintMode = it; c.updateEditPreview(e) }) { e.iconTintHex = it; c.updateEditPreview(e) }
            }
        }
        SettingsPage.OPEN_LINKS -> {
            val ctx = LocalContext.current
            var states by remember { mutableStateOf(if (installed) LinkApproval.states(ctx, r.packageName) else null) }
            // Bumped when a choice changes (kept outside Compose, in LinkChoices).
            var choices by remember { mutableIntStateOf(0) }
            // Back from Android's page: read again; what was changed there becomes the choice here.
            androidx.lifecycle.compose.LifecycleResumeEffect(r.packageName) {
                if (installed) {
                    states = LinkApproval.states(ctx, r.packageName)
                    val now = c.apps.firstOrNull { it.record.packageName == r.packageName }?.record ?: r
                    states?.let { if (LinkChoices.sync(ctx, now, it)) choices++ }
                }
                onPauseOrDispose { }
            }
            // Deep links are part of the app itself: saved with "Save", which installs it again.
            val dirty = live && (e.linkHandlers != r.linkHandlers || e.userHosts != r.userHosts)
            var confirmLeave by remember { mutableStateOf(false) }
            if (confirmLeave) {
                AlertDialog(
                    onDismissRequest = { confirmLeave = false },
                    title = { Text(stringResource(R.string.main_discard_changes_title)) },
                    text = { Text(stringResource(R.string.main_discard_links_text)) },
                    confirmButton = { TextButton(onClick = { confirmLeave = false; e.linkHandlers = r.linkHandlers; e.userHosts = r.userHosts; page = SettingsPage.MAIN }) { Text(stringResource(R.string.main_discard)) } },
                    dismissButton = { TextButton(onClick = { confirmLeave = false }) { Text(stringResource(R.string.main_keep_editing)) } },
                )
            }
            SettingsFrame(
                SettingsPage.OPEN_LINKS.title, onBack = { if (dirty) confirmLeave = true else page = SettingsPage.MAIN },
                note = if (dirty) stringResource(R.string.main_saving_installs_again) else null,
                bottom = if (live) ({
                    Button(enabled = !c.locked(e.record.packageName) && dirty, modifier = Modifier.fillMaxWidth().padding(16.dp), onClick = { c.saveEdit() }) { Text(stringResource(R.string.main_save)) }
                }) else null,
            ) {
                // The app's own record: addresses it found arrive while this page is open.
                val fresh = c.apps.firstOrNull { it.record.packageName == r.packageName }?.record ?: r
                if (fresh.extraHosts != e.extraHosts) e.extraHosts = fresh.extraHosts
                if (fresh.siteHosts != e.siteHosts) e.siteHosts = fresh.siteHosts
                // Android opens some address differently from the user's choice here: only Android
                // can change that, so say so first, with the way there.
                val shown = listOfNotNull(android.net.Uri.parse(e.startUrl).host) + fresh.filterHosts
                val differs = choices >= 0 && installed && states != null && shown.any { LinkChoices.mismatch(ctx, fresh, states, it) != null }
                if (differs) {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(stringResource(R.string.links_mismatch), color = MaterialTheme.colorScheme.onErrorContainer)
                            Button(modifier = Modifier.fillMaxWidth(), onClick = { c.openLinkSettings(r.packageName) }) { Text(stringResource(R.string.links_open_android)) }
                        }
                    }
                }
                val choice = if (installed && states != null) LinkChoiceUi(
                    wants = { h -> choices >= 0 && LinkChoices.wants(ctx, fresh, h) },
                    mismatch = { h -> if (choices >= 0) LinkChoices.mismatch(ctx, fresh, states, h) else null },
                    set = { h, v -> LinkChoices.set(ctx, r.packageName, h, v); choices++ },
                ) else null
                OpeningLinks(e, android.net.Uri.parse(e.startUrl).host, states, fresh.registeredPatterns, choice) {}
                if (installed) {
                    if (!differs) OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = { c.openLinkSettings(r.packageName) }) { Text(stringResource(R.string.main_turn_on_off_android)) }
                    val unbuilt = !dirty && fresh.hostsUnbuilt
                    if (unbuilt || (states != null && e.extraHosts.any { LinkApproval.of(states, it) == LinkApproval.State.NOT_IN_APP })) {
                        OutlinedButton(modifier = Modifier.fillMaxWidth(), enabled = !c.locked(e.record.packageName), onClick = { c.reinstall(fresh) }) { Text(stringResource(R.string.main_update_app_now)) }
                    }
                }
            }
        }
        SettingsPage.USER_SCRIPTS -> UserScriptsPage(
            c.userScripts, r.packageName, r.label, gate.supported("userScripts", null), gate.onUpdate,
        ) { page = SettingsPage.MAIN }
        SettingsPage.EXTENSIONS -> ExtensionsPage(
            c.extensions, r, listOf(r), { gate.supported("extensions", null) }, gate.onUpdate,
        ) { page = SettingsPage.MAIN }
        SettingsPage.DETAILS -> {
            // What Android reads from the app itself: changed together, with "Save", and the app
            // is built and installed again when needed (data and sign-ins kept).
            val dirty = e.label.trim() != r.label || e.startUrl.trim() != r.startUrl || e.iconChanged || e.iconMaskable != r.iconMaskable ||
                CssColor.parse(e.iconBgHex) != r.iconBackground || e.iconShape != r.iconShape || e.iconScale != r.iconScale ||
                e.iconCutout != r.iconCutout || CssColor.parse(e.iconTintHex) != r.iconTint || e.iconTintMode != r.iconTintMode ||
                e.linkHandlers != r.linkHandlers || e.plainHttp != r.plainHttp || (e.reset - Field.COLOR).isNotEmpty() ||
                e.askApp || e.newSiteIcon != null || e.site != r.site
            var confirmOrigin by remember { mutableStateOf(false) }
            // Back without saving is a discard: asked first when something changed.
            var confirmLeave by remember { mutableStateOf(false) }
            val leave = { if (live && dirty) confirmLeave = true else page = SettingsPage.MAIN }
            val save = { if (origin(e.startUrl.trim()) != origin(r.startUrl)) confirmOrigin = true else c.saveEdit() }
            SettingsFrame(
                SettingsPage.DETAILS.title, onBack = leave,
                note = if (live) stringResource(R.string.main_android_reads_note) else null,
                menu = { close ->
                    DropdownMenuItem(text = { Text(stringResource(R.string.main_choose_icon)) }, onClick = { close(); pickIcon() })
                    DropdownMenuItem(text = { Text(stringResource(R.string.main_reset_to_site)) }, onClick = { close(); c.useSiteDetails(e) })
                    DropdownMenuItem(text = { Text(stringResource(R.string.main_read_site_again)) }, onClick = { close(); c.readSiteAgain(e) })
                },
                bottom = if (live) ({
                    Button(enabled = !c.locked(e.record.packageName) && dirty && e.label.isNotBlank(), modifier = Modifier.fillMaxWidth().padding(16.dp), onClick = save) { Text(stringResource(R.string.main_save)) }
                }) else null,
            ) {
                if (c.message.isNotEmpty()) Text(c.message, style = MaterialTheme.typography.bodyMedium)
                IconAndName(
                    e.preview, e.label, { e.label = it; e.reset -= Field.LABEL }, onIconClick = { page = SettingsPage.ICON },
                    onLabelReset = if (e.labelIsOwn) ({ c.resetLabel(e) }) else null,
                    onIconReset = if (e.iconIsOwn) ({ c.resetIcon(e) }) else null,
                )
                OutlinedTextField(
                    value = e.startUrl, onValueChange = { e.startUrl = it }, label = { Text(stringResource(R.string.main_address)) },
                    singleLine = true, modifier = Modifier.fillMaxWidth().remoteLeavesField(),
                    keyboardOptions = remoteKeyboard(KeyboardOptions(keyboardType = KeyboardType.Uri)),
                    supportingText = if (live && origin(e.startUrl.trim()) != origin(r.startUrl)) {
                        { Text(stringResource(R.string.main_another_site_hint)) }
                    } else null,
                )
                IconRow(e.preview) { page = SettingsPage.ICON }
            }
            if (confirmOrigin) {
                AlertDialog(
                    onDismissRequest = { confirmOrigin = false },
                    title = { Text(stringResource(R.string.main_another_site_title)) },
                    text = {
                        Text(stringResource(R.string.main_another_site_text))
                    },
                    confirmButton = { TextButton(onClick = { confirmOrigin = false; c.saveEdit() }) { Text(stringResource(R.string.main_change)) } },
                    dismissButton = { TextButton(onClick = { confirmOrigin = false }) { Text(stringResource(R.string.main_cancel)) } },
                )
            }
            if (confirmLeave) {
                AlertDialog(
                    // Outside or Back: stay on the page, nothing lost.
                    onDismissRequest = { confirmLeave = false },
                    title = { Text(stringResource(R.string.main_discard_changes_title)) },
                    text = { Text(stringResource(R.string.main_changes_not_saved)) },
                    confirmButton = { TextButton(onClick = { confirmLeave = false; c.discardDetails(e); page = SettingsPage.MAIN }) { Text(stringResource(R.string.main_discard)) } },
                    dismissButton = { TextButton(onClick = { confirmLeave = false }) { Text(stringResource(R.string.main_keep_editing)) } },
                )
            }
        }
        SettingsPage.MAIN -> {
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                TopBar(stringResource(if (e.isNewCopy) R.string.main_new_copy else R.string.main_settings), onBack = onBack)
                Column(
                    Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        AppIcon(e.preview, 56)
                        Column(Modifier.weight(1f)) {
                            Text(if (e.isNewCopy) e.label else r.label, style = MaterialTheme.typography.titleLarge)
                            Text(android.net.Uri.parse(r.startUrl).host.orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if (c.message.isNotEmpty()) Text(c.message, style = MaterialTheme.typography.bodyMedium)
                    if (installed && !SettingVersions.supported(r.notesSeen, "theme")) {
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(stringResource(R.string.main_older_wrappli), style = MaterialTheme.typography.bodyMedium)
                                Button(enabled = !c.locked(e.record.packageName), onClick = { c.reinstall(r) }) { Text(stringResource(R.string.main_update_the_app)) }
                            }
                        }
                    }
                    for (p in listOf(SettingsPage.DETAILS, SettingsPage.BEHAVIOR, SettingsPage.LOOK, SettingsPage.MEDIA, SettingsPage.NOTIFICATIONS, SettingsPage.PRIVACY, SettingsPage.OPEN_LINKS, SettingsPage.EXTENSIONS, SettingsPage.USER_SCRIPTS, SettingsPage.ADVANCED)) {
                        // A copy not made yet has no scripts of its own.
                        if ((p == SettingsPage.USER_SCRIPTS || p == SettingsPage.EXTENSIONS) && !live) continue
                        NavRow(p.title, when (p) {
                            SettingsPage.USER_SCRIPTS -> userScriptsSummary(c.userScripts, r.packageName)
                            SettingsPage.EXTENSIONS -> extensionsSummary(c.extensions, r.packageName)
                            else -> summary(p, e)
                        }) { c.extensions.home(); page = p }
                    }
                    // Android's "Open by default" page is reached from Link handling.
                    if (installed && c.homeScreenSupported) {
                        SectionLabel(stringResource(R.string.main_on_this_phone))
                        OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = { c.addToHomeScreen(r) }) { Text(stringResource(R.string.main_add_to_home_screen)) }
                    }
                }
                if (e.isNewCopy) {
                    Button(
                        enabled = !c.locked(e.record.packageName) && e.label.isNotBlank(),
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        onClick = { c.saveEdit() },
                    ) { Text(stringResource(R.string.main_create_copy)) }
                }
            }
        }
        else -> {
            val p = page
            var newHttp by remember { mutableStateOf<String?>(null) }
            newHttp?.let { v ->
                AlertDialog(
                    onDismissRequest = { newHttp = null },
                    title = { Text(stringResource(R.string.main_install_again_title)) },
                    text = { Text(stringResource(R.string.main_install_again_text)) },
                    confirmButton = { TextButton(onClick = { newHttp = null; e.plainHttp = v; c.saveEdit() }) { Text(stringResource(R.string.main_change)) } },
                    dismissButton = { TextButton(onClick = { newHttp = null }) { Text(stringResource(R.string.main_cancel)) } },
                )
            }
            SettingsFrame(p.title, onBack = { page = SettingsPage.MAIN }) {
                SettingsGroup(
                    p, e, gate, forNewApp = !live, host = android.net.Uri.parse(e.startUrl).host, changed = changed,
                    color = {
                        val siteColors = listOfNotNull(e.site.themeColor, e.site.backgroundColor, e.siteBackground)
                        val logo = remember(e.iconPng) { e.iconPng?.let(Icons::logoColors).orEmpty() }
                        Gated(gate, "themeColor", stringResource(R.string.main_app_color)) {
                            ColorField(stringResource(R.string.main_app_color), e.themeHex.ifEmpty { e.siteBackground?.let(CssColor::toHex).orEmpty() }, { e.themeHex = it; e.reset -= Field.COLOR; changed("themeColor") }, siteColors, logoColors = logo,
                                onReset = if (e.colorIsOwn) ({ c.resetColor(e); changed("themeColor") }) else null)
                        }
                    },
                    appId = if (e.isNewCopy) null else r.packageName,
                    onPlainHttp = if (live) ({ v -> if (v != e.plainHttp) newHttp = v }) else null,
                )
                if (installed && p == SettingsPage.NOTIFICATIONS && "notifications" !in e.blockedPermissions) {
                    NotificationsStatus(r, gate)
                }
                if (installed && (p == SettingsPage.LOOK || p == SettingsPage.PRIVACY)) {
                    Gated(gate, SettingVersions.SITE_DATA, stringResource(if (p == SettingsPage.LOOK) R.string.main_text_and_zoom else R.string.main_per_site_and_certs)) {
                        AppDataSection(p, r.packageName)
                    }
                }
            }
        }
    }
}

/** The app's Android ID (package name), with a copy button: password managers match apps by it. */
@Composable
private fun AppIdRow(id: String) {
    val context = LocalContext.current
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Text(stringResource(R.string.main_app_id), style = MaterialTheme.typography.bodyLarge)
            Text(id, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        TextButton(onClick = {
            val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
            clipboard.setPrimaryClip(android.content.ClipData.newPlainText(context.getString(R.string.main_app_id), id))
            // Android 13 and later show their own note when something is copied.
            if (android.os.Build.VERSION.SDK_INT < 33) android.widget.Toast.makeText(context, context.getString(R.string.main_copied), android.widget.Toast.LENGTH_SHORT).show()
        }) { Text(stringResource(R.string.main_copy)) }
    }
}

/**
 * Reading a new site: a spinner, and for a step whose longest wait is known (a site's browser
 * check), a bar that fills up to it.
 */
@Composable
private fun ReadingProgress(d: Draft) {
    val step = d.step
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            CircularProgressIndicator(Modifier.size(24.dp))
            Text(stringResource(R.string.main_reading, d.inputUrl))
        }
        val max = step?.maxMs
        if (step != null && max != null) {
            var now by remember(step) { mutableStateOf(System.currentTimeMillis()) }
            LaunchedEffect(step) { while (true) { kotlinx.coroutines.delay(100); now = System.currentTimeMillis() } }
            val elapsed = (now - d.stepSince).coerceIn(0, max)
            Text(step.text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            androidx.compose.material3.LinearProgressIndicator(progress = { elapsed.toFloat() / max }, modifier = Modifier.fillMaxWidth())
            Text(stringResource(R.string.main_at_most_more, (max - elapsed + 999) / 1000), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Back arrow, title, and an optional ⋮ menu whose items get a function that closes it. */
@Composable
internal fun TopBar(title: String, onBack: () -> Unit, menu: (@Composable (close: () -> Unit) -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().height(64.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) { Icon(UiIcons.Back, contentDescription = stringResource(R.string.main_back)) }
        Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f).padding(start = 4.dp))
        if (menu != null) {
            var open by remember { mutableStateOf(false) }
            Box {
                IconButton(onClick = { open = true }) { Icon(UiIcons.More, contentDescription = stringResource(R.string.main_more_options)) }
                DropdownMenu(expanded = open, onDismissRequest = { open = false }) { menu { open = false } }
            }
        }
    }
}

@Composable
private fun IconAndName(
    preview: android.graphics.Bitmap?, label: String, onLabel: (String) -> Unit, onIconClick: (() -> Unit)?,
    onLabelReset: (() -> Unit)? = null, onIconReset: (() -> Unit)? = null,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Box {
            Box(if (onIconClick != null) Modifier.clip(CircleShape).clickable(onClick = onIconClick) else Modifier) {
                AppIcon(preview, 64)
            }
            // A small badge on the icon's corner: back to the site's icon.
            if (onIconReset != null) {
                Box(
                    Modifier.align(Alignment.BottomEnd).offset(x = 6.dp, y = 6.dp).size(28.dp).clip(CircleShape)
                        .background(MaterialTheme.colorScheme.secondaryContainer).clickable(onClick = onIconReset),
                    contentAlignment = Alignment.Center,
                ) { Icon(UiIcons.Undo, contentDescription = stringResource(R.string.main_back_to_site_icon), Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer) }
            }
        }
        OutlinedTextField(
            value = label, onValueChange = onLabel, label = { Text(stringResource(R.string.main_name)) }, singleLine = true, modifier = Modifier.weight(1f).remoteLeavesField(), keyboardOptions = remoteKeyboard(),
            trailingIcon = onLabelReset?.let { reset -> { IconButton(onClick = reset) { Icon(UiIcons.Undo, contentDescription = stringResource(R.string.main_back_to_site_name)) } } },
        )
    }
}

/** The form's line for the icon: opens [IconScreen]. */
@Composable
private fun IconRow(preview: android.graphics.Bitmap?, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().wideRow().clickable(onClick = onClick).padding(horizontal = ROW_INSET).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        AppIcon(preview, 40)
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Text(stringResource(R.string.main_icon), style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(R.string.main_icon_row_summary), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(UiIcons.Next, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Everything about the app's icon, on its own screen, with a large preview that follows each change. */
@Composable
private fun IconScreen(
    preview: android.graphics.Bitmap?, onBack: () -> Unit,
    actions: @Composable RowScope.() -> Unit = {},
    controls: @Composable ColumnScope.() -> Unit,
) {
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        TopBar(stringResource(R.string.main_icon), onBack)
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(Modifier.fillMaxWidth().padding(vertical = 16.dp), contentAlignment = Alignment.Center) { AppIcon(preview, 120) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), content = actions)
            controls()
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
internal fun SectionLabel(text: String) {
    Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 8.dp))
}

/**
 * The app's "Block ads" switch. While ad blocking is off in Wrappli, turning it on explains that
 * it is turned on (and its lists chosen) in Wrappli's ad blocking screen, and opens it; an app
 * whose switch is on then says it blocks nothing, and a tap asks the same.
 */
@Composable
private fun BlockAdsRow(checked: Boolean, onChange: (Boolean) -> Unit) {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { AdBlock.load(ctx) }
    val ab by AdBlock.state.collectAsState()
    var asking by remember { mutableStateOf(false) }
    val idle = checked && !ab.enabled
    Row(
        Modifier.fillMaxWidth().wideRow().clickable { if (!ab.enabled && (idle || !checked)) asking = true else onChange(!checked) }.padding(horizontal = ROW_INSET).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Text(stringResource(R.string.main_block_ads), style = MaterialTheme.typography.bodyLarge)
            if (idle) Text(stringResource(R.string.ab_idle), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            else Text(stringResource(R.string.main_block_ads_on), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = { on -> if (on && !ab.enabled) asking = true else onChange(on) })
    }
    if (asking) AlertDialog(
        onDismissRequest = { asking = false },
        title = { Text(stringResource(R.string.ab_ask_title)) },
        text = { Text(stringResource(R.string.ab_ask_text)) },
        confirmButton = {
            TextButton(onClick = {
                asking = false
                if (!checked) onChange(true)
                AdBlockNav.open = true
            }) { Text(stringResource(R.string.ab_ask_turn_on)) }
        },
        dismissButton = { TextButton(onClick = { asking = false }) { Text(stringResource(android.R.string.cancel)) } },
    )
}

@Composable
private fun cameraSpaceLabel(v: String) = when (v) {
    CameraSpace.PAGE -> stringResource(R.string.main_camera_space_page)
    CameraSpace.APP -> stringResource(R.string.main_camera_space_app)
    CameraSpace.BLACK -> stringResource(R.string.main_camera_space_black)
    else -> stringResource(R.string.main_camera_space_off)
}

/** Full screen only: a strip by the camera cut-out. Its color and height in one dialog (as Android's own list settings). */
@Composable
private fun CameraSpaceRow(s: AppSettingsState, changed: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val height = stringResource(if (s.cameraSpaceTall) R.string.main_camera_space_tall else R.string.main_camera_space_short)
    Column(Modifier.fillMaxWidth().wideRow().clickable { open = true }.padding(horizontal = ROW_INSET).padding(vertical = 8.dp)) {
        Text(stringResource(R.string.main_camera_space), style = MaterialTheme.typography.bodyLarge)
        Text(if (s.cameraSpace == CameraSpace.OFF) cameraSpaceLabel(s.cameraSpace) else cameraSpaceLabel(s.cameraSpace) + " · " + height,
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    @Composable
    fun choice(label: String, selected: Boolean, pick: () -> Unit) = Row(
        Modifier.fillMaxWidth().wideRow().heightIn(min = 48.dp).selectable(selected = selected, role = androidx.compose.ui.semantics.Role.RadioButton, onClick = pick).padding(horizontal = ROW_INSET),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 16.dp))
    }
    if (open) AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(stringResource(R.string.main_camera_space)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.main_camera_space_desc), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(bottom = 8.dp))
                Column(Modifier.selectableGroup()) {
                    for (v in CameraSpace.ALL) choice(cameraSpaceLabel(v), s.cameraSpace == v) {
                        if (s.cameraSpace != v) { s.cameraSpace = v; changed("cameraSpace") }
                    }
                }
                if (s.cameraSpace != CameraSpace.OFF) {
                    Text(stringResource(R.string.main_camera_space_height), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
                    Column(Modifier.selectableGroup()) {
                        for (tall in listOf(false, true)) choice(stringResource(if (tall) R.string.main_camera_space_tall else R.string.main_camera_space_short), s.cameraSpaceTall == tall) {
                            if (s.cameraSpaceTall != tall) { s.cameraSpaceTall = tall; changed("cameraSpaceTall") }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { open = false }) { Text(stringResource(android.R.string.ok)) } },
    )
}

/**
 * A switch at the end of a row that opens something itself: a line between them, as in Android's
 * settings, so it is clear that the name leads on and only the switch turns on and off.
 */
@Composable
internal fun SplitSwitch(checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        // The name beside it opens more, as Android's settings show it: a chevron, a line, the switch.
        Icon(UiIcons.Next, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(end = 12.dp))
        // The theme's faintest line all but vanished on a dark screen: the plain outline, as Android's settings show it.
        androidx.compose.material3.VerticalDivider(Modifier.height(36.dp), thickness = 1.dp, color = MaterialTheme.colorScheme.outline.copy(alpha = 0.6f))
        Switch(checked = checked, onCheckedChange = onChange, modifier = Modifier.padding(start = 16.dp))
    }
}

@Composable
internal fun SwitchRow(label: String, supporting: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().wideRow().clickable { onChange(!checked) }.padding(horizontal = ROW_INSET).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Room between the words and the switch.
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            if (supporting != null) Text(supporting, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

/**
 * Size of the picture inside the launcher icon, 50% to 250%. For logos drawn small inside a wide
 * margin of their own. The preview follows the slider; ↺ goes back to 100%.
 */
/** The icon prepared for the color picker; follows the form's icon, shape and size. */
@Composable
private fun iconOnColor(png: ByteArray?, maskable: Boolean, shape: String, scale: Float, automatic: Int?, cutout: String = IconCutout.UNSET, tint: Int? = null, tintMode: String = IconTintMode.FILL): IconOnColor? {
    val layers by produceState<Icons.PickerLayers?>(null, png, maskable, shape, scale, cutout, tint, tintMode) {
        value = png?.let { withContext(Dispatchers.Default) { Icons.pickerLayers(it, maskable, shape, scale, cutout = cutout, tint = tint, tintMode = tintMode) } }
    }
    val l = layers ?: return null
    return remember(l, automatic) { IconOnColor(l.plate.asImageBitmap(), l.image.asImageBitmap(), automatic ?: Icons.DEFAULT_BACKGROUND) }
}

@Composable
private fun IconSizeSlider(value: Float, onChange: (Float) -> Unit, onPreview: () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.main_icon_size), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Text(stringResource(R.string.main_percent, Math.round(value * 100)), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (Math.round(value * 100) != 100) {
                IconButton(onClick = { onChange(1f); onPreview() }) { Icon(UiIcons.Undo, contentDescription = stringResource(R.string.main_back_to_100), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
        Slider(
            value = value, valueRange = Icons.MIN_SCALE..Icons.MAX_SCALE, steps = 39,
            onValueChange = { onChange(it); onPreview() }, onValueChangeFinished = onPreview,
        )
    }
}

/** Wrappli's language: like the phone, or one it is translated into ([LanguageSetting]). */
@Composable
internal fun LanguageDialog(hasApps: Boolean, forAll: (String) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    // Chosen, waiting for "only Wrappli or every app" (asked first: Wrappli's screen is made
    // again in the new language as soon as it is set).
    var chosen by remember { mutableStateOf<String?>(null) }
    fun apply(tag: String, all: Boolean) {
        if (all) forAll(tag)
        LanguageSetting.set(context, tag)
        // Android 13+ makes the screens again by itself.
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU) (context as? android.app.Activity)?.recreate()
    }
    val tag = chosen
    if (tag == null) {
        LanguageDialog(remember { LanguageSetting.current(context) }, onChoose = { t -> if (hasApps) chosen = t else apply(t, false) }, onDismiss = { if (chosen == null) onDismiss() })
    } else {
        val name = if (tag.isEmpty()) stringResource(R.string.lang_system) else LanguageSetting.name(tag)
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.lang_scope_title)) },
            text = { Text(stringResource(R.string.lang_scope_text, name)) },
            confirmButton = { TextButton(onClick = { onDismiss(); apply(tag, true) }) { Text(stringResource(R.string.lang_scope_all)) } },
            dismissButton = { TextButton(onClick = { onDismiss(); apply(tag, false) }) { Text(stringResource(R.string.lang_scope_wrappli)) } },
        )
    }
}

/** A language: "" (like the phone) or one of [LanguageSetting.TAGS]; [onChoose] only on a change. */
@Composable
private fun LanguageDialog(now: String, onChoose: (String) -> Unit, onDismiss: () -> Unit) {
    // onChoose first: Wrappli's own list then asks "only Wrappli or every app", which onDismiss
    // would otherwise close before it opens.
    fun choose(tag: String) {
        if (tag != now) onChoose(tag)
        onDismiss()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.lang_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                for ((v, label) in listOf("" to stringResource(R.string.lang_system)) + LanguageSetting.TAGS.map { it to LanguageSetting.name(it) }) {
                    Row(
                        Modifier.fillMaxWidth().wideRow().clickable { choose(v) }.padding(horizontal = ROW_INSET).heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = now == v, onClick = { choose(v) })
                        Text(label, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.main_close)) } },
    )
}

/** Wrappli's look: like the phone, light or dark. */
@Composable
internal fun ThemeDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.main_theme)) },
        text = {
            Column {
                for ((v, label) in listOf(ThemeSetting.SYSTEM to stringResource(R.string.main_theme_system), ThemeSetting.LIGHT to stringResource(R.string.main_theme_light), ThemeSetting.DARK to stringResource(R.string.main_theme_dark)).filter { ThemeSetting.onTv(context, it.first) == it.first }) {
                    Row(
                        Modifier.fillMaxWidth().wideRow().clickable { ThemeSetting.set(context, v); onDismiss() }.padding(horizontal = ROW_INSET).heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = ThemeSetting.onTv(context, ThemeSetting.value) == v, onClick = { ThemeSetting.set(context, v); onDismiss() })
                        Text(label, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.main_close)) } },
    )
}

/**
 * Other kinds of links the app opens (`tg:`, `web+music:`…): each goes to an address on the site,
 * with `%s` where the link goes. Filled from the site's manifest; the user can add and remove.
 */
@Composable
private fun LinkTypes(list: List<LinkHandler>, host: String?, patterns: List<net.wzmn.wrappli.webmanifest.LinkPattern>, onChange: (List<LinkHandler>) -> Unit) {
    var adding by remember { mutableStateOf(false) }
    SectionLabel(stringResource(R.string.main_deep_links))
    Text(
        stringResource(R.string.main_deep_links_help),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    // Learned from the pages of addresses added above, kept by Wrappli.
    for (p in patterns) {
        Column {
            Text("${p.scheme}:", style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(R.string.main_learned_from, p.host), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    for (h in list) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 16.dp)) {
                Text("${h.scheme}:", style = MaterialTheme.typography.bodyLarge)
                Text(h.url, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            IconButton(onClick = { onChange(list - h) }) { Icon(UiIcons.Delete, contentDescription = stringResource(R.string.main_remove_scheme, h.scheme)) }
        }
    }
    if (list.size < LinkHandler.MAX) {
        OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = { adding = true }) {
            Icon(UiIcons.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.main_add_deep_link))
        }
    }
    if (adding) {
        var scheme by remember { mutableStateOf("") }
        var url by remember { mutableStateOf(host?.let { "https://$it/?link=%s" }.orEmpty()) }
        val s = scheme.trim().lowercase().removeSuffix(":").removeSuffix("//").removeSuffix(":")
        val origin = host?.let { "https://${it.lowercase()}" }
        val ok = LinkHandler.validScheme(s) && list.none { it.scheme == s } && LinkHandler.validUrl(url.trim(), origin)
        AlertDialog(
            onDismissRequest = { adding = false },
            title = { Text(stringResource(R.string.main_add_deep_link)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(scheme, { scheme = it }, label = { Text(stringResource(R.string.main_links_start_with)) }, singleLine = true, modifier = Modifier.fillMaxWidth().remoteLeavesField(), keyboardOptions = remoteKeyboard())
                    OutlinedTextField(url, { url = it }, label = { Text(stringResource(R.string.main_open_at_address)) }, modifier = Modifier.fillMaxWidth().remoteLeavesField(),
                        supportingText = { Text(stringResource(R.string.main_s_stands_for)) })
                }
            },
            confirmButton = { TextButton(enabled = ok, onClick = { onChange(list + LinkHandler(s, url.trim())); adding = false }) { Text(stringResource(R.string.main_add)) } },
            dismissButton = { TextButton(onClick = { adding = false }) { Text(stringResource(R.string.main_cancel)) } },
        )
    }
}

/** One line for "Link handling": how many addresses. */
@Composable
private fun openingLinksSummary(s: AppSettingsState): String {
    val n = 1 + (s.extraHosts + s.siteHosts + s.userHosts).distinct().size
    return (if (n == 1) stringResource(R.string.main_this_site_address) else pluralStringResource(R.plurals.main_addresses, n, n)) +
        (if (s.linkHandlers.isNotEmpty()) " · " + stringResource(R.string.main_summary_deep_links) else "")
}

/** Whether Android opens an address's links in the app (on or off in its settings), or the app lacks it yet. */
@Composable
private fun LinkStateText(state: LinkApproval.State?) {
    val text = when (state) {
        LinkApproval.State.ON -> stringResource(R.string.main_link_on)
        LinkApproval.State.OFF -> stringResource(R.string.main_link_off)
        LinkApproval.State.NOT_IN_APP -> stringResource(R.string.main_link_not_in_app)
        null -> return
    }
    val color = when (state) {
        LinkApproval.State.ON -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Text(text, style = MaterialTheme.typography.bodySmall, color = color)
}

/**
 * Which links open in this app: the site's own address, its other addresses (t.me for Telegram:
 * found in the site's own code and confirmed by their own file) and app links (tg:…). Each
 * address shows whether it is on in Android ([states], null when unknown), where the user turns
 * it on or off: Wrappli has no switch of its own for it.
 */
/** The user's choice per address, where Android tells its own setting (an installed app). */
private class LinkChoiceUi(
    val wants: (String) -> Boolean,
    /** null: Android agrees; true: wanted but off there; false: not wanted but on there. */
    val mismatch: (String) -> Boolean?,
    val set: (String, Boolean) -> Unit,
)

@Composable
private fun OpeningLinks(
    s: AppSettingsState, host: String?, states: Map<String, LinkApproval.State>?,
    patterns: List<net.wzmn.wrappli.webmanifest.LinkPattern>, choice: LinkChoiceUi? = null, onChange: () -> Unit,
) {
    SectionLabel(stringResource(R.string.main_addresses_title))
    Text(
        stringResource(R.string.main_addresses_help),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    for (h in listOfNotNull(host)) AddressRow(h, null, states, choice)
    for (h in s.siteHosts.filter { it !in s.userHosts }) AddressRow(h, stringResource(R.string.hosts_from_site), states, choice)
    for (h in s.extraHosts.filter { it !in s.userHosts && it !in s.siteHosts }) AddressRow(h, stringResource(R.string.hosts_found), states, choice)
    UserHosts(s.userHosts, states, choice) { s.userHosts = it; onChange() }
    LinkTypes(s.linkHandlers, host, patterns) { s.linkHandlers = it; onChange() }
}

/** One address: where it comes from, what Android does with its links, the user's switch, and ✕ for the user's own. */
@Composable
private fun AddressRow(h: String, from: String?, states: Map<String, LinkApproval.State>?, choice: LinkChoiceUi?, onRemove: (() -> Unit)? = null) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        // The switch first, in the same place on every row (its room is kept when it is missing).
        if (choice != null) {
            Box(Modifier.width(52.dp), contentAlignment = Alignment.Center) {
                if (LinkApproval.of(states, h) != LinkApproval.State.NOT_IN_APP) {
                    Switch(choice.wants(h), { choice.set(h, it) }, modifier = Modifier.semantics { contentDescription = h })
                }
            }
            Spacer(Modifier.width(16.dp))
        }
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            // An address reads left to right also in a right-to-left language ("*.int.example.net").
            Text("\u2066$h\u2069", style = MaterialTheme.typography.bodyLarge)
            from?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            when (choice?.mismatch?.invoke(h)) {
                true -> Text(stringResource(R.string.links_turn_on_there), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                false -> Text(stringResource(R.string.links_turn_off_there), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                null -> LinkStateText(LinkApproval.of(states, h))
            }
        }
        if (onRemove != null) IconButton(onClick = onRemove) { Icon(UiIcons.Delete, contentDescription = stringResource(R.string.hosts_remove, h)) }
    }
}

/**
 * Addresses the user adds for the app to open as its own (a host, or `*.domain` for every host
 * under it): links to them from other apps open here, and inside the app as its own screens.
 */
@Composable
private fun UserHosts(list: List<String>, states: Map<String, LinkApproval.State>?, choice: LinkChoiceUi?, onChange: (List<String>) -> Unit) {
    var adding by remember { mutableStateOf(false) }
    for (h in list) AddressRow(h, stringResource(R.string.hosts_added_by_you), states, choice) { onChange(list - h) }
    if (list.size < net.wzmn.wrappli.webmanifest.HostPatterns.MAX) {
        OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = { adding = true }) {
            Icon(UiIcons.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.hosts_add))
        }
    }
    if (adding) {
        var text by remember { mutableStateOf("") }
        val h = net.wzmn.wrappli.webmanifest.HostPatterns.normalize(text)
        val ok = h != null && h !in list
        AlertDialog(
            onDismissRequest = { adding = false },
            title = { Text(stringResource(R.string.hosts_add)) },
            text = {
                OutlinedTextField(
                    text, { text = it }, singleLine = true, modifier = Modifier.fillMaxWidth().remoteLeavesField(), keyboardOptions = remoteKeyboard(),
                    label = { Text(stringResource(R.string.hosts_address)) },
                    supportingText = { Text(stringResource(R.string.hosts_help)) },
                    isError = text.isNotBlank() && h == null,
                )
            },
            confirmButton = { TextButton(enabled = ok, onClick = { onChange(list + h!!); adding = false }) { Text(stringResource(R.string.main_add)) } },
            dismissButton = { TextButton(onClick = { adding = false }) { Text(stringResource(R.string.main_cancel)) } },
        )
    }
}

/** The site sees a computer: for sites that hide features from phones. */
@Composable
private fun DesktopSwitch(value: Boolean, onChange: (Boolean) -> Unit) =
    SwitchRow(stringResource(R.string.main_desktop_site), stringResource(R.string.main_desktop_desc), value, onChange)

/** The app's own light or dark look; sites with a dark design follow it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppThemeChoice(value: String, onChange: (String) -> Unit) {
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.main_theme), style = MaterialTheme.typography.bodyLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((v, label) in listOf("system" to stringResource(R.string.main_theme_system), "light" to stringResource(R.string.main_theme_light), "dark" to stringResource(R.string.main_theme_dark)).filter { ThemeSetting.onTv(context, it.first) == it.first }) {
                FilterChip(selected = ThemeSetting.onTv(context, value) == v, onClick = { onChange(v) }, label = { Text(label) })
            }
        }
    }
}

/** Auto refresh: on or off, how often, and whether also while the app is closed. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AutoRefreshRows(s: AppSettingsState, g: Gate, changed: (String) -> Unit) {
    val locale = LocalContext.current.resources.configuration.locales[0]
    val times = remember(locale) { android.icu.text.MeasureFormat.getInstance(locale, android.icu.text.MeasureFormat.FormatWidth.SHORT) }
    Column(Modifier.fillMaxWidth()) {
        SwitchRow(stringResource(R.string.refresh_auto), stringResource(R.string.refresh_auto_desc), s.autoRefresh) { s.autoRefresh = it; changed("autoRefresh") }
        if (s.autoRefresh) {
            Text(stringResource(R.string.refresh_every), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (v in listOf(10, 30, 60, 300, 900, 1800, 3600)) {
                    val t = when {
                        v < 60 -> android.icu.util.Measure(v, android.icu.util.MeasureUnit.SECOND)
                        v < 3600 -> android.icu.util.Measure(v / 60, android.icu.util.MeasureUnit.MINUTE)
                        else -> android.icu.util.Measure(v / 3600, android.icu.util.MeasureUnit.HOUR)
                    }
                    FilterChip(selected = s.autoRefreshEvery == v, onClick = { s.autoRefreshEvery = v; changed("autoRefreshEvery") }, label = { Text(times.format(t)) })
                }
            }
            SwitchRow(stringResource(R.string.refresh_background), stringResource(R.string.refresh_background_desc), s.autoRefreshBackground) { s.autoRefreshBackground = it; changed("autoRefreshBackground") }
            if (s.autoRefreshBackground) Gated(g, "autoRefreshSaver", stringResource(R.string.saver_refresh)) { SaverRefreshRow(s, changed) }
        }
    }
}

/** Also with the battery saver on; that needs Wrappli itself to be exempt from battery optimization, which Android asks about. */
@Composable
private fun SaverRefreshRow(s: AppSettingsState, changed: (String) -> Unit) {
    val ctx = LocalContext.current
    var allowed by remember { mutableStateOf(PushListenerService.mayRunInBackground(ctx)) }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) { allowed = PushListenerService.mayRunInBackground(ctx); onPauseOrDispose { } }
    @Suppress("BatteryLife")
    fun ask() = runCatching {
        ctx.startActivity(Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, android.net.Uri.parse("package:${ctx.packageName}")))
    }
    SwitchRow(stringResource(R.string.saver_refresh), stringResource(R.string.saver_refresh_desc), s.autoRefreshSaver) {
        s.autoRefreshSaver = it
        changed("autoRefreshSaver")
        if (it && !allowed) ask()
    }
    if (s.autoRefreshSaver && !allowed) TextButton(onClick = { ask() }) { Text(stringResource(R.string.saver_refresh_allow)) }
}

/**
 * How the app presents itself to sites (its user agent): as Chrome (the default), as Android's
 * WebView does by itself, or a string of the user's own.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UserAgentChoice(mode: String, custom: String, onMode: (String) -> Unit, onCustom: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.main_user_agent), style = MaterialTheme.typography.bodyLarge)
        Text(
            when (mode) {
                UserAgents.MODE_WEBVIEW -> stringResource(R.string.main_ua_webview)
                UserAgents.MODE_CUSTOM -> stringResource(R.string.main_ua_custom)
                else -> stringResource(R.string.main_ua_chrome)
            },
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((v, label) in listOf(UserAgents.MODE_CHROME to stringResource(R.string.main_ua_label_chrome), UserAgents.MODE_WEBVIEW to stringResource(R.string.main_ua_label_webview), UserAgents.MODE_CUSTOM to stringResource(R.string.main_ua_label_custom))) {
                FilterChip(selected = mode == v, onClick = { onMode(v) }, label = { Text(label) })
            }
        }
        if (mode == UserAgents.MODE_CUSTOM) {
            OutlinedTextField(custom, onCustom, label = { Text(stringResource(R.string.main_user_agent)) }, modifier = Modifier.fillMaxWidth().remoteLeavesField(), maxLines = 4)
        }
    }
}

/**
 * Unencrypted (plain http) connections from the app's pages: blocked, to the local network only
 * (a media server at home), or anywhere.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlainHttpChoice(value: String, onChange: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.main_http_title), style = MaterialTheme.typography.bodyLarge)
        Text(
            when (value) {
                PlainHttp.LOCAL -> stringResource(R.string.main_http_local_desc)
                PlainHttp.ALL -> stringResource(R.string.main_http_all_desc)
                else -> stringResource(R.string.main_http_blocked_desc)
            },
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((v, label) in listOf(PlainHttp.OFF to stringResource(R.string.main_http_blocked), PlainHttp.LOCAL to stringResource(R.string.main_http_local), PlainHttp.ALL to stringResource(R.string.main_http_all))) {
                FilterChip(selected = value == v, onClick = { onChange(v) }, label = { Text(label) })
            }
        }
    }
}

/** App lock: how long the app may be left before it asks again. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AppLockAfterChoice(value: Int, onChange: (Int) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.lock_after_title), style = MaterialTheme.typography.bodyLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((v, label) in listOf(0 to stringResource(R.string.lock_after_now), 60 to stringResource(R.string.lock_after_1m), 300 to stringResource(R.string.lock_after_5m))) {
                FilterChip(selected = value == v, onClick = { onChange(v) }, label = { Text(label) })
            }
        }
    }
}

/** Background shape of the launcher icon: the launcher's own, a circle, or a rounded square. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun IconCutoutChoice(value: String, backgroundChosen: Boolean, onChange: (String) -> Unit) {
    val now = IconCutout.effective(value, backgroundChosen)
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.main_cutout_title), style = MaterialTheme.typography.bodyLarge)
        Text(
            stringResource(R.string.main_cutout_help),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((m, label) in listOf(
                IconCutout.NONE to stringResource(R.string.main_off), IconCutout.AUTO to stringResource(R.string.main_automatic),
                IconCutout.EDGES to stringResource(R.string.main_cutout_edges), IconCutout.SIDES to stringResource(R.string.main_cutout_sides),
            )) {
                FilterChip(selected = now == m, onClick = { onChange(m) }, label = { Text(label) })
            }
        }
    }
}

/**
 * "Icon image color overlay": a color blended into the image (after background removal). How it
 * blends is chosen in the color picker itself, with the icon as it comes out.
 */
@Composable
private fun IconTintField(hex: String, mode: String, logo: List<Int>, imageColors: List<Int>, preview: @Composable (Int?, String) -> IconOnColor?, onMode: (String) -> Unit, onChange: (String) -> Unit) {
    val modes = listOf(
        IconTintMode.FILL to (stringResource(R.string.main_tint_fill) to stringResource(R.string.main_tint_fill_desc)),
        IconTintMode.NOT_LIGHTEST to (stringResource(R.string.main_tint_not_lightest) to stringResource(R.string.main_tint_not_lightest_desc)),
        IconTintMode.NOT_DARKEST to (stringResource(R.string.main_tint_not_darkest) to stringResource(R.string.main_tint_not_darkest_desc)),
        IconTintMode.KEEP to (stringResource(R.string.main_tint_keep) to stringResource(R.string.main_tint_keep_desc)),
        IconTintMode.MULTIPLY to (stringResource(R.string.main_tint_multiply) to stringResource(R.string.main_tint_multiply_desc)),
        IconTintMode.SCREEN to (stringResource(R.string.main_tint_screen) to stringResource(R.string.main_tint_screen_desc)),
        IconTintMode.OVERLAY to (stringResource(R.string.main_tint_overlay) to stringResource(R.string.main_tint_overlay_desc)),
        IconTintMode.COLOR to (stringResource(R.string.main_tint_color) to stringResource(R.string.main_tint_color_desc)),
    )
    ColorField(
        stringResource(R.string.main_tint_title), hex, onChange, suggestions = listOf(0xffffffff.toInt(), 0xff000000.toInt()), allowNone = true, logoColors = logo,
        onReset = if (hex.isNotEmpty()) ({ onChange("") }) else null,
        blend = BlendChoice(modes, mode.ifEmpty { IconTintMode.FILL }, onMode, preview, keepColors = imageColors),
    )
    Text(
        if (hex.isEmpty()) stringResource(R.string.main_tint_off)
        else {
            val blendName = (modes.firstOrNull { it.first == IconTintMode.base(mode) } ?: modes.first()).second.first
            val kept = IconTintMode.kept(mode)
            if (kept != null) stringResource(R.string.main_tint_how_color, blendName, CssColor.toHex(kept)) else stringResource(R.string.main_tint_how, blendName)
        },
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun IconShapeChoice(value: String, onChange: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.main_icon_shape), style = MaterialTheme.typography.bodyLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((shape, label) in listOf(IconShape.FULL to stringResource(R.string.main_shape_launcher), IconShape.CIRCLE to stringResource(R.string.main_shape_circle), IconShape.ROUNDED to stringResource(R.string.main_shape_rounded))) {
                FilterChip(selected = value == shape, onClick = { onChange(shape) }, label = { Text(label) })
            }
        }
    }
}

/**
 * An app card being dragged on the main screen (long press, then move): it follows the finger,
 * and passing over the middle of a neighbour swaps the two.
 */
private class AppDrag {
    var key by mutableStateOf<String?>(null)
    var offset by mutableStateOf(androidx.compose.ui.geometry.Offset.Zero)
    /** Where each app's card or icon is laid out (before the dragged one's shift), in the window. */
    val rects = mutableMapOf<String, androidx.compose.ui.geometry.Rect>()
    var viewport = androidx.compose.ui.geometry.Rect.Zero
    /** After a move, the dragged app's old place, until it is laid out at its new one. */
    private var movedFrom: androidx.compose.ui.geometry.Rect? = null

    fun start(k: String) { key = k; offset = androidx.compose.ui.geometry.Offset.Zero; movedFrom = null }

    fun end(c: ManagerController) {
        if (key == null) return
        key = null
        offset = androidx.compose.ui.geometry.Offset.Zero
        c.saveOrder()
    }

    /**
     * Rows: by the list's own layout (where each row is going, not where its move animation shows
     * it: a neighbor sliding past under the finger swapped the rows back, 2026-12-14).
     */
    fun byRow(dy: Float, list: LazyListState, c: ManagerController) {
        offset += androidx.compose.ui.geometry.Offset(0f, dy)
        val k = key ?: return
        val items = list.layoutInfo.visibleItemsInfo
        val me = items.firstOrNull { it.key == k } ?: return
        val middle = me.offset + offset.y + me.size / 2f
        val edge = me.size / 2f
        val info = list.layoutInfo
        val scroll = when {
            middle > info.viewportEndOffset - edge -> dy.coerceAtLeast(0f) + 8f
            middle < info.viewportStartOffset + edge -> dy.coerceAtMost(0f) - 8f
            else -> 0f
        }
        if (scroll != 0f) offset += androidx.compose.ui.geometry.Offset(0f, list.dispatchRawDelta(scroll))
        val target = items.firstOrNull { it.key != k && it.key is String && c.apps.any { a -> a.record.packageName == it.key } &&
            middle > it.offset && middle < it.offset + it.size } ?: return
        val from = c.apps.indexOfFirst { it.record.packageName == k }
        val to = c.apps.indexOfFirst { it.record.packageName == target.key }
        if (from < 0 || to < 0) return
        offset += androidx.compose.ui.geometry.Offset(0f, (me.offset - target.offset).toFloat())
        c.moveApp(from, to)
    }

    /** The grid: by where each icon's place is ([rects], before its move animation). */
    fun by(d: androidx.compose.ui.geometry.Offset, list: LazyListState, c: ManagerController) {
        offset += d
        val k = key ?: return
        val me = rects[k] ?: return
        if (movedFrom != null && me == movedFrom) return
        movedFrom = null
        val center = me.center + offset
        // Near the top or bottom edge the list scrolls along.
        val edge = minOf(me.height / 2f, viewport.height / 6f)
        val scroll = when {
            center.y > viewport.bottom - edge -> d.y.coerceAtLeast(0f) + 8f
            center.y < viewport.top + edge -> d.y.coerceAtMost(0f) - 8f
            else -> 0f
        }
        if (scroll != 0f) offset += androidx.compose.ui.geometry.Offset(0f, list.dispatchRawDelta(scroll))
        val keys = c.apps.map { it.record.packageName }
        val target = rects.entries.firstOrNull { (other, r) -> other != k && other in keys && r.contains(center) } ?: return
        val from = keys.indexOf(k)
        val to = keys.indexOf(target.key)
        if (from < 0 || to < 0) return
        // Laid out at the target's place next: keep it under the finger.
        offset += me.topLeft - target.value.topLeft
        movedFrom = me
        c.moveApp(from, to)
    }
}

/**
 * Long press, then a move past a small distance: drags the app ([onStart] first). A long press
 * without moving: [onLongPress]. While [dragAtOnce] (reordering), a move drags without the long press.
 */
private fun Modifier.appDragGesture(
    key: String, drag: AppDrag, list: LazyListState, c: ManagerController,
    haptics: androidx.compose.ui.hapticfeedback.HapticFeedback,
    grid: () -> Boolean, dragAtOnce: () -> Boolean, onStart: () -> Unit, onLongPress: () -> Unit,
): Modifier = pointerInput(key) {
    val threshold = 12.dp.toPx()
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val atOnce = dragAtOnce()
        val pointer = if (atOnce) down else awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
        if (!atOnce) {
            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
            // The menu shows at once; moving on closes it and drags.
            onLongPress()
        }
        val inGrid = grid()
        fun move(d: androidx.compose.ui.geometry.Offset) = if (inGrid) drag.by(d, list, c) else drag.byRow(d.y, list, c)
        var moved = androidx.compose.ui.geometry.Offset.Zero
        var dragging = false
        while (true) {
            val event = awaitPointerEvent()
            val change = event.changes.firstOrNull { it.id == pointer.id } ?: break
            if (!change.pressed) { if (dragging || !atOnce) change.consume(); break }
            val d = change.position - change.previousPosition
            moved += d
            if (!dragging && moved.getDistance() > threshold) {
                dragging = true
                if (atOnce) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                onStart()
                drag.start(key)
                move(moved)
            } else if (dragging) {
                move(d)
            }
            if (dragging || !atOnce) change.consume()
        }
        if (dragging) drag.end(c)
    }
}

/**
 * Slides to a new place in its parent instead of jumping (the grid's icons as one is dragged
 * among them). Placed inside the modifiers that report where the icon's place is.
 */
private fun Modifier.slideToPlace(): Modifier = composed {
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var target by remember { mutableStateOf<androidx.compose.ui.unit.IntOffset?>(null) }
    val anim = remember { mutableStateOf<androidx.compose.animation.core.Animatable<androidx.compose.ui.unit.IntOffset, androidx.compose.animation.core.AnimationVector2D>?>(null) }
    this
        .onPlaced { target = it.positionInParent().let { p -> androidx.compose.ui.unit.IntOffset(p.x.toInt(), p.y.toInt()) } }
        .absoluteOffset {
            val t = target ?: return@absoluteOffset androidx.compose.ui.unit.IntOffset.Zero
            val a = anim.value ?: androidx.compose.animation.core.Animatable(t, androidx.compose.ui.unit.IntOffset.VectorConverter).also { anim.value = it }
            if (a.targetValue != t) scope.launch { a.animateTo(t, androidx.compose.animation.core.spring(stiffness = androidx.compose.animation.core.Spring.StiffnessMediumLow)) }
            a.value - t
        }
}

/** The apps as a grid of icons, all in one layout so a dragged icon keeps its gesture as it moves. */
@Composable
private fun AppGrid(c: ManagerController, drag: AppDrag, firstApp: androidx.compose.ui.focus.FocusRequester, gesture: Modifier.(String, (Boolean) -> Unit) -> Modifier) {
    val columns = 4
    androidx.compose.ui.layout.Layout(content = {
        for (row in c.apps) {
            val key = row.record.packageName
            androidx.compose.runtime.key(key) {
                val dragging = drag.key == key
                DisposableEffect(key) { onDispose { drag.rects.remove(key) } }
                AppTile(
                    c, row,
                    Modifier
                        .then(if (row === c.apps.firstOrNull()) Modifier.focusRequester(firstApp) else Modifier)
                        .zIndex(if (dragging) 1f else 0f)
                        .onGloballyPositioned { drag.rects[key] = it.boundsInRoot() }
                        .graphicsLayer { if (dragging) { translationX = drag.offset.x; translationY = drag.offset.y; scaleX = 1.1f; scaleY = 1.1f } }
                        .let { if (dragging) it else it.slideToPlace() },
                    gesture = { setMenu -> gesture(key, setMenu) },
                )
            }
        }
    }) { measurables, constraints ->
        val w = constraints.maxWidth / columns
        val placeables = measurables.map { it.measure(androidx.compose.ui.unit.Constraints.fixedWidth(w)) }
        val lines = placeables.chunked(columns)
        val heights = lines.map { line -> line.maxOf { it.height } }
        layout(constraints.maxWidth, heights.sum()) {
            var y = 0
            lines.forEachIndexed { i, line ->
                line.forEachIndexed { j, p -> p.placeRelative(j * w, y) }
                y += heights[i]
            }
        }
    }
}
