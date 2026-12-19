package net.wzmn.wrappli.shell

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.Log
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import net.wzmn.wrappli.webmanifest.Json
import net.wzmn.wrappli.webmanifest.WebPushCrypto

/**
 * What the UnifiedPush distributor (ntfy…) sends: the subscription's address, and messages, also
 * while the app is closed. Anyone can send these broadcasts, so each must name a subscription's
 * secret token, and a message must decrypt with that subscription's keys.
 */
class PushReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val token = intent.getStringExtra("token") ?: return
        when (intent.action) {
            "org.unifiedpush.android.connector.NEW_ENDPOINT" ->
                intent.getStringExtra("endpoint")?.takeIf { it.startsWith("https://") }?.let { WebPush.onEndpoint(context, token, it) }
            "org.unifiedpush.android.connector.REGISTRATION_FAILED" -> WebPush.onFailed(token)
            // From Wrappli's Notifications screen ("Stop"): also block the site, or it would
            // quietly subscribe again on its next visit.
            "org.unifiedpush.android.connector.UNREGISTERED" -> WebPush.remove(context, token, block = intent.getBooleanExtra("wrappliBlock", false))
            "org.unifiedpush.android.connector.MESSAGE" -> {
                // A registration this app no longer has (an old attempt): the distributor forgets it.
                val sub = WebPush.byToken(context, token) ?: run {
                    sendingPackage(context)?.let { context.sendBroadcast(WebPush.distIntent(context, it, register = false).putExtra("token", token)) }
                    tell(context, token, false, "not registered", goAsync())
                    return
                }
                val body = intent.getByteArrayExtra("bytesMessage") ?: run { tell(context, token, false, "no message", goAsync()); return }
                intent.getStringExtra("id")?.let { id ->
                    context.sendBroadcast(Intent(WebPush.DIST_ACK).setPackage(sendingPackage(context)).putExtra("token", token).putExtra("id", id))
                }
                val encryption = intent.getStringExtra("wrappliEncryption")
                val cryptoKey = intent.getStringExtra("wrappliCryptoKey")
                val plain = when {
                    body.isEmpty() -> ByteArray(0) // a push without a payload
                    encryption != null && cryptoKey != null -> WebPushCrypto.decryptAesgcm(body, sub.keys, encryption, cryptoKey)
                    else -> WebPushCrypto.decrypt(body, sub.keys)
                }
                if (plain == null) { Log.w("Wrappli", "push: a message that does not decrypt, dropped"); tell(context, token, false, "does not decrypt", goAsync()); return }
                Log.i("Wrappli", "push: message for ${sub.scope}, ${plain.size} bytes")
                val pending = goAsync()
                val before = WebPush.shown.get()
                PushDelivery(context.applicationContext, sub.scope, plain, onDone = { problem ->
                    tell(context, token, WebPush.shown.get() != before, problem, pending)
                }).start()
            }
        }
    }

    /** Wrappli's Notifications screen says what became of the message. */
    private fun tell(context: Context, token: String, shown: Boolean, detail: String, pending: PendingResult) {
        val app = context.applicationContext
        if (!shown) Log.w("Wrappli", "push: no notification: ${detail.ifEmpty { "the site showed none" }}")
        kotlin.concurrent.thread(name = "push-result") {
            runCatching {
                ManagerLink(app, ShellConfig.load(app)).call("pushResult", android.os.Bundle().apply {
                    putString("token", token); putBoolean("shown", shown); putString("detail", detail)
                })
            }
            pending.finish()
        }
    }

    private fun sendingPackage(ctx: Context): String? = WebPush.distributor(ctx)
}

/**
 * Hands a push message to the site's service worker, as a browser does: a hidden WebView opens a
 * page of the site that the app answers itself ([WebPush.PUSH_PATH], never the network), which
 * posts it to the service worker of [scope], whose "push" listener then shows what it wants ([WebPush.intercept] turns
 * its showNotification into Android's). A worker that still holds an older version of our part
 * ([WebPush.workerVersion]) is renewed first. Without a service worker, a message that plainly holds a
 * title is shown as it is.
 */
