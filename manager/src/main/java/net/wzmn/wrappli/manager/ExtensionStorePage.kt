package net.wzmn.wrappli.manager

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

/** The stores. [asComputer]: Chrome's has no page for phones; Firefox's shows there what works on Android. */
enum class Store(val title: Int, val start: String, val hosts: Set<String>, val asComputer: Boolean) {
    FIREFOX(R.string.ext_firefox_store, "https://addons.mozilla.org/android/", setOf("addons.mozilla.org"), false),
    CHROME(R.string.ext_chrome_store, "https://chromewebstore.google.com/category/extensions", setOf("chromewebstore.google.com", "consent.google.com"), true),
}

/**
 * The store itself, as a web page the user looks around in. Nothing in the page is read or
 * changed: a bar of ours under it adds the extension whose page is open, known from the address alone.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun ExtensionStorePage(m: ExtensionsModel, store: Store, have: Set<String>, app: AppRecord?, onBack: () -> Unit) {
    val ctx = LocalContext.current
    var url by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf<String?>(null) }
    val web = remember(store) {
        WebView(ctx).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.builtInZoomControls = true
            settings.displayZoomControls = false
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = store.asComputer
            val major = Regex("Chrome/(\\d+)").find(WebSettings.getDefaultUserAgent(ctx))?.groupValues?.get(1) ?: "140"
            settings.userAgentString = if (store.asComputer) "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$major.0.0.0 Safari/537.36"
                // As Firefox for Android: to others the store only offers to install Firefox. The two browsers' version numbers run close.
                else "Mozilla/5.0 (Android 16; Mobile; rv:$major.0) Gecko/$major.0 Firefox/$major.0"
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    // The store's own "Add" button is a link to the package: added here.
                    if (request.isForMainFrame && request.url.host in store.hosts && request.url.path.orEmpty().endsWith(".xpi")) {
                        val page = view.url.orEmpty()
                        if (request.hasGesture()) m.offerUrl(if (ExtensionsModel.isStoreLink(page)) page else request.url.toString(), app?.packageName)
                        return true
                    }
                    if (!request.isForMainFrame || request.url.let { it.scheme == "https" && it.host in store.hosts }) return false
                    // An extension's own site, a sign-in: not here.
                    if (request.hasGesture() && request.url.scheme == "https") runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, request.url)) }
                    return true
                }
                override fun onPageStarted(view: WebView, u: String, icon: Bitmap?) { loading = true; failed = null; url = u }
                override fun onPageFinished(view: WebView, u: String) { loading = false }
                // The store goes from page to page without loading a new one.
                override fun doUpdateVisitedHistory(view: WebView, u: String, isReload: Boolean) { url = u }
                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: android.webkit.WebResourceError) {
                    if (request.isForMainFrame) { loading = false; failed = error.description.toString() }
                }
            }
            loadUrl(store.start)
        }
    }
    DisposableEffect(Unit) { onDispose { web.destroy() } }
    BackHandler { if (web.canGoBack()) web.goBack() else onBack() }
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        TopBar(stringResource(store.title), onBack)
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        failed?.let { Text(stringResource(R.string.ext_store_failed, it), color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp)) }
        AndroidView({ web }, Modifier.weight(1f).fillMaxWidth())
        val id = ExtensionsModel.storeKey(url)
        Surface(tonalElevation = 3.dp) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(if (id == null) stringResource(R.string.ext_store_hint) else "", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(enabled = id != null && id !in have, onClick = { m.offerUrl(url, app?.packageName) }) { Text(stringResource(if (id != null && id in have) R.string.ext_added else R.string.ext_store_add)) }
            }
        }
    }
}
