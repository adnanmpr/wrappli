package net.wzmn.wrappli.manager

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.Build
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.Log

/**
 * Auto refresh of closed apps with the battery saver on, for the apps set to it
 * ([AppRecord.autoRefreshSaver]). Android then runs none of an app's own jobs in the background and
 * gives it no network. Wrappli, when the user exempted it from battery optimization, still may run:
 * it becomes a foreground service for the moment and binds to each app in turn ([PushHold]), which
 * refreshes itself meanwhile (shell `AutoRefresh.refreshForSaver`). With the saver off the apps' own
 * jobs do it, and this does nothing.
 */
object SaverRefresh {
    private const val JOB = 7411
    private const val ACTION = "net.wzmn.wrappli.shell.action.REFRESH"
    private const val TOKEN = "refresh:"
    /** Android's shortest time between background refreshes. */
    private const val LEAST_SECONDS = 900
    /** Android starts periodic jobs a little early or late. */
    private const val SLACK_MS = 2 * 60_000L

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("saverRefresh", Context.MODE_PRIVATE)

    private fun wanted(ctx: Context) = AppStore.all(ctx).filter { it.autoRefresh && it.autoRefreshBackground && it.autoRefreshSaver }

    /** Turns the job on or off, as the apps' settings need. */
    fun schedule(ctx: Context) {
        val jobs = ctx.getSystemService(JobScheduler::class.java) ?: return
        if (wanted(ctx).isEmpty()) { jobs.cancel(JOB); return }
        if (jobs.getPendingJob(JOB) != null) return
        jobs.schedule(
            JobInfo.Builder(JOB, ComponentName(ctx, SaverRefreshJob::class.java))
                .setPeriodic(LEAST_SECONDS * 1000L).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).build(),
        )
    }

    /** The apps whose time has come; none while the saver is off, or Wrappli may not run in the background. */
    internal fun due(ctx: Context): List<String> {
        if (!ctx.getSystemService(PowerManager::class.java).isPowerSaveMode || !PushListenerService.mayRunInBackground(ctx)) return emptyList()
        val now = System.currentTimeMillis()
        return wanted(ctx).filter { r ->
            val since = now - prefs(ctx).getLong(r.packageName, 0)
            (since < 0 || since >= maxOf(r.autoRefreshEvery, LEAST_SECONDS) * 1000L - SLACK_MS) && PushListenerService.isInstalled(ctx, r.packageName)
        }.map { it.packageName }
    }

    /** Refreshes one app; [done] when it says it has finished, or after its time is up. */
    internal fun refresh(ctx: Context, pkg: String, done: () -> Unit) {
        prefs(ctx).edit().putLong(pkg, System.currentTimeMillis()).apply()
        Log.i("Wrappli", "refresh with the battery saver on: $pkg")
        PushHold.hold(ctx, pkg, TOKEN + pkg, ended = done) {
            ctx.sendBroadcast(Intent(ACTION).setClassName(pkg, SiteReports.READ_SITE_RECEIVER))
        }
    }

    /** The app has finished. */
    fun finished(pkg: String) = PushHold.release(TOKEN + pkg)
}

class SaverRefreshJob : JobService() {
    private var stopped = false

    override fun onStartJob(params: JobParameters): Boolean {
        val due = runCatching { SaverRefresh.due(this) }.getOrDefault(emptyList())
        if (due.isEmpty()) return false
        val started = runCatching { startForegroundService(Intent(this, SaverRefreshService::class.java)) }
            .onFailure { Log.w("Wrappli", "refresh with the battery saver on: $it") }.isSuccess
        if (!started) return false
        // A moment for the service to be in the foreground: only then do the apps get the network.
        Handler(Looper.getMainLooper()).postDelayed({ next(params, ArrayDeque(due)) }, 500)
        return true
    }

    /** One after another: each loads a page. */
    private fun next(params: JobParameters, left: ArrayDeque<String>) {
        val pkg = if (stopped) null else left.removeFirstOrNull()
        if (pkg == null) {
            stopService(Intent(this, SaverRefreshService::class.java))
            if (!stopped) jobFinished(params, false)
        } else SaverRefresh.refresh(applicationContext, pkg) { next(params, left) }
    }

    override fun onStopJob(params: JobParameters): Boolean { stopped = true; return false }
}

/** Keeps Wrappli in the foreground while [SaverRefreshJob] works; Android shows its notification only if it takes long. */
class SaverRefreshService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.refresh_auto), NotificationManager.IMPORTANCE_MIN).apply { setShowBadge(false) },
        )
        val n = Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_stat_listening)
            .setContentTitle(getString(R.string.refresh_auto)).setShowWhen(false).build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(2, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(2, n)
        return START_NOT_STICKY
    }

    private companion object {
        const val CHANNEL = "saver-refresh"
    }
}
