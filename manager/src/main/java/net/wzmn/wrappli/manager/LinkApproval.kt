package net.wzmn.wrappli.manager

import android.content.Context
import android.content.pm.verify.domain.DomainVerificationUserState
import android.os.Build

/**
 * Which of an app's link addresses the user turned on in Android ("Open by default"): Android 12+
 * keeps it per app and address, and lets Wrappli read it for the apps it can see.
 */
object LinkApproval {
    enum class State { ON, OFF, NOT_IN_APP }

    /** Address → state, or null when Android does not tell (before Android 12, app not installed). */
    fun states(ctx: Context, pkg: String): Map<String, State>? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        return try {
            val user = ctx.getSystemService(android.content.pm.verify.domain.DomainVerificationManager::class.java)
                ?.getDomainVerificationUserState(pkg) ?: return null
            user.hostToStateMap.mapKeys { it.key.lowercase() }.mapValues { (_, v) ->
                if (!user.isLinkHandlingAllowed) State.OFF // "Open supported links" is off for the whole app.
                else if (v == DomainVerificationUserState.DOMAIN_STATE_SELECTED || v == DomainVerificationUserState.DOMAIN_STATE_VERIFIED) State.ON else State.OFF
            }
        } catch (_: Exception) {
            null
        }
    }

    /** Another app that holds a link address: Android opens it there (its maker proved the site is theirs, or the user chose it). */
    class Holder(val pkg: String, val label: String)

    /** Who holds [host] instead of [pkg]; null when no other app does, or Android does not tell. */
    fun holder(ctx: Context, pkg: String, host: String): Holder? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || host.startsWith("*.")) return null
        val pm = ctx.packageManager
        val view = android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://$host/")).addCategory(android.content.Intent.CATEGORY_BROWSABLE)
        return runCatching { pm.queryIntentActivities(view, android.content.pm.PackageManager.MATCH_ALL) }.getOrDefault(emptyList())
            .map { it.activityInfo.applicationInfo }.distinctBy { it.packageName }
            .firstOrNull { it.packageName != pkg && holds(states(ctx, it.packageName), host) }
            ?.let { Holder(it.packageName, it.loadLabel(pm).toString()) }
    }

    /** An app can hold an address by a wildcard (`*.example.com`). */
    private fun holds(states: Map<String, State>?, host: String): Boolean {
        val h = host.lowercase()
        return states?.any { (k, v) -> v == State.ON && (k == h || (k.startsWith("*.") && h.endsWith(k.drop(1)))) } == true
    }

    fun of(states: Map<String, State>?, host: String): State? =
        states?.let { it[host.lowercase()] ?: State.NOT_IN_APP }
}
