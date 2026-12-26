package net.wzmn.wrappli.shell

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.TypedValue
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.concurrent.thread

/**
 * A tapped link to another site that an app on the phone opens (a maps app, a video app, another
 * Wrappli app), not only browsers: open it there, or stay here. Asked once per link unless the
 * user ticked "Always" for that app. The choices are Wrappli's, for every app at once (the
 * decision is about the other app, not about this site): a general mode (ask / always open in
 * the other app / always stay) and a list of apps decided. The app keeps a copy, refreshed on
 * every resume ([store]); a choice made here goes to Wrappli ([ShellLinkProvider] "otherAppChoice").
 * Without an app for the link, nothing changes: it opens here as always.
 */
class OtherApps(private val activity: Activity, private val link: ManagerLink) {
    private val prefs = activity.getSharedPreferences("wrappli", Context.MODE_PRIVATE)
    private var dialog: AlertDialog? = null

    /**
     * For a tapped link to [url], leaving [fromHost]'s site. True when it was taken here: opened
     * in the other app ([left] runs) or being asked about ([stay] runs if the user stays).
     * False: load it as usual. [cancel]: the question was closed without an answer.
     * [toBrowser]: the app's setting "links to other sites open in the browser": where no other
     * app takes the link (or the user stays out of it), the browser opens it instead of this app.
     * [ownDomain]: the link leaves the app also from an address of the same domain (not from the same host).
     */
    fun handle(url: Uri, fromHost: String?, stay: () -> Unit, left: () -> Unit = {}, cancel: () -> Unit = {}, toBrowser: Boolean = false, ownDomain: Boolean = false): Boolean {
        if (url.scheme != "https") return false
        val host = url.host ?: return false
        // A site the user listed in Wrappli, with the app or browser for it, comes before everything else.
        siteRule(host)?.takeIf { fromHost == null || !under(fromHost, it.host) }?.let { rule ->
            when (rule.mode) {
                MODE_STAY -> return false
                MODE_OPEN -> if (open(url, rule.app.pkg, browserToo = true)) { left(); return true }
                else -> if (isInstalled(rule.app.pkg)) {
                    if (dialog?.isShowing != true) ask(url, listOf(rule.app), stay, left, cancel, rule = rule)
                    return true
                }
            }
            // Its app is gone: as if the site was not listed.
        }
        if (fromHost != null && (if (ownDomain) sameHost(host, fromHost) else sameSite(host, fromHost))) return false
        // Not taken by another app: here, or in the browser when the app says so.
        val elsewhere = { toBrowser && inBrowser(url, left) }
        val apps = handlers(url).ifEmpty { return elsewhere() }
        // The user's choice for those apps first (one chosen to open; all chosen to stay), then the general one.
        val opens = prefs.getStringSet(KEY_OPEN, emptySet())!!
        val stays = prefs.getStringSet(KEY_STAY, emptySet())!!
        apps.firstOrNull { it.pkg in opens }?.let { a ->
            if (!open(url, a.pkg)) return false
            left()
            return true
        }
        if (apps.all { it.pkg in stays }) return elsewhere()
        when (prefs.getString(KEY_MODE, MODE_ASK)) {
            MODE_STAY -> return elsewhere()
            // Several apps: which one is still the user's to say.
            MODE_OPEN -> if (apps.size == 1) {
                if (!open(url, apps[0].pkg)) return false
                left()
                return true
            }
        }
        if (dialog?.isShowing == true) return true
        ask(url, apps, stay, left, cancel)
        return true
    }

    /**
     * This site signs in with the account of the site at [url], and there are Wrappli apps of that
     * site: the same question, with choices of its own (links of a site may open in its app while
     * sign-ins stay here). [open] runs with the app chosen. False: go on here.
     */
    fun signIn(url: Uri, open: (String) -> Boolean, stay: () -> Unit): Boolean {
        val apps = signInApps(url).ifEmpty { return false }
        val opens = prefs.getStringSet(KEY_SIGN_OPEN, emptySet())!!
        val stays = prefs.getStringSet(KEY_SIGN_STAY, emptySet())!!
        apps.firstOrNull { it.pkg in opens }?.let { return open(it.pkg) }
        if (apps.all { it.pkg in stays }) return false
        when (prefs.getString(KEY_SIGN_MODE, MODE_ASK)) {
            MODE_STAY -> return false
            MODE_OPEN -> if (apps.size == 1) return open(apps[0].pkg)
        }
        if (dialog?.isShowing == true) return true
        ask(url, apps, stay, left = {}, cancel = {}, signIn = open)
        return true
    }

