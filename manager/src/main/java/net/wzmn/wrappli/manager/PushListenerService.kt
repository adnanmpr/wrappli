package net.wzmn.wrappli.manager

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import java.security.MessageDigest
import net.wzmn.wrappli.apkengine.PackageNames

/**
 * Keeps [MozillaPush] connected: a foreground service (Android stops background connections
 * otherwise), with its own silent notification. Runs only while turned on and some app is registered.
 */
class PushListenerService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!MozillaPush.enabled(this) || MozillaPush.registrations(this).isEmpty()) { stopSelf(); return START_NOT_STICKY }
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.core_listen_title), NotificationManager.IMPORTANCE_MIN).apply {
                description = getString(R.string.core_listen_channel_desc)
                // A notification that is always there would keep a dot on Wrappli's icon for good.
                setShowBadge(false)
            })
            // The first channel showed that dot, and a channel's badge cannot be changed once made.
            nm.deleteNotificationChannel(OLD_CHANNEL)
        }
        val count = MozillaPush.registrations(this).map { it.app }.distinct().size
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).setAction(MainActivity.ACTION_NOTIFICATIONS), PendingIntent.FLAG_IMMUTABLE,
        )
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_listening)
            .setContentTitle(getString(R.string.core_listen_title))
            .setContentText(resources.getQuantityString(R.plurals.core_listen_for_apps, count, count))
            .setContentIntent(open)
            .setOngoing(true)
            .setShowWhen(false)
            .build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(1, n)
        MozillaPush.start(this)
        return START_STICKY
    }

    override fun onDestroy() {
        MozillaPush.stop(this)
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "listener-quiet"
        private const val OLD_CHANNEL = "listener"

        fun start(ctx: Context) {
            if (!MozillaPush.enabled(ctx) || MozillaPush.registrations(ctx).isEmpty()) return
            runCatching { ctx.startForegroundService(Intent(ctx, PushListenerService::class.java)) }
                .onFailure { Log.w("Wrappli", "push listener: cannot start: $it") }
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, PushListenerService::class.java))
            MozillaPush.stop(ctx)
        }

        /** A generated app signed with our key: only those may register. */
        fun isOurApp(ctx: Context, pkg: String?): Boolean {
            if (pkg == null || !PackageNames.isApp(pkg)) return false
            val key = KeyRepository.existing(ctx) ?: return false
            val sha = MessageDigest.getInstance("SHA-256").digest(key.certificate.encoded)
            return ctx.packageManager.hasSigningCertificate(pkg, sha, PackageManager.CERT_INPUT_SHA256)
        }

        fun isInstalled(ctx: Context, pkg: String) =
            runCatching { ctx.packageManager.getPackageInfo(pkg, 0) }.isSuccess

        /** Android lets Wrappli run in the background (or it would end the connection). */
        fun mayRunInBackground(ctx: Context) =
            ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)
    }
}

/**
 * Push registrations from our apps (any other app is refused). Our apps built since note
 * [LegacyPushNames.SINCE_NOTE] use Wrappli's own action names; older ones the standard UnifiedPush
 * names, which [PushDistributorLegacyReceiver] answers while such an app is installed.
 */
open class PushDistributorReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val token = intent.getStringExtra("token") ?: return
        val pi = if (android.os.Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra("pi", PendingIntent::class.java)
            else @Suppress("DEPRECATION") intent.getParcelableExtra<PendingIntent>("pi")
        val app = pi?.creatorPackage ?: intent.getStringExtra("application")
        val register = intent.action == ACTION_REGISTER || intent.action == "org.unifiedpush.android.distributor.REGISTER"
        if (!PushListenerService.isOurApp(context, app)) {
            Log.w("Wrappli", "push listener: refused a registration from $app")
            // Say no at once, so the app does not wait and can use another distributor.
            if (register && app != null) context.sendBroadcast(Intent("org.unifiedpush.android.connector.REGISTRATION_FAILED").setPackage(app).putExtra("token", token))
            return
        }
        if (register) {
            if (MozillaPush.enabled(context)) {
                MozillaPush.register(context, app!!, token, intent.getStringExtra("vapid"), intent.getStringExtra("message") ?: "", intent.getStringExtra("wrappliScope"))
            } else {
                context.sendBroadcast(Intent("org.unifiedpush.android.connector.REGISTRATION_FAILED").setPackage(app).putExtra("token", token))
            }
        } else MozillaPush.unregister(context, token)
    }

    companion object {
        const val ACTION_REGISTER = "net.wzmn.wrappli.action.PUSH_REGISTER"
    }
}

/** The same, under the standard UnifiedPush names; enabled only while an older app needs it. */
class PushDistributorLegacyReceiver : PushDistributorReceiver()

/**
 * Turns the standard UnifiedPush names on while an installed app of ours was built before it
 * used Wrappli's own names, and off once none is left. With them on, other apps (DAVx⁵…) list
 * Wrappli as a push distributor, which it is not for them.
 */
