package net.wzmn.wrappli.shell

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.lang.ref.WeakReference
import kotlin.concurrent.thread

/**
 * Android's "now playing" card for what the page plays ([MediaWatch]): a media session and its
 * notification, with the cover, a progress bar that can be dragged, play/pause (and next/previous when the site offers them). While playing it
 * is a foreground service of type mediaPlayback, which also keeps Android from stopping the app
 * while it plays in the background. Media notifications need no notification permission.
 * Its buttons go to [control], set by the activity.
 */
class MediaService : Service() {
    private var session: MediaSession? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_UPDATE -> {
                // Started as a foreground service: Android stops the app unless it goes to the front, also when
                // the page paused or was closed in the moment since.
                val must = intent.getBooleanExtra(EXTRA_FRONT, false)
                val st = last
                if (st != null) { instance = this; show(st, must) }
                else { if (must) show(NOTHING, true); stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(startId) }
            }
            ACTION_STOP -> { resting(false); inFront = false; stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(startId) }
            ACTION_PLAY, ACTION_PAUSE, ACTION_NEXT, ACTION_PREVIOUS -> control?.invoke(
                when (intent.action.also { if (it == ACTION_PAUSE) userPause = SystemClock.elapsedRealtime() }) { ACTION_PLAY -> "play"; ACTION_PAUSE -> "pause"; ACTION_NEXT -> "nexttrack"; else -> "previoustrack" },
            )
        }
        return START_NOT_STICKY
    }

    private fun show(st: MediaWatch.State, must: Boolean = false) {
        // The page that played is gone, and nothing is held for a next song: no card whose buttons do nothing.
        if (st.over && !must && !inFront) { end(); return }
        val playing = st.playing
        val title = st.title.ifEmpty { applicationInfo.loadLabel(packageManager).toString() }
        val artist = st.artist
        val cover = cover(st)
        val s = session ?: MediaSession(this, "wrappli").also { ms ->
            ms.setCallback(object : MediaSession.Callback() {
                override fun onPlay() { control?.invoke("play") }
                override fun onPause() { userPause = SystemClock.elapsedRealtime(); control?.invoke("pause") }
                override fun onSeekTo(pos: Long) { control?.invoke("seekto:${pos / 1000.0}") }
                override fun onSkipToNext() { control?.invoke("nexttrack") }
                override fun onSkipToPrevious() { control?.invoke("previoustrack") }
            })
            ms.isActive = true
            session = ms
        }
        val next = st.hasNext
        val previous = st.hasPrevious
        var actions = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE
        if (next) actions = actions or PlaybackState.ACTION_SKIP_TO_NEXT
        if (previous) actions = actions or PlaybackState.ACTION_SKIP_TO_PREVIOUS
        if (st.duration > 0) actions = actions or PlaybackState.ACTION_SEEK_TO
        s.setPlaybackState(
            PlaybackState.Builder()
                .setActions(actions)
                .setState(if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, if (st.duration > 0) st.position else PlaybackState.PLAYBACK_POSITION_UNKNOWN, if (playing) st.rate else 0f)
                .build(),
        )
        s.setMetadata(MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, title).putString(MediaMetadata.METADATA_KEY_ARTIST, artist)
            .putLong(MediaMetadata.METADATA_KEY_DURATION, st.duration)
            .apply { if (st.album.isNotEmpty()) putString(MediaMetadata.METADATA_KEY_ALBUM, st.album) }
            .apply { if (cover != null) putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, cover) }
            .build())

        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, getString(R.string.media_channel), NotificationManager.IMPORTANCE_LOW))
        }
        fun action(icon: Int, label: Int, act: String) = Notification.Action.Builder(
            Icon.createWithResource(this, icon), getString(label),
            PendingIntent.getService(this, act.hashCode(), Intent(this, MediaService::class.java).setAction(act), PendingIntent.FLAG_IMMUTABLE),
        ).build()
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        val b = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_play)
            .setContentTitle(title)
            .setContentText(artist.ifEmpty { applicationInfo.loadLabel(packageManager).toString() })
            .setContentIntent(open)
            .setOngoing(playing)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setLargeIcon(cover)
        val compact = mutableListOf<Int>()
        if (previous) { b.addAction(action(R.drawable.ic_skip_previous, R.string.media_previous, ACTION_PREVIOUS)); compact += 0 }
        b.addAction(
            if (playing) action(R.drawable.ic_pause, R.string.media_pause, ACTION_PAUSE)
            else action(R.drawable.ic_play, R.string.media_play, ACTION_PLAY),
        )
        compact += compact.size
        if (next) { b.addAction(action(R.drawable.ic_skip_next, R.string.media_next, ACTION_NEXT)); compact += compact.size }
        b.setStyle(Notification.MediaStyle().setMediaSession(s.sessionToken).setShowActionsInCompactView(*compact.toIntArray()))
        val n = b.build()
        val between = inFront && !playing && SystemClock.elapsedRealtime() - userPause > 2000
        if (playing || between || must) {
            // Refused when the page starts playing on its own in the background: the card is shown all the same.
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
                else startForeground(NOTIFICATION_ID, n)
                inFront = true
            }.onFailure { nm.notify(NOTIFICATION_ID, n) }
            // Paused, and not from the card: often only the moment between two songs. Were the app let go now, the battery
            // saver would cut its network and the next song would never load. Held a little longer, awake.
            if (playing) resting(false) else if (between && !waiting) resting(true)
        }
        if (!playing && !between) {
            resting(false)
            inFront = false
            // Paused: the card stays (to play again) but can be swiped away, and Android may stop the app.
            stopForeground(STOP_FOREGROUND_DETACH)
            if (st.over) end() else nm.notify(NOTIFICATION_ID, n)
        }
    }

    private fun end() {
        last = null
        if (instance === this) instance = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
        stopSelf()
    }

    // ---- between songs ----

    /** It is a foreground service now. */
    private var inFront = false
    private var waiting = false
    private val main = Handler(Looper.getMainLooper())
    private val letGo = Runnable {
        waiting = false
        inFront = false
        last?.let { show(it) }
    }
    private val awake by lazy { getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "wrappli:media").apply { setReferenceCounted(false) } }

    private fun resting(on: Boolean) {
        if (on == waiting) return
        waiting = on
        main.removeCallbacks(letGo)
        runCatching { if (on) { main.postDelayed(letGo, REST_MS); awake.acquire(REST_MS) } else awake.release() }
    }

    // ---- the cover ----

    private var coverUrl = ""
    private var cover: Bitmap? = null

    /** The cover when it is here already; else it is fetched and the card shown again with it. */
    private fun cover(st: MediaWatch.State): Bitmap? {
        if (st.artwork == coverUrl) return cover
        coverUrl = st.artwork
        cover = null
        if (st.artwork.isEmpty()) return null
        val url = st.artwork
        thread(name = "wrappli-cover") {
            val b = runCatching { decode(bytes(url)) }.getOrNull() ?: return@thread
            Handler(Looper.getMainLooper()).post {
                if (instance === this && coverUrl == url) { cover = b; last?.let { show(it) } }
            }
        }
        return null
    }

    /** By the app itself, so through its own network path; without cookies. */
    private fun bytes(url: String): ByteArray {
        if (url.startsWith("data:")) return Base64.decode(url.substringAfter(";base64,", ""), Base64.DEFAULT)
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000; c.readTimeout = 10_000
        try {
            check(c.responseCode == 200)
            return c.inputStream.use { s ->
                val out = ByteArrayOutputStream(); val buf = ByteArray(16384)
                while (true) { val n = s.read(buf); if (n < 0) break; out.write(buf, 0, n); check(out.size() <= MAX_COVER) }
                out.toByteArray()
            }
        } finally { c.disconnect() }
    }

    private fun decode(b: ByteArray): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(b, 0, b.size, o)
        var sample = 1
        while (maxOf(o.outWidth, o.outHeight) / (sample * 2) >= COVER_PX) sample *= 2
        val full = BitmapFactory.decodeByteArray(b, 0, b.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        val scale = COVER_PX.toFloat() / maxOf(full.width, full.height)
        return if (scale >= 1f) full else Bitmap.createScaledBitmap(full, (full.width * scale).toInt().coerceAtLeast(1), (full.height * scale).toInt().coerceAtLeast(1), true)
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        resting(false)
        session?.release()
        session = null
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "media"
        private const val NOTIFICATION_ID = 7
        private const val ACTION_UPDATE = "update"
        private const val ACTION_STOP = "stop"
        private const val EXTRA_FRONT = "front"
        private val NOTHING = MediaWatch.State(false, false, 0, 0, "", "", false, false)
        private const val ACTION_PLAY = "play"
        private const val ACTION_PAUSE = "pause"
        private const val ACTION_NEXT = "next"
        private const val ACTION_PREVIOUS = "previous"
        private const val MAX_COVER = 5 * 1024 * 1024
        private const val COVER_PX = 512
        private const val REST_MS = 60_000L
        /** When the card's pause was pressed last. */
        private var userPause = -10_000L

        private var instance: MediaService? = null
        /** What the page said last: the service runs in the app's own process. */
        private var last: MediaWatch.State? = null

        /** Set by the activity: what the card's buttons do in the page. */
        var control: ((String) -> Unit)? = null

        /** The screen whose page the card is about. */
        private var owner = WeakReference<Context>(null)
        fun isOf(context: Context) = owner.get() === context

        fun update(context: Context, s: MediaWatch.State) {
            // Nothing was shown, and there is nothing to show.
            if (s.over && last == null) return
            last = s
            owner = WeakReference(context)
            // Running already: no new start, which Android may refuse in the background.
            instance?.let { it.show(s); return }
            val i = Intent(context, MediaService::class.java).setAction(ACTION_UPDATE).putExtra(EXTRA_FRONT, s.playing)
            // Starting it is allowed while the app is in front (where playback starts).
            runCatching { if (s.playing) context.startForegroundService(i) else context.startService(i) }
        }

        fun stop(context: Context) {
            instance = null
            last = null
            owner.clear()
            control = null
            runCatching { context.startService(Intent(context, MediaService::class.java).setAction(ACTION_STOP)) }
            context.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID)
        }
    }
}
