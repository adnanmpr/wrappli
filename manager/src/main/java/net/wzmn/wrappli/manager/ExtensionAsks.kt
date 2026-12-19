package net.wzmn.wrappli.manager

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.resume

/** What an extension asks for in its manifest. [data]: what its developer says it collects (Firefox asks them to), null when nothing is said. */
data class Asks(val permissions: List<String>, val hosts: List<String>, val data: List<String>?) {
    val everySite get() = hosts.any { it == "<all_urls>" || it.substringAfter("://").substringBefore('/') == "*" }
    /** The sites by name, "*." left out. */
    val siteNames get() = hosts.mapNotNull { it.substringAfter("://", "").substringBefore('/').removePrefix("*.").ifEmpty { null } }.distinct()

    /** What this one asks for and [before] did not, in what the user is told about. */
    fun beyond(before: Asks): Boolean =
        (everySite && !before.everySite) || (!before.everySite && siteNames.any { it !in before.siteNames }) ||
            WATCHING.any { it in permissions } && WATCHING.none { it in before.permissions } ||
            REQUESTS.any { it in permissions } && REQUESTS.none { it in before.permissions } ||
            data.orEmpty().any { it != "none" && it !in before.data.orEmpty() }

    companion object {
        val WATCHING = setOf("tabs", "webNavigation")
        val REQUESTS = setOf("webRequest", "webRequestBlocking", "declarativeNetRequest", "declarativeNetRequestWithHostAccess")

        fun of(m: JSONObject): Asks {
            fun list(a: JSONArray?) = if (a == null) emptyList() else (0 until a.length()).mapNotNull { i -> a.opt(i) as? String }
            fun isHost(p: String) = "://" in p || p == "<all_urls>"
            val all = list(m.optJSONArray("permissions"))
            val scripts = m.optJSONArray("content_scripts")
            val matches = if (scripts == null) emptyList() else (0 until scripts.length()).flatMap { list(scripts.optJSONObject(it)?.optJSONArray("matches")) }
            val gecko = listOf("browser_specific_settings", "applications").firstNotNullOfOrNull { m.optJSONObject(it)?.optJSONObject("gecko") }
            return Asks(all.filterNot(::isHost), (list(m.optJSONArray("host_permissions")) + all.filter(::isHost) + matches).distinct(),
                gecko?.optJSONObject("data_collection_permissions")?.optJSONArray("required")?.let(::list))
        }
    }
}

/** Nothing to tell the user about: its own storage, timers, and what only says where its scripts go. */
private val QUIET = setOf("storage", "unlimitedStorage", "alarms", "scripting", "activeTab", "fontSettings", "declarativeNetRequestFeedback", "idle", "offscreen", "mozillaAddons", "contextualIdentities", "theme", "dns", "publicSuffix", "favicon", "power", "system.display")

private val NOT_GIVEN = mapOf(
    "cookies" to R.string.ext_p_cookies, "history" to R.string.ext_p_history, "bookmarks" to R.string.ext_p_bookmarks, "downloads" to R.string.ext_p_downloads,
    "notifications" to R.string.ext_p_notifications, "geolocation" to R.string.ext_p_location, "privacy" to R.string.ext_p_privacy, "management" to R.string.ext_p_management,
    "browsingData" to R.string.ext_p_browsing_data, "topSites" to R.string.ext_p_top_sites, "sessions" to R.string.ext_p_sessions, "identity" to R.string.ext_p_identity,
    "menus" to R.string.ext_p_menus, "contextMenus" to R.string.ext_p_menus,
)

private val DATA = mapOf(
    "authenticationInfo" to R.string.ext_d_authentication, "bookmarksInfo" to R.string.ext_p_bookmarks, "browsingActivity" to R.string.ext_d_browsing,
    "financialAndPaymentInfo" to R.string.ext_d_financial, "healthInfo" to R.string.ext_d_health, "locationInfo" to R.string.ext_p_location,
    "personalCommunications" to R.string.ext_d_communications, "personallyIdentifyingInfo" to R.string.ext_d_identifying, "searchTerms" to R.string.ext_d_search,
    "technicalAndInteraction" to R.string.ext_d_technical, "websiteActivity" to R.string.ext_d_activity, "websiteContent" to R.string.ext_d_content,
)