    /** Whether the list kept here has an app to sign in at [url] through. */
    fun knowsSignInApp(url: Uri): Boolean = signInApps(url).isNotEmpty()

    /** Wrappli's list as it is now, then [done], once, on the main thread; also when Wrappli does not answer in time. */
    fun refresh(done: () -> Unit) {
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        var answered = false
        val once = Runnable { if (!answered) { answered = true; if (!activity.isDestroyed) done() } }
        main.postDelayed(once, REFRESH_MS)
        thread(name = "wrappli-other-apps") {
            store(activity, link.call("otherApps"))
            main.post(once)
        }
    }

    /** The other Wrappli apps of [url]'s site, as Wrappli listed them. */
    private fun signInApps(url: Uri): List<App> {
        val host = url.host?.lowercase() ?: return emptyList()
        val pm = activity.packageManager
        return prefs.getStringSet(KEY_SIGN_APPS, emptySet())!!.mapNotNull { line ->
            val (pkg, site, label) = line.split('\n', limit = 3).takeIf { it.size == 3 } ?: return@mapNotNull null
            val same = site == host || (!isNumeric(site) && !isNumeric(host) && sameSite(site, host))
            if (!same || pkg == activity.packageName) null
            else App(pkg, label, runCatching { pm.getApplicationIcon(pkg) }.getOrNull())
        }.sortedBy { it.label }
    }

    private class App(val pkg: String, val label: String, val icon: Drawable?)

    /** A site listed in Wrappli: links to [host] and the addresses under it go to [app]. */
    private class SiteRule(val host: String, val app: App, val mode: String)

    /** [url]'s site is listed in Wrappli, on its own and not together with [own], the app's: "docs.example.com" in the app of mail.example.com. */
    fun isListed(url: Uri, own: String?): Boolean {
        val h = url.host ?: return false
        return prefs.getStringSet(KEY_SITES, emptySet())!!.map { it.substringBefore('\n') }.any { under(h, it) && (own == null || !under(own, it)) }
    }

    private fun under(host: String, site: String) = host.lowercase().trimEnd('.').let { it == site || it.endsWith(".$site") }

    /** The listed site closest to [host] (music.example.com before example.com). */
    private fun siteRule(host: String): SiteRule? {
        val h = host.lowercase().trimEnd('.')
        return prefs.getStringSet(KEY_SITES, emptySet())!!
            .mapNotNull { it.split('\n', limit = 4).takeIf { p -> p.size == 4 } }
            .filter { (site) -> h == site || h.endsWith(".$site") }
            .maxByOrNull { (site) -> site.length }
            ?.let { (site, pkg, mode, label) ->
                SiteRule(site, App(pkg, label, runCatching { activity.packageManager.getApplicationIcon(pkg) }.getOrNull()), mode)
            }
    }

