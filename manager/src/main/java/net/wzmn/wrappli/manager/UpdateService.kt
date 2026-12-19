package net.wzmn.wrappli.manager

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log

/**
 * Keeps Wrappli running until "Update all" is done, also when the user goes on to another app:
 * Android may otherwise stop it halfway. The work itself is [ManagerController]'s; this only shows how far it is.
 */
class UpdateService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val strings = LanguageSetting.wrap(this)
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, strings.getString(R.string.main_update_all), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) },
        )
        val done = intent?.getIntExtra(EXTRA_DONE, 0) ?: 0
        val total = intent?.getIntExtra(EXTRA_TOTAL, 0) ?: 0
        val n = Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_stat_listening)
            .setContentTitle(strings.getString(R.string.core_updating, intent?.getStringExtra(EXTRA_LABEL).orEmpty()))
            .setContentText(if (intent?.getBooleanExtra(EXTRA_WAITING, false) == true) strings.getString(R.string.main_confirm_install) else strings.getString(R.string.core_progress_of, done, total)).setProgress(total, done, false)
            .setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false)
            .setContentIntent(PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))
            .build()
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(ID, n)
        if (intent?.getBooleanExtra(EXTRA_STOP, false) == true) stopSelf() else running = true
        return START_NOT_STICKY
    }

    override fun onDestroy() { running = false; super.onDestroy() }

    companion object {
        private var running = false
        private const val EXTRA_STOP = "stop"
        private const val CHANNEL = "updating-apps"
        private const val ID = 4
        private const val EXTRA_DONE = "done"
        private const val EXTRA_TOTAL = "total"
        private const val EXTRA_LABEL = "label"
        private const val EXTRA_WAITING = "waiting"

        /** Refused in the background, if it ever comes to that: the update goes on without it. */
        fun show(ctx: Context, label: String, done: Int, total: Int, waiting: Boolean = false) {
            val i = Intent(ctx, UpdateService::class.java).putExtra(EXTRA_LABEL, label).putExtra(EXTRA_DONE, done).putExtra(EXTRA_TOTAL, total).putExtra(EXTRA_WAITING, waiting)
            runCatching { if (running) ctx.startService(i) else ctx.startForegroundService(i) }.onFailure { Log.w("Wrappli", "update all: $it") }
        }

        /** Told by a start of its own: Android closes an app whose service is stopped before it got to show its notification. */
        fun stop(ctx: Context) { runCatching { ctx.startService(Intent(ctx, UpdateService::class.java).putExtra(EXTRA_STOP, true)) }.onFailure { ctx.stopService(Intent(ctx, UpdateService::class.java)) } }
    }
}