/** What an extension may do, before it is added and on its page, as browsers say it. [before]: what its version of until now asked for, to mark what is new. */
@Composable
internal fun AsksList(a: Asks, before: Asks? = null) {
    val dim = MaterialTheme.colorScheme.onSurfaceVariant
    val small = MaterialTheme.typography.bodySmall

    @Composable
    fun item(text: String, detail: String? = null, new: Boolean = false) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("•", style = MaterialTheme.typography.bodyMedium)
            Column(Modifier.weight(1f)) {
                Text(text, style = MaterialTheme.typography.bodyMedium)
                if (detail != null) Text(detail, style = small, color = dim)
                if (new) Text(stringResource(R.string.ext_new), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            }
        }
    }

    @Composable
    fun names(list: List<String>, known: Map<String, Int>) = list.map { p -> known[p]?.let { stringResource(it) } ?: p }.distinct().joinToString(", ")

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.ext_can), style = MaterialTheme.typography.titleSmall)
        when {
            a.everySite -> item(stringResource(R.string.ext_can_every_site), stringResource(R.string.ext_can_every_site_desc), before?.everySite == false)
            a.siteNames.isNotEmpty() -> {
                val shown = a.siteNames.take(8).joinToString(", ") + if (a.siteNames.size > 8) " …" else ""
                item(stringResource(R.string.ext_can_sites, shown), stringResource(R.string.ext_can_sites_desc), before != null && !before.everySite && a.siteNames.any { it !in before.siteNames })
            }
        }
        if (a.permissions.any { it in Asks.WATCHING }) item(stringResource(R.string.ext_can_tabs), new = before?.permissions?.none { it in Asks.WATCHING } == true)
        if (a.permissions.any { it in Asks.REQUESTS }) item(stringResource(R.string.ext_can_requests), new = before?.permissions?.none { it in Asks.REQUESTS } == true)
        item(stringResource(R.string.ext_can_storage))
        val refused = a.permissions.filter { it !in QUIET && it !in Asks.WATCHING && it !in Asks.REQUESTS }
        if (refused.isNotEmpty()) {
            Text(stringResource(R.string.ext_not_given), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 4.dp))
            Text(names(refused, NOT_GIVEN), style = MaterialTheme.typography.bodyMedium, color = dim)
        }
        Text(stringResource(R.string.ext_data), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 4.dp))
        val data = a.data?.filter { it != "none" }
        Text(when {
            data == null -> stringResource(R.string.ext_data_unknown)
            data.isEmpty() -> stringResource(R.string.ext_data_none)
            else -> stringResource(R.string.ext_data_some, names(data, DATA))
        }, style = MaterialTheme.typography.bodyMedium, color = dim)
    }
}

/** A drawing (SVG) as a picture: Android reads none, so the engine draws it. */
@SuppressLint("SetJavaScriptEnabled")
internal suspend fun drawSvg(ctx: Context, svg: ByteArray): Bitmap? = withContext(Dispatchers.Main) {
    val web = WebView(ctx)
    try {
        val data = withTimeoutOrNull(5000) {
            suspendCancellableCoroutine<String?> { c ->
                web.settings.javaScriptEnabled = true
                // Only this picture: nothing in it runs, and nothing is fetched.
                web.settings.blockNetworkLoads = true
                web.webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView, url: String) {
                        view.evaluateJavascript("(function(){ try { var i = document.images[0], c = document.createElement('canvas'); c.width = c.height = 128; c.getContext('2d').drawImage(i, 0, 0, 128, 128); return c.toDataURL('image/png'); } catch (e) { return ''; } })()") { if (c.isActive) c.resume(it) }
                    }
                }
                web.loadDataWithBaseURL(null, "<img width=128 height=128 src=\"data:image/svg+xml;base64,${Base64.encodeToString(svg, Base64.NO_WRAP)}\">", "text/html", "utf-8", null)
            }
        }
        data?.trim('"')?.substringAfter("base64,", "")?.takeIf { it.isNotEmpty() }?.let { s -> runCatching { Base64.decode(s, Base64.DEFAULT).let { BitmapFactory.decodeByteArray(it, 0, it.size) } }.getOrNull() }
    } finally { web.destroy() }
}