    /**
     * [url] in the browser the user chose (any browser, never an app that claims the site, nor this
     * one). Not a sign-in through another site: that must come back here with its cookies.
     */
    private fun inBrowser(url: Uri, left: () -> Unit): Boolean {
        if (SignIn.returnAddress(url) != null) return false
        val intent = Intent(Intent.ACTION_VIEW, url).addCategory(Intent.CATEGORY_BROWSABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .apply { selector = Intent(Intent.ACTION_VIEW, Uri.fromParts("https", "", null)).addCategory(Intent.CATEGORY_BROWSABLE) }
        return try {
            activity.startActivity(intent)
            left()
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    private fun isInstalled(pkg: String) = runCatching { activity.packageManager.getApplicationInfo(pkg, 0).enabled }.getOrDefault(false)

    private fun rememberSite(rule: SiteRule, open: Boolean) {
        val mode = if (open) MODE_OPEN else MODE_STAY
        val lines = prefs.getStringSet(KEY_SITES, emptySet())!!.filterNot { it.startsWith("${rule.host}\n") }
        prefs.edit().putStringSet(KEY_SITES, (lines + "${rule.host}\n${rule.app.pkg}\n$mode\n${rule.app.label}").toSet()).apply()
        thread(name = "wrappli-other-app") {
            link.call("otherSiteChoice", Bundle().apply { putString("site", rule.host); putString("mode", mode) })
        }
    }

    /** One row per app, then "Stay here", and "Always" under them: a tap on a row answers. */
    private fun ask(url: Uri, apps: List<App>, stay: () -> Unit, left: () -> Unit, cancel: () -> Unit, signIn: ((String) -> Boolean)? = null, rule: SiteRule? = null) {
        val d = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * d).toInt()
        val one = apps.singleOrNull()
        val always = CheckBox(activity).apply {
            text = if (one != null && rule == null) activity.getString(R.string.other_app_always, one.label) else activity.getString(R.string.other_app_remember)
        }
        val textColor = activity.obtainStyledAttributes(intArrayOf(android.R.attr.textColorPrimary))
            .let { a -> try { a.getColorStateList(0) } finally { a.recycle() } }
        lateinit var shown: AlertDialog
        var answered = false
        fun row(label: String, icon: Drawable?, onPick: () -> Unit) = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(56)
            setPadding(dp(4), 0, dp(4), 0)
            background = activity.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground))
                .let { a -> try { a.getDrawable(0) } finally { a.recycle() } }
            addView(ImageView(activity).apply {
                setImageDrawable(icon)
                if (icon == null) visibility = View.INVISIBLE
            }, LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginEnd = dp(16) })
            addView(TextView(activity).apply {
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                textColor?.let(::setTextColor)
                textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            setOnClickListener { answered = true; shown.dismiss(); onPick() }
        }
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(4), dp(20), dp(20))
            addView(TextView(activity).apply {
                text = url.host
                // An address is left-to-right, but it lines up with the dialog's side.
                textAlignment = View.TEXT_ALIGNMENT_VIEW_START
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                alpha = 0.7f
                setPadding(dp(4), 0, dp(4), dp(8))
            })
            for (a in apps) addView(row(if (one != null) activity.getString(R.string.other_app_open, a.label) else a.label, a.icon) {
                if (always.isChecked) { if (rule != null) rememberSite(rule, open = true) else remember(listOf(a), open = true, signIn != null) }
                if (if (signIn != null) signIn(a.pkg) else open(url, a.pkg, browserToo = rule != null)) left() else stay()
            })
            addView(row(activity.getString(R.string.other_app_stay), activity.applicationInfo.loadIcon(activity.packageManager)) {
                if (always.isChecked) { if (rule != null) rememberSite(rule, open = false) else remember(apps, open = false, signIn != null) }
                stay()
            })
            addView(always, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
        }
        shown = AlertDialog.Builder(activity)
            .setTitle(
                if (one != null) activity.getString(if (signIn != null) R.string.sign_in_title else R.string.other_app_title, one.label)
                else activity.getString(if (signIn != null) R.string.sign_in_title_many else R.string.other_app_title_many))
            .setView(android.widget.ScrollView(activity).apply { addView(box) })
            .setOnDismissListener { if (!answered) { answered = true; cancel() } }
            .create()
        dialog = shown
        shown.show()
    }

    /** The apps other than browsers (and this app) that open [url]. */
    private fun handlers(url: Uri): List<App> {
        val pm = activity.packageManager
        fun query(u: Uri) = try {
            pm.queryIntentActivities(Intent(Intent.ACTION_VIEW, u).addCategory(Intent.CATEGORY_BROWSABLE), PackageManager.MATCH_DEFAULT_ONLY)
        } catch (_: Exception) {
            emptyList()
        }
        val browsers = query(Uri.parse(ANY_SITE)).map { it.activityInfo.packageName }.toSet()
        val own = activity.packageName
        return query(url).map { it.activityInfo }
            .filter { it.packageName != own && it.packageName !in browsers }
            .distinctBy { it.packageName }
            // Wrappli's own app of the site first: it was made for it.
            .sortedByDescending { SignIn.isSibling(activity, it.packageName) }
            .map { App(it.packageName, it.applicationInfo.loadLabel(pm).toString(), runCatching { it.applicationInfo.loadIcon(pm) }.getOrNull()) }
    }

    /** [browserToo]: the user chose this app for the site by name, so it may be a browser. */
    private fun open(url: Uri, pkg: String, browserToo: Boolean = false): Boolean {
        var flags = Intent.FLAG_ACTIVITY_NEW_TASK
        if (!browserToo && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) flags = flags or Intent.FLAG_ACTIVITY_REQUIRE_NON_BROWSER
        return try {
            activity.startActivity(Intent(Intent.ACTION_VIEW, url).addCategory(Intent.CATEGORY_BROWSABLE).setPackage(pkg).addFlags(flags))
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }

    private fun remember(apps: List<App>, open: Boolean, signIn: Boolean) {
        val yes = if (signIn) KEY_SIGN_OPEN else KEY_OPEN
        val no = if (signIn) KEY_SIGN_STAY else KEY_STAY
        val add = if (open) yes else no
        val drop = if (open) no else yes
        val pkgs = apps.map { it.pkg }.toSet()
        prefs.edit()
            .putStringSet(add, prefs.getStringSet(add, emptySet())!! + pkgs)
            .putStringSet(drop, prefs.getStringSet(drop, emptySet())!! - pkgs)
            .apply()
        thread(name = "wrappli-other-app") {
            for (a in apps) link.call("otherAppChoice", Bundle().apply {
                putString("package", a.pkg)
                putString("label", a.label)
                putBoolean("open", open)
                putBoolean("signIn", signIn)
            })
        }
    }

    companion object {
        const val MODE_ASK = "ask"
        const val MODE_OPEN = "open"
        const val MODE_STAY = "stay"
        private const val KEY_MODE = "otherApps.mode"
        private const val REFRESH_MS = 2_000L
        private const val KEY_OPEN = "otherApps.open"
        private const val KEY_STAY = "otherApps.stay"
        /** One line per listed site: host, package, mode, the app's name. */
        private const val KEY_SITES = "otherApps.sites"
        private const val KEY_SIGN_MODE = "otherApps.signMode"
        private const val KEY_SIGN_OPEN = "otherApps.signOpen"
        private const val KEY_SIGN_STAY = "otherApps.signStay"
        /** One line per app: package, host, name. */
        private const val KEY_SIGN_APPS = "otherApps.signApps"
        /** A site no app claims: whatever opens it is a browser. */
        private const val ANY_SITE = "https://any-site.wrappli.invalid/"

        /** Wrappli's choices, from its status answer (a Wrappli without this sends none: kept as is). */
        fun store(context: Context, b: Bundle?) {
            val mode = b?.getString("otherAppsMode") ?: return
            context.getSharedPreferences("wrappli", Context.MODE_PRIVATE).edit()
                .putString(KEY_MODE, mode)
                .putStringSet(KEY_OPEN, b.getStringArrayList("otherAppsOpen").orEmpty().toSet())
                .putStringSet(KEY_STAY, b.getStringArrayList("otherAppsStay").orEmpty().toSet())
                .apply()
            b.getStringArrayList("otherAppsSites")?.let { sites ->
                context.getSharedPreferences("wrappli", Context.MODE_PRIVATE).edit().putStringSet(KEY_SITES, sites.toSet()).apply()
            }
            val signMode = b.getString("signInMode") ?: return
            context.getSharedPreferences("wrappli", Context.MODE_PRIVATE).edit()
                .putString(KEY_SIGN_MODE, signMode)
                .putStringSet(KEY_SIGN_OPEN, b.getStringArrayList("signInOpen").orEmpty().toSet())
                .putStringSet(KEY_SIGN_STAY, b.getStringArrayList("signInStay").orEmpty().toSet())
                .putStringSet(KEY_SIGN_APPS, b.getStringArrayList("signInApps").orEmpty().toSet())
                .apply()
        }

        /** The same address, with or without `www.`. */
        fun sameHost(a: String, b: String): Boolean {
            fun bare(h: String) = h.lowercase().trimEnd('.').removePrefix("www.")
            return bare(a) == bare(b)
        }

        /** Same site: equal hosts, or one under the other's registrable part (m.example.com, example.com). */
        fun sameSite(a: String, b: String): Boolean = site(a) == site(b)

        /** An IP address has no site above it. */
        private fun isNumeric(host: String) = ':' in host || host.all { it.isDigit() || it == '.' }

        private fun site(host: String): String {
            val parts = host.lowercase().trimEnd('.').split('.')
            if (parts.size <= 2) return parts.joinToString(".")
            // example.co.il, example.com.au: a short second level under a country code.
            val keep = if (parts.last().length == 2 && parts[parts.size - 2].length <= 3) 3 else 2
            return parts.takeLast(keep).joinToString(".")
        }
    }
}
