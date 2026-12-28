package net.wzmn.wrappli.manager

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope

/**
 * The small window that updates one app at that app's request (its menu or pop-up). Not exported:
 * it is reached only through the intent [ShellLinkProvider] hands to the verified app. Builds and
 * installs, then opens the app again on the page it was showing.
 */
class UpdateActivity : ComponentActivity() {
    override fun attachBaseContext(base: android.content.Context) = super.attachBaseContext(LanguageSetting.wrap(base))

    companion object {
        const val EXTRA_PKG = "net.wzmn.wrappli.extra.PKG"
        const val EXTRA_URL = "net.wzmn.wrappli.extra.URL"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        LanguageSetting.direct(this)
        ThemeSetting.load(applicationContext)
        val pkg = intent.getStringExtra(EXTRA_PKG)
        val record = pkg?.let { AppStore.get(this, it) }
        if (pkg == null || record == null) { finish(); return }
        val url = intent.getStringExtra(EXTRA_URL)
        val controller = ManagerController(applicationContext, lifecycleScope)
        setFinishOnTouchOutside(false)

        setContent {
            val ctx = LocalContext.current
            WrappliTheme(colorScheme = appColors(ctx, ThemeSetting.isDark())) {
                LaunchedEffect(Unit) {
                    Installer.events.collect { e ->
                        // Another app's, from "Update all" behind this window.
                        if (e.packageName != null && e.packageName != pkg) return@collect
                        controller.onInstallEvent(e)
                        if (e is InstallEvent.Success && e.packageName == pkg) { AppLauncher.reopen(this@UpdateActivity, pkg, record.startUrl, url); finish() }
                    }
                }
                LaunchedEffect(Unit) { if (savedInstanceState == null) controller.updateFromApp(pkg) }
                val error = controller.lastError
                AlertDialog(
                    onDismissRequest = { if (error != null) finish() },
                    title = { Text(ctx.getString(R.string.core_updating, record.label)) },
                    text = {
                        if (error == null) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                CircularProgressIndicator(Modifier.size(24.dp))
                                Text(controller.message.ifEmpty { ctx.getString(R.string.core_starting) })
                            }
                        } else {
                            Text(error)
                        }
                    },
                    confirmButton = { if (error != null) TextButton(onClick = { finish() }) { Text(ctx.getString(R.string.core_close)) } },
                )
            }
        }
    }
}
