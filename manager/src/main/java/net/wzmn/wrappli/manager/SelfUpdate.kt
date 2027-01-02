package net.wzmn.wrappli.manager

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.concurrent.thread

/**
 * New versions of Wrappli itself: once a day, unless turned off, it reads the latest release on GitHub, and tells
 * about a newer one in a notification of its own channel and on the home screen. Installed by an app store it starts
 * off; F-Droid's users are asked once if they want it ([UpdateQuestion]).
 * Nothing is downloaded or installed until the user says so; Android then accepts the file only if
 * it is signed with the same key.
 */
object SelfUpdate {
    private const val LATEST = "https://api.github.com/repos/arikw/wrappli/releases/latest"
    /** Every release, pre-releases too (latest leaves them out), newest first. */
    private const val ALL = "https://api.github.com/repos/arikw/wrappli/releases?per_page=15"
    private const val CHANNEL = "app-update"
    private const val NOTIFICATION = 2
    private const val JOB = 1
    private const val DAY_MS = 24 * 60 * 60 * 1000L
    private const val MAX_APK = 100L * 1024 * 1024

    /** F-Droid's own app and others that install from it: nothing is checked without the user's yes, so they are asked. */
    private val FDROID = listOf("org.fdroid.", "com.looker.droidify", "com.machiav3lli.fdroid")

    /** App stores that tell about new versions themselves: installed by one, the check starts off. */
    private val STORES = FDROID + listOf(
        "dev.imranr.obtainium", "com.aurora.", "app.accrescent.client",
        "com.android.vending", "com.samsung.android.vending", "com.sec.android.app.samsungapps",
    )

    class Release(val version: String, val notes: String, val url: String, val sha256: String?)

    /** @param percent of a download; null when none runs. */
    /**
     * @param percent of a download; null when none runs.
     * @param waiting handed to Android, which has not answered yet (it may ask the user, or check the file first).
     */
    class State(val available: Release? = null, val checking: Boolean = false, val percent: Int? = null, val checked: Boolean = false, val error: String? = null, val waiting: Boolean = false) {
        val busy get() = checking || percent != null || waiting
    }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("selfUpdate", Context.MODE_PRIVATE)

    /** A version inside a text: "0.1.14-beta.5" keeps its order in right-to-left languages. */
    fun ltr(version: String) = "\u2066$version\u2069"

    fun installedVersion(ctx: Context): String =
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName.orEmpty()

    /** On, unless the user turned it off or Wrappli came from an app store. */
    fun enabled(ctx: Context): Boolean {
        val p = prefs(ctx)
        if (!p.contains("enabled")) p.edit().putBoolean("enabled", !isStore(installer(ctx))).apply()
        return p.getBoolean("enabled", true)
    }

    fun isStore(installer: String?) = isOneOf(installer, STORES)
    fun isFDroid(installer: String?) = isOneOf(installer, FDROID)
    private fun isOneOf(installer: String?, names: List<String>) =
        installer != null && names.any { installer == it || installer.startsWith(it.trimEnd('.') + ".") }

    private fun installer(ctx: Context): String? = runCatching {
        if (Build.VERSION.SDK_INT >= 30) ctx.packageManager.getInstallSourceInfo(ctx.packageName).installingPackageName
        else @Suppress("DEPRECATION") ctx.packageManager.getInstallerPackageName(ctx.packageName)
    }.getOrNull()

    /** The first run ever, or the question was closed without an answer: not (again) in this run. */
    private var firstRun = false
    private var closed by mutableStateOf(false)

    /** Is it time for the question (F-Droid's users only)? A new user first makes an app, or comes back another time. */
    fun shouldAsk(ctx: Context, hasApps: Boolean) =
        !closed && (hasApps || !firstRun) && !prefs(ctx).getBoolean("asked", false) && !enabled(ctx) && isFDroid(installer(ctx))

    fun closeQuestion() { closed = true }

