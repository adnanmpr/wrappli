package net.wzmn.wrappli.shell

import android.app.Activity
import android.app.AlertDialog
import android.app.KeyguardManager
import android.content.Context
import android.net.Uri
import android.os.CancellationSignal
import android.text.TextUtils
import android.util.Base64
import android.util.Log
import android.webkit.WebView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import net.wzmn.wrappli.shell.Secrets.b64
import net.wzmn.wrappli.shell.Secrets.say
import net.wzmn.wrappli.webmanifest.SecretsFile
import net.wzmn.wrappli.webmanifest.WebAuthn
import org.json.JSONObject
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.Signature
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec

/**
 * Passkeys kept by the app itself. The WebView offers sites none: Android lets only browsers it
 * knows speak for a site, and a password manager signs for any other app in that app's name,
 * which sites refuse (checked with KeePassDX, 2026-12-23).
 *
 * The page's `navigator.credentials` asks the app. The private keys are kept in [Secrets]; each use is one
 * fingerprint, face or screen lock. Which site is asking comes from the WebView (the sender's origin), never from
 * the page, and [WebAuthn.rpId] decides what it may use. Main page only, https only, one request at a time.
 */
object Passkeys {
    private const val TAG = Secrets.TAG
    private var running: Request? = null

    /** An answer to the page: a result, or the error's name as browsers give it. */
    private class Request(val activity: Activity, val web: WebView, val number: Int, private val reply: (String) -> Unit) {
        val cancel = CancellationSignal()
        var dialog: AlertDialog? = null
        var done = false

        fun finish(o: JSONObject) {
            if (done) return
            done = true
            if (running === this) running = null
            dialog?.dismiss()
            reply(o.put("n", number).toString())
        }
        fun fail(name: String, why: String) {
            if (done) return
            Log.i(TAG, "passkey: $name, $why")
            finish(JSONObject().put("error", name))
        }
        fun refused(why: String) = fail("NotAllowedError", why)
        fun drop(name: String, why: String) { runCatching { cancel.cancel() }; fail(name, why) }
    }