object LegacyPushNames {
    /** The first [TemplateNotes] note whose apps use Wrappli's own names. */
    const val SINCE_NOTE = 42

    fun update(ctx: Context) {
        val needed = AppStore.all(ctx).any { it.notesSeen < SINCE_NOTE && PushListenerService.isInstalled(ctx, it.packageName) }
        val state = if (needed) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        val c = android.content.ComponentName(ctx, PushDistributorLegacyReceiver::class.java)
        if (ctx.packageManager.getComponentEnabledSetting(c) == state) return
        ctx.packageManager.setComponentEnabledSetting(c, state, PackageManager.DONT_KILL_APP)
        Log.i("Wrappli", "push: standard UnifiedPush names " + if (needed) "on" else "off")
    }
}

/** After a restart of the phone (or of Wrappli itself, after an update): listen again. */
class PushBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        // Right after an update too: older apps find Wrappli by the standard names at once.
        runCatching { LegacyPushNames.update(context) }
        PushListenerService.start(context)
        runCatching { SaverRefresh.schedule(context) }
        // The page rules in the form the apps of this version map.
        runCatching { AdBlock.makeRules(context) }
        runCatching { SelfUpdate.schedule(context); SelfUpdate.load(context) }
    }
}

/**
 * A site in one of the apps wants push notifications and Wrappli's listener is off: ask the user.
 * Turning it on needs Android's notification permission (for the listener's own notification) and
 * the exemption from battery optimization (or Android ends the connection). The app's page waits
 * for the answer; its subscription goes on right after.
 */
class PushSetupActivity : ComponentActivity() {
    override fun attachBaseContext(base: android.content.Context) = super.attachBaseContext(LanguageSetting.wrap(base))

    private var step by mutableStateOf(Step.ASK)

    private enum class Step { ASK, BATTERY_REFUSED }

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { askBattery() }
    private val battery = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (PushListenerService.mayRunInBackground(this)) done() else step = Step.BATTERY_REFUSED
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!PushListenerService.isOurApp(this, callingActivity?.packageName)) { setResult(RESULT_CANCELED); finish(); return }
        if (MozillaPush.enabled(this) && PushListenerService.mayRunInBackground(this)) { setResult(RESULT_OK); finish(); return }
        ThemeSetting.load(applicationContext)
        setFinishOnTouchOutside(false)
        val site = intent.getStringExtra(EXTRA_SITE)?.takeIf { it.isNotBlank() } ?: getString(R.string.core_a_site)
        setContent {
            val ctx = LocalContext.current
            WrappliTheme(colorScheme = appColors(ctx, ThemeSetting.isDark())) {
                when (step) {
                    Step.ASK -> AlertDialog(
                        onDismissRequest = ::refuse,
                        icon = { Icon(UiIcons.Bell, contentDescription = null) },
                        title = { Text(getString(R.string.core_push_dialog_title, site)) },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text(getString(R.string.core_push_dialog_text, site), style = MaterialTheme.typography.bodyLarge)
                                Point(UiIcons.Link, getString(R.string.core_push_point_connection))
                                Point(UiIcons.Lock, getString(R.string.core_push_point_encrypted))
                                Point(UiIcons.Battery, getString(R.string.core_push_point_battery))
                            }
                        },
                        confirmButton = { TextButton(onClick = ::turnOn) { Text(getString(R.string.core_turn_on)) } },
                        dismissButton = { TextButton(onClick = ::refuse) { Text(getString(R.string.core_not_now)) } },
                    )
                    Step.BATTERY_REFUSED -> AlertDialog(
                        onDismissRequest = ::refuse,
                        icon = { Icon(UiIcons.Battery, contentDescription = null) },
                        title = { Text(getString(R.string.core_not_turned_on)) },
                        text = { Text(getString(R.string.core_battery_refused)) },
                        confirmButton = { TextButton(onClick = ::askBattery) { Text(getString(R.string.core_try_again)) } },
                        dismissButton = { TextButton(onClick = ::refuse) { Text(getString(R.string.core_not_now)) } },
                    )
                }
            }
        }
    }

    @Composable
    private fun Point(icon: ImageVector, text: String) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(icon, contentDescription = null, modifier = Modifier.padding(top = 2.dp).size(18.dp), tint = MaterialTheme.colorScheme.primary)
            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    private fun turnOn() {
        if (android.os.Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notificationPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        } else askBattery()
    }

    @Suppress("BatteryLife")
    private fun askBattery() {
        if (PushListenerService.mayRunInBackground(this)) { done(); return }
        battery.launch(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
    }

    private fun refuse() { setResult(RESULT_CANCELED); finish() }

    private fun done() {
        MozillaPush.setEnabled(this, true)
        setResult(RESULT_OK)
        finish()
    }

    companion object {
        const val EXTRA_SITE = "site"
    }
}
