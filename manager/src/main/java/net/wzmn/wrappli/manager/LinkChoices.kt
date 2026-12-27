package net.wzmn.wrappli.manager

import android.content.Context

/**
 * Which of an app's addresses the user wants its links to open in the app, as chosen in Wrappli
 * (a switch per address) or in Android's own "Open by default" page: whichever was changed last
 * counts. The site's own address and the ones the user added are wanted until turned off; the
 * ones the site names or Wrappli found are not, until turned on. When Android's setting differs
 * from the choice, Wrappli shows it and sends the user there (only Android can change it).
 *
 * Kept on this phone only (Android's setting is per phone too).
 */
object LinkChoices {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("link_choices", Context.MODE_PRIVATE)
    private fun choiceKey(pkg: String, host: String) = "$pkg|choice|${host.lowercase()}"
    private fun seenKey(pkg: String) = "$pkg|seenOn"

    private fun byDefault(r: AppRecord, host: String): Boolean =
        host.equals(android.net.Uri.parse(r.startUrl).host, true) || r.userHosts.any { it.equals(host, true) }

    /** The app's own address with and without `www.` is one choice, kept under the address itself. */
    private fun asOne(r: AppRecord, host: String): String =
        if (host.equals(r.wwwTwin, true)) android.net.Uri.parse(r.startUrl).host ?: host else host

    fun wants(ctx: Context, r: AppRecord, host0: String): Boolean {
        val host = asOne(r, host0)
        val p = prefs(ctx)
        val k = choiceKey(r.packageName, host)
        return if (p.contains(k)) p.getBoolean(k, false) else byDefault(r, host)
    }

    fun set(ctx: Context, pkg: String, host: String, wanted: Boolean) {
        prefs(ctx).edit().putBoolean(choiceKey(pkg, host), wanted).apply()
    }

    /**
     * Android's setting changed since Wrappli last looked (or is on for the first time): it
     * becomes the choice. @return true when a choice changed.
     */
    fun sync(ctx: Context, r: AppRecord, states: Map<String, LinkApproval.State>): Boolean {
        val p = prefs(ctx)
        val before = p.getStringSet(seenKey(r.packageName), null).orEmpty()
        val nowOn = states.filterValues { it == LinkApproval.State.ON }.keys
        val e = p.edit()
        var changed = false
        for ((host, state) in states) {
            if (state == LinkApproval.State.NOT_IN_APP) continue
            val on = state == LinkApproval.State.ON
            // One of the two addresses turned off while the other is on: still wanted.
            if (!on && states.any { (h, v) -> h != host && v == LinkApproval.State.ON && asOne(r, h) == asOne(r, host) }) continue
            if (on != (host in before) && wants(ctx, r, host) != on) {
                e.putBoolean(choiceKey(r.packageName, asOne(r, host)), on)
                changed = true
            }
        }
        e.putStringSet(seenKey(r.packageName), nowOn).apply()
        return changed
    }

    /** Android opens the address's links differently from the choice: null when they agree or it is not in the app yet. */
    fun mismatch(ctx: Context, r: AppRecord, states: Map<String, LinkApproval.State>?, host: String): Boolean? {
        val s = LinkApproval.of(states, host) ?: return null
        if (s == LinkApproval.State.NOT_IN_APP) return null
        val want = wants(ctx, r, host)
        return if (want == (s == LinkApproval.State.ON)) null else want
    }
}