    fun install(w: WebView, activity: Activity, config: ShellConfig) {
        if (!config.passkeys || !Secrets.available(activity)) return
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) || !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return
        runCatching {
            WebViewCompat.addWebMessageListener(w, "wrappliPasskeys", setOf("*")) { view, message, source, isMainFrame, proxy ->
                val m = runCatching { JSONObject(message.data.orEmpty()) }.getOrNull() ?: return@addWebMessageListener
                val number = m.optInt("n")
                if (m.optString("kind") == "abort") {
                    if (isMainFrame) running?.takeIf { it.number == number && it.web === view }?.drop("AbortError", "the page stopped it")
                    return@addWebMessageListener
                }
                val r = Request(activity, view, number) { text -> runCatching { proxy.postMessage(text) } }
                // Asked in another window of the app, behind this one (or gone).
                running?.takeIf { it.activity !== activity || it.activity.isDestroyed }?.drop("NotAllowedError", "another window asks")
                when {
                    !isMainFrame -> r.refused("asked from a frame")
                    ConnectionProblems.isDoubtful(source.toString()) -> r.refused("the site's certificate is not valid")
                    running != null -> r.refused("another request is open")
                    activity.isFinishing || AppLock.isCovered(activity) || !view.isShown -> r.refused("the page is not in front")
                    else -> { running = r; runCatching { start(r, view, source.toString(), m) }.onFailure { r.refused(it.toString()) } }
                }
            }
            WebViewCompat.addDocumentStartJavaScript(w, SCRIPT, setOf("*"))
        }.onFailure { Log.w(TAG, "passkeys: $it") }
    }

    /** The app was left with a question of ours open: its window must not stay over the app's lock. */
    fun onLeft(a: Activity) { running?.takeIf { it.activity === a && it.dialog != null }?.drop("NotAllowedError", "the app was left") }

    private fun start(r: Request, web: WebView, origin: String, m: JSONObject) {
        val rpId = WebAuthn.rpId(origin, m.optString("rpId")) ?: return r.fail("SecurityError", "$origin asked for ${m.optString("rpId")}")
        val creating = m.getString("kind") == "create"
        val clientData = WebAuthn.clientData(creating, m.getString("challenge"), origin)
        val listed = m.optJSONArray("ids")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty().toSet()
        // The page may have been left while the question was open.
        fun stillThere() = Uri.parse(web.url.orEmpty()).let { "${it.scheme}://${it.encodedAuthority}" } == origin
        if (creating) create(r, rpId, m, listed, clientData, ::stillThere) else signIn(r, web, rpId, listed, clientData, ::stillThere)
    }

    private fun unlock(r: Request, title: String, text: String, then: (ByteArray) -> Unit) =
        Secrets.unlock(r.activity, title, text, r.cancel, { byUser -> r.fail(if (byUser) "NotAllowedError" else "UnknownError", "not unlocked") }, confirm = true, then = then)

    private fun create(r: Request, rpId: String, m: JSONObject, exclude: Set<String>, clientData: ByteArray, stillThere: () -> Boolean) {
        val algs = m.optJSONArray("algs")
        if (algs != null && algs.length() > 0 && (0 until algs.length()).none { algs.optInt(it) == WebAuthn.ES256 }) return r.fail("NotSupportedError", "no ES256")
        // The site wants a separate security key, not this phone.
        if (m.optString("attachment") == "cross-platform") return r.refused("asks for a security key")
        // Written anew: Android reads base64 loosely, the export file does not.
        val userId = b64(Base64.decode(m.getString("userId"), Secrets.B64).also { require(it.size in 1..64) })
        val userName = m.optString("userName").ifEmpty { m.optString("displayName") }.filterNot { it.isISOControl() }.take(100)
        val a = r.activity
        r.dialog = ChoiceDialog.show(
            a, R.string.pk_create_title, a.getString(R.string.pk_create_text, "<b>${TextUtils.htmlEncode(rpId)}</b>", "<b>${TextUtils.htmlEncode(userName)}</b>"),
            listOf(
                ChoiceDialog.Choice(R.string.pk_create) {
                    r.dialog = null
                    unlock(r, a.getString(R.string.pk_create_title), "$rpId · $userName") { opened ->
                        if (r.done) return@unlock
                        if (!stillThere()) return@unlock r.refused("the page was left")
                        val have = Secrets.passkeys(a)
                        if (have.any { it.id in exclude && it.rpId == rpId }) {
                            say(a, a.getString(R.string.pk_exists, rpId))
                            return@unlock r.fail("InvalidStateError", "already has one")
                        }
                        val idBytes = ByteArray(32).also { SecureRandom().nextBytes(it) }
                        val id = b64(idBytes)
                        val pair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
                        val key = pair.public as ECPublicKey
                        val new = Secrets.close(SecretsFile.Passkey(id, rpId, userId, userName, System.currentTimeMillis(), pair.private.encoded), opened)
                        // One for each account of a site: a new one takes the old one's place.
                        if (!Secrets.savePasskeys(a, have.filterNot { it.rpId == rpId && it.userId == userId } + new)) return@unlock r.fail("UnknownError", "could not be saved")
                        val auth = WebAuthn.authenticatorData(rpId, idBytes, key)
                        Log.i(TAG, "passkey: created for $rpId")
                        r.finish(answer(id, clientData, auth).apply {
                            put("attestationObject", b64(WebAuthn.attestationObject(auth)))
                            put("publicKey", b64(key.encoded))
                        })
                    }
                },
                ChoiceDialog.Choice(R.string.pk_not_now) { r.refused("the user said no") },
            ),
        ) { r.refused("closed") }
    }

    private fun signIn(r: Request, web: WebView, rpId: String, allowed: Set<String>, clientData: ByteArray, stillThere: () -> Boolean) {
        val a = r.activity
        val mine = Secrets.passkeys(a).filter { it.rpId == rpId && (allowed.isEmpty() || it.id in allowed) }.sortedByDescending { it.created }
        fun sign(p: Secrets.Passkey) = unlock(r, a.getString(R.string.pk_sign_in, p.rpId), p.userName) { opened ->
            if (r.done) return@unlock
            if (!stillThere()) return@unlock r.refused("the page was left")
            val auth = WebAuthn.authenticatorData(p.rpId)
            val signed = Signature.getInstance("SHA256withECDSA").run { initSign(SecretsFile.privateKey(Secrets.open(p, opened).key)); update(WebAuthn.signed(auth, clientData)); sign() }
            Log.i(TAG, "passkey: signed in to ${p.rpId}")
            r.finish(answer(p.id, clientData, auth).put("signature", b64(signed)).put("userHandle", p.userId))
        }
        // A site may ask by itself, as its page opens. A face is enough for Android's question, so without a tap just before, ours comes first.
        val tapped = (web as? ShellWebView)?.touchedLately == true
        when {
            mine.isEmpty() -> { say(a, a.getString(R.string.pk_none, rpId)); r.refused("none for $rpId") }
            mine.size == 1 && tapped -> sign(mine[0])
            else -> r.dialog = AlertDialog.Builder(a).setTitle(a.getString(R.string.pk_sign_in, rpId))
                .setItems(mine.map { it.userName.ifEmpty { it.rpId } }.toTypedArray()) { _, i -> r.dialog = null; sign(mine[i]) }
                .setOnCancelListener { r.refused("closed") }
                .show()
        }
    }

    private fun answer(id: String, clientData: ByteArray, auth: ByteArray) =
        JSONObject().put("id", id).put("clientDataJSON", b64(clientData)).put("authenticatorData", b64(auth))

    /** The page's side: `navigator.credentials` for passkeys, everything else as it was. */
    private val SCRIPT = """
        (function(){
          var port = window.wrappliPasskeys, c = navigator.credentials;
          if (window.top !== window || location.protocol !== 'https:' || !port || !c || window.__wrappliPasskeys) return;
          Object.defineProperty(window, '__wrappliPasskeys', { value: true });
          var seq = 0, waiting = {};
          port.onmessage = function(e){
            var m = JSON.parse(e.data), w = waiting[m.n]; if (!w) return; delete waiting[m.n];
            if (m.error) w.no(new DOMException('The operation either timed out or was not allowed.', m.error)); else w.ok(m);
          };
          function bytes(v){ if (ArrayBuffer.isView(v)) return new Uint8Array(v.buffer, v.byteOffset, v.byteLength);
            // By its name: a buffer made in a frame is of another ArrayBuffer.
            if (/ArrayBuffer\]$/.test(Object.prototype.toString.call(v))) return new Uint8Array(v);
            throw new TypeError('not a buffer'); }
          function to(v){ var b = bytes(v), s = ''; for (var i = 0; i < b.length; i++) s += String.fromCharCode(b[i]);
            return btoa(s).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, ''); }
          function from(s){ var t = atob(s.replace(/-/g, '+').replace(/_/g, '/')), b = new Uint8Array(t.length);
            for (var i = 0; i < t.length; i++) b[i] = t.charCodeAt(i); return b.buffer; }
          function stop(n, why){ if (!waiting[n]) return; var w = waiting[n]; delete waiting[n]; port.postMessage(JSON.stringify({ kind: 'abort', n: n })); w.no(why); }
          function ask(m, signal, timeout){ return new Promise(function(ok, no){
            if (signal && signal.aborted) return no(signal.reason);
            m.n = ++seq; waiting[m.n] = { ok: ok, no: no };
            if (signal) signal.addEventListener('abort', function(){ stop(m.n, signal.reason); });
            // The site's own limit, but never too short to find a finger.
            setTimeout(function(){ stop(m.n, new DOMException('The operation timed out.', 'NotAllowedError')); }, Math.min(Math.max(timeout || 300000, 60000), 600000));
            port.postMessage(JSON.stringify(m)); }); }
          function type(name, parent){
            if (window[name]) return window[name];
            var f = function(){ throw new TypeError('Illegal constructor'); };
            Object.defineProperty(f, 'name', { value: name });
            if (parent) { f.prototype = Object.create(parent.prototype); Object.defineProperty(f.prototype, 'constructor', { value: f, configurable: true, writable: true }); }
            Object.defineProperty(f.prototype, Symbol.toStringTag, { value: name, configurable: true });
            Object.defineProperty(window, name, { value: f, configurable: true, writable: true });
            return f; }
          var Cred = type('PublicKeyCredential', window.Credential), Resp = type('AuthenticatorResponse'),
              Made = type('AuthenticatorAttestationResponse', Resp), Signed = type('AuthenticatorAssertionResponse', Resp);
          function make(f, fields){ var o = Object.create(f.prototype);
            for (var k in fields) Object.defineProperty(o, k, { value: fields[k], enumerable: typeof fields[k] !== 'function' }); return o; }
          function credential(m, extensions){
            var made = !!m.attestationObject, json = { clientDataJSON: m.clientDataJSON, authenticatorData: m.authenticatorData }, r;
            if (made) {
              json.attestationObject = m.attestationObject; json.publicKey = m.publicKey; json.publicKeyAlgorithm = -7; json.transports = ['internal'];
              r = make(Made, { clientDataJSON: from(m.clientDataJSON), attestationObject: from(m.attestationObject), getTransports: function(){ return ['internal']; },
                getAuthenticatorData: function(){ return from(m.authenticatorData); }, getPublicKey: function(){ return from(m.publicKey); }, getPublicKeyAlgorithm: function(){ return -7; } });
            } else {
              json.signature = m.signature; json.userHandle = m.userHandle;
              r = make(Signed, { clientDataJSON: from(m.clientDataJSON), authenticatorData: from(m.authenticatorData), signature: from(m.signature), userHandle: from(m.userHandle) });
            }
            return make(Cred, { id: m.id, rawId: from(m.id), type: 'public-key', authenticatorAttachment: 'platform', response: r,
              getClientExtensionResults: function(){ return extensions; },
              toJSON: function(){ return { id: m.id, rawId: m.id, type: 'public-key', authenticatorAttachment: 'platform', response: json, clientExtensionResults: extensions }; } });
          }
          function ids(l){ return (l || []).map(function(x){ return to(x.id); }); }
          // The page goes: nobody is left to take the answer.
          window.addEventListener('pagehide', function(){ for (var n in waiting) stop(+n, new DOMException('The page was left.', 'AbortError')); });
          var create = c.create, get = c.get;
          function put(name, f){ Object.defineProperty(c, name, { value: f, configurable: true, writable: true }); }
          put('create', function(o){
            var p = o && o.publicKey; if (!p) return create.apply(c, arguments);
            // Offered quietly after a password sign-in: no window for what the user did not ask.
            if (o.mediation === 'conditional') return Promise.reject(new DOMException('Not available.', 'NotAllowedError'));
            return Promise.resolve().then(function(){
              if (!p.rp || !p.user || !p.pubKeyCredParams) throw new TypeError('publicKey: a member is missing');
              return ask({ kind: 'create', challenge: to(p.challenge), rpId: p.rp.id || '', userId: to(p.user.id), userName: String(p.user.name || ''), displayName: String(p.user.displayName || ''),
                algs: p.pubKeyCredParams.map(function(x){ return x.alg; }), ids: ids(p.excludeCredentials),
                attachment: (p.authenticatorSelection || {}).authenticatorAttachment || '' }, o.signal, p.timeout);
            }).then(function(m){ return credential(m, p.extensions && p.extensions.credProps ? { credProps: { rk: true } } : {}); });
          });
          put('get', function(o){
            var p = o && o.publicKey; if (!p) return get.apply(c, arguments);
            // Offered quietly in the site's name field: not here (and said so below). It waits, as in a browser without a passkey.
            if (o.mediation === 'conditional') return new Promise(function(ok, no){ var s = o.signal;
              if (s) { if (s.aborted) no(s.reason); else s.addEventListener('abort', function(){ no(s.reason); }); } });
            return Promise.resolve().then(function(){
              return ask({ kind: 'get', challenge: to(p.challenge), rpId: p.rpId || '', ids: ids(p.allowCredentials) }, o.signal, p.timeout);
            }).then(function(m){ return credential(m, {}); });
          });
          Cred.isUserVerifyingPlatformAuthenticatorAvailable = function(){ return Promise.resolve(true); };
          Cred.isConditionalMediationAvailable = function(){ return Promise.resolve(false); };
          Cred.getClientCapabilities = function(){ return Promise.resolve({ conditionalCreate: false, conditionalGet: false, hybridTransport: false,
            passkeyPlatformAuthenticator: true, userVerifyingPlatformAuthenticator: true, relatedOrigins: false, signalAllAcceptedCredentials: false, signalCurrentUserDetails: false, signalUnknownCredential: false }); };
          function copy(o){ var n = {}; for (var k in o) n[k] = o[k]; return n; }
          function listFrom(l){ return (l || []).map(function(x){ x = copy(x); x.id = from(x.id); return x; }); }
          Cred.parseCreationOptionsFromJSON = function(j){ var o = copy(j); o.challenge = from(j.challenge); o.user = copy(j.user); o.user.id = from(j.user.id);
            o.excludeCredentials = listFrom(j.excludeCredentials); return o; };
          Cred.parseRequestOptionsFromJSON = function(j){ var o = copy(j); o.challenge = from(j.challenge); o.allowCredentials = listFrom(j.allowCredentials); return o; };
        })();
    """.trimIndent()
}