class PushDelivery(
    private val context: Context,
    private val scope: String,
    private val data: ByteArray,
    /** Given what went wrong, or "". */
    private val onDone: (String) -> Unit,
    /** What is posted to the service worker, as JavaScript; null = the push message [data]. */
    private val message: String? = null,
) {
    private val main = Handler(Looper.getMainLooper())
    private var web: WebView? = null
    private var finished = false
    private var problem = ""
    private var page: String? = null

    @SuppressLint("SetJavaScriptEnabled")
    fun start() {
        val config = ShellConfig.load(context)
        WebPush.installServiceWorkerClient(context, config)
        val w = WebView(context)
        web = w
        w.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            safeBrowsingEnabled = false
        }
        Identity.apply(w, config)
        w.webViewClient = object : WebViewClient() {
            override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail) = RendererGone.survive()
            override fun shouldInterceptRequest(view: WebView, request: android.webkit.WebResourceRequest) =
                WebPush.intercept(context, config, request)
        }
        w.webChromeClient = object : WebChromeClient() {
            override fun onReceivedTitle(view: WebView, title: String?) {
                when {
                    title == "done" -> finish()
                    title?.startsWith("done: ") == true -> { problem = title.removePrefix("done: "); finish() }
                    else -> if (title != null && title.substringBefore(' ') in setOf("nosw", "noreg", "error", "timeout")) {
                        Log.w("Wrappli", "push: service worker: $title"); problem = title; fallback(config); finish()
                    }
                }
            }
        }
        val b64 = Base64.encodeToString(data, Base64.NO_WRAP)
        val html = """<!doctype html><title>…</title><script>
            (function(){
              function done(t){ document.title = t; }
              if (!navigator.serviceWorker) { done('nosw'); return; }
              var sw = navigator.serviceWorker, version = null;
              sw.addEventListener('message', function(e){
                var d = e.data; if (!d) return;
                if (d.__wrappliVersion && version) version(d.__wrappliVersion);
                if (d.__wrappliPushDone) done(d.error ? 'done: ' + d.error : 'done');
              });
              sw.startMessages();
              function within(ms, p){ return Promise.race([p, new Promise(function(ok){ setTimeout(ok, ms); })]); }
              // An older worker does not answer at all.
              function current(w){
                return within(3000, new Promise(function(ok){ version = ok; w.postMessage({__wrappliVersion: true}); }))
                  .then(function(v){ return v === ${Json.write(WebPush.workerVersion)}; });
              }
              // Fetches the site's worker again, with our part as it is now, and waits until it works.
              function renew(r){
                return within(10000, r.update().then(function(){
                  var n = r.installing || r.waiting; if (!n) return;
                  return new Promise(function(ok){
                    function look(){
                      if (n.state === 'installed') n.postMessage({__wrappliSkipWaiting: true});
                      if (n.state === 'activated' || n.state === 'redundant') ok();
                    }
                    n.addEventListener('statechange', look); look();
                  });
                })).catch(function(){}); // offline, or the site refused: the worker there is
              }
              sw.getRegistration(${Json.write(scope)}).then(function(r){
                if (!r || !(r.active || r.waiting || r.installing)) { done('noreg'); return; }
                return (r.active ? current(r.active) : Promise.resolve(true)).then(function(ok){ return ok ? null : renew(r); }).then(function(){
                  (r.active || r.waiting || r.installing).postMessage(${message ?: "{__wrappliPush: " + Json.write(b64) + ", front: " + AppFront.now + "}"});
                });
              }).catch(function(e){ done('error ' + e); });
              setTimeout(function(){ done('timeout'); }, 28000);
            })();
            </script>"""
        val origin = android.net.Uri.parse(scope).let { "${it.scheme}://${it.authority}" }
        page = java.util.UUID.randomUUID().toString()
        WebPush.pushPages[page!!] = html
        main.postDelayed({ if (!finished) { Log.w("Wrappli", "push: no answer from the service worker"); problem = "no answer from the service worker"; finish() } }, 30_000)
        w.loadUrl("$origin${WebPush.PUSH_PATH}?id=$page")
    }

    /** No service worker to ask: a message like {"title": …, "body": …} is shown as it is. */
    private fun fallback(config: ShellConfig) {
        val m = runCatching { Json.parseObject(data.decodeToString()) }.getOrNull() ?: return
        val n = (m["notification"] as? Map<*, *>) ?: m
        if (n["title"] is String) WebPush.notify(context, config, n)
    }

    private fun finish() {
        if (finished) return
        finished = true
        page?.let { WebPush.pushPages.remove(it) }
        web?.destroy()
        web = null
        onDone(problem)
    }
}
