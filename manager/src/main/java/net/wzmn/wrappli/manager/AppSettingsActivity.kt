package net.wzmn.wrappli.manager

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope

/**
 * An app's settings, opened from its own menu and shown over it (in the app's task: Back returns
 * to the app). Not exported: reached only through the intent [ShellLinkProvider] hands to the
 * verified app. Settings the app takes without a new APK reach it at once; the rest are built
 * and installed, and the app opens again.
 */
class AppSettingsActivity : ComponentActivity() {
    override fun attachBaseContext(base: android.content.Context) = super.attachBaseContext(LanguageSetting.wrap(base))

    companion object {
        const val EXTRA_PKG = "net.wzmn.wrappli.extra.PKG"
        const val EXTRA_URL = "net.wzmn.wrappli.extra.URL"
        /** Opened on one group of settings: "media". */
        const val EXTRA_PAGE = "net.wzmn.wrappli.extra.PAGE"
        /** Opened from the app's greyed "Block ads": Wrappli's ad blocking screen first. */
        const val EXTRA_AD_BLOCK = "net.wzmn.wrappli.extra.AD_BLOCK"
    }

    private var controller: ManagerController? = null

    /**
     * Opened from an app with a language of its own: its settings in that language, not Wrappli's (owner,
     * 2026-12-22: a Hebrew LinkedIn app showed English settings). Null: Wrappli's.
     */
    private var appResources: android.content.res.Resources? = null
    private var appConfig: android.content.res.Configuration? = null

    override fun getResources(): android.content.res.Resources = appResources ?: super.getResources()

    override fun onResume() {
        super.onResume()
        controller?.installPermissionBack()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        LanguageSetting.direct(this)
        enableEdgeToEdge()
        ThemeSetting.load(applicationContext)
        val pkg = intent.getStringExtra(EXTRA_PKG)
        val record = pkg?.let { AppStore.get(this, it) }
        if (pkg == null || record == null) { finish(); return }
        val url = intent.getStringExtra(EXTRA_URL)
        if (record.language.isNotEmpty()) {
            val conf = android.content.res.Configuration(super.getResources().configuration)
            conf.setLocales(android.os.LocaleList(java.util.Locale.forLanguageTag(record.language)))
            appConfig = conf
            appResources = createConfigurationContext(conf).resources
        }
        val fromAdBlock = intent.getBooleanExtra(EXTRA_AD_BLOCK, false)
        AdBlockNav.open = fromAdBlock
        val controller = ManagerController(applicationContext, lifecycleScope)
        this.controller = controller
        controller.refresh()
        controller.startEdit(record)

        setContent { AppLanguage(appConfig) {
            val ctx = LocalContext.current
            WrappliTheme(colorScheme = appColors(ctx, ThemeSetting.isDark())) {
                Surface(Modifier.fillMaxSize()) {
                    InstallPermissionDialog(controller)
                    LaunchedEffect(Unit) {
                        Installer.events.collect { e ->
                            controller.onInstallEvent(e)
                            if (e is InstallEvent.Success && e.packageName == pkg) {
                                AppStore.get(ctx, pkg)?.let { AppLauncher.reopen(this@AppSettingsActivity, pkg, it.startUrl, url) }
                                finish()
                            }
                        }
                    }
                    val e = controller.edit
                    // Back while the app is being installed: wait for it here, or the install would stop with this screen.
                    var leaving by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
                    val motion = androidx.compose.runtime.remember { Motion.on() }
                    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
                    // Wrappli's ad blocking over the settings (from Privacy): the same slide as between the settings' pages.
                    androidx.compose.animation.AnimatedContent(AdBlockNav.open, transitionSpec = { sharedAxis(targetState, motion, rtl) }, label = "adBlock") { adBlock ->
                    if (adBlock) {
                        AdBlockScreen { if (fromAdBlock) finish() else AdBlockNav.open = false }
                    } else if (e != null && !leaving) {
                        EditScreen(controller, e, openOn = intent.getStringExtra(EXTRA_PAGE), onBack = { if (controller.locked(pkg)) leaving = true else finish() }, onOpenWrappli = {
                            startActivity(android.content.Intent(this@AppSettingsActivity, MainActivity::class.java)
                                .setAction(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_LAUNCHER)
                                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                            finish()
                        })
                    } else if (controller.busy) {
                        // Saved what needs the app built again: wait for the install, then the app opens.
                        androidx.activity.compose.BackHandler { }
                        Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically)) {
                            CircularProgressIndicator()
                            Text(controller.message)
                        }
                    } else {
                        LaunchedEffect(Unit) {
                            if (leaving) controller.lastError?.let { android.widget.Toast.makeText(ctx, it, android.widget.Toast.LENGTH_LONG).show() }
                            finish()
                        }
                    }
                    }
                }
            }
        } }
    }
}

/** [conf]'s language and direction for what is inside (strings come from the activity's resources). */
@androidx.compose.runtime.Composable
private fun AppLanguage(conf: android.content.res.Configuration?, content: @androidx.compose.runtime.Composable () -> Unit) {
    if (conf == null) { content(); return }
    val dir = if (conf.layoutDirection == android.view.View.LAYOUT_DIRECTION_RTL) androidx.compose.ui.unit.LayoutDirection.Rtl else androidx.compose.ui.unit.LayoutDirection.Ltr
    androidx.compose.runtime.CompositionLocalProvider(
        androidx.compose.ui.platform.LocalConfiguration provides conf,
        androidx.compose.ui.platform.LocalLayoutDirection provides dir,
        content = content,
    )
}
