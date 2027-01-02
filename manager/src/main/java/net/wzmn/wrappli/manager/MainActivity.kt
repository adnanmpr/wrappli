@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package net.wzmn.wrappli.manager

import androidx.compose.animation.togetherWith
import androidx.compose.ui.layout.boundsInWindow
import kotlinx.coroutines.flow.drop
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.selection.toggleable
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
import androidx.compose.foundation.border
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Checkbox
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
import kotlinx.coroutines.delay
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableIntStateOf
import kotlinx.coroutines.withContext
import android.graphics.Bitmap
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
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
        private const val KEY_OPEN = "intentOpen"
    }

    private lateinit var controller: ManagerController

    /** Notices apps installed or removed outside the manager while it is on screen. */
    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = controller.refresh()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        LanguageSetting.direct(this)
        enableEdgeToEdge()
        ThemeSetting.load(applicationContext)
        controller = ManagerController.forMainScreen(applicationContext)
        runCatching { AdBlock.clearIdleSwitches(applicationContext) }
        runCatching { SelfUpdate.schedule(applicationContext); SelfUpdate.load(applicationContext) }
        // Made again (a new language, chosen in these very settings): stay in them.
        controller.showSettings = savedInstanceState?.getBoolean(KEY_SETTINGS) == true
        // Made again: what was shared is taken again only if it was still open, not after it was dealt with.
        if (savedInstanceState == null || (savedInstanceState.getBoolean(KEY_OPEN) && !intentOpen())) handleShare(intent)
        // Android's opening screen stays until the list of apps is read (a fraction of a second), so the home screen
        // never shows the empty screen first. At most 1.5 s, should reading stall.
        val since = android.os.SystemClock.uptimeMillis()
        window.decorView.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (!controller.loaded && android.os.SystemClock.uptimeMillis() - since < 1500) return false
                window.decorView.viewTreeObserver.removeOnPreDrawListener(this)
                return true
            }
        })
        // Android's opening screen leaves softly: its icon shrinks and both fade, as the list comes in under it.
        SplashHandoff.landed = false
        SplashHandoff.shown = false
        // With no apps, the icon flies to the empty screen's picture and becomes it (the picture then turns over).
        if (Build.VERSION.SDK_INT >= 31) splashScreen.setOnExitAnimationListener { v ->
            val icon = v.iconView
            val target = SplashHandoff.picture
            if (!Motion.on()) { SplashHandoff.landed = true; v.remove(); return@setOnExitAnimationListener }
            if (icon != null && target != null) {
                val at = IntArray(2).also { icon.getLocationInWindow(it) }
                // The icon view is the size of the shape it shows (measured on a Pixel: it grew when taken as 3/2 of it).
                val k = target.width / icon.width
                icon.animate()
                    .translationX(target.center.x - (at[0] + icon.width / 2f)).translationY(target.center.y - (at[1] + icon.height / 2f))
                    .scaleX(k).scaleY(k).setDuration(420).setInterpolator(android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f))
                    .withEndAction {
                        SplashHandoff.landed = true
                        v.animate().alpha(0f).setDuration(120).withEndAction { v.remove() }.start()
                    }.start()
                // The opening screen's background goes first, so the page shows around the flying icon.
                v.background?.let { bg -> android.animation.ObjectAnimator.ofInt(bg, "alpha", 255, 0).setDuration(300).start() }
            } else {
                SplashHandoff.landed = true
                icon?.animate()?.scaleX(0.6f)?.scaleY(0.6f)?.alpha(0f)?.setDuration(220)?.start()
                v.animate().alpha(0f).setStartDelay(60).setDuration(260).withEndAction { v.remove() }.start()
            }
        } else SplashHandoff.landed = true
        setContent {
            val context = LocalContext.current
            val dark = ThemeSetting.isDark()
            WrappliTheme(colorScheme = appColors(context, dark)) {
                Surface(Modifier.fillMaxSize()) {
                    InstallPermissionDialog(controller)
                    val draft = controller.draft
                    val edit = controller.edit
                    // Which screen, with what it shows: a screen on its way out keeps the state it had (its draft, its app).
                    val screen: Any = when {
                        controller.showNotifications -> Screen.NOTIFICATIONS
                        controller.showUpdates -> Screen.UPDATES
                        controller.showExtensions -> Screen.EXTENSIONS
                        controller.showOtherApps -> Screen.OTHER_APPS
                        // Over the defaults too: their Block ads row opens it (it did nothing there).
                        controller.showAdBlock || AdBlockNav.open -> Screen.AD_BLOCK
                        controller.showDefaults -> Screen.DEFAULTS
                        controller.showSettings && draft == null && edit == null -> Screen.SETTINGS
                        controller.creating != null -> controller.creating!!
                        draft != null -> draft
                        controller.showAdd -> Screen.ADD
                        edit != null -> edit
                        else -> Screen.HOME
                    }
                    val motion = remember { Motion.on() }
                    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
                    androidx.compose.animation.AnimatedContent(
                        screen,
                        contentKey = { screenKind(it) },
                        transitionSpec = {
                            val from = screenKind(initialState); val to = screenKind(targetState)
                            when {
                                !motion -> androidx.compose.animation.EnterTransition.None togetherWith androidx.compose.animation.ExitTransition.None
                                // The empty screen's field has already risen to the new-app screen's: only a quick cross-fade.
                                to == Screen.ADD && from == Screen.HOME ->
                                    androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(120)) togetherWith androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(120))
                                else -> {
                                    // Material's shared axis: deeper screens come in from the end side, going back reverses it.
                                    val forward = screenDepth(to) >= screenDepth(from)
                                    val sign = (if (forward) 1 else -1) * (if (rtl) -1 else 1)
                                    val slide = 30
                                    (androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(210, delayMillis = 60)) +
                                        androidx.compose.animation.slideInHorizontally(androidx.compose.animation.core.tween(300)) { w -> sign * slide * w / 360 }) togetherWith
                                        (androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(90)) +
                                            androidx.compose.animation.slideOutHorizontally(androidx.compose.animation.core.tween(300)) { w -> -sign * slide * w / 360 })
                                }
                            }
                        },
                        label = "screens",
                    ) { s ->
                        when (s) {
                            Screen.NOTIFICATIONS -> NotificationsScreen(controller) { controller.showNotifications = false }
                            Screen.UPDATES -> SelfUpdateScreen { controller.showUpdates = false }
                            Screen.EXTENSIONS -> ExtensionsPage(controller.extensions, null, controller.apps.map { it.record }, { controller.takesLive(it, "extensions") }, null) { controller.showExtensions = false; controller.extensions.home() }
                            Screen.OTHER_APPS -> OtherAppLinksScreen { controller.showOtherApps = false }
                            Screen.DEFAULTS -> DefaultsScreen(controller) { controller.showDefaults = false; controller.defaultsPage = SettingsPage.MAIN }
                            Screen.AD_BLOCK -> AdBlockScreen { controller.showAdBlock = false; AdBlockNav.open = false }
                            Screen.SETTINGS -> WrappliSettingsScreen(controller) { controller.showSettings = false }
                            is Creating -> CreatingScreen(controller, s)
                            is Draft -> {
                                BackHandler { controller.cancelDraft() }
                                DraftScreen(controller, s)
                            }
                            Screen.ADD -> AddAppScreen(controller) { controller.showAdd = false }
                            is EditState -> {
                                val leave = {
                                    val fromApp = controller.returnTo != null
                                    controller.cancelEdit()
                                    // Opened from the app's menu: back to the app.
                                    if (fromApp) moveTaskToBack(true)
                                }
                                BackHandler(onBack = leave)
                                EditScreen(controller, s, leave)
                            }
                            else -> HomeScreen(controller)
                        }
                    }
                    controller.sharedLink?.let { SharedLinkDialog(controller, it) }
                    if (screen == Screen.HOME && controller.loaded && !controller.busy && !intentOpen() && SelfUpdate.shouldAsk(context, controller.apps.isNotEmpty())) UpdateQuestion()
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
        outState.putBoolean(KEY_OPEN, intentOpen())
    }

    /** Something that an intent opens ([handleShare]) is on the screen. */
    private fun intentOpen() = controller.run {
        draft != null || edit != null || sharedLink != null || showNotifications || showUpdates || showExtensions ||
            userScripts.offer != null || extensions.offer != null
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShare(intent)
    }

    private fun isHtml(intent: Intent): Boolean {
        if (intent.action != Intent.ACTION_VIEW && intent.action != Intent.ACTION_SEND) return false
        val type = (intent.type ?: intent.data?.let(contentResolver::getType)).orEmpty()
        return type.startsWith("text/html") || type.startsWith("application/xhtml")
    }

    private fun handleShare(intent: Intent?) {
        if (intent?.action == ACTION_NOTIFICATIONS) { controller.showNotifications = true; return }
        if (intent?.action == ACTION_UPDATES) { controller.showUpdates = true; return }
        if (intent?.action == Intent.ACTION_VIEW && (intent.data?.scheme == ShareLink.SCHEME || intent.data?.scheme == "https")) { controller.startFromLink(intent.dataString.orEmpty()); return }
        if (intent?.action == ACTION_MANAGE) {
            intent.getStringExtra(EXTRA_PACKAGE)?.let { controller.startEditFromApp(it, intent.getStringExtra(EXTRA_URL)) }
            return
        }
        // An HTML file opened or shared with Wrappli: an app made from it.
        if (intent != null && isHtml(intent)) {
            @Suppress("DEPRECATION") // the typed form is Android 13+
            val file = if (intent.action == Intent.ACTION_SEND) intent.getParcelableExtra<android.net.Uri>(Intent.EXTRA_STREAM) else intent.data
            file?.let(controller::startFromFile)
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

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        controller.windowFocus(hasFocus)
    }

    override fun onResume() {
        super.onResume()
        controller.refresh()
        controller.installPermissionBack()
        // An app removed or updated meanwhile may change whether the standard push names are needed.
        runCatching { LegacyPushNames.update(this) }
        // The listener is on but its service is gone (Wrappli was stopped, or Android did not start it again after
        // an update): the home card said "Not listening" and nothing came until the switch was turned again.
        runCatching { PushListenerService.start(this) }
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
    val snacks = remember { androidx.compose.material3.SnackbarHostState() }
    HomeNotes(c, snacks)
    Box(Modifier.fillMaxSize()) {
        val pushApps = livePushApps(c)
        val newVersion = SelfUpdate.state.collectAsState().value.available
        // Items above the apps in the list, as below: to scroll to an app by its place.
        val before = 1 + (if (newVersion != null) 1 else 0) + (if (c.missing.isNotEmpty()) 1 else 0) + (if (c.outdated.isNotEmpty()) 1 else 0) +
            (if (pushApps > 0) 1 else 0) + (if (c.pending.isNotEmpty()) 1 + c.pending.size else 0) + 1
        ScrollToApp(c, list, drag, before, grid && !arranging)
        // The entrance: once the list is read, its parts come in one after another, rising a little as they fade in.
        val enter = remember { androidx.compose.animation.core.Animatable(if (c.entered || !Motion.on()) 1f else 0f) }
        LaunchedEffect(c.loaded) {
            if (c.loaded && !c.entered) { c.entered = true; enter.animateTo(1f, androidx.compose.animation.core.tween(ENTER_MS, easing = androidx.compose.animation.core.LinearEasing)) }
        }
        val rise = with(androidx.compose.ui.platform.LocalDensity.current) { 24.dp.toPx() }
        // Read here, in the composition: read only inside the layers, the list stayed invisible (the layers inside the
        // Crossfade were not drawn again as it moved). The home screen is composed again each frame for 0.7 s, once.
        val progress = enter.value
        val entering: Modifier.(Int) -> Modifier = { i ->
            if (progress >= 1f) this else {
                val t = ((progress * ENTER_MS - minOf(i, 10) * ENTER_STEP_MS) / ENTER_ITEM_MS).coerceIn(0f, 1f)
                val e = androidx.compose.animation.core.FastOutSlowInEasing.transform(t)
                graphicsLayer(alpha = e, translationY = (1 - e) * rise)
            }
        }
        // Before the list is read nothing is drawn (Android's opening screen stays); with no apps, the empty screen.
        // From the empty screen to the first app (and back): one fades into the other.
        if (c.loaded) androidx.compose.animation.Crossfade(showInput, label = "home") { empty -> if (empty) EmptyHome(c, newVersion) else LazyColumn(
            Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 16.dp).onGloballyPositioned { drag.viewport = it.boundsInRoot() },
            state = list,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 16.dp).entering(0)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.main_app_name), style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
                        IconButton(onClick = { c.showSettings = true }) { Icon(UiIcons.Settings, contentDescription = stringResource(R.string.main_settings)) }
                    }
                    // What happened shows in a short note at the bottom ([HomeNotes]); only a question from Android stays here.
                    ConfirmInstallButton(c)
                }
            }

            newVersion?.let { r ->
                item(key = "newVersion") {
                    ActionCard(stringResource(R.string.upd_available, SelfUpdate.ltr(r.version)), stringResource(R.string.main_whats_new), enabled = true, onClick = { c.showUpdates = true })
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
                    item(key = "grid") { AppGrid(c, drag, firstApp, gesture) { i -> entering(i + 2) } }
                } else items(c.apps, key = { it.record.packageName }) { row ->
                    val key = row.record.packageName
                    val dragging = drag.key == key
                    DisposableEffect(key) { onDispose { drag.rects.remove(key) } }
                    AppCard(
                        c, row, arranging,
                        Modifier
                            .entering(c.apps.indexOf(row) + 2)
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
        } }
        if (c.loaded && !showInput && !arranging) {
            ExtendedFloatingActionButton(
                onClick = { c.showAdd = true },
                modifier = Modifier.align(Alignment.BottomEnd).safeDrawingPadding().padding(16.dp).entering(3),
            ) { Icon(UiIcons.Add, contentDescription = null); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.main_add_app)) }
        }
        // Above the add button, as Material places them.
        androidx.compose.material3.SnackbarHost(
            snacks, Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(bottom = if (showInput) 8.dp else 80.dp),
        )
    }
}

/**
 * What just happened, as a short note at the bottom that goes away by itself (Material's snackbar), never a line that
 * stays at the top: an app installed or made (with Open), removed, "Update all" done, a refusal without an icon to show it.
 */
