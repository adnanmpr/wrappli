package net.wzmn.wrappli.shell

import android.app.Activity
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.webkit.CookieManager
import android.webkit.WebView

/**
 * Loads the page again by itself every so often, while the app is on the screen (unless set to
 * refresh only while it is not, [ShellConfig.autoRefreshHidden]): for pages that do
 * not update themselves (a dashboard, a queue number). Set in Wrappli; started and stopped from the
 * app's menu. It waits while the page is in use: touched or scrolled in the last seconds, text being
 * typed, something playing, or [busy] (a window, search or full screen over the page).
 */
class AutoRefresh(
    private val activity: Activity,
    private val web: WebView,
    private val config: () -> ShellConfig,
    private val busy: () -> Boolean,
    private val beforeReload: () -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private var loaded = SystemClock.elapsedRealtime()
    private var used = 0L
    private var resumed = false

    val isOn get() = isOn(activity, config())

    fun setOn(on: Boolean) {
        prefs(activity).edit().putBoolean(KEY, on).apply()
        loaded = SystemClock.elapsedRealtime()
        schedule(activity, config())
        next()
    }

    fun onResume() { resumed = true; visible = true; live = this; next() }

    fun onPause() { resumed = false; visible = false; next() }

    fun closed() { main.removeCallbacks(tick); if (live === this) live = null }

    /** The page was touched, or a key pressed. */
    fun onUsed() { used = SystemClock.elapsedRealtime() }

    fun onPageStarted() { loaded = SystemClock.elapsedRealtime(); next() }

    /** Set to refresh only while the app is not on the screen: never under the user's eyes. */
    private val hidden get() = config().autoRefreshHidden

    /** Whether a refresh may happen now: on the screen, or (with [hidden]) only off it. */
    private val now get() = isOn && hidden != resumed

    private fun next() {
        main.removeCallbacks(tick)
        if (!now) return
        val every = loaded + config().autoRefreshEvery * 1000L
        val due = if (hidden) every else maxOf(every, used + QUIET_MS)
        main.postDelayed(tick, (due - SystemClock.elapsedRealtime()).coerceAtLeast(500))
    }

    /** Android's job in the background ([RefreshJob]) found this screen alive: its own page is loaded again too. */
    internal fun fromJob() = main.post { if (now && hidden) reload() }

    private fun reload() {
        web.evaluateJavascript(IN_USE) { r ->
            if (!now) return@evaluateJavascript
            if (r == "true") main.postDelayed(tick, RETRY_MS)
            else { loaded = SystemClock.elapsedRealtime(); beforeReload(); web.reload(); next() }
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            if (!now) return
            if (!hidden) {
                if (SystemClock.elapsedRealtime() < used + QUIET_MS) { next(); return }
                if (busy()) { main.postDelayed(this, RETRY_MS); return }
            }
            reload()
        }
    }

    companion object {
        private const val KEY = "autoRefreshOn"
        private const val QUIET_MS = 10_000L
        private const val RETRY_MS = 5_000L
        private const val JOB = 7301
        private const val KEY_SAVER = "autoRefreshSaverLast"
        private const val SAVER_LEAST_MS = 10 * 60_000L

        /** The app is on the screen: no need for a refresh in the background. */
        @Volatile internal var visible = false

        /** The app's screen, while it exists (for [RefreshJob]). */
        @Volatile internal var live: AutoRefresh? = null

        private fun prefs(c: Context) = c.getSharedPreferences("wrappli", Context.MODE_PRIVATE)

        fun isOn(c: Context, config: ShellConfig) = config.autoRefresh && prefs(c).getBoolean(KEY, true)

        /** Asks Android for the refresh in the background, or takes it back. Android allows 15 minutes at the least. */
        fun schedule(c: Context, config: ShellConfig) {
            val jobs = c.getSystemService(JobScheduler::class.java) ?: return
            if (!isOn(c, config) || !config.autoRefreshBackground) { jobs.cancel(JOB); return }
            val every = maxOf(config.autoRefreshEvery * 1000L, JobInfo.getMinPeriodMillis())
            // Asked again with the same time, Android would start counting from zero.
            if (jobs.getPendingJob(JOB)?.intervalMillis == every) return
            jobs.schedule(JobInfo.Builder(JOB, ComponentName(c, RefreshJob::class.java))
                .setPeriodic(every).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).build())
        }

        /**
         * Wrappli's request, with the battery saver on (manager `SaverRefresh`), which holds this app
         * meanwhile so it has the network. Anyone may send it, so it counts only when the app is set
         * to it and some minutes have passed. Wrappli is told when it is over.
         */
        fun refreshForSaver(c: Context) {
            val config = ShellConfig.load(c)
            val done = { kotlin.concurrent.thread(name = "wrappli-refreshed") { ManagerLink(c, config).call("refreshed") }; Unit }
            val now = System.currentTimeMillis()
            val since = now - prefs(c).getLong(KEY_SAVER, 0)
            if (visible || !isOn(c, config) || !config.autoRefreshBackground || !config.autoRefreshSaver || since in 0 until SAVER_LEAST_MS) { done(); return }
            prefs(c).edit().putLong(KEY_SAVER, now).apply()
            BackgroundRead(c) { CookieManager.getInstance().flush(); done() }.start()
        }

        /** Text is being written, or sound or video plays. */
        private const val IN_USE = "(function(){var a=document.activeElement;" +
            "if(a&&(a.isContentEditable||/^(TEXTAREA|INPUT)$/.test(a.tagName)&&!/^(button|submit|checkbox|radio|image|reset)$/.test(a.type)&&a.value))return true;" +
            "return [].some.call(document.querySelectorAll('video,audio'),function(m){return !m.paused&&!m.ended&&!m.muted;});})()"
    }
}

/**
 * The start page loaded out of sight with the app's cookies ([BackgroundRead]), so sites that sign
 * out after a while without use see the app in use.
 */
class RefreshJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        if (AutoRefresh.visible || !AutoRefresh.isOn(this, ShellConfig.load(this))) return false
        AutoRefresh.live?.fromJob()
        BackgroundRead(applicationContext) {
            CookieManager.getInstance().flush()
            jobFinished(params, false)
        }.start()
        return true
    }

    override fun onStopJob(params: JobParameters) = false
}
