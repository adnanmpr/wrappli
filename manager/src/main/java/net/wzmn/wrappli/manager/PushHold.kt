package net.wzmn.wrappli.manager

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.Log

/**
 * Keeps an app awake and online while it handles a push message. With the battery saver on, Android
 * gives an app in the background no network, and a site that fetches what its notification says
 * (Yahoo Mail: the sender and the subject) then shows none. Wrappli's listener is a foreground
 * service, so an app whose service it is bound to may use the network too, with no setting to change.
 * The phone is kept awake too: with the screen off it went back to sleep right after the message came
 * in, and the notification showed only when something else woke it.
 */
object PushHold {
    /** The app's service to bind to (shell `PushHoldService`); apps built before it have none. */
    private const val SERVICE = "net.wzmn.wrappli.shell.PushHoldService"
    /** The message goes out anyway when the app's service has not answered by then. */
    private const val BIND_MS = 3_000L
    /** Longer than the app gives its site (30 s, shell `PushDelivery`). */
    private const val MAX_MS = 40_000L
    /** How long the phone stays awake for an app that cannot be held, so nothing says when it is done. */
    private const val UNHELD_MS = 10_000L

    private val main = Handler(Looper.getMainLooper())
    /** Main thread only. By the registration's token, oldest first. */
    private val holds = HashMap<String, ArrayDeque<Hold>>()

    /** Binds to [app], then calls [deliver] (once, on the main thread). [release] lets go, and then [ended]. */
    fun hold(ctx: Context, app: String, token: String, ended: () -> Unit = {}, deliver: () -> Unit) {
        // Before the hop to the main thread: the phone may fall asleep in between. Android drops it by itself in the end.
        val awake = ctx.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "wrappli:push")
            .apply { setReferenceCounted(false); acquire(MAX_MS + 5_000) }
        main.post {
            val h = Hold(ctx.applicationContext, app, token, awake, ended, deliver)
            if (!h.bind()) {
                h.go()
                ended()
                main.postDelayed({ letSleep(awake) }, UNHELD_MS)
                return@post
            }
            holds.getOrPut(token) { ArrayDeque() }.addLast(h)
            main.postDelayed(h::go, BIND_MS)
            main.postDelayed(h::end, MAX_MS)
        }
    }

    /** The app has said what became of a message. */
    fun release(token: String) { main.post { holds[token]?.firstOrNull()?.end() } }

    private fun letSleep(awake: PowerManager.WakeLock) { if (awake.isHeld) runCatching { awake.release() } }

    private class Hold(val ctx: Context, val app: String, val token: String, val awake: PowerManager.WakeLock, val whenEnded: () -> Unit, val deliver: () -> Unit) : ServiceConnection {
        private var sent = false
        private var ended = false

        fun bind(): Boolean {
            val ok = runCatching {
                ctx.bindService(Intent().setClassName(app, SERVICE), this, Context.BIND_AUTO_CREATE)
            }.getOrElse { Log.w("Wrappli", "push listener: cannot hold $app: $it"); false }
            // A refused binding still has to be given back.
            if (!ok) runCatching { ctx.unbindService(this) }
            return ok
        }

        fun go() { if (!sent) { sent = true; deliver() } }

        fun end() {
            if (ended) return
            ended = true
            go()
            runCatching { ctx.unbindService(this) }
            holds[token]?.let { it.remove(this); if (it.isEmpty()) holds.remove(token) }
            whenEnded()
            letSleep(awake)
        }

        override fun onServiceConnected(name: ComponentName, service: IBinder) = go()
        override fun onNullBinding(name: ComponentName) = go()
        override fun onServiceDisconnected(name: ComponentName) {}
        override fun onBindingDied(name: ComponentName) = end()
    }
}