@Composable
private fun HomeNotes(c: ManagerController, snacks: androidx.compose.material3.SnackbarHostState) {
    // A line set while the home screen is shown becomes a note; what was there before (another screen's) is not repeated.
    LaunchedEffect(Unit) {
        androidx.compose.runtime.snapshotFlow { c.message to c.messageOnIcon }.drop(1).collect { (m, onIcon) ->
            if (m.isNotEmpty() && !onIcon) { c.snack = ManagerController.Snack(m); c.message = "" }
        }
    }
    val open = stringResource(R.string.add_open)
    val s = c.snack
    LaunchedEffect(s) {
        if (s == null) return@LaunchedEffect
        // Set while another screen was open: too late to mean anything now.
        if (android.os.SystemClock.uptimeMillis() - s.at > 6000) { c.snack = null; return@LaunchedEffect }
        snacks.currentSnackbarData?.dismiss()
        val r = snacks.showSnackbar(s.text, actionLabel = s.openPkg?.let { open }, duration = androidx.compose.material3.SnackbarDuration.Short)
        if (r == androidx.compose.material3.SnackbarResult.ActionPerformed) s.openPkg?.let { c.open(it) }
        if (c.snack === s) c.snack = null
    }
}

/** Brings an app just installed or made into view, if it is not already. */
@Composable
private fun ScrollToApp(c: ManagerController, list: androidx.compose.foundation.lazy.LazyListState, drag: AppDrag, before: Int, grid: Boolean) {
    val pkg = c.scrollTo
    val density = androidx.compose.ui.platform.LocalDensity.current
    LaunchedEffect(pkg, c.apps) {
        if (pkg == null) return@LaunchedEffect
        val i = c.apps.indexOfFirst { it.record.packageName == pkg }
        if (i < 0) return@LaunchedEffect // not in the list yet: the next refresh brings it
        val margin = with(density) { 96.dp.toPx() }
        fun seen(): Boolean {
            val r = drag.rects[pkg] ?: return false
            return r.top >= drag.viewport.top && r.bottom <= drag.viewport.bottom - margin
        }
        androidx.compose.runtime.withFrameNanos { }
        if (!seen()) {
            if (!grid) list.animateScrollToItem(before + i, -(list.layoutInfo.viewportSize.height / 3))
            else {
                list.animateScrollToItem(before)
                androidx.compose.runtime.withFrameNanos { }
                drag.rects[pkg]?.let { r -> if (r.bottom > drag.viewport.bottom - margin) list.animateScrollBy(r.bottom - drag.viewport.bottom + margin) }
            }
        }
        c.scrollTo = null
    }
}

private const val ENTER_MS = 700
private const val ENTER_STEP_MS = 45f
private const val ENTER_ITEM_MS = 280f

/** The manager's screens that need nothing but the controller; the others are their own state ([Draft], [EditState], [Creating]). */
internal enum class Screen { HOME, ADD, SETTINGS, NOTIFICATIONS, UPDATES, EXTENSIONS, OTHER_APPS, DEFAULTS, AD_BLOCK, DRAFT, EDIT, CREATING }

/** The kind of screen, so a draft being typed into stays one screen (no animation on each change). */
internal fun screenKind(s: Any): Screen = when (s) {
    is Screen -> s
    is Draft -> Screen.DRAFT
    is EditState -> Screen.EDIT
    is Creating -> Screen.CREATING
    else -> Screen.HOME
}

/** How deep a screen is, for the direction it slides. */
/** How deep a page of an app's settings is: its first page, a group, the icon (under App details). */
private fun settingsDepth(p: SettingsPage): Int = when (p) {
    SettingsPage.MAIN -> 0
    SettingsPage.ICON -> 2
    else -> 1
}

/**
 * Material's shared axis: a deeper screen comes in from the end side, going back reverses it; nothing when
 * animations are off ([motion]).
 */
internal fun sharedAxis(forward: Boolean, motion: Boolean, rtl: Boolean): androidx.compose.animation.ContentTransform {
    if (!motion) return androidx.compose.animation.EnterTransition.None togetherWith androidx.compose.animation.ExitTransition.None
    val sign = (if (forward) 1 else -1) * (if (rtl) -1 else 1)
    val slide = 30
    return (androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(210, delayMillis = 60)) +
        androidx.compose.animation.slideInHorizontally(androidx.compose.animation.core.tween(300)) { w -> sign * slide * w / 360 }) togetherWith
        (androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(90)) +
            androidx.compose.animation.slideOutHorizontally(androidx.compose.animation.core.tween(300)) { w -> -sign * slide * w / 360 })
}

internal fun screenDepth(s: Screen): Int = when (s) {
    Screen.HOME -> 0
    Screen.ADD, Screen.SETTINGS, Screen.EDIT -> 1
    Screen.DRAFT, Screen.CREATING -> 2
    Screen.AD_BLOCK -> 3
    else -> 2
}

/**
 * Animations, unless the phone asks for none (Settings → Accessibility → Remove animations, or the developer options'
 * animator scale set to off): then everything is simply shown in its final state.
 */
internal object Motion {
    fun on(): Boolean = android.animation.ValueAnimator.areAnimatorsEnabled()
}

/** The opening screen's icon lands on the empty screen's picture: where that is, and whether it has landed. */
internal object SplashHandoff {
    /** The picture's place in the window, once laid out (only while the empty screen shows). */
    var picture: androidx.compose.ui.geometry.Rect? = null
    /** The opening screen's icon reached the picture (or there was none to wait for): the picture may turn. */
    var landed by mutableStateOf(false)
    /** The picture has turned over and its tiles are in: the field may call for attention. */
    var shown by mutableStateOf(false)
    /** Once per run of Wrappli. */
    var pulsed = false
}