    /** Pre-releases (test versions) are offered too (owner, 2026-12-19). Off unless chosen. */
    fun preReleases(ctx: Context): Boolean = prefs(ctx).getBoolean("preReleases", false)

    fun setPreReleases(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean("preReleases", on).remove("latest").remove("told").apply()
        check(ctx)
    }

    fun setEnabled(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean("enabled", on).putBoolean("asked", true).apply()
        closed = true
        schedule(ctx)
        if (on) check(ctx)
        else ctx.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION)
    }

    /** Wrappli started, was updated, or the phone restarted: the daily check as the user set it. */
    fun schedule(ctx: Context) {
        val app = ctx.applicationContext
        if (!prefs(app).contains("opened")) {
            firstRun = !prefs(app).contains("enabled")
            prefs(app).edit().putBoolean("opened", true).apply()
        }
        val jobs = app.getSystemService(JobScheduler::class.java)
        if (!enabled(app)) { jobs.cancel(JOB); return }
        makeChannel(app)
        if (jobs.getPendingJob(JOB) != null) return
        jobs.schedule(
            JobInfo.Builder(JOB, ComponentName(app, SelfUpdateJob::class.java))
                .setPeriodic(DAY_MS).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).build(),
        )
    }

    /** What the last check found, as long as it is newer than what is installed now. */
    fun load(ctx: Context) {
        cleanUp(ctx)
        val found = prefs(ctx).getString("latest", null)?.let { runCatching { read(JSONObject(it)) }.getOrNull() }
            ?.takeIf { newer(it.version, installedVersion(ctx)) }
        if (found == null) ctx.getSystemService(NotificationManager::class.java).cancel(NOTIFICATION)
        if (!_state.value.busy) _state.value = State(available = found, checked = _state.value.checked, error = _state.value.error)
    }

    /** From the screen: asks GitHub now. */
    fun check(ctx: Context) {
        val app = ctx.applicationContext
        if (_state.value.busy) return
        _state.value = State(available = _state.value.available, checking = true)
        thread(name = "update-check") {
            val error = runCatching { ask(app) }.exceptionOrNull()
            _state.value = State(checked = error == null, error = error?.let { strings(app).getString(R.string.upd_failed, it.localizedMessage ?: it.javaClass.simpleName) })
            load(app)
        }
    }

    /** From the daily job, on a worker thread; false: try again later. */
    internal fun daily(ctx: Context): Boolean {
        if (!enabled(ctx)) return true
        val r = runCatching { ask(ctx) }.onFailure { Log.i("Wrappli", "update check: $it") }.getOrElse { return false }
        load(ctx)
        // Once for each version.
        if (r != null && newer(r.version, installedVersion(ctx)) && prefs(ctx).getString("told", null) != r.version) {
            tell(ctx, r)
            prefs(ctx).edit().putString("told", r.version).apply()
        }
        return true
    }

    private fun ask(ctx: Context): Release? {
        fun get(url: String) = open(url).use { c -> c.inputStream.use { it.readBytes() }.toString(Charsets.UTF_8) }
        fun hasApk(o: JSONObject) = o.optJSONArray("assets")?.let { a -> (0 until a.length()).any { a.getJSONObject(it).getString("name").endsWith(".apk") } } == true
        val json = if (preReleases(ctx)) {
            // The newest by its number, a pre-release or not.
            val all = org.json.JSONArray(get(ALL)).let { a -> (0 until a.length()).map(a::getJSONObject) }
                .filter { !it.optBoolean("draft") && hasApk(it) }
            all.fold(null as JSONObject?) { best, o ->
                if (best == null || newer(o.getString("tag_name").removePrefix("v"), best.getString("tag_name").removePrefix("v"))) o else best
            } ?: return null
        } else JSONObject(get(LATEST))
        val apk = json.getJSONArray("assets").let { a -> (0 until a.length()).map(a::getJSONObject) }
            .firstOrNull { it.getString("name").endsWith(".apk") } ?: return null
        val found = JSONObject()
            .put("version", json.getString("tag_name").removePrefix("v"))
            .put("notes", json.optString("body").replace("\r", "").trim().take(5000))
            .put("url", apk.getString("browser_download_url"))
            .put("sha256", apk.optString("digest").removePrefix("sha256:").takeIf { it.length == 64 })
        val r = read(found)
        check(r.url.startsWith("https://github.com/arikw/wrappli/")) { "unexpected address" }
        prefs(ctx).edit().putString("latest", found.toString()).apply()
        return r
    }

    private fun read(o: JSONObject) = Release(o.getString("version"), o.optString("notes"), o.getString("url"), o.optString("sha256").takeIf { it.isNotEmpty() })

    /** Downloads the new version and hands it to Android to install; progress and errors in [state]. */
    fun install(ctx: Context) {
        val app = ctx.applicationContext
        val r = _state.value.available ?: return
        if (_state.value.busy) return
        _state.value = State(available = r, percent = 0)
        thread(name = "update-download") {
            // Kept until Wrappli is updated ([cleanUp]): a second try does not download it again.
            val file = File(app.cacheDir, "wrappli-${r.version.replace(Regex("[^0-9A-Za-z.-]"), "_")}.apk")
            val error = runCatching {
                if (!file.exists() || !sameFile(r, file)) download(r, file) { _state.value = State(available = r, percent = it) }
                val got = app.packageManager.getPackageArchiveInfo(file.path, 0)
                check(got != null && got.packageName == app.packageName && got.longVersionCode > app.packageManager.getPackageInfo(app.packageName, 0).longVersionCode) {
                    strings(app).getString(R.string.upd_bad_file)
                }
                Installer.install(app, file, app.packageName)
            }.exceptionOrNull()
            if (error != null) {
                file.delete()
                _state.value = State(available = r, error = error.localizedMessage ?: error.javaClass.simpleName)
                return@thread
            }
            // Android answers when it has installed (Wrappli is then restarted) or refused ([failed]).
            // No answer in a minute: the button comes back, the same file is offered again.
            _state.value = State(available = r, waiting = true)
            val shown = _state.value
            Thread.sleep(60_000)
            if (_state.value === shown) _state.value = State(available = r)
        }
    }

    private fun sameFile(r: Release, file: File): Boolean = runCatching {
        if (r.sha256 == null) return false
        val sha = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { i -> val b = ByteArray(64 * 1024); while (true) { val n = i.read(b); if (n < 0) break; sha.update(b, 0, n) } }
        sha.digest().joinToString("") { "%02x".format(it) }.equals(r.sha256, true)
    }.getOrDefault(false)

    /** Downloaded versions that are no longer newer than the one installed. */
    private fun cleanUp(ctx: Context) {
        val mine = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).longVersionCode }.getOrNull() ?: return
        ctx.cacheDir.listFiles { f -> f.name.startsWith("wrappli-") && f.name.endsWith(".apk") }?.forEach { f ->
            val v = runCatching { ctx.packageManager.getPackageArchiveInfo(f.path, 0)?.longVersionCode }.getOrNull()
            if (v == null || v <= mine) f.delete()
        }
    }

    /** Android did not install it ([InstallEvent.Failure]). */
    fun failed(message: String?) { _state.value = State(available = _state.value.available, error = message) }

    private fun download(r: Release, file: File, progress: (Int) -> Unit) = open(r.url).use { c ->
        val total = c.contentLengthLong
        val sha = MessageDigest.getInstance("SHA-256")
        var done = 0L
        var shown = 0
        c.inputStream.use { input ->
            file.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n); sha.update(buf, 0, n)
                    done += n
                    check(done <= MAX_APK) { "too large" }
                    val p = if (total > 0) (done * 100 / total).toInt() else 0
                    if (p != shown) { shown = p; progress(p) }
                }
            }
        }
        val got = sha.digest().joinToString("") { "%02x".format(it) }
        check(r.sha256 == null || r.sha256.equals(got, true)) { "damaged download" }
    }

    private class Connection(val c: HttpURLConnection) : AutoCloseable {
        val inputStream get() = c.inputStream
        val contentLengthLong get() = c.contentLengthLong
        override fun close() = c.disconnect()
    }

    private fun open(url: String): Connection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000; c.readTimeout = 30_000
        // GitHub refuses requests without one.
        c.setRequestProperty("User-Agent", "Wrappli")
        val code = c.responseCode
        if (code != 200) { c.disconnect(); error("GitHub: $code") }
        return Connection(c)
    }

    /**
     * Is version [a] ("0.1.10") after [b]? By its numbers, not as text. A pre-release ("0.1.12-beta.1") comes before
     * the release of the same numbers, and pre-releases go by their own numbers ("-beta.2" after "-beta.1").
     */
    fun newer(a: String, b: String): Boolean {
        fun parts(v: String) = v.split('.').map { p -> p.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        fun compare(x: List<Int>, y: List<Int>): Int {
            for (i in 0 until maxOf(x.size, y.size)) (x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }).let { if (it != 0) return it }
            return 0
        }
        compare(parts(a.substringBefore('-')), parts(b.substringBefore('-'))).let { if (it != 0) return it > 0 }
        val pa = a.substringAfter('-', ""); val pb = b.substringAfter('-', "")
        return when {
            pa.isEmpty() -> pb.isNotEmpty()
            pb.isEmpty() -> false
            else -> compare(parts(pa.filter { it.isDigit() || it == '.' }.trim('.')), parts(pb.filter { it.isDigit() || it == '.' }.trim('.'))) > 0
        }
    }

    /** Wrappli's own language also outside its screens (Android 12 and before). */
    private fun strings(ctx: Context) = LanguageSetting.wrap(ctx)

    private fun makeChannel(ctx: Context) = ctx.getSystemService(NotificationManager::class.java)
        .createNotificationChannel(NotificationChannel(CHANNEL, strings(ctx).getString(R.string.upd_channel), NotificationManager.IMPORTANCE_DEFAULT))

    private fun tell(ctx: Context, r: Release) {
        makeChannel(ctx)
        val s = strings(ctx)
        val open = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java).setAction(MainActivity.ACTION_UPDATES).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE,
        )
        ctx.getSystemService(NotificationManager::class.java).notify(
            NOTIFICATION,
            Notification.Builder(ctx, CHANNEL).setSmallIcon(R.drawable.ic_stat_update)
                .setContentTitle(s.getString(R.string.upd_available, SelfUpdate.ltr(r.version)))
                .setContentText(s.getString(R.string.upd_notif_text))
                .setContentIntent(open).setAutoCancel(true).build(),
        )
    }

    /** Android shows notifications of this channel. */
    fun mayNotify(ctx: Context): Boolean {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        return nm.areNotificationsEnabled() && nm.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    fun openNotificationSettings(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        val i = Intent(if (nm.areNotificationsEnabled()) Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS else Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName).putExtra(Settings.EXTRA_CHANNEL_ID, CHANNEL)
        runCatching { ctx.startActivity(i) }
    }
}

