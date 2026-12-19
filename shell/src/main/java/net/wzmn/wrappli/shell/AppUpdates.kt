package net.wzmn.wrappli.shell

import android.app.Activity
import android.app.ActivityOptions
import android.app.AlertDialog
import android.app.PendingIntent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import kotlin.concurrent.thread

/**
 * Updates of this app offered by the manager: a rebuild from a newer template, or the site's new
 * name or icon. The manager is asked on every resume (one quick call). With a header the menu
 * shows "Update app" and a dot; without one, a pop-up asks once per run.
 *
 * Updating goes through the manager: it hands back a one-time intent for its small update window,
 * which builds and installs the new version. Android closes this app while it is replaced; the
 * manager then opens it again on the same page.
 */
class AppUpdates(
    private val activity: Activity,
    private val config: ShellConfig,
    private val link: ManagerLink,
    /** Shows or hides the update item and dot in the header; null without a header. */
    private val showInHeader: ((Boolean) -> Unit)?,
    private val currentUrl: () -> String?,
    /** The manager sent settings that differ from the ones this screen was made with. */
    private val onConfigChanged: () -> Unit = {},
) {
    class Info(
        val kind: String, val newLabel: String?, val newIcon: Boolean, val id: String,
        /** Template updates: what changed, in words. */
        val notes: List<String> = emptyList(),
        /** Site updates: the launcher icon now and after, as PNG; the app color now and after. */
        val iconBefore: ByteArray? = null, val iconAfter: ByteArray? = null,
        val colorBefore: Int? = null, val colorAfter: Int? = null,
    )

    private val prefs = activity.getSharedPreferences("wrappli", Activity.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    var current: Info? = null
        private set
    private var askedThisRun = false
    private var dialog: AlertDialog? = null

    fun check() {
        if (config.managerPackage == null) return
        thread(name = "wrappli-update-check") {
            val b = link.call("status", localSettings())
            // Settings changed in Wrappli that need no new APK (an app updated before this has none).
            b?.getString("config")?.let { ShellConfig.storeLive(activity, it) }
            OtherApps.store(activity, b)
            // Changed settings first; then the update dot too (it was left out after every Wrappli
            // update, which sends a new setting: the dot showed only on the next visit).
            val configChanged = ShellConfig.liveText(activity) != config.live
            val info = b?.getString("kind")?.let { kind ->
                Info(
                    kind, b.getString("newLabel"), b.getBoolean("newIcon"), b.getString("id").orEmpty(),
                    b.getStringArrayList("notes").orEmpty(),
                    b.getByteArray("iconBefore"), b.getByteArray("iconAfter"),
                    if (b.containsKey("colorBefore")) b.getInt("colorBefore") else null,
                    if (b.containsKey("colorAfter")) b.getInt("colorAfter") else null,
                )
            }
            main.post {
                if (configChanged && !activity.isFinishing && !activity.isDestroyed) onConfigChanged()
                onStatus(info)
            }
        }
    }

    private fun onStatus(info: Info?) {
        if (activity.isFinishing || activity.isDestroyed) return
        current = info
        showInHeader?.invoke(info != null)
        if (info == null || showInHeader != null || askedThisRun || dialog?.isShowing == true) return
        // Without a header there is no menu: ask, unless this very update was ignored before.
        if (info.kind == KIND_TEMPLATE && prefs.getString(KEY_IGNORED_TEMPLATE, null) == info.id) return
        askedThisRun = true
        dialog = AlertDialog.Builder(activity)
            .setTitle(R.string.update_available_title)
            .setView(describe(info))
            .setPositiveButton(R.string.update) { _, _ -> start() }
            .setNegativeButton(R.string.ignore) { _, _ -> ignore(info) }
            .show()
    }

    /** "Update app" in the header menu: confirm first. */
    fun confirmFromMenu() {
        val info = current ?: return
        val b = AlertDialog.Builder(activity)
            .setTitle(activity.getString(R.string.update_title, config.name))
            .setView(describe(info))
            .setPositiveButton(R.string.update) { _, _ -> start() }
            .setNegativeButton(R.string.cancel, null)
        if (info.kind == KIND_SITE) b.setNeutralButton(R.string.ignore) { _, _ -> ignore(info) }
        dialog = b.show()
    }

    /** The update in words, with the icon and color before and after, and what is new. */
    private fun describe(info: Info): android.view.View {
        val d = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        fun text(s: CharSequence, small: Boolean = false) = android.widget.TextView(activity).apply {
            this.text = s
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, if (small) 14f else 16f)
        }
        val box = android.widget.LinearLayout(activity).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(dp(24), dp(16), dp(24), 0)
        }
        box.addView(text(summary(info)))
        fun beforeAfter(before: android.view.View, after: android.view.View) {
            box.addView(android.widget.LinearLayout(activity).apply {
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(0, dp(12), 0, 0)
                addView(before)
                addView(text("  →  "))
                addView(after)
            })
        }
        val icons = info.iconBefore?.let { b -> android.graphics.BitmapFactory.decodeByteArray(b, 0, b.size) } to
            info.iconAfter?.let { b -> android.graphics.BitmapFactory.decodeByteArray(b, 0, b.size) }
        if (icons.first != null && icons.second != null) {
            fun image(b: android.graphics.Bitmap) = android.widget.ImageView(activity).apply {
                setImageBitmap(b)
                layoutParams = android.widget.LinearLayout.LayoutParams(dp(56), dp(56))
            }
            beforeAfter(image(icons.first!!), image(icons.second!!))
        }
        info.colorAfter?.let { after ->
            fun dot(c: Int?) = android.view.View(activity).apply {
                background = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL
                    setColor((c ?: 0) or 0xff000000.toInt())
                    setStroke(dp(1), 0x66808080)
                }
                layoutParams = android.widget.LinearLayout.LayoutParams(dp(28), dp(28))
                if (c == null) visibility = android.view.View.INVISIBLE
            }
            beforeAfter(dot(info.colorBefore), dot(after))
        }
        if (info.notes.isNotEmpty()) {
            box.addView(text(activity.getString(R.string.update_whats_new)).apply {
                setPadding(0, dp(12), 0, dp(4))
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            })
            for (n in info.notes) box.addView(text("• $n", small = true).apply { setPadding(0, 0, 0, dp(4)) })
        }
        box.addView(text(activity.getString(R.string.update_restart), small = true).apply { setPadding(0, dp(12), 0, 0) })
        return android.widget.ScrollView(activity).apply { addView(box) }
    }

    private fun summary(info: Info): String {
        return when {
            info.kind == KIND_TEMPLATE -> activity.getString(R.string.update_template)
            info.newLabel != null && info.newIcon -> activity.getString(R.string.update_site_name_icon, info.newLabel)
            info.newLabel != null -> activity.getString(R.string.update_site_name, info.newLabel)
            info.newIcon -> activity.getString(R.string.update_site_icon)
            info.colorAfter != null -> activity.getString(R.string.update_site_color)
            else -> activity.getString(R.string.update_site_other)
        }
    }

    private fun ignore(info: Info) {
        if (info.kind == KIND_TEMPLATE) {
            prefs.edit().putString(KEY_IGNORED_TEMPLATE, info.id).apply()
        } else {
            thread(name = "wrappli-update-ignore") { link.call("ignore"); main.post { check() } }
        }
        current = null
        showInHeader?.invoke(false)
    }

    private fun start() {
        val url = currentUrl()?.takeIf { it.startsWith("https://") }
        val keep = AfterUpdate.keep(activity, url)
        thread(name = "wrappli-update") {
            keep()
            val b = link.call("prepareUpdate", Bundle().apply { putString("url", url) })
            val pi = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                b?.getParcelable("intent", PendingIntent::class.java)
            } else {
                @Suppress("DEPRECATION") b?.getParcelable("intent")
            }
            main.post { launch(pi) }
        }
    }

    private fun launch(pi: PendingIntent?) {
        try {
            if (pi == null) throw PendingIntent.CanceledException()
            // The intent was made by the manager, which is in the background; let it open its
            // window because this app, on screen, is the one sending it.
            val options = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                ActivityOptions.makeBasic().apply {
                    @Suppress("DEPRECATION")
                    setPendingIntentBackgroundActivityStartMode(
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_IF_VISIBLE
                        else ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED,
                    )
                }.toBundle()
            } else null
            pi.send(activity, 0, null, null, null, null, options)
        } catch (_: PendingIntent.CanceledException) {
            Toast.makeText(activity, R.string.update_failed, Toast.LENGTH_LONG).show()
        }
    }

    /**
     * What this app chose itself before these settings moved to Wrappli, for those Wrappli does
     * not have yet: it keeps them, so nothing changes for the user.
     */
    private fun localSettings(): Bundle = Bundle().apply {
        if (config.headerShown == null) putBoolean("headerShown", prefs.getBoolean("headerShown", config.menuStyle == ShellConfig.MENU_HEADER))
        if (config.showAddress == null) putBoolean("showAddress", prefs.getBoolean("headerShowsAddress", false))
        if (config.pullAction == null) putString("pullAction", if (prefs.getBoolean("pullToRefresh", true)) ShellConfig.PULL_REFRESH else ShellConfig.PULL_NONE)
        if (config.blockAds == null) putBoolean("blockAds", prefs.getBoolean("blockAds", true))
    }

    /**
     * "Settings" in the menu: Wrappli's settings screen for this app, opened over it (in this
     * app's task, so Back returns here). False if Wrappli cannot open it (an older Wrappli).
     */
    fun openSettings(onUnavailable: () -> Unit, adBlock: Boolean = false, page: String? = null) {
        val url = currentUrl()?.takeIf { it.startsWith("https://") }
        // Saving some settings makes a new version of the app too.
        val keep = AfterUpdate.keep(activity, url)
        thread(name = "wrappli-settings") {
            keep()
            val b = link.call("prepareSettings", Bundle().apply { putString("url", url); if (adBlock) putBoolean("adBlock", true); putString("page", page) })
            val pi = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                b?.getParcelable("intent", PendingIntent::class.java)
            } else {
                @Suppress("DEPRECATION") b?.getParcelable("intent")
            }
            main.post {
                if (activity.isFinishing || activity.isDestroyed) return@post
                if (pi == null) { onUnavailable(); return@post }
                try {
                    activity.startIntentSender(pi.intentSender, null, 0, 0, 0, backgroundStartOptions())
                } catch (_: Exception) {
                    onUnavailable()
                }
            }
        }
    }

    private fun backgroundStartOptions(): Bundle? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        ActivityOptions.makeBasic().apply {
            @Suppress("DEPRECATION")
            setPendingIntentBackgroundActivityStartMode(
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_IF_VISIBLE
                else ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED,
            )
        }.toBundle()
    } else null

    fun close() { dialog?.dismiss() }

    companion object {
        const val KIND_TEMPLATE = "template"
        const val KIND_SITE = "site"
        private const val KEY_IGNORED_TEMPLATE = "ignoredTemplateUpdate"
    }
}
