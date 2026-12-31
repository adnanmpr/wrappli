package net.wzmn.wrappli.shell

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo

/**
 * The screen orientation of the app's own screens: what the site asks for in its manifest (`orientation`, mostly
 * games), the phone's own auto-rotate, or always one way. A video in full screen has its own setting ([Fullscreen]).
 */
object ScreenTurn {
    const val SITE = "site"
    const val SYSTEM = "system"
    const val PORTRAIT = "portrait"
    const val LANDSCAPE = "landscape"

    /** What the site's manifest said when the app last read it, with the site it was read from: "host value". */
    private const val KEY = "siteOrientation"

    /** An `ActivityInfo.SCREEN_ORIENTATION_*`. */
    fun of(context: Context, config: ShellConfig): Int = when {
        // A television does not turn.
        TvRemote.isTv(context) -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        config.screenOrientation == PORTRAIT -> ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT
        config.screenOrientation == LANDSCAPE -> ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE
        config.screenOrientation == SYSTEM -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        else -> fromSite(siteSaid(context, config) ?: config.siteOrientation)
    }

    /** Either way round where the site leaves it open, by the phone's rotation lock. */
    private fun fromSite(value: String?): Int = when (value) {
        "portrait" -> ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT
        "landscape" -> ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE
        "portrait-primary" -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        "portrait-secondary" -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_PORTRAIT
        "landscape-primary" -> ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        "landscape-secondary" -> ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE
        "natural" -> ActivityInfo.SCREEN_ORIENTATION_NOSENSOR
        else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }

    private fun prefs(context: Context) = context.getSharedPreferences("wrappli", Context.MODE_PRIVATE)

    /** Null: not read yet (or the app's address moved to another site since). "": the site asks for nothing. */
    private fun siteSaid(context: Context, config: ShellConfig): String? {
        val (host, value) = prefs(context).getString(KEY, null)?.split(' ', limit = 2)?.takeIf { it.size == 2 } ?: return null
        return value.takeIf { host.equals(config.startUrl.host, ignoreCase = true) }
    }

    /** The site was read: [value] is its manifest's `orientation`, null for none. @return true if that is news. */
    fun keep(context: Context, config: ShellConfig, value: String?): Boolean {
        val now = "${config.startUrl.host} ${value.orEmpty()}"
        if (prefs(context).getString(KEY, null) == now) return false
        prefs(context).edit().putString(KEY, now).apply()
        return true
    }

    fun apply(activity: Activity, config: ShellConfig) {
        val o = of(activity, config)
        if (activity.requestedOrientation != o) activity.requestedOrientation = o
    }
}