/** The daily check ([SelfUpdate.schedule]). */
class SelfUpdateJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        thread(name = "update-daily") {
            // A failed check waits for tomorrow's; only a lost connection is worth another try today.
            jobFinished(params, !SelfUpdate.daily(applicationContext))
        }
        return true
    }

    override fun onStopJob(params: JobParameters) = true
}

/** Asked once: may Wrappli look for new versions by itself? Closed without an answer, it is asked in another run. */
@Composable
internal fun UpdateQuestion() {
    val ctx = LocalContext.current
    AlertDialog(
        onDismissRequest = SelfUpdate::closeQuestion,
        title = { Text(stringResource(R.string.upd_ask_title)) },
        text = { Text(stringResource(R.string.upd_ask_text)) },
        confirmButton = { TextButton(onClick = { SelfUpdate.setEnabled(ctx, true) }) { Text(stringResource(R.string.upd_ask_yes)) } },
        dismissButton = { TextButton(onClick = { SelfUpdate.setEnabled(ctx, false) }) { Text(stringResource(R.string.upd_ask_no)) } },
    )
}

@Composable
internal fun SelfUpdateScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    BackHandler(onBack = onBack)
    val s by SelfUpdate.state.collectAsState()
    var on by remember { mutableStateOf(SelfUpdate.enabled(ctx)) }
    // Counted again on the way back from Android's settings.
    var notify by remember { mutableStateOf(SelfUpdate.mayNotify(ctx)) }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) { notify = SelfUpdate.mayNotify(ctx); onPauseOrDispose { } }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        notify = SelfUpdate.mayNotify(ctx)
        if (!ok || !notify) SelfUpdate.openNotificationSettings(ctx)
    }
    LaunchedEffect(Unit) { SelfUpdate.load(ctx) }
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        TopBar(stringResource(R.string.upd_title), onBack)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val r = s.available
            if (r != null) {
                Text(stringResource(R.string.upd_available, SelfUpdate.ltr(r.version)), style = MaterialTheme.typography.titleLarge)
                if (s.percent == null && !s.waiting) Button(onClick = { SelfUpdate.install(ctx) }, enabled = !s.busy) { Text(stringResource(R.string.main_update)) }
            }
            Text(stringResource(R.string.upd_installed, remember { SelfUpdate.ltr(SelfUpdate.installedVersion(ctx)) }), style = MaterialTheme.typography.bodyMedium)
            if (r == null && s.checked) Text(stringResource(R.string.upd_latest), style = MaterialTheme.typography.bodyMedium)
            s.percent?.let { p ->
                Text(stringResource(R.string.upd_downloading, p), style = MaterialTheme.typography.bodyMedium)
                LinearProgressIndicator(progress = { p / 100f }, modifier = Modifier.fillMaxWidth())
            }
            if (s.waiting) Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                androidx.compose.material3.CircularProgressIndicator(Modifier.padding(2.dp).then(Modifier.size(20.dp)), strokeWidth = 2.dp)
                Text(stringResource(R.string.upd_waiting), style = MaterialTheme.typography.bodyMedium)
            }
            s.error?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
            if (r == null) OutlinedButton(onClick = { SelfUpdate.check(ctx) }, enabled = !s.busy) {
                Text(stringResource(if (s.checking) R.string.upd_checking else R.string.upd_check))
            }
            if (r != null && r.notes.isNotEmpty()) {
                Text(stringResource(R.string.main_whats_new), style = MaterialTheme.typography.titleSmall)
                // English notes read left to right also in a right-to-left language.
                MarkdownText(r.notes, Modifier.fillMaxWidth())
            }
            HorizontalDivider()
            SwitchRow(stringResource(R.string.upd_switch), stringResource(R.string.upd_switch_desc), on) { on = it; SelfUpdate.setEnabled(ctx, it); notify = SelfUpdate.mayNotify(ctx) }
            var pre by remember { mutableStateOf(SelfUpdate.preReleases(ctx)) }
            SwitchRow(stringResource(R.string.upd_pre), stringResource(R.string.upd_pre_desc), pre) { pre = it; SelfUpdate.setPreReleases(ctx, it) }
            // A TV shows no notifications of apps; the home screen of Wrappli tells there.
            if (on && !notify && !Tv.isTv(ctx)) Row(Modifier.fillMaxWidth().padding(bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.upd_blocked), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onClick = {
                    if (Build.VERSION.SDK_INT >= 33 && ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) ask.launch(Manifest.permission.POST_NOTIFICATIONS)
                    else SelfUpdate.openNotificationSettings(ctx)
                }) { Text(stringResource(R.string.upd_allow)) }
            }
        }
    }
}
