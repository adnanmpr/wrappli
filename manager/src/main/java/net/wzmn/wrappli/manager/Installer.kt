package net.wzmn.wrappli.manager

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import java.io.File

sealed interface InstallEvent {
    val packageName: String?
    data class NeedsConfirmation(override val packageName: String?, val confirm: Intent) : InstallEvent
    data class Success(override val packageName: String?, val uninstalled: Boolean = false) : InstallEvent
    /** @param status Android's ([PackageInstaller.STATUS_FAILURE_ABORTED]: the user cancelled), 0 when not from Android. */
    data class Failure(override val packageName: String?, val message: String, val status: Int = 0) : InstallEvent
}

/** Installs generated APKs through a PackageInstaller session. */
object Installer {
    private val _events = MutableSharedFlow<InstallEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<InstallEvent> = _events

    internal fun emit(event: InstallEvent) = _events.tryEmit(event)

    fun install(context: Context, apk: File, packageName: String) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(packageName)
            // As an app store does: launchers that add new apps to the home screen ("Add app
            // icons to Home screen") do it only for installs the user asked for.
            setInstallReason(PackageManager.INSTALL_REASON_USER)
            setSize(apk.length())
            // Lets updates of apps we installed go through without a prompt, where the system allows it.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
        }
        val sessionId = installer.createSession(params)
        installer.openSession(sessionId).use { session ->
            session.openWrite("base.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val intent = Intent(context, InstallReceiver::class.java).putExtra(EXTRA_PKG, packageName)
            // Mutable: the system adds the status extras. Safe because the intent is explicit.
            val pending = PendingIntent.getBroadcast(
                context, sessionId, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
            )
            session.commit(pending.intentSender)
        }
    }

    fun uninstall(context: Context, packageName: String) {
        val intent = Intent(context, InstallReceiver::class.java)
            .putExtra(EXTRA_PKG, packageName)
            .putExtra(EXTRA_UNINSTALL, true)
        val pending = PendingIntent.getBroadcast(
            context, packageName.hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
        )
        context.packageManager.packageInstaller.uninstall(packageName, pending.intentSender)
    }

    internal const val EXTRA_PKG = "net.wzmn.wrappli.PKG"
    internal const val EXTRA_UNINSTALL = "net.wzmn.wrappli.UNINSTALL"
}

class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pkg = intent.getStringExtra(PackageInstaller.EXTRA_PACKAGE_NAME) ?: intent.getStringExtra(Installer.EXTRA_PKG)
        val uninstall = intent.getBooleanExtra(Installer.EXTRA_UNINSTALL, false)
        val event = when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, Int.MIN_VALUE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                confirm?.let { InstallEvent.NeedsConfirmation(pkg, it) }
                    ?: InstallEvent.Failure(pkg, context.getString(R.string.core_installer_no_intent))
            }
            PackageInstaller.STATUS_SUCCESS -> {
                if (uninstall && pkg != null) { AppStore.delete(context, pkg); AppUsage.forget(context, pkg) }
                // An app from a restored backup: its site decisions and text size, kept for it.
                if (!uninstall && pkg != null) { val app = context.applicationContext; Thread { Backups.applyPendingSiteData(app, pkg) }.start() }
                AppsWidget.refresh(context)
                InstallEvent.Success(pkg, uninstalled = uninstall)
            }
            else -> InstallEvent.Failure(
                pkg,
                intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: context.getString(R.string.core_install_status, status),
                status,
            )
        }
        Installer.emit(event)
    }
}