/** No apps yet: what the screen is for, and the one way to start (Material's empty state). */
@Composable
private fun EmptyHome(c: ManagerController, newVersion: SelfUpdate.Release?, modifier: Modifier = Modifier) {
    val density = androidx.compose.ui.platform.LocalDensity.current
    // Tapping the field: it rises to where the new-app screen's field is, the rest fades, and that screen takes over.
    val rise = remember { androidx.compose.animation.core.Animatable(0f) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var contentTop by remember { mutableStateOf(0f) }
    var fieldTop by remember { mutableStateOf(0f) }
    var fieldWidth by remember { mutableStateOf(1f) }
    fun open() {
        if (rise.isRunning) return
        if (!Motion.on()) { c.showAdd = true; return }
        scope.launch {
            rise.animateTo(1f, androidx.compose.animation.core.tween(320, easing = androidx.compose.animation.core.FastOutSlowInEasing))
            c.showAdd = true
        }
    }
    val fade = 1f - rise.value
    // Once the picture is in: the field grows and shrinks back once, the one thing to tap here.
    val pulse = remember { androidx.compose.animation.core.Animatable(1f) }
    LaunchedEffect(SplashHandoff.shown) {
        if (!SplashHandoff.shown || !Motion.on() || SplashHandoff.pulsed) return@LaunchedEffect
        SplashHandoff.pulsed = true
        pulse.animateTo(1.07f, androidx.compose.animation.core.tween(220, easing = androidx.compose.animation.core.FastOutSlowInEasing))
        pulse.animateTo(1f, androidx.compose.animation.core.spring(dampingRatio = 0.35f, stiffness = 300f))
    }
    Column(modifier.fillMaxSize().safeDrawingPadding().onGloballyPositioned { contentTop = it.boundsInRoot().top }.padding(horizontal = 24.dp)) {
        Row(Modifier.padding(top = 16.dp).graphicsLayer { alpha = fade }, verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.main_app_name), style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
            IconButton(onClick = { c.showSettings = true }) { Icon(UiIcons.Settings, contentDescription = stringResource(R.string.main_settings)) }
        }
        newVersion?.let { r ->
            Spacer(Modifier.height(12.dp))
            Box(Modifier.graphicsLayer { alpha = fade }) {
                ActionCard(stringResource(R.string.upd_available, SelfUpdate.ltr(r.version)), stringResource(R.string.main_whats_new), enabled = true, onClick = { c.showUpdates = true })
            }
        }
        ConfirmInstallButton(c)
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(Modifier.graphicsLayer { alpha = fade; scaleX = 1f - rise.value * 0.15f; scaleY = 1f - rise.value * 0.15f }) { EmptyPicture() }
            Spacer(Modifier.height(24.dp))
            Column(Modifier.graphicsLayer { alpha = fade; translationY = rise.value * -with(density) { 24.dp.toPx() } }, horizontalAlignment = Alignment.CenterHorizontally) {
                Text(stringResource(R.string.main_no_apps), style = MaterialTheme.typography.titleLarge, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(R.string.main_home_intro), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            }
            Spacer(Modifier.height(24.dp))
            // Looks like the search field it opens, and goes up to where that one is (below its 64 dp bar, 16 dp from the sides).
            Row(
                Modifier.fillMaxWidth()
                    .onGloballyPositioned { if (!rise.isRunning) { fieldTop = it.boundsInRoot().top; fieldWidth = it.size.width.toFloat() } }
                    .graphicsLayer {
                        val target = contentTop + 64.dp.toPx()
                        translationY = (target - fieldTop) * rise.value
                        val wider = 1f + (2 * (24 - 16)).dp.toPx() / fieldWidth
                        scaleX = (1f + (wider - 1f) * rise.value) * pulse.value
                        scaleY = pulse.value
                    }
                    .clip(RoundedCornerShape(28.dp)).background(MaterialTheme.colorScheme.surfaceVariant)
                    .clickable { open() }.padding(horizontal = 16.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(UiIcons.Search, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(stringResource(R.string.add_field), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(48.dp))
        }
    }
}

/**
 * The empty screen's picture. It starts as Wrappli's own icon, where the opening screen's icon lands, then turns over like
 * a card to show three app tiles on a circle (the middle one in the theme's color), which pop in one by one.
 */
@Composable
private fun EmptyPicture() {
    val ctx = LocalContext.current
    val motion = remember { Motion.on() }
    val size = 128.dp
    val px = with(androidx.compose.ui.platform.LocalDensity.current) { size.roundToPx() }
    // Android's own drawing of the icon, in the launcher's shape: the same the opening screen shows.
    val icon = remember(px) {
        runCatching {
            val d = ctx.packageManager.getApplicationIcon(ctx.packageName)
            val b = android.graphics.Bitmap.createBitmap(px, px, android.graphics.Bitmap.Config.ARGB_8888)
            // An adaptive icon draws itself already cut to the phone's icon shape, filling its bounds.
            d.setBounds(0, 0, px, px); d.draw(android.graphics.Canvas(b)); b
        }.getOrNull()
    }
    val turn = remember { androidx.compose.animation.core.Animatable(if (motion && icon != null) 0f else 180f) }
    val pop = List(3) { remember { androidx.compose.animation.core.Animatable(if (motion) 0f else 1f) } }
    LaunchedEffect(Unit) {
        if (!motion || icon == null) return@LaunchedEffect
        // Waits for the opening screen's icon to land here (at most a second: none comes when Wrappli was already open).
        val until = android.os.SystemClock.uptimeMillis() + 1000
        while (!SplashHandoff.landed && android.os.SystemClock.uptimeMillis() < until) androidx.compose.runtime.withFrameNanos { }
        delay(150)
        turn.animateTo(180f, androidx.compose.animation.core.tween(650, easing = androidx.compose.animation.core.FastOutSlowInEasing))
        pop.forEachIndexed { i, a ->
            launch { delay(i * 110L); a.animateTo(1f, androidx.compose.animation.core.spring(dampingRatio = 0.5f, stiffness = 400f)) }
        }
        delay(2 * 110L + 350)
        SplashHandoff.shown = true
    }
    DisposableEffect(Unit) { onDispose { SplashHandoff.picture = null } }
    Box(
        Modifier.size(size)
            .onGloballyPositioned { SplashHandoff.picture = it.boundsInWindow() }
            .graphicsLayer { rotationY = turn.value; cameraDistance = 12f * density },
        contentAlignment = Alignment.Center,
    ) {
        if (turn.value < 90f && icon != null) {
            androidx.compose.foundation.Image(icon.asImageBitmap(), contentDescription = null, modifier = Modifier.fillMaxSize())
        } else {
            // The back of the card: drawn mirrored, so turned over it reads the right way.
            Box(Modifier.fillMaxSize().graphicsLayer { rotationY = 180f }.clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (i in 0..2) Box(
                        Modifier.size(30.dp).graphicsLayer { scaleX = pop[i].value; scaleY = pop[i].value }.clip(RoundedCornerShape(9.dp))
                            .background(if (i == 1) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.3f)),
                    )
                }
            }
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
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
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
    // Building, installing, a refused install: the app's icon shows it ([StateIcon]).
    if (c.message.isNotEmpty() && !c.messageOnIcon) Text(c.message, style = MaterialTheme.typography.bodyMedium)
    ConfirmInstallButton(c)
}

/** Android waits for the user to confirm an install (its window was closed): the way back to it. */
@Composable
internal fun ConfirmInstallButton(c: ManagerController) {
    if (c.awaitingConfirmation) {
        OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = { c.showConfirmation() }) { Text(stringResource(R.string.main_confirm_install)) }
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
    var failed by remember { mutableStateOf(false) }
    if (failed) FailureDialog(c, row) { failed = false }
    val view = androidx.compose.ui.platform.LocalView.current
    val from = remember { arrayOfNulls<androidx.compose.ui.geometry.Rect>(1) }
    Card(
        modifier.fillMaxWidth().clip(CardDefaults.shape)
            .then(if (tv && !arranging) Modifier.focusRequester(card).focusProperties { end = more } else Modifier)
            .onGloballyPositioned { from[0] = it.boundsInRoot() }
            .holdOk { menu = true }
            .clickable(enabled = !arranging && (row.installed || !c.locked(r.packageName) || c.iconState(r.packageName) != ManagerController.IconState.NONE)) {
                if (!iconTap(c, r.packageName) { failed = true }) { if (row.installed) c.open(r.packageName, view, from[0]) else c.reinstall(r) }
            }
            .gesture { menu = it },
    ) {
        Row(
            Modifier.padding(start = 12.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box {
                StateIcon(c, r.packageName, 48) { AppIcon(row.icon) }
                if (c.isUnopened(r.packageName) && c.iconState(r.packageName) == ManagerController.IconState.NONE) NewDot(Modifier.align(Alignment.TopEnd))
            }
            Column(Modifier.weight(1f)) {
                Text(r.label, style = MaterialTheme.typography.titleMedium)
                if (row.installed) {
                    Text(r.localFile ?: android.net.Uri.parse(r.startUrl).host.orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                        // A copy of an app made from a file would have no file: not offered.
                        if (r.localFile == null) DropdownMenuItem(text = { Text(stringResource(R.string.main_make_copy)) }, leadingIcon = { Icon(UiIcons.Copy, null) },
                            enabled = !c.locked(r.packageName), onClick = { close(); c.startCopy(r) })
                        // A TV has nothing to send it with.
                        if (!tv && r.localFile == null) DropdownMenuItem(text = { Text(stringResource(R.string.share_menu)) }, leadingIcon = { Icon(UiIcons.Share, null) },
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
    var failed by remember { mutableStateOf(false) }
    if (failed) FailureDialog(c, row) { failed = false }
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
                .clickable(enabled = row.installed || !c.locked(r.packageName) || c.iconState(r.packageName) != ManagerController.IconState.NONE) {
                    if (!iconTap(c, r.packageName) { failed = true }) { if (row.installed) c.open(r.packageName, view, from[0]) else c.reinstall(r) }
                }
                .gesture { menu = it }
                .padding(vertical = 8.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box {
                Box(Modifier.graphicsLayer { alpha = if (row.installed) 1f else 0.4f }) { StateIcon(c, r.packageName, 56) { AppIcon(row.icon, size = 56) } }
                // An update waits, as the dot on ⋮ in the rows.
                if (c.iconState(r.packageName) != ManagerController.IconState.NONE) Unit
                else if (outdated) Box(Modifier.align(Alignment.TopEnd).size(10.dp).clip(CircleShape).background(MaterialTheme.colorScheme.error))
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
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
    // Kept out here: a group's page replaces the form, and back on it "More settings" stays open (it closed, issue #9).
    var more by rememberSaveable { mutableStateOf(false) }
    val formScroll = rememberScrollState()
    draftPage?.let { p ->
        SettingsFrame(p.title, onBack = { draftPage = null }, note = stringResource(R.string.main_draft_note)) {
            SettingsGroup(p, d, Gate.ALL, forNewApp = true, host = android.net.Uri.parse(d.startUrl).host, changed = {})
        }
        return
    }
    if (iconScreen) {
        IconScreen(d.preview, d.themed, d.iconWallpaper, { d.iconWallpaper = it }, d.minimal, d.iconPng, { c.updateDraftPreview(d) }, onBack = { iconScreen = false }) {
            LaunchedEffect(Unit) { c.loadSiteIcons(d.siteIcons, d.startUrl, null) }
            SiteIconRow(d.siteIcons, d.iconPng, badges(c, d.iconWallpaper, d.minimal.look)) { c.pickSiteIcon(d, it) }
            IconSearchPart(d.label, d.startUrl, d.iconPng, badges(c, d.iconWallpaper, d.minimal.look)) { c.pickFoundIcon(d, it) }
            // As in an app's icon screen: a small icon is blurred on large screens; the site may have a sharper one.
            if (d.iconIsSmall || d.searchingIcon) OutlinedButton(onClick = { c.findLargerIcon(d) }, enabled = !d.searchingIcon, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text(stringResource(if (d.searchingIcon) R.string.main_larger_icon_searching else R.string.main_larger_icon))
            }
            d.iconNote?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.align(Alignment.CenterHorizontally)) }
            val siteColors = listOfNotNull(d.siteTheme, d.backgroundColor)
            val logo = remember(d.iconPng) { d.iconPng?.let(Icons::logoColors).orEmpty() }
            val ruleBg = remember(d.iconPng, d.iconMaskable) { d.iconPng?.takeIf { !d.iconMaskable }?.let { runCatching { IconRules.background(it) }.getOrNull() } }
            if (!d.iconWallpaper) ColorField(stringResource(R.string.main_icon_background), d.iconBgHex.ifEmpty { CssColor.toHex(ruleBg ?: d.backgroundColor ?: Icons.DEFAULT_BACKGROUND) },
                { d.iconBgHex = it; c.updateDraftPreview(d) }, siteColors, logoColors = logo,
                icon = iconOnColor(d.iconPng, d.iconMaskable, d.iconShape, d.iconScale, d.backgroundColor, d.iconCutout, CssColor.parse(d.iconTintHex), d.iconTintMode))
            IconSizeSlider(d.iconScale, { d.iconScale = it }) { c.updateDraftPreview(d) }
            IconShapeChoice(d.iconShape) { d.iconShape = it; c.updateDraftPreview(d) }
            IconCutoutChoice(d.iconCutout, d.iconBgHex.isNotEmpty()) { d.iconCutout = it; c.updateDraftPreview(d) }
            val imageColors by produceState(emptyList<Int>(), d.iconPng, d.iconCutout, d.iconBgHex.isNotEmpty()) {
                value = d.iconPng?.let { png -> withContext(Dispatchers.Default) { Icons.imageColors(png, d.iconCutout, d.iconBgHex.isNotEmpty()) } }.orEmpty()
            }
            if (!d.iconWallpaper) IconTintField(d.iconTintHex, d.iconTintMode, logo, imageColors, { t, m -> iconOnColor(d.iconPng, d.iconMaskable, d.iconShape, d.iconScale, CssColor.parse(d.iconBgHex) ?: d.backgroundColor, d.iconCutout, t, m, own = CssColor.parse(d.iconBgHex) == null) }, { d.iconTintMode = it; c.updateDraftPreview(d) }) { d.iconTintHex = it; c.updateDraftPreview(d) }
        }
        return
    }
    // The reading, then the site's icon turning up, before the form.
    if (d.fetching || !d.revealed) { ReadingScreen(c, d); return }
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        TopBar(stringResource(R.string.main_new_app), onBack = { c.cancelDraft() })
        Column(
            Modifier.weight(1f).verticalScroll(formScroll).padding(horizontal = 16.dp),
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
            IconAndName(d.shownIcon, d.label, { d.label = it }, onIconClick = { iconScreen = true })
            // An app made from a file has no address to edit: its file instead.
            if (d.htmlBytes != null) NavRow(stringResource(R.string.file_title), d.htmlName.orEmpty()) {}
            else OutlinedTextField(
                value = d.startUrl, onValueChange = { d.startUrl = it }, label = { Text(stringResource(R.string.main_address)) },
                singleLine = true, modifier = Modifier.fillMaxWidth().remoteLeavesField(),
                keyboardOptions = remoteKeyboard(KeyboardOptions(keyboardType = KeyboardType.Uri)),
            )
            SectionLabel(stringResource(R.string.main_appearance))
            val siteColors = listOfNotNull(d.siteTheme, d.backgroundColor)
            val logo = remember(d.iconPng) { d.iconPng?.let(Icons::logoColors).orEmpty() }
            // Without its own color the app shows the background color there; show what the user sees.
            ColorField(stringResource(R.string.main_app_color), d.themeHex.ifEmpty { d.backgroundColor?.let(CssColor::toHex).orEmpty() }, { d.themeHex = it }, siteColors, logoColors = logo)
            IconRow(d.shownIcon) { iconScreen = true }
            if (d.siteFiles.isNotEmpty()) FileKindsRow(d.siteFiles, d.openFiles) { d.openFiles = it }
            // Everything else, folded away so a new app is not a wall of settings: the same groups
            // as the app's settings, as starting values.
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
                for (p in listOf(SettingsPage.BEHAVIOR, SettingsPage.SCREEN, SettingsPage.LOOK, SettingsPage.MEDIA, SettingsPage.NOTIFICATIONS, SettingsPage.PRIVACY, SettingsPage.PASSWORDS, SettingsPage.OPEN_LINKS, SettingsPage.ADVANCED)) {
                    NavRow(p.title, summary(p, d)) { draftPage = p }
                }
            }
            if (d.scriptAddresses.isNotEmpty()) {
                ShareCheck(d.addScripts, stringResource(R.string.share_add_scripts), stringResource(R.string.share_add_scripts_desc), d.scriptAddresses) { c.setSharedScripts(d, it) }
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
internal enum class SettingsPage(@StringRes val titleRes: Int) {
    MAIN(R.string.main_settings), DETAILS(R.string.main_page_details), BEHAVIOR(R.string.main_page_behavior), SCREEN(R.string.page_screen), LOOK(R.string.main_appearance),
    MEDIA(R.string.main_page_media), NOTIFICATIONS(R.string.main_notifications), PRIVACY(R.string.main_page_privacy), ADVANCED(R.string.main_page_advanced), ICON(R.string.main_icon), OPEN_LINKS(R.string.main_page_link_handling),
    USER_SCRIPTS(R.string.us_title), EXTENSIONS(R.string.ext_title), PASSWORDS(R.string.secrets_title), OPEN_FILES(R.string.files_title),
    ;

    val title: String @Composable get() = stringResource(titleRes)
}

/** A setting found by the search on an app's settings: its name, the line under it, and its page. */
private class Findable(@StringRes val name: Int, @StringRes val more: Int?, val page: SettingsPage)

/** Every setting the search finds, in the order of the pages. Add new settings here too. */
private val FINDABLE = listOf(
    Findable(R.string.main_address, null, SettingsPage.DETAILS),
    Findable(R.string.main_icon, null, SettingsPage.DETAILS),
    Findable(R.string.main_icon_background, null, SettingsPage.ICON),
    Findable(R.string.main_icon_size, null, SettingsPage.ICON),
    Findable(R.string.main_icon_shape, null, SettingsPage.ICON),
    Findable(R.string.main_pull_gesture, R.string.main_what_pulling_does, SettingsPage.BEHAVIOR),
    Findable(R.string.reader_always, R.string.reader_always_desc, SettingsPage.BEHAVIOR),
    Findable(R.string.reader_links, R.string.reader_links_desc, SettingsPage.BEHAVIOR),
    Findable(R.string.ask_download, R.string.ask_download_desc, SettingsPage.BEHAVIOR),
    Findable(R.string.refresh_auto, R.string.refresh_auto_short, SettingsPage.BEHAVIOR),
    Findable(R.string.refresh_away, R.string.refresh_away_detail, SettingsPage.BEHAVIOR),
    Findable(R.string.refresh_saver, R.string.refresh_saver_desc, SettingsPage.BEHAVIOR),
    Findable(R.string.screen_menu, R.string.menu_hidden_pull, SettingsPage.SCREEN),
    Findable(R.string.screen_menu, R.string.menu_hidden_tap, SettingsPage.SCREEN),
    Findable(R.string.main_screen_header, R.string.main_screen_button, SettingsPage.SCREEN),
    Findable(R.string.bars_title, R.string.bars_none_detail, SettingsPage.SCREEN),
    Findable(R.string.main_camera_space, null, SettingsPage.SCREEN),
    Findable(R.string.main_show_address, R.string.address_under, SettingsPage.SCREEN),
    Findable(R.string.orientation_title, R.string.orientation_system_desc, SettingsPage.SCREEN),
    Findable(R.string.main_app_color, null, SettingsPage.LOOK),
    Findable(R.string.main_theme, null, SettingsPage.LOOK),
    Findable(R.string.lang_title, null, SettingsPage.LOOK),
    Findable(R.string.main_darken_sites, R.string.main_darken_sites_desc, SettingsPage.LOOK),
    Findable(R.string.main_text_size, null, SettingsPage.LOOK),
    Findable(R.string.main_force_zoom, R.string.main_force_zoom_desc, SettingsPage.LOOK),
    Findable(R.string.main_bg_play, R.string.main_bg_play_desc, SettingsPage.MEDIA),
    Findable(R.string.main_floating_video, R.string.main_floating_video_desc, SettingsPage.MEDIA),
    Findable(R.string.video_turn, R.string.video_turn_video_desc, SettingsPage.MEDIA),
    Findable(R.string.main_notifications, null, SettingsPage.NOTIFICATIONS),
    Findable(R.string.notif_clear, R.string.notif_clear_desc, SettingsPage.NOTIFICATIONS),
    Findable(R.string.main_site_permissions, R.string.main_site_permissions_help, SettingsPage.PRIVACY),
    Findable(R.string.main_block_ads, null, SettingsPage.PRIVACY),
    Findable(R.string.main_safe_browsing, R.string.main_safe_browsing_desc, SettingsPage.PRIVACY),
    Findable(R.string.lock_switch, R.string.lock_switch_desc, SettingsPage.PRIVACY),
    Findable(R.string.lock_after_title, null, SettingsPage.PRIVACY),
    Findable(R.string.incognito_title, R.string.incognito_desc, SettingsPage.PRIVACY),
    Findable(R.string.passkeys_title, R.string.passkeys_desc, SettingsPage.PASSWORDS),
    Findable(R.string.passwords_switch, R.string.passwords_desc, SettingsPage.PASSWORDS),
    Findable(R.string.links_out_title, R.string.links_out_domains_desc, SettingsPage.OPEN_LINKS),
    Findable(R.string.links_exceptions, R.string.links_exceptions_desc, SettingsPage.OPEN_LINKS),
    Findable(R.string.files_switch, R.string.files_switch_desc, SettingsPage.OPEN_FILES),
    Findable(R.string.main_http_title, null, SettingsPage.PRIVACY),
    Findable(R.string.main_trusted_certificates, null, SettingsPage.PRIVACY),
    Findable(R.string.main_desktop_site, null, SettingsPage.ADVANCED),
    Findable(R.string.main_user_agent, null, SettingsPage.ADVANCED),
    Findable(R.string.offline_copy, R.string.offline_copy_desc, SettingsPage.ADVANCED),
    Findable(R.string.offline_only, R.string.offline_only_desc, SettingsPage.ADVANCED),
    Findable(R.string.main_app_id, null, SettingsPage.ADVANCED),
)

/**
 * The search on an app's settings: every word typed must be in a setting's name, the line under
 * it or its page's name. The pages themselves are found by their names too.
 */
@Composable
private fun SettingsSearchResults(query: String, pages: List<SettingsPage>, open: (SettingsPage) -> Unit) {
    val words = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
    val ctx = LocalContext.current
    fun text(@StringRes id: Int?) = id?.let { ctx.getString(it) }.orEmpty()
    // The icon's own page is reached from App details.
    fun pageName(p: SettingsPage) = text((if (p == SettingsPage.ICON) SettingsPage.DETAILS else p).titleRes)
    val found = pages.filter { p -> pageName(p).lowercase().let { t -> words.all { it in t } } }.map { pageName(it) to it } +
        FINDABLE.filter { f -> (f.page in pages || f.page == SettingsPage.ICON) &&
            "${text(f.name)} ${text(f.more)} ${pageName(f.page)}".lowercase().let { t -> words.all { it in t } } }
            .map { text(it.name) to it.page }
    if (found.isEmpty()) {
        Text(stringResource(R.string.search_settings_none), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 16.dp))
        return
    }
    for ((name, p) in found.distinct()) NavRow(name, pageName(p)) { open(p) }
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

/** How the app's menu is reached. */
private enum class MenuKind { HEADER, BUTTON, HIDDEN }

/** Android's system bars: shown, status bar hidden, or both hidden (full screen). */
private enum class BarsKind { SHOWN, STATUS, NONE }

private fun menuOf(s: AppSettingsState) = when {
    s.headerShown -> MenuKind.HEADER
    s.menuHidden || s.headerTap || s.headerPull -> MenuKind.HIDDEN
    else -> MenuKind.BUTTON
}

private fun barsOf(s: AppSettingsState) = when {
    !s.fullScreen -> BarsKind.SHOWN
    s.keepNavigationBar -> BarsKind.STATUS
    else -> BarsKind.NONE
}

@Composable
private fun menuLabel(k: MenuKind) = stringResource(when (k) {
    MenuKind.HEADER -> R.string.main_screen_header
    MenuKind.BUTTON -> R.string.main_screen_button
    MenuKind.HIDDEN -> R.string.menu_hidden
})

@Composable
private fun videoTurnLabel(v: String) = stringResource(when (v) {
    VideoTurn.TILT -> R.string.video_turn_tilt
    VideoTurn.PHONE -> R.string.video_turn_phone
    else -> R.string.video_turn_video
})

@Composable
private fun orientationLabel(v: String) = stringResource(when (v) {
    ScreenOrientation.SYSTEM -> R.string.orientation_system
    ScreenOrientation.PORTRAIT -> R.string.orientation_portrait
    ScreenOrientation.LANDSCAPE -> R.string.orientation_landscape
    else -> R.string.orientation_site
})

@Composable
private fun barsLabel(k: BarsKind) = stringResource(when (k) {
    BarsKind.SHOWN -> R.string.bars_shown
    BarsKind.STATUS -> R.string.bars_status
    BarsKind.NONE -> R.string.bars_none
})

/** A list of radio rows, each with a line under it; [ok] false greys a row out (the app needs an update for it). */
@Composable
private fun <T> RadioRows(title: String, items: List<T>, selected: T, label: @Composable (T) -> String, detail: @Composable (T) -> String,
    ok: (T) -> Boolean = { true }, under: @Composable (T) -> Unit = {}, pick: (T) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
        Column(Modifier.selectableGroup()) {
            for (k in items) {
                val enabled = ok(k)
                Row(
                    Modifier.fillMaxWidth().wideRow().heightIn(min = 56.dp)
                        .selectable(selected = selected == k, enabled = enabled, role = androidx.compose.ui.semantics.Role.RadioButton) { pick(k) }
                        .padding(horizontal = ROW_INSET, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = selected == k, onClick = null, enabled = enabled)
                    Column(Modifier.padding(start = 16.dp)) {
                        Text(label(k), style = MaterialTheme.typography.bodyLarge,
                            color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(detail(k), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (selected == k) Box(Modifier.padding(start = 40.dp)) { under(k) }
            }
        }
    }
}

/**
 * The menu and the system bars: two choices. Apps from before they were separate know full screen only with the
 * round button (and the two-finger tap only with the bars shown): those combinations are greyed until the app is updated.
 */
@Composable
private fun ScreenAndMenu(s: AppSettingsState, g: Gate, changed: (String) -> Unit) {
    val combos = g.supported(SettingVersions.SCREEN_COMBOS, null)
    val menu = menuOf(s)
    val bars = barsOf(s)
    RadioRows(stringResource(R.string.screen_menu), MenuKind.entries, menu, { menuLabel(it) },
        detail = { stringResource(when (it) {
            MenuKind.HEADER -> R.string.main_screen_header_detail
            MenuKind.BUTTON -> R.string.main_screen_button_detail
            MenuKind.HIDDEN -> R.string.menu_hidden_detail
        }) },
        ok = { it == MenuKind.BUTTON || ((it != MenuKind.HIDDEN || g.supported("menuHidden", null)) && (bars == BarsKind.SHOWN || combos)) },
        under = {
            if (it == MenuKind.HEADER) Gated(g, "showAddress", stringResource(R.string.main_show_address)) {
                SwitchRow(stringResource(R.string.main_show_address), stringResource(R.string.address_under), s.showAddress) { on -> s.showAddress = on; changed("showAddress") }
            }
            if (it == MenuKind.HIDDEN) Column(Modifier.fillMaxWidth()) {
                // Each way of bringing the bar on its own; neither leaves the settings on the icon's long press.
                SwitchRow(stringResource(R.string.menu_hidden_pull), null, s.headerPull) { on -> s.headerPull = on; changed("headerPull") }
                SwitchRow(stringResource(R.string.menu_hidden_tap), null, s.headerTap) { on -> s.headerTap = on; changed("headerTap") }
                if (!s.headerPull && !s.headerTap) Text(stringResource(R.string.menu_hidden_none), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = ROW_INSET, vertical = 4.dp))
            }
        },
    ) { k ->
        val header = k == MenuKind.HEADER
        val hidden = k == MenuKind.HIDDEN
        if (s.headerShown != header) { s.headerShown = header; changed("headerShown") }
        if (s.menuHidden != hidden) { s.menuHidden = hidden; changed("menuHidden") }
        // Hidden starts with the pull down on (the owner's default); the other choices use neither.
        val pull = hidden
        if (s.headerPull != pull) { s.headerPull = pull; changed("headerPull") }
        if (!hidden && s.headerTap) { s.headerTap = false; changed("headerTap") }
    }
    RadioRows(stringResource(R.string.bars_title), BarsKind.entries, bars, { barsLabel(it) },
        detail = { stringResource(when (it) {
            BarsKind.SHOWN -> R.string.bars_shown_detail
            BarsKind.STATUS -> R.string.bars_status_detail
            BarsKind.NONE -> R.string.bars_none_detail
        }) },
        ok = { when (it) {
            BarsKind.SHOWN -> true
            BarsKind.STATUS -> g.supported("keepNavigationBar", null) && (menu == MenuKind.BUTTON || combos)
            BarsKind.NONE -> g.supported("fullScreen", null) && (menu == MenuKind.BUTTON || combos)
        } },
        under = { if (it != BarsKind.SHOWN) Gated(g, "cameraSpace", stringResource(R.string.main_camera_space)) { CameraSpaceRow(s, changed) } },
    ) { k ->
        val full = k != BarsKind.SHOWN
        if (s.fullScreen != full) { s.fullScreen = full; changed("fullScreen") }
        if (full) {
            val keep = k == BarsKind.STATUS
            if (s.keepNavigationBar != keep) { s.keepNavigationBar = keep; changed("keepNavigationBar") }
        }
    }
    if (!combos) NeedsUpdateRow(stringResource(R.string.bars_title), g.onUpdate)
    // A television does not turn.
    if (!Tv.isTv(LocalContext.current)) Gated(g, "screenOrientation", stringResource(R.string.orientation_title)) {
        RadioRows(stringResource(R.string.orientation_title), ScreenOrientation.ALL, s.screenOrientation, { orientationLabel(it) },
            detail = { stringResource(when (it) {
                ScreenOrientation.SYSTEM -> R.string.orientation_system_desc
                ScreenOrientation.PORTRAIT -> R.string.orientation_portrait_desc
                ScreenOrientation.LANDSCAPE -> R.string.orientation_landscape_desc
                else -> R.string.orientation_site_desc
            }) }) { s.screenOrientation = it; changed("screenOrientation") }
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
    SettingsPage.OPEN_FILES -> filesSummary(s)
    // What is inside: a few things that stand for the page, not all of it.
    SettingsPage.BEHAVIOR -> contents(stringResource(if (Tv.isTv(LocalContext.current)) R.string.tv_links else R.string.main_pull_gesture), stringResource(R.string.reader_view), stringResource(R.string.refresh_auto))
    SettingsPage.SCREEN -> contents(menuLabel(menuOf(s)), stringResource(R.string.bars_title) + ": " + barsLabel(barsOf(s)))
    SettingsPage.LOOK -> contents(stringResource(R.string.main_app_color), stringResource(R.string.main_theme), stringResource(R.string.lang_title))
    SettingsPage.MEDIA -> contents(stringResource(R.string.main_bg_play), stringResource(R.string.main_floating_video), stringResource(R.string.video_turn))
    SettingsPage.PRIVACY -> contents(stringResource(R.string.main_site_permissions), stringResource(R.string.main_ads), stringResource(R.string.lock_section))
    SettingsPage.PASSWORDS -> contents(
        stringResource(R.string.passwords_switch) + ": " + stringResource(if (s.passwords) R.string.def_on else R.string.def_off),
        stringResource(R.string.passkeys_title) + ": " + stringResource(if (s.passkeys) R.string.def_on else R.string.def_off),
    )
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
    /** The default settings for apps: no http choice (each app's own, part of the app itself). */
    defaults: Boolean = false,
) {
    when (page) {
        SettingsPage.SCREEN -> Gated(g, "headerShown", stringResource(R.string.page_screen)) { ScreenAndMenu(s, g, changed) }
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
            Gated(g, "askDownload", stringResource(R.string.ask_download)) {
                SwitchRow(stringResource(R.string.ask_download), stringResource(R.string.ask_download_desc), s.askDownload) { s.askDownload = it; changed("askDownload") }
            }
            Gated(g, "autoRefresh", stringResource(R.string.refresh_auto)) { AutoRefreshRows(s, g, changed) }
        }
        SettingsPage.LOOK -> {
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
            // A television does not turn.
            if (!Tv.isTv(LocalContext.current)) Gated(g, "videoTurn", stringResource(R.string.video_turn)) {
                RadioRows(stringResource(R.string.video_turn), VideoTurn.ALL, s.videoTurn, { videoTurnLabel(it) },
                    detail = { stringResource(when (it) {
                        VideoTurn.TILT -> R.string.video_turn_tilt_desc
                        VideoTurn.PHONE -> R.string.video_turn_phone_desc
                        else -> R.string.video_turn_video_desc
                    }) }) { s.videoTurn = it; changed("videoTurn") }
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
        SettingsPage.PASSWORDS -> {
            // No list here: each app has its own, in its own settings.
            if (defaults) Text(stringResource(R.string.secrets_def_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Gated(g, "passwords", stringResource(R.string.passwords_switch)) {
                KeptHereSwitch(stringResource(R.string.passwords_switch), stringResource(R.string.passwords_desc), s.passwords) { s.passwords = it; changed("passwords") }
            }
            if (s.passwords) Gated(g, "passwordsAuto", stringResource(R.string.passwords_auto)) {
                SwitchRow(stringResource(R.string.passwords_auto), stringResource(R.string.passwords_auto_desc), s.passwordsAuto) { s.passwordsAuto = it; changed("passwordsAuto") }
            }
            Gated(g, "passkeys", stringResource(R.string.passkeys_switch)) {
                KeptHereSwitch(stringResource(R.string.passkeys_switch), stringResource(R.string.passkeys_desc), s.passkeys) { s.passkeys = it; changed("passkeys") }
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
            SectionLabel(stringResource(R.string.incognito_title))
            Gated(g, "incognito", stringResource(R.string.incognito_title)) {
                IncognitoRow(s, ask = s is EditState) { changed("incognito") }
            }
            if (!defaults) SectionLabel(stringResource(R.string.main_connections))
            if (!defaults) PlainHttpChoice(s.plainHttp) { v -> if (onPlainHttp != null) onPlainHttp(v) else { s.plainHttp = v; changed("plainHttp") } }
        }
        SettingsPage.ADVANCED -> {
            if (!forNewApp) Gated(g, "desktop", stringResource(R.string.main_desktop_site)) { DesktopSwitch(s.desktop) { s.desktop = it; changed("desktop") } }
            Gated(g, "userAgentMode", stringResource(R.string.main_user_agent)) {
                UserAgentChoice(s.userAgentMode, s.userAgentCustom, { s.userAgentMode = it; changed("userAgentMode") }, { s.userAgentCustom = it; changed("userAgentCustom") })
            }
            Gated(g, "offlineCopy", stringResource(R.string.offline_copy)) {
                val onCopy: (Boolean) -> Unit = {
                    s.offlineCopy = it; changed("offlineCopy")
                    if (!it && s.offlineOnly) { s.offlineOnly = false; changed("offlineOnly") }
                }
                // An installed app: the name opens what is saved (size, dates, delete), the switch turns it on and off.
                if (appId == null) SwitchRow(stringResource(R.string.offline_copy), stringResource(R.string.offline_copy_desc), s.offlineCopy, onCopy)
                else {
                    var info by remember { mutableStateOf(false) }
                    Row(
                        Modifier.fillMaxWidth().wideRow().clickable { info = true }.padding(horizontal = ROW_INSET).padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f).padding(end = 16.dp)) {
                            Text(stringResource(R.string.offline_copy), style = MaterialTheme.typography.bodyLarge)
                            Text(stringResource(R.string.offline_copy_desc), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        SplitSwitch(s.offlineCopy, onCopy)
                    }
                    if (info) OfflineCopyDialog(appId) { info = false }
                }
                SwitchRow(stringResource(R.string.offline_only), stringResource(R.string.offline_only_desc), s.offlineOnly) {
                    s.offlineOnly = it; changed("offlineOnly")
                    if (it && !s.offlineCopy) { s.offlineCopy = true; changed("offlineCopy") }
                }
            }
            appId?.let { AppIdRow(it) }
        }
        SettingsPage.OPEN_LINKS -> {
            OtherSitesRow(s, g, changed)
            OpeningLinks(s, host, states = null, patterns = emptyList()) { changed("linkHandlers") }
        }
        SettingsPage.OPEN_FILES -> OpenFiles(s)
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
internal fun EditScreen(c: ManagerController, e: EditState, onBack: () -> Unit, openOn: String? = null, onOpenWrappli: (() -> Unit)? = null) {
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) c.setCustomIcon(e, uri)
    }
    val pickIcon = { pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
    // Kept on the edit too: Wrappli's ad blocking screen (from Privacy) replaces this one, and Back must land on the same page.
    var page by rememberSaveable { mutableStateOf(e.settingsPage?.let { n -> SettingsPage.entries.firstOrNull { it.name == n } } ?: if (openOn == "media") SettingsPage.MEDIA else SettingsPage.MAIN) }
    LaunchedEffect(page) { e.settingsPage = page.name }
    var search by rememberSaveable { mutableStateOf("") }
    val r = e.record
    // A copy is made only on "Create copy"; an app that exists takes each change at once.
    val live = !e.isNewCopy
    val installed = live && c.apps.any { it.record.packageName == r.packageName && it.installed }
    val gate = if (!live) Gate.ALL else Gate({ k, v -> c.takesLive(e.record, k, v) }, { c.reinstall(e.record) })
    val changed: (String) -> Unit = { key -> if (live) { e.touched += key; c.applyLive(e) } }

    val motion = remember { Motion.on() }
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    androidx.compose.animation.AnimatedContent(page, transitionSpec = { sharedAxis(settingsDepth(targetState) >= settingsDepth(initialState), motion, rtl) }, label = "settingsPages") { shown ->
    when (shown) {
        SettingsPage.ICON -> {
            IconScreen(e.preview, e.themed, e.iconWallpaper, { e.iconWallpaper = it }, e.minimal, e.iconPng, { c.updateEditPreview(e) }, onBack = { page = SettingsPage.DETAILS }, actions = {
                OutlinedButton(onClick = pickIcon) { Text(stringResource(R.string.main_choose_image)) }
                if (e.iconIsOwn) OutlinedButton(onClick = { c.resetIcon(e) }) { Text(stringResource(R.string.main_site_icon)) }
            }) {
                LaunchedEffect(Unit) { c.loadSiteIcons(e.siteIcons, e.startUrl, e.record.packageName.takeIf { e.copiedFrom == null }) }
                SiteIconRow(e.siteIcons, e.iconPng, badges(c, e.iconWallpaper, e.minimal.look)) { c.pickSiteIcon(e, it) }
                IconSearchPart(e.label, e.startUrl, e.iconPng, badges(c, e.iconWallpaper, e.minimal.look)) { c.pickFoundIcon(e, it) }
                // A small icon is blurred on large screens: the site may have a sharper one.
                if (e.iconIsSmall || e.searchingIcon) OutlinedButton(onClick = { c.findLargerIcon(e) }, enabled = !e.searchingIcon, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                    Text(stringResource(if (e.searchingIcon) R.string.main_larger_icon_searching else R.string.main_larger_icon))
                }
                val siteColors = listOfNotNull(e.site.themeColor, e.site.backgroundColor, e.siteBackground)
                val logo = remember(e.iconPng) { e.iconPng?.let(Icons::logoColors).orEmpty() }
                // Show the color actually drawn behind the icon, default included.
                val ruleBg = remember(e.iconPng, e.iconMaskable) { e.iconPng?.takeIf { !e.iconMaskable }?.let { runCatching { IconRules.background(it) }.getOrNull() } }
                if (!e.iconWallpaper) ColorField(stringResource(R.string.main_icon_background), e.iconBgHex.ifEmpty { CssColor.toHex(ruleBg ?: e.siteBackground ?: Icons.DEFAULT_BACKGROUND) },
                    { e.iconBgHex = it; c.updateEditPreview(e) }, siteColors, logoColors = logo,
                    onReset = if (e.iconBgIsOwn) ({ c.resetIconBackground(e) }) else null,
                    icon = iconOnColor(e.iconPng, e.iconMaskable, e.iconShape, e.iconScale, e.siteBackground, e.iconCutout, CssColor.parse(e.iconTintHex), e.iconTintMode))
                IconSizeSlider(e.iconScale, { e.iconScale = it }) { c.updateEditPreview(e) }
                IconShapeChoice(e.iconShape) { e.iconShape = it; c.updateEditPreview(e) }
                IconCutoutChoice(e.iconCutout, e.iconBgHex.isNotEmpty()) { e.iconCutout = it; c.updateEditPreview(e) }
                val imageColors by produceState(emptyList<Int>(), e.iconPng, e.iconCutout, e.iconBgHex.isNotEmpty()) {
                    value = e.iconPng?.let { png -> withContext(Dispatchers.Default) { Icons.imageColors(png, e.iconCutout, e.iconBgHex.isNotEmpty()) } }.orEmpty()
                }
                if (!e.iconWallpaper) IconTintField(e.iconTintHex, e.iconTintMode, logo, imageColors, { t, m -> iconOnColor(e.iconPng, e.iconMaskable, e.iconShape, e.iconScale, CssColor.parse(e.iconBgHex) ?: e.siteBackground, e.iconCutout, t, m, own = CssColor.parse(e.iconBgHex) == null) }, { e.iconTintMode = it; c.updateEditPreview(e) }) { e.iconTintHex = it; c.updateEditPreview(e) }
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
                // can change that, so the addresses begin with it, and the way there.
                val shown = listOfNotNull(android.net.Uri.parse(e.startUrl).host) + fresh.filterHosts
                val differs = choices >= 0 && installed && states != null && shown.any { LinkChoices.mismatch(ctx, fresh, states, it) != null }
                // Wanted here, but another app holds it: named on its row, and turned off there first.
                val holders = remember(states, choices, shown) {
                    if (!installed || states == null) emptyMap() else shown.filter { LinkChoices.mismatch(ctx, fresh, states, it) == true }
                        .mapNotNull { h -> LinkApproval.holder(ctx, r.packageName, h)?.let { h to it } }.toMap()
                }
                val choice = if (installed && states != null) LinkChoiceUi(
                    holder = { h -> holders[h] },
                    wants = { h -> choices >= 0 && LinkChoices.wants(ctx, fresh, h) },
                    mismatch = { h -> if (choices >= 0) LinkChoices.mismatch(ctx, fresh, states, h) else null },
                    set = { h, v -> LinkChoices.set(ctx, r.packageName, h, v); choices++ },
                ) else null
                OtherSitesRow(e, gate, changed)
                OpeningLinks(e, android.net.Uri.parse(e.startUrl).host, states, fresh.registeredPatterns, choice, toAndroid = if (differs) ({ c.openLinkSettings(holders.values.firstOrNull()?.pkg ?: r.packageName) }) else null) {}
                if (installed) {
                    if (!differs) OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = { c.openLinkSettings(r.packageName) }) { Text(stringResource(R.string.main_turn_on_off_android)) }
                    val unbuilt = !dirty && fresh.hostsUnbuilt
                    if (unbuilt || (states != null && e.extraHosts.any { LinkApproval.of(states, it) == LinkApproval.State.NOT_IN_APP })) {
                        OutlinedButton(modifier = Modifier.fillMaxWidth(), enabled = !c.locked(e.record.packageName), onClick = { c.reinstall(fresh) }) { Text(stringResource(R.string.main_update_app_now)) }
                    }
                }
            }
        }
        SettingsPage.OPEN_FILES -> {
            // Android reads the kinds from the app itself: saved with "Save", which installs it again.
            val dirty = live && e.openFiles.toSet() != r.openFiles.toSet()
            var confirmLeave by remember { mutableStateOf(false) }
            if (confirmLeave) AlertDialog(
                onDismissRequest = { confirmLeave = false },
                title = { Text(stringResource(R.string.main_discard_changes_title)) },
                confirmButton = { TextButton(onClick = { confirmLeave = false; e.openFiles = r.openFiles; page = SettingsPage.MAIN }) { Text(stringResource(R.string.main_discard)) } },
                dismissButton = { TextButton(onClick = { confirmLeave = false }) { Text(stringResource(R.string.main_keep_editing)) } },
            )
            SettingsFrame(
                SettingsPage.OPEN_FILES.title, onBack = { if (dirty) confirmLeave = true else page = SettingsPage.MAIN },
                note = if (dirty) stringResource(R.string.main_saving_installs_again) else null,
                bottom = if (live) ({
                    Button(enabled = !c.locked(e.record.packageName) && dirty, modifier = Modifier.fillMaxWidth().padding(16.dp), onClick = { c.saveEdit() }) { Text(stringResource(R.string.main_save)) }
                }) else null,
            ) { OpenFiles(e) }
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
                e.iconCutout != r.iconCutout || CssColor.parse(e.iconTintHex) != r.iconTint || e.iconTintMode != r.iconTintMode || e.iconWallpaper != r.iconWallpaper || (e.iconWallpaper && e.minimal.look != r.minimalLook) ||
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
                    if (r.localFile == null) DropdownMenuItem(text = { Text(stringResource(R.string.main_reset_to_site)) }, onClick = { close(); c.useSiteDetails(e) })
                    if (r.localFile == null) DropdownMenuItem(text = { Text(stringResource(R.string.main_read_site_again)) }, onClick = { close(); c.readSiteAgain(e) })
                },
                bottom = if (live) ({
                    Button(enabled = !c.locked(e.record.packageName) && dirty && e.label.isNotBlank(), modifier = Modifier.fillMaxWidth().padding(16.dp), onClick = save) { Text(stringResource(R.string.main_save)) }
                }) else null,
            ) {
                c.messageFor(r.packageName).let { if (it.isNotEmpty()) Text(it, style = MaterialTheme.typography.bodyMedium) }
                IconAndName(
                    e.shownIcon, e.label, { e.label = it; e.reset -= Field.LABEL }, onIconClick = { page = SettingsPage.ICON },
                    onLabelReset = if (e.labelIsOwn) ({ c.resetLabel(e) }) else null,
                    onIconReset = if (e.iconIsOwn) ({ c.resetIcon(e) }) else null,
                )
                if (r.localFile != null) LocalFileRows(c, r)
                else OutlinedTextField(
                    value = e.startUrl, onValueChange = { e.startUrl = it }, label = { Text(stringResource(R.string.main_address)) },
                    singleLine = true, modifier = Modifier.fillMaxWidth().remoteLeavesField(),
                    keyboardOptions = remoteKeyboard(KeyboardOptions(keyboardType = KeyboardType.Uri)),
                    supportingText = if (live && origin(e.startUrl.trim()) != origin(r.startUrl)) {
                        { Text(stringResource(R.string.main_another_site_hint)) }
                    } else null,
                )
                IconRow(e.shownIcon) { page = SettingsPage.ICON }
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
                // Opened from the app: ⋮ leads to Wrappli itself (its settings are one tap from there).
                TopBar(stringResource(if (e.isNewCopy) R.string.main_new_copy else R.string.main_settings), onBack = onBack,
                    menu = onOpenWrappli?.let { open -> { close -> DropdownMenuItem(text = { Text(stringResource(R.string.open_wrappli)) }, onClick = { close(); open() }) } })
                Column(
                    Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        AppIcon(e.shownIcon, 56)
                        Column(Modifier.weight(1f)) {
                            Text(if (e.isNewCopy) e.label else r.label, style = MaterialTheme.typography.titleLarge)
                            Text(r.localFile ?: android.net.Uri.parse(r.startUrl).host.orEmpty(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    c.messageFor(r.packageName).let { if (it.isNotEmpty()) Text(it, style = MaterialTheme.typography.bodyMedium) }
                    if (installed && !SettingVersions.supported(r.notesSeen, "theme")) {
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(stringResource(R.string.main_older_wrappli), style = MaterialTheme.typography.bodyMedium)
                                Button(enabled = !c.locked(e.record.packageName), onClick = { c.reinstall(r) }) { Text(stringResource(R.string.main_update_the_app)) }
                            }
                        }
                    }
                    // A copy not made yet has no scripts of its own.
                    val pages = listOf(SettingsPage.DETAILS, SettingsPage.BEHAVIOR, SettingsPage.SCREEN, SettingsPage.LOOK, SettingsPage.MEDIA, SettingsPage.NOTIFICATIONS, SettingsPage.PRIVACY, SettingsPage.PASSWORDS, SettingsPage.OPEN_LINKS, SettingsPage.OPEN_FILES, SettingsPage.EXTENSIONS, SettingsPage.USER_SCRIPTS, SettingsPage.ADVANCED)
                        // Only for a site that opens files.
                        .filter { it != SettingsPage.OPEN_FILES || e.siteFiles.isNotEmpty() }
                        .filter { live || (it != SettingsPage.USER_SCRIPTS && it != SettingsPage.EXTENSIONS) }
                    OutlinedTextField(
                        value = search, onValueChange = { search = it }, singleLine = true,
                        placeholder = { Text(stringResource(R.string.search_settings)) },
                        leadingIcon = { Icon(UiIcons.Search, contentDescription = null) },
                        modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp).remoteLeavesField(),
                        keyboardOptions = remoteKeyboard(KeyboardOptions(imeAction = ImeAction.Search)),
                    )
                    if (search.isNotBlank()) SettingsSearchResults(search, pages) { c.extensions.home(); search = ""; page = it }
                    else for (p in pages) {
                        NavRow(p.title, when (p) {
                            SettingsPage.USER_SCRIPTS -> userScriptsSummary(c.userScripts, r.packageName)
                            SettingsPage.EXTENSIONS -> extensionsSummary(c.extensions, r.packageName)
                            else -> summary(p, e)
                        }) { c.extensions.home(); page = p }
                    }
                    // Android's "Open by default" page is reached from Link handling.
                    if (installed && c.homeScreenSupported && search.isBlank()) {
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
            val p = shown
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
                if (installed && p == SettingsPage.PASSWORDS && gate.supported("passwords", null)) {
                    val ctx = LocalContext.current
                    NavRow(stringResource(R.string.secrets_manage), stringResource(R.string.secrets_manage_desc)) { openSecrets(ctx, r.packageName) }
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
/** An app made from an HTML file: its file, a new version of it, and the one before (issue #2). */
@Composable
private fun LocalFileRows(c: ManagerController, r: AppRecord) {
    val ctx = LocalContext.current
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) c.replaceFile(r, uri) }
    val v = remember(r.updatedAt, r.localFile) { AppStore.htmlVersions(ctx, r.packageName) }
    val hasOther = remember(r.updatedAt, r.localFile) { AppStore.previousHtml(ctx, r.packageName) != null }
    // Going back is a swap: after it, the same button brings the newer file again.
    val older = v?.onOlder == true
    var ask by remember { mutableStateOf(false) }
    fun day(t: Long?) = t?.takeIf { it > 0 }?.let {
        android.text.format.DateUtils.formatDateTime(ctx, it, android.text.format.DateUtils.FORMAT_SHOW_DATE or android.text.format.DateUtils.FORMAT_SHOW_TIME or android.text.format.DateUtils.FORMAT_ABBREV_MONTH)
    }
    val small = MaterialTheme.typography.bodySmall
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    Text(stringResource(R.string.file_title), style = MaterialTheme.typography.bodyLarge)
    Text(listOfNotNull(r.localFile, day(v?.currentAt)).joinToString(" · "), style = small, color = dim)
    if (older) Text(stringResource(R.string.file_showing_older), style = small, color = MaterialTheme.colorScheme.tertiary)
    Text(stringResource(R.string.file_keeps_data), style = small, color = dim)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(enabled = !c.busy, onClick = { pick.launch(arrayOf("text/html", "application/xhtml+xml")) }) { Text(stringResource(R.string.file_replace)) }
        if (hasOther) OutlinedButton(enabled = !c.busy, onClick = { ask = true }) {
            Text(stringResource(if (older) R.string.file_newer else R.string.file_previous))
        }
    }
    if (ask) AlertDialog(
        onDismissRequest = { ask = false },
        title = { Text(stringResource(if (older) R.string.file_newer_title else R.string.file_previous_title)) },
        text = {
            Text(stringResource(if (older) R.string.file_newer_text else R.string.file_previous_text,
                listOfNotNull(v?.previousName, day(v?.previousAt)).joinToString(" · ").ifEmpty { "—" }))
        },
        confirmButton = { TextButton(onClick = { ask = false; c.previousFile(r) }) { Text(stringResource(if (older) R.string.file_newer else R.string.file_previous)) } },
        dismissButton = { TextButton(onClick = { ask = false }) { Text(stringResource(R.string.main_cancel)) } },
    )
}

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

/**
 * Everything about the app's icon, on its own screen. One large preview, which only shows; what changes it is under it,
 * the style (its own colors, or one color) first.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun IconScreen(
    preview: android.graphics.Bitmap?, themed: ThemedPreview?, wallpaper: Boolean, onWallpaper: (Boolean) -> Unit,
    minimal: MinimalColors, png: ByteArray?, onColors: () -> Unit, onBack: () -> Unit,
    actions: @Composable RowScope.() -> Unit = {},
    controls: @Composable ColumnScope.() -> Unit,
) {
    BackHandler(onBack = onBack)
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        TopBar(stringResource(R.string.main_icon), onBack)
        // Always in sight: what is changed further down the page is seen as it changes.
        Box(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 8.dp, bottom = 12.dp).clip(RoundedCornerShape(20.dp))
                .background(MaterialTheme.colorScheme.surfaceContainer).padding(vertical = 20.dp),
            contentAlignment = Alignment.Center,
        ) { AppIcon(themed?.picture?.takeIf { wallpaper } ?: preview, 112) }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // With no logo to paint in one color, no style to choose; but once shown it stays, so that nothing on the screen
            // moves while the size is being dragged.
            var both by remember { mutableStateOf(false) }
            if (themed != null) both = true
            if (both) {
                SectionLabel(stringResource(R.string.style_title))
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    for ((i, v) in listOf(false, true).withIndex()) SegmentedButton(
                        selected = wallpaper == v, onClick = { onWallpaper(v) }, shape = SegmentedButtonDefaults.itemShape(i, 2),
                    ) { Text(stringResource(if (v) R.string.themed_themed else R.string.themed_regular), maxLines = 1) }
                }
                Text(stringResource(if (wallpaper && themed?.clear != true) R.string.themed_unclear else if (wallpaper) R.string.style_minimal_desc else R.string.style_default_desc),
                    style = MaterialTheme.typography.bodySmall, color = dim)
                if (wallpaper) MinimalColorRows(minimal, themed, png, onColors)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), content = actions)
            controls()
            Spacer(Modifier.height(24.dp))
        }
    }
}

/** The icon in one color: the phone's colors, or the user's own two. */
@Composable
private fun MinimalColorRows(m: MinimalColors, themed: ThemedPreview?, png: ByteArray?, onColors: () -> Unit) {
    val ctx = LocalContext.current
    val logo = remember(png) { png?.let(Icons::logoColors).orEmpty() }
    SectionLabel(stringResource(R.string.style_colors))
    Column(Modifier.selectableGroup()) {
        for (custom in listOf(false, true)) Row(
            Modifier.fillMaxWidth().wideRow().selectable(selected = m.custom == custom, role = androidx.compose.ui.semantics.Role.RadioButton) {
                if (custom && (CssColor.parse(m.plateHex) == null || CssColor.parse(m.inkHex) == null)) {
                    // To begin with: the icon's own colors as they are in it, the one around the logo and the logo's.
                    val (plate, ink) = themed?.let { it.plate to it.ink } ?: ThemedIcon.colors(ctx)
                    m.plateHex = CssColor.toHex(plate)
                    m.inkHex = CssColor.toHex(ink)
                }
                m.custom = custom
                onColors()
            }.padding(horizontal = ROW_INSET).heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = m.custom == custom, onClick = null)
            Text(stringResource(if (custom) R.string.main_ua_label_custom else R.string.style_phone_colors), Modifier.weight(1f).padding(start = 16.dp), style = MaterialTheme.typography.bodyLarge)
            if (!custom) ThemedIcon.colors(ctx).toList().forEach { v ->
                Box(Modifier.padding(start = 6.dp).size(24.dp).clip(CircleShape).background(Color(v)).border(1.dp, MaterialTheme.colorScheme.outline, CircleShape))
            }
        }
    }
    if (m.custom) {
        ColorField(stringResource(R.string.main_icon_background), m.plateHex, { m.plateHex = it; onColors() }, logoColors = logo)
        ColorField(stringResource(R.string.style_logo_color), m.inkHex, { m.inkHex = it; onColors() }, logoColors = logo)
        Text(stringResource(R.string.style_custom_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    SwitchRow(stringResource(R.string.style_shades), null, !m.flat) { m.flat = !it; onColors() }
}

/** What draws the small themed icon on the corner of each icon offered; only while the app's icon is in the wallpaper's colors. */
private fun badges(c: ManagerController, wallpaper: Boolean, look: MinimalLook): ((net.wzmn.wrappli.apkengine.LauncherIcon) -> android.graphics.Bitmap?)? =
    if (!wallpaper || !ThemedIcon.supported) null else { l -> c.themedPreview(l, 96, look)?.takeIf { it.clear }?.picture }

/** An icon offered, with how it looks as a themed icon in its corner, when it has a clear one. */
@Composable
internal fun OfferedIcon(preview: android.graphics.Bitmap?, badge: android.graphics.Bitmap?) {
    Box {
        AppIcon(preview, 56)
        if (badge != null) Box(
            Modifier.align(Alignment.BottomEnd).offset(6.dp, 6.dp).clip(androidx.compose.foundation.shape.CircleShape)
                .background(MaterialTheme.colorScheme.surface).padding(2.dp),
        ) { AppIcon(badge, 26) }
    }
}

/**
 * Before Android's "install unknown apps" screen, which says nothing of why: what is asked and what to do there. Back
 * without it given, the same window says so and offers the screen again.
 */
@Composable
internal fun InstallPermissionDialog(c: ManagerController) {
    val a = c.installAsk ?: return
    AlertDialog(
        onDismissRequest = { c.cancelInstallAsk() },
        title = { Text(stringResource(R.string.core_install_ask_title)) },
        text = { Text(stringResource(if (a.sent) R.string.core_install_ask_waiting else R.string.core_install_ask_body)) },
        confirmButton = { TextButton(onClick = { c.openInstallSettings() }) { Text(stringResource(if (a.sent) R.string.core_install_ask_open else R.string.main_continue)) } },
        dismissButton = { TextButton(onClick = { c.cancelInstallAsk() }) { Text(stringResource(R.string.core_not_now)) } },
    )
}

/**
 * "Icons from the site": each picture the site offers, drawn as the icon it would make, with its size; the one in use is
 * marked. Shown only when there is a choice, or while they are looked for.
 */
@Composable
private fun SiteIconRow(choices: SiteIconChoices, current: ByteArray?, badge: ((net.wzmn.wrappli.apkengine.LauncherIcon) -> android.graphics.Bitmap?)?, onPick: (IconRules.Choice) -> Unit) {
    val list = choices.list
    // Nothing to choose: no picture, or only the one in use.
    if (!choices.looking && (list.isEmpty() || list.size == 1 && current?.contentEquals(list[0].png) == true)) return
    // The spinner stands next to the words, always in sight: at the end of the row it was scrolled out of the screen.
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionLabel(stringResource(R.string.main_site_icons))
        if (choices.looking && list.isNotEmpty()) CircularProgressIndicator(Modifier.padding(top = 8.dp).size(16.dp), strokeWidth = 2.dp)
    }
    if (list.isEmpty()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            Text(stringResource(R.string.main_site_icons_looking), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        for (ch in list) {
            val layers by produceState<net.wzmn.wrappli.apkengine.LauncherIcon?>(null, ch) {
                value = withContext(Dispatchers.Default) { runCatching { Icons.launcherIcon(ch.png, ch.maskable, null, IconShape.FULL, userBackground = false) }.getOrNull() }
            }
            val preview by produceState<android.graphics.Bitmap?>(null, layers) { value = layers?.let { withContext(Dispatchers.Default) { Icons.preview(it, 144) } } }
            val small by produceState<android.graphics.Bitmap?>(null, layers, badge != null) { value = layers?.let { l -> badge?.let { withContext(Dispatchers.Default) { it(l) } } } }
            val on = current != null && current.contentEquals(ch.png)
            Column(
                Modifier.clip(RoundedCornerShape(12.dp)).clickable { onPick(ch) }
                    .then(if (on) Modifier.background(MaterialTheme.colorScheme.secondaryContainer) else Modifier).padding(6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                OfferedIcon(preview, small)
                Text("${ch.side} px", modifier = Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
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
        // The name leads to Wrappli's ad blocking (lists, updates); only the switch turns it on or off here (owner, 2026-12-22).
        Modifier.fillMaxWidth().wideRow().clickable { AdBlockNav.open = true }.padding(horizontal = ROW_INSET).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Text(stringResource(R.string.main_block_ads), style = MaterialTheme.typography.bodyLarge)
            if (idle) Text(stringResource(R.string.ab_idle), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            else Text(stringResource(R.string.main_block_ads_on), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        SplitSwitch(checked) { on -> if (on && !ab.enabled) asking = true else onChange(on) }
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
private fun iconOnColor(png: ByteArray?, maskable: Boolean, shape: String, scale: Float, automatic: Int?, cutout: String = IconCutout.UNSET, tint: Int? = null, tintMode: String = IconTintMode.FILL, own: Boolean = false): IconOnColor? {
    val layers by produceState<Icons.PickerLayers?>(null, png, maskable, shape, scale, cutout, tint, tintMode, own, automatic) {
        value = png?.let { withContext(Dispatchers.Default) { Icons.pickerLayers(it, maskable, shape, scale, cutout = cutout, tint = tint, tintMode = tintMode, own = own, automatic = automatic) } }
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
    /** The other app Android opens the address in, when that is why it is not opened here. */
    val holder: (String) -> LinkApproval.Holder?,
    /** null: Android agrees; true: wanted but off there; false: not wanted but on there. */
    val mismatch: (String) -> Boolean?,
    val set: (String, Boolean) -> Unit,
)

@Composable
private fun OpeningLinks(
    s: AppSettingsState, host: String?, states: Map<String, LinkApproval.State>?,
    patterns: List<net.wzmn.wrappli.webmanifest.LinkPattern>, choice: LinkChoiceUi? = null,
    /** Not null: Android opens some address otherwise than chosen here; leads to its page. */
    toAndroid: (() -> Unit)? = null, onChange: () -> Unit,
) {
    SectionLabel(stringResource(R.string.main_addresses_title))
    Text(
        stringResource(R.string.main_addresses_help),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (toAndroid != null) Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.links_mismatch), color = MaterialTheme.colorScheme.onErrorContainer)
            Button(modifier = Modifier.fillMaxWidth(), onClick = toAndroid) { Text(stringResource(R.string.links_open_android)) }
        }
    }
    val twin = net.wzmn.wrappli.webmanifest.LinkDomains.wwwTwin(host)?.takeIf { it !in s.userHosts }
    // With and without `www.` each on its own line: Android turns each on and off by itself.
    for (h in listOfNotNull(host, twin)) AddressRow(h, null, states, choice)
    for (h in s.siteHosts.filter { it !in s.userHosts && it != twin }) AddressRow(h, stringResource(R.string.hosts_from_site), states, choice)
    for (h in s.extraHosts.filter { it !in s.userHosts && it !in s.siteHosts && it != twin }) AddressRow(h, stringResource(R.string.hosts_found), states, choice)
    UserHosts(s.userHosts, states, choice) { s.userHosts = it; onChange() }
    LinkTypes(s.linkHandlers, host, patterns) { s.linkHandlers = it; onChange() }
}

/** Which tapped links leave the app: [AppRecord.otherSitesBrowser] and [AppRecord.otherSubdomains] as one choice. */
private enum class LinksOut { NONE, DOMAINS, ALL }

private fun linksOutOf(s: AppSettingsState) = when {
    !s.otherSitesBrowser -> LinksOut.NONE
    s.otherSubdomains -> LinksOut.ALL
    else -> LinksOut.DOMAINS
}

@Composable
private fun linksOutLabel(v: LinksOut) = stringResource(when (v) { LinksOut.NONE -> R.string.links_out_none; LinksOut.DOMAINS -> R.string.links_out_domains; LinksOut.ALL -> R.string.links_out_all })

/** Tapped links to other addresses: inside the app (as always) or outside it, and the addresses that go by their own rule. */
@Composable
private fun OtherSitesRow(s: AppSettingsState, g: Gate, changed: (String) -> Unit) {
    Gated(g, "otherSitesBrowser", stringResource(R.string.links_out_title)) {
        RadioRows(stringResource(R.string.links_out_title), LinksOut.entries, linksOutOf(s), { linksOutLabel(it) },
            detail = { stringResource(when (it) { LinksOut.NONE -> R.string.links_out_none_desc; LinksOut.DOMAINS -> R.string.links_out_domains_desc; LinksOut.ALL -> R.string.links_out_all_desc }) },
            ok = { it != LinksOut.ALL || g.supported("otherSubdomains", null) },
        ) { k ->
            val subdomains = k == LinksOut.ALL
            val out = k != LinksOut.NONE
            if (s.otherSubdomains != subdomains) { s.otherSubdomains = subdomains; changed("otherSubdomains") }
            if (s.otherSitesBrowser != out) { s.otherSitesBrowser = out; changed("otherSitesBrowser") }
        }
        Gated(g, "linkExceptions", stringResource(R.string.links_exceptions)) {
            LinkExceptions(s.linkExceptions) { s.linkExceptions = it; changed("linkExceptions") }
        }
    }
}

/** The addresses that always open in the app, or always outside it; a tap changes one. */
@Composable
private fun LinkExceptions(list: List<net.wzmn.wrappli.webmanifest.LinkException>, onChange: (List<net.wzmn.wrappli.webmanifest.LinkException>) -> Unit) {
    // null: closed; an empty pattern: a new one.
    var editing by remember { mutableStateOf<net.wzmn.wrappli.webmanifest.LinkException?>(null) }
    SectionLabel(stringResource(R.string.links_exceptions))
    Text(stringResource(R.string.links_exceptions_desc), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    for (x in list) Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).clickable { editing = x }.padding(vertical = 8.dp).padding(end = 8.dp)) {
            Text("\u2066${x.pattern}\u2069", style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(if (x.outside) R.string.links_exception_out else R.string.links_exception_in), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        IconButton(onClick = { onChange(list - x) }) { Icon(UiIcons.Delete, contentDescription = stringResource(R.string.hosts_remove, x.pattern)) }
    }
    if (list.size < net.wzmn.wrappli.webmanifest.LinkException.MAX) {
        OutlinedButton(modifier = Modifier.fillMaxWidth(), onClick = { editing = net.wzmn.wrappli.webmanifest.LinkException("", true) }) {
            Icon(UiIcons.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.links_exception_add))
        }
    }
    editing?.let { was ->
        var text by remember(was) { mutableStateOf(was.pattern) }
        var outside by remember(was) { mutableStateOf(was.outside) }
        val h = net.wzmn.wrappli.webmanifest.HostPatterns.normalize(text)
        val ok = h != null && list.none { it != was && it.pattern == h }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(stringResource(if (was.pattern.isEmpty()) R.string.links_exception_add else R.string.links_exception_edit)) },
            text = {
                Column {
                    OutlinedTextField(
                        text, { text = it }, singleLine = true, modifier = Modifier.fillMaxWidth().remoteLeavesField(), keyboardOptions = remoteKeyboard(KeyboardOptions(keyboardType = KeyboardType.Uri)),
                        label = { Text(stringResource(R.string.hosts_address)) },
                        supportingText = { Text(stringResource(R.string.hosts_help)) },
                        isError = text.isNotBlank() && !ok,
                    )
                    Column(Modifier.selectableGroup()) {
                        for (v in listOf(true, false)) Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(selected = outside == v, role = androidx.compose.ui.semantics.Role.RadioButton) { outside = v },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = outside == v, onClick = null)
                            Text(stringResource(if (v) R.string.links_exception_out else R.string.links_exception_in), Modifier.padding(start = 16.dp))
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = ok, onClick = {
                    val x = net.wzmn.wrappli.webmanifest.LinkException(h!!, outside)
                    onChange(if (was.pattern.isEmpty()) list + x else list.map { if (it == was) x else it })
                    editing = null
                }) { Text(stringResource(if (was.pattern.isEmpty()) R.string.main_add else R.string.main_save)) }
            },
            dismissButton = { TextButton(onClick = { editing = null }) { Text(stringResource(R.string.main_cancel)) } },
        )
    }
}

/** "PSD", "JPEG, JPG": a kind of file as people know it. */
private fun fileLabel(h: net.wzmn.wrappli.webmanifest.FileHandler) = if (h.exts.isEmpty()) h.mime else h.exts.joinToString(", ") { it.uppercase(java.util.Locale.ROOT) }

/** A few of the kinds, and that there are more. */
@Composable
private fun fileKinds(list: List<net.wzmn.wrappli.webmanifest.FileHandler>): String {
    val few = list.take(4).joinToString(", ") { it.exts.firstOrNull()?.uppercase(java.util.Locale.ROOT) ?: it.mime }
    return if (list.size > 4) stringResource(R.string.files_more, few) else few
}

@Composable
private fun filesSummary(s: AppSettingsState): String {
    val on = s.siteFiles.filter { it.key in s.openFiles }
    return if (on.isEmpty()) stringResource(R.string.def_off) else fileKinds(on)
}

/**
 * The new-app form's line for the files the site opens: its name opens the list to choose from, and only
 * the switch turns it on and off. Turned on with nothing chosen yet, it asks which.
 */
@Composable
private fun FileKindsRow(kinds: List<net.wzmn.wrappli.webmanifest.FileHandler>, chosen: List<String>, onChange: (List<String>) -> Unit) {
    // Kept while the switch is off, so that turning it on again brings the same choice back.
    var last by remember(kinds) { mutableStateOf(chosen) }
    var choosing by remember { mutableStateOf(false) }
    val on = kinds.filter { it.key in chosen }
    Row(
        Modifier.fillMaxWidth().wideRow().clickable { choosing = true }.padding(horizontal = ROW_INSET).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 16.dp)) {
            Text(stringResource(R.string.files_switch), style = MaterialTheme.typography.bodyLarge)
            Text(fileKinds(on.ifEmpty { kinds }), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        SplitSwitch(on.isNotEmpty()) { if (!it) onChange(emptyList()) else if (last.isEmpty()) choosing = true else onChange(last) }
    }
    if (!choosing) return
    var picked by remember { mutableStateOf(last.toSet()) }
    AlertDialog(
        onDismissRequest = { choosing = false },
        title = { Text(stringResource(R.string.files_switch)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                val all = kinds.all { it.key in picked }
                if (kinds.size > 1) {
                    CheckRow(stringResource(android.R.string.selectAll), all) { picked = if (it) kinds.map { h -> h.key }.toSet() else emptySet() }
                    androidx.compose.material3.HorizontalDivider()
                }
                for (h in kinds) CheckRow("\u2066${fileLabel(h)}\u2069", h.key in picked) { picked = if (it) picked + h.key else picked - h.key }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                last = kinds.map { it.key }.filter { it in picked }
                onChange(last)
                choosing = false
            }) { Text(stringResource(android.R.string.ok)) }
        },
        dismissButton = { TextButton(onClick = { choosing = false }) { Text(stringResource(android.R.string.cancel)) } },
    )
}

@Composable
private fun CheckRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(checked, role = androidx.compose.ui.semantics.Role.Checkbox, onValueChange = onChange).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Text(label, Modifier.padding(start = 16.dp), style = MaterialTheme.typography.bodyLarge)
    }
}

/** One switch for all the kinds of files the site opens, then a box for each. Off until the user turns it on. */
@Composable
private fun OpenFiles(s: AppSettingsState) {
    val on = s.siteFiles.any { it.key in s.openFiles }
    SwitchRow(stringResource(R.string.files_switch), stringResource(R.string.files_switch_desc), on) { s.openFiles = if (it) s.siteFiles.map { h -> h.key } else emptyList() }
    if (on) for (h in s.siteFiles) {
        val chosen = h.key in s.openFiles
        Row(
            Modifier.fillMaxWidth().wideRow().toggleable(chosen, role = androidx.compose.ui.semantics.Role.Checkbox) { s.openFiles = if (it) s.openFiles + h.key else s.openFiles - h.key }
                .padding(horizontal = ROW_INSET).heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = chosen, onCheckedChange = null)
            Text("\u2066${fileLabel(h)}\u2069", Modifier.padding(start = 16.dp), style = MaterialTheme.typography.bodyLarge)
        }
    }
}

/** A switch for keeping something in the app only: turning it on says once what is lost with the app or the phone. */
@Composable
private fun KeptHereSwitch(label: String, more: String, on: Boolean, change: (Boolean) -> Unit) {
    var confirm by remember { mutableStateOf(false) }
    SwitchRow(label, more, on) { if (it) confirm = true else change(false) }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text(stringResource(R.string.secrets_warn_title)) },
        text = { Text(stringResource(R.string.secrets_warn_text)) },
        confirmButton = { TextButton(onClick = { confirm = false; change(true) }) { Text(stringResource(R.string.incognito_turn_on)) } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(android.R.string.cancel)) } },
    )
}

/** The list of the app's passwords and passkeys: a screen of the app itself (only it can open them), over this one, so Back returns here. */
private fun openSecrets(ctx: android.content.Context, pkg: String) {
    runCatching { ctx.startActivity(android.content.Intent().setClassName(pkg, "net.wzmn.wrappli.shell.SecretsActivity")) }
        .onFailure { android.widget.Toast.makeText(ctx, R.string.main_needs_update, android.widget.Toast.LENGTH_LONG).show() }
}

/** Incognito; turning it on in an app that exists says first what will be deleted ([ask]). */
@Composable
private fun IncognitoRow(s: AppSettingsState, ask: Boolean, changed: () -> Unit) {
    var confirm by remember { mutableStateOf(false) }
    SwitchRow(stringResource(R.string.incognito_title), stringResource(R.string.incognito_desc), s.incognito) { on ->
        if (on && ask) confirm = true else { s.incognito = on; changed() }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text(stringResource(R.string.incognito_on_title)) },
        text = { Text(stringResource(R.string.incognito_on_text)) },
        confirmButton = { TextButton(onClick = { confirm = false; s.incognito = true; changed() }) { Text(stringResource(R.string.incognito_turn_on)) } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text(stringResource(android.R.string.cancel)) } },
    )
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
                true -> Text(choice?.holder?.invoke(h)?.let { stringResource(R.string.links_opens_in, it.label) } ?: stringResource(R.string.links_turn_on_there), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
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

/** When the page refreshes by itself: while the app is open, only in the background, or both. */
private enum class RefreshWhen { OPEN, AWAY, ALWAYS }

private fun refreshWhenOf(s: AppSettingsState) = when {
    s.autoRefreshHidden -> RefreshWhen.AWAY
    s.autoRefreshBackground -> RefreshWhen.ALWAYS
    else -> RefreshWhen.OPEN
}

/** Auto refresh: on or off, when, and how often (any number of seconds, minutes or hours). */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun AutoRefreshRows(s: AppSettingsState, g: Gate, changed: (String) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        SwitchRow(stringResource(R.string.refresh_auto), stringResource(R.string.refresh_auto_short), s.autoRefresh) { s.autoRefresh = it; changed("autoRefresh") }
        if (!s.autoRefresh) return@Column
        val now = refreshWhenOf(s)
        RadioRows(stringResource(R.string.refresh_when), RefreshWhen.entries, now,
            label = { stringResource(when (it) { RefreshWhen.OPEN -> R.string.refresh_open; RefreshWhen.AWAY -> R.string.refresh_away; RefreshWhen.ALWAYS -> R.string.refresh_always }) },
            detail = { stringResource(when (it) { RefreshWhen.OPEN -> R.string.refresh_open_detail; RefreshWhen.AWAY -> R.string.refresh_away_detail; RefreshWhen.ALWAYS -> R.string.refresh_always_detail }) },
            ok = { it != RefreshWhen.AWAY || g.supported("autoRefreshHidden", null) },
        ) { k ->
            val hidden = k == RefreshWhen.AWAY
            val background = k != RefreshWhen.OPEN
            if (s.autoRefreshHidden != hidden) { s.autoRefreshHidden = hidden; changed("autoRefreshHidden") }
            if (s.autoRefreshBackground != background) { s.autoRefreshBackground = background; changed("autoRefreshBackground") }
        }
        RefreshInterval(s, background = now != RefreshWhen.OPEN, changed)
        if (now != RefreshWhen.OPEN) Gated(g, "autoRefreshSaver", stringResource(R.string.refresh_saver)) { SaverRefreshRow(s, changed) }
    }
}

/** Units for the interval, in seconds. */
/** The longest interval: a week. */
private const val MAX_REFRESH = 7 * 24 * 3600L

private val REFRESH_UNITS = listOf(1 to R.string.refresh_seconds, 60 to R.string.refresh_minutes, 3600 to R.string.refresh_hours)

/** A number and a unit; a few chips fill both in at once. Under 10 seconds is not saved. */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
private fun RefreshInterval(s: AppSettingsState, background: Boolean, changed: (String) -> Unit) {
    fun unitOf(sec: Int) = if (sec % 3600 == 0) 3600 else if (sec % 60 == 0) 60 else 1
    var unit by remember { mutableStateOf(unitOf(s.autoRefreshEvery)) }
    var text by remember { mutableStateOf((s.autoRefreshEvery / unit).toString()) }
    val n = text.toIntOrNull()
    val seconds = n?.toLong()?.times(unit)
    val tooShort = seconds == null || seconds < 10
    fun save(t: String, u: Int) {
        text = t; unit = u
        val v = t.toIntOrNull()?.toLong()?.times(u) ?: return
        // Over a week (only hours can get there): the most there is, said in the field.
        if (v > MAX_REFRESH) { save((MAX_REFRESH / u).toString(), u); return }
        if (v in 10..MAX_REFRESH && v.toInt() != s.autoRefreshEvery) { s.autoRefreshEvery = v.toInt(); changed("autoRefreshEvery") }
    }
    val locale = LocalContext.current.resources.configuration.locales[0]
    val times = remember(locale) { android.icu.text.MeasureFormat.getInstance(locale, android.icu.text.MeasureFormat.FormatWidth.SHORT) }
    Column(Modifier.fillMaxWidth().padding(horizontal = ROW_INSET).padding(top = 12.dp)) {
        Text(stringResource(R.string.refresh_every_label), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(bottom = 8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = text,
                onValueChange = { t -> if (t.length <= 4 && t.all { it.isDigit() }) save(t, unit) },
                singleLine = true,
                isError = tooShort,
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
                modifier = Modifier.width(88.dp),
            )
            SingleChoiceSegmentedButtonRow(Modifier.weight(1f).padding(start = 12.dp)) {
                REFRESH_UNITS.forEachIndexed { i, (u, name) ->
                    SegmentedButton(selected = unit == u, onClick = { save(text, u) },
                        shape = SegmentedButtonDefaults.itemShape(i, REFRESH_UNITS.size), icon = {}) { Text(stringResource(name), maxLines = 1) }
                }
            }
        }
        if (tooShort) Text(stringResource(R.string.refresh_too_short), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 4.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
            for ((v, u) in listOf(30 to 1, 5 to 60, 1 to 3600)) {
                val m = android.icu.util.Measure(v, when (u) { 1 -> android.icu.util.MeasureUnit.SECOND; 60 -> android.icu.util.MeasureUnit.MINUTE; else -> android.icu.util.MeasureUnit.HOUR })
                SuggestionChip(onClick = { save(v.toString(), u) }, label = { Text(times.format(m)) })
            }
        }
        if (background && s.autoRefreshEvery < 15 * 60)
            Text(stringResource(R.string.refresh_android_min), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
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
    SwitchRow(stringResource(R.string.refresh_saver), stringResource(R.string.refresh_saver_desc), s.autoRefreshSaver) {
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
private fun AppGrid(c: ManagerController, drag: AppDrag, firstApp: androidx.compose.ui.focus.FocusRequester, gesture: Modifier.(String, (Boolean) -> Unit) -> Modifier, entering: Modifier.(Int) -> Modifier = { this }) {
    val columns = 4
    androidx.compose.ui.layout.Layout(content = {
        for ((index, row) in c.apps.withIndex()) {
            val key = row.record.packageName
            androidx.compose.runtime.key(key) {
                val dragging = drag.key == key
                DisposableEffect(key) { onDispose { drag.rects.remove(key) } }
                AppTile(
                    c, row,
                    Modifier
                        .entering(index / 4)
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


/**
 * An app's icon with what Wrappli is doing to it: faded while it waits its turn in "Update all";
 * faded with a ring while it is built and installed; the ring and a mark while Android waits for
 * the user's confirmation; a red mark when Android refused the install.
 */
@Composable
private fun StateIcon(c: ManagerController, pkg: String, size: Int, icon: @Composable () -> Unit) {
    val state = c.iconState(pkg)
    val faded = state == ManagerController.IconState.QUEUED || state == ManagerController.IconState.WORKING || state == ManagerController.IconState.CONFIRM
    Box(Modifier.size(size.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.graphicsLayer { alpha = if (faded) 0.4f else 1f }) { icon() }
        if (state == ManagerController.IconState.WORKING || state == ManagerController.IconState.CONFIRM) {
            androidx.compose.material3.CircularProgressIndicator(Modifier.size((size * 0.6f).dp), strokeWidth = 3.dp)
        }
        val mark = when (state) {
            ManagerController.IconState.CONFIRM -> MaterialTheme.colorScheme.primary
            ManagerController.IconState.FAILED -> MaterialTheme.colorScheme.error
            else -> null
        }
        if (mark != null) Box(
            Modifier.align(Alignment.BottomEnd).size((size * 0.36f).dp).clip(CircleShape).background(mark),
            contentAlignment = Alignment.Center,
        ) {
            Text("!", color = if (state == ManagerController.IconState.FAILED) MaterialTheme.colorScheme.onError else MaterialTheme.colorScheme.onPrimary,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Bold))
        }
    }
}

/** A tap on an app's icon that its state takes: Android's confirmation again, or the reason it refused. */
private fun iconTap(c: ManagerController, pkg: String, showFailure: () -> Unit): Boolean = when (c.iconState(pkg)) {
    ManagerController.IconState.CONFIRM -> { c.showConfirmation(); true }
    ManagerController.IconState.FAILED -> { showFailure(); true }
    ManagerController.IconState.WORKING, ManagerController.IconState.QUEUED -> true
    else -> false
}

/** Why Android did not install the app, with Try again and (an update: the version before still works) Open. */
@Composable
private fun FailureDialog(c: ManagerController, row: AppRow, close: () -> Unit) {
    val r = row.record
    val view = androidx.compose.ui.platform.LocalView.current
    val reason = c.failures[r.packageName] ?: run { close(); return }
    val done = { c.clearFailure(r.packageName); close() }
    AlertDialog(
        onDismissRequest = done,
        title = { Text(r.label) },
        text = { Text(reason) },
        confirmButton = { TextButton(onClick = { done(); c.reinstall(r) }) { Text(stringResource(R.string.inst_try_again)) } },
        dismissButton = {
            Row {
                if (row.installed) TextButton(onClick = { done(); c.open(r.packageName, view, null) }) { Text(stringResource(R.string.add_open)) }
                TextButton(onClick = done) { Text(stringResource(R.string.main_close)) }
            }
        },
    )
}

/**
 * "Default settings for apps" (Wrappli's settings): the same pages as an app's settings, without what belongs to one
 * site (name, address, icon, links, user scripts). New apps start with them. Every change is counted in a bar at the
 * bottom, from where they are applied to the apps that exist (or let go: new apps only).
 */
@Composable
internal fun DefaultsScreen(c: ManagerController, onBack: () -> Unit) {
    val ctx = LocalContext.current
    var page by c::defaultsPage
    // Made again when the changes are undone.
    var reloads by remember { mutableIntStateOf(0) }
    val e = remember(reloads) {
        val d = AppDefaults.current(ctx)
        EditState(d.record, null).also { it.blockAds = d.record.blockAds ?: AdBlock.isOn(ctx) }
    }
    var version by remember { mutableIntStateOf(0) }
    val defaults = remember(version) { AppDefaults.current(ctx) }
    val changes = remember(version) { AppDefaults.changes(ctx) }
    val changed: (String) -> Unit = { key ->
        e.touched += key
        val cur = AppDefaults.current(ctx)
        var r = cur.record.withSettings(e)
        // Ad blocking not chosen here: new apps keep following Wrappli's own ad blocking.
        if ("blockAds" !in e.touched && cur.record.blockAds == null) r = r.copy(blockAds = null)
        AppDefaults.save(ctx, cur.copy(record = r))
        version++
    }
    // The review of the changes (false), or the reset of the apps to all the defaults (true).
    var dialog by remember { mutableStateOf<Boolean?>(null) }
    dialog?.let { reset -> DefaultsApplyDialog(c, reset, changes, version, onDone = { dialog = null; version++ }) }
    var discarding by remember { mutableStateOf(false) }
    if (discarding) AlertDialog(
        onDismissRequest = { discarding = false },
        title = { Text(stringResource(R.string.def_discard_title)) },
        text = { Text(stringResource(R.string.def_discard_text)) },
        confirmButton = { TextButton(onClick = { AppDefaults.discard(ctx); discarding = false; reloads++; version++ }) { Text(stringResource(R.string.def_discard)) } },
        dismissButton = { TextButton(onClick = { discarding = false }) { Text(stringResource(R.string.def_discard_back)) } },
    )
    val bar: @Composable () -> Unit = {
        if (changes.isNotEmpty()) Surface(color = MaterialTheme.colorScheme.secondaryContainer, tonalElevation = 3.dp) {
            Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { discarding = true }) {
                    Icon(UiIcons.Close, contentDescription = stringResource(R.string.def_discard), tint = MaterialTheme.colorScheme.onSecondaryContainer)
                }
                Text(stringResource(R.string.def_changes, changes.size), style = MaterialTheme.typography.bodyLarge, maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.weight(1f).padding(end = 8.dp))
                Button(onClick = { dialog = false }) { Text(stringResource(R.string.def_review)) }
            }
        }
    }
    val menu: @Composable (close: () -> Unit) -> Unit = { close ->
        DropdownMenuItem(text = { Text(stringResource(R.string.def_reset)) }, enabled = c.apps.isNotEmpty(), onClick = { close(); dialog = true })
    }
    when (page) {
        SettingsPage.MAIN -> SettingsFrame(stringResource(R.string.def_title), onBack, note = stringResource(R.string.def_note), menu = menu, bottom = bar) {
            for (p in DEFAULT_PAGES) NavRow(p.title, if (p == SettingsPage.EXTENSIONS) stringResource(R.string.def_ext_summary, defaults.extensions.size) else summary(p, e)) { page = p }
        }
        SettingsPage.EXTENSIONS -> SettingsFrame(SettingsPage.EXTENSIONS.title, { page = SettingsPage.MAIN }, note = stringResource(R.string.def_ext_note), bottom = bar) {
            val list = remember { ExtensionStore.list(ctx) }
            if (list.isEmpty()) Text(stringResource(R.string.def_ext_none), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            for (x in list) SwitchRow(x.name, null, x.id in defaults.extensions) { on ->
                val cur = AppDefaults.current(ctx)
                AppDefaults.save(ctx, cur.copy(extensions = if (on) cur.extensions + x.id else cur.extensions - x.id))
                version++
            }
        }
        else -> SettingsFrame(page.title, { page = SettingsPage.MAIN }, bottom = bar) {
            SettingsGroup(page, e, Gate.ALL, forNewApp = true, host = null, changed = changed, defaults = true)
        }
    }
}

private val DEFAULT_PAGES = listOf(SettingsPage.BEHAVIOR, SettingsPage.SCREEN, SettingsPage.LOOK, SettingsPage.MEDIA, SettingsPage.NOTIFICATIONS, SettingsPage.PRIVACY, SettingsPage.PASSWORDS, SettingsPage.EXTENSIONS, SettingsPage.ADVANCED)

/** One line of the changes: the setting's name. */
@Composable
private fun defaultsLineName(line: String, extNames: Map<String, String>): String =
    if (line.startsWith(AppDefaults.EXT)) extNames[line.removePrefix(AppDefaults.EXT)] ?: line.removePrefix(AppDefaults.EXT)
    else stringResource(when (line) {
        "menu" -> R.string.screen_menu
        "bars" -> R.string.bars_title
        "showAddress" -> R.string.main_show_address
        "cameraSpace" -> R.string.main_camera_space
        "tvLinks" -> R.string.tv_links
        "pull" -> R.string.main_pull_gesture
        "readerAlways" -> R.string.reader_always
        "readerLinks" -> R.string.reader_links
        "askDownload" -> R.string.ask_download
        "autoRefresh" -> R.string.refresh_auto
        "autoRefreshSaver" -> R.string.refresh_saver
        "theme" -> R.string.main_theme
        "language" -> R.string.lang_title
        "darkenSites" -> R.string.main_darken_sites
        "backgroundPlay" -> R.string.main_bg_play
        "pictureInPicture" -> R.string.main_floating_video
        "videoTurn" -> R.string.video_turn
        "screenOrientation" -> R.string.orientation_title
        "blockedPermissions" -> R.string.main_site_permissions
        "clearOnOpen" -> R.string.notif_clear
        "otherSitesBrowser" -> R.string.links_out_title
        "incognito" -> R.string.incognito_title
        "passkeys" -> R.string.passkeys_title
        "passwords" -> R.string.passwords_switch
        "blockAds" -> R.string.main_block_ads
        "safeBrowsing" -> R.string.main_safe_browsing
        "appLock" -> R.string.lock_switch
        "userAgent" -> R.string.main_user_agent
        else -> R.string.offline_copy
    })

/** The value of a line, said shortly; null when there is no short way to say it (the name alone is shown). */
@Composable
private fun defaultsLineValue(line: String, s: AppSettingsState, ext: Set<String>): String? {
    @Composable fun onOff(v: Boolean) = stringResource(if (v) R.string.def_on else R.string.def_off)
    if (line.startsWith(AppDefaults.EXT)) return onOff(line.removePrefix(AppDefaults.EXT) in ext)
    return when (line) {
        "menu" -> menuLabel(menuOf(s))
        "bars" -> barsLabel(barsOf(s))
        "showAddress" -> onOff(s.showAddress)
        "tvLinks" -> onOff(s.tvLinks)
        "pull" -> if (s.pullOn) pullLabel(s.pullAction) else onOff(false)
        "readerAlways" -> onOff(s.readerAlways)
        "readerLinks" -> onOff(s.readerLinks)
        "askDownload" -> onOff(s.askDownload)
        "autoRefresh" -> if (!s.autoRefresh) onOff(false) else {
            val locale = LocalContext.current.resources.configuration.locales[0]
            val v = s.autoRefreshEvery
            val m = when {
                v % 3600 == 0 -> android.icu.util.Measure(v / 3600, android.icu.util.MeasureUnit.HOUR)
                v % 60 == 0 -> android.icu.util.Measure(v / 60, android.icu.util.MeasureUnit.MINUTE)
                else -> android.icu.util.Measure(v, android.icu.util.MeasureUnit.SECOND)
            }
            android.icu.text.MeasureFormat.getInstance(locale, android.icu.text.MeasureFormat.FormatWidth.SHORT).format(m)
        }
        "autoRefreshSaver" -> onOff(s.autoRefreshSaver)
        "theme" -> themeLabel(s.theme)
        "language" -> if (s.language.isEmpty()) stringResource(R.string.lang_system) else LanguageSetting.name(s.language)
        "darkenSites" -> onOff(s.darkenSites)
        "backgroundPlay" -> onOff(s.backgroundPlay)
        "pictureInPicture" -> onOff(s.pictureInPicture)
        "videoTurn" -> videoTurnLabel(s.videoTurn)
        "screenOrientation" -> orientationLabel(s.screenOrientation)
        "clearOnOpen" -> onOff(s.clearOnOpen)
        "otherSitesBrowser" -> linksOutLabel(linksOutOf(s))
        "incognito" -> onOff(s.incognito)
        "passkeys" -> onOff(s.passkeys)
        "passwords" -> onOff(s.passwords)
        "blockAds" -> onOff(s.blockAds)
        "safeBrowsing" -> onOff(s.safeBrowsing)
        "appLock" -> onOff(s.appLock)
        "offline" -> onOff(s.offlineCopy)
        else -> null
    }
}

/**
 * Applying the defaults. The review ([reset] false): the changed lines, each can be left out. The reset: every default
 * setting, with a warning. Below, one button opens to whom: every app, chosen apps, or (the review) new apps only.
 * Weakening an app's lock asks for the phone's unlock first, as in the app's settings.
 */
@Composable
private fun DefaultsApplyDialog(c: ManagerController, reset: Boolean, changes: List<String>, version: Int, onDone: () -> Unit) {
    val ctx = LocalContext.current
    var left by remember { mutableStateOf(emptySet<String>()) }
    val all = remember { c.apps.map { it.record } }
    var chosen by remember { mutableStateOf(all.map { it.packageName }.toSet()) }
    var choosing by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    val now = remember(version) { AppDefaults.current(ctx) }
    val was = remember(version) { AppDefaults.base(ctx) }
    val nowState = remember(version) { EditState(now.record, null).also { it.blockAds = now.record.blockAds ?: AdBlock.isOn(ctx) } }
    val wasState = remember(version) { EditState(was.record, null).also { it.blockAds = was.record.blockAds ?: AdBlock.isOn(ctx) } }
    val extNames = remember { ExtensionStore.list(ctx).associate { it.id to it.name } }
    val lockTitle = stringResource(R.string.lock_confirm_title)
    val lockText = stringResource(R.string.lock_confirm_desc)
    val lines = if (reset) AppDefaults.everything(ctx) else changes - left
    fun apply(pkgs: Set<String>) {
        val targets = all.filter { it.packageName in pkgs }
        val go = {
            val n = c.applyDefaults(lines, targets.map { it.packageName }, reset)
            android.widget.Toast.makeText(ctx, ctx.getString(R.string.def_applied, n), android.widget.Toast.LENGTH_SHORT).show()
            onDone()
        }
        val d = now.record
        val weaker = "appLock" in lines && targets.any { it.appLock && (!d.appLock || d.appLockAfter > it.appLockAfter) }
        val activity = ctx as? android.app.Activity
        if (weaker && activity != null) ConfirmIdentity.ask(activity, lockTitle, lockText) { go() } else go()
    }
    if (choosing) {
        AlertDialog(
            onDismissRequest = { choosing = false },
            title = { Text(stringResource(R.string.def_choose_title)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    for (r in all) Row(Modifier.fillMaxWidth().clickable { chosen = if (r.packageName in chosen) chosen - r.packageName else chosen + r.packageName }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = r.packageName in chosen, onCheckedChange = null)
                        Text(r.label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(start = 12.dp))
                    }
                }
            },
            confirmButton = { TextButton(enabled = chosen.isNotEmpty(), onClick = { apply(chosen) }) { Text(stringResource(R.string.def_apply)) } },
            dismissButton = { TextButton(onClick = { choosing = false }) { Text(stringResource(R.string.main_cancel)) } },
        )
        return
    }
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text(stringResource(if (reset) R.string.def_reset else R.string.def_apply_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (reset) Text(stringResource(R.string.def_mode_all_warn), style = MaterialTheme.typography.bodyMedium)
                else for (line in changes) {
                    Row(Modifier.fillMaxWidth().clickable { left = if (line in left) left - line else left + line }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = line !in left, onCheckedChange = null)
                        Column(Modifier.padding(start = 12.dp)) {
                            Text(defaultsLineName(line, extNames), style = MaterialTheme.typography.bodyLarge)
                            val before = defaultsLineValue(line, wasState, was.extensions)
                            val after = defaultsLineValue(line, nowState, now.extensions)
                            if (after != null) Text(if (before != null && before != after) "$before → $after" else after,
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        },
        confirmButton = {
            Box {
                Button(enabled = lines.isNotEmpty(), onClick = { menu = true }) {
                    Text(stringResource(R.string.def_apply_to))
                    Icon(UiIcons.ExpandMore, contentDescription = null, modifier = Modifier.padding(start = 4.dp))
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.def_to_all, all.size)) }, enabled = all.isNotEmpty(),
                        onClick = { menu = false; apply(all.map { it.packageName }.toSet()) })
                    DropdownMenuItem(text = { Text(stringResource(R.string.def_to_some)) }, enabled = all.isNotEmpty(), onClick = { menu = false; choosing = true })
                    if (!reset) DropdownMenuItem(text = { Text(stringResource(R.string.def_to_new)) }, onClick = { menu = false; AppDefaults.settle(ctx); onDone() })
                }
            }
        },
        dismissButton = { TextButton(onClick = onDone) { Text(stringResource(R.string.main_cancel)) } },
    )
}
