package net.wzmn.wrappli.shell

import android.app.Activity
import android.app.AlertDialog
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import net.wzmn.wrappli.webmanifest.SecretsFile
import org.json.JSONObject
import java.util.WeakHashMap

/**
 * The app's own password keeper (Settings → Passwords and passkeys): offers to save what was typed in a
 * sign-in form, and to fill it on the very same address (scheme, host and port, as the WebView reports it,
 * never as the page says). Kept in [Secrets]: saving and filling each take one unlock.
 *
 * The page's script tells what forms the page has and what was typed when one was sent; a password is given to a
 * page only after a tap on the bar (or none, where the user chose so) and the unlock, and only to the page that had the form. Whether the
 * site took the password shows in what follows: no password field for a moment means it did, the form again that
 * it did not. Main page of each WebView only.
 */
object Passwords {
    private class Page(val web: WebView, val activity: Activity, val doc: String, val origin: String, val password: Boolean, val fill: Boolean, val auto: Boolean, val reply: JavaScriptReplyProxy)
    private class Typed(val web: WebView, val activity: Activity, val doc: String, val origin: String, val user: String, val password: String, val at: Long) {
        /** The form went since: if it comes back, the site refused. */
        var gone = false
        val isFresh get() = SystemClock.elapsedRealtime() - at < KEEP_MS && !activity.isFinishing && !activity.isDestroyed
    }

    private const val KEEP_MS = 120_000L
    private const val SETTLED_MS = 2_000L
    private const val AUTO_MS = 400L

    private val main = Handler(Looper.getMainLooper())
    /** What each page last said it has. */
    private val pages = WeakHashMap<WebView, Page>()
    /** The page the user sees in each screen: a pop-up, else the main one. */
    private val front = WeakHashMap<Activity, WebView>()
    private var typed: Typed? = null
    /** On the bar now, waiting for the user's Save. */
    private var offered: Typed? = null
    /** Sites that ask for the name on one page and the password on the next. */
    private var name: Typed? = null
    /** The account last filled on each site: a page that shows no name field is about it. */
    private val filled = mutableMapOf<String, String>()
    private var bar: SecretsBar? = null
    /** The page whose offer to fill was closed. */
    private var closedFor = ""
    /** When the unlock question last opened by itself for a site ([ShellConfig.passwordsAuto]), and on which page. */
    private class Asked(var doc: String, val at: Long) { var refused = false }
    private val asked = mutableMapOf<String, Asked>()
    private var auto: Runnable? = null
    private val decide = Runnable { val t = typed; typed = null; if (t != null) offerToSave(t) }
    private val forget = Runnable { typed = null; name = null; if (offered != null) hideBar() }

    fun install(w: WebView, activity: Activity, config: ShellConfig) {
        if (!config.passwords || !Secrets.available(activity)) return
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) || !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return
        runCatching {
            WebViewCompat.addWebMessageListener(w, "wrappliPasswords", setOf("*")) { view, message, source, isMainFrame, proxy ->
                val origin = source.toString()
                val m = runCatching { JSONObject(message.data.orEmpty()) }.getOrNull()
                if (m != null && isMainFrame && SecretsFile.isOrigin(origin) && !ConnectionProblems.isDoubtful(origin)) heard(activity, view, origin, m, proxy, config)
            }
            WebViewCompat.addDocumentStartJavaScript(w, SCRIPT, setOf("*"))
        }.onFailure { Log.w(Secrets.TAG, "passwords: $it") }
    }

    private fun heard(a: Activity, web: WebView, origin: String, m: JSONObject, proxy: JavaScriptReplyProxy, config: ShellConfig) {
        val now = SystemClock.elapsedRealtime()
        val doc = m.optString("d").take(40)
        // Shown in the app's own bar: no line breaks, no marks that turn the text's direction.
        val user = m.optString("user").filterNot { it.isISOControl() || it.category == CharCategory.FORMAT }.trim().take(200)
        fun later() { main.removeCallbacks(forget); main.postDelayed(forget, KEEP_MS) }
        when (m.optString("k")) {
            "user" -> { name = Typed(web, a, doc, origin, user, "", now); later() }
            "given" -> if (!config.incognito) {
                val password = m.optString("password")
                if (password.isEmpty() || password.length > 1000) return
                val who = user.ifEmpty { name?.takeIf { it.origin == origin && it.isFresh }?.user.orEmpty() }.ifEmpty { filled[origin].orEmpty() }
                    .ifEmpty { Secrets.passwords(a).filter { it.origin == origin }.singleOrNull()?.user.orEmpty() }
                typed = Typed(web, a, doc, origin, who, password, now)
                later()
            }
            "form" -> {
                val p = Page(web, a, doc, origin, m.optBoolean("p"), m.optBoolean("fill"), config.passwordsAuto && m.optBoolean("p") && m.optBoolean("empty"), proxy)
                // The form went: when it comes again on the same page, it is another sign-in.
                if (!p.password) asked[origin]?.doc = ""
                pages[web] = p
                typed?.takeIf { it.web === web }?.let { t ->
                    main.removeCallbacks(decide)
                    when {
                        // The form went: signed in, or only redrawn (a wrong password): seen in a moment.
                        !p.password -> { t.gone = true; main.postDelayed(decide, SETTLED_MS) }
                        // Asked again: refused.
                        t.origin == origin && (t.gone || t.doc != doc) -> typed = null
                    }
                }
                // The refusal came late, after the offer: taken back.
                offered?.takeIf { p.password && it.web === web && it.origin == origin }?.let { hideBar() }
                offerToFill(p)
            }
        }
    }

    // ---- Saving ----

    private fun offerToSave(t: Typed) {
        val a = t.activity
        if (!t.isFresh || AppLock.isCovered(a) || t.origin in Secrets.never(a)) return
        val here = Secrets.passwords(a).filter { it.origin == t.origin }
        // The very one kept (or just filled by us), also where the page showed no name.
        if (here.any { it.same.isNotEmpty() && (it.user == t.user || t.user.isEmpty()) && it.same == Secrets.sameMark(t.origin, it.user, t.password) }) return
        val update = here.any { it.user == t.user }
        val host = hostOf(t.origin)
        val who = short(t.user)
        val text = when {
            t.user.isEmpty() -> a.getString(if (update) R.string.pw_update_q else R.string.pw_save_q_site, host)
            else -> a.getString(if (update) R.string.pw_update_q else R.string.pw_save_q, who) + "\n" + host
        }
        val never = R.string.pw_never to { Secrets.setNever(a, Secrets.never(a) + t.origin) }
        show(a, SecretsBar.SAVE, text, listOfNotNull(never.takeIf { !update }, (if (update) R.string.pw_update else R.string.pw_save) to { save(t) })) {}
        offered = t
    }

    private fun save(t: Typed) {
        val a = t.activity
        // Not confirmed, or it did not work: the offer comes back, the password is still here.
        Secrets.unlock(a, a.getString(R.string.pw_save_title), hostOf(t.origin), CancellationSignal(), { byUser ->
            if (!byUser) Secrets.say(a, a.getString(R.string.pk_failed))
            offerToSave(t)
        }) { opened ->
            val new = Secrets.close(SecretsFile.Password(t.origin, t.user, t.password, System.currentTimeMillis()), opened)
            val ok = Secrets.savePasswords(a, Secrets.merged(Secrets.passwords(a), listOf(new)))
            Secrets.say(a, a.getString(if (ok) R.string.pw_saved else R.string.pk_failed))
        }
    }

    // ---- Filling ----

    /** The list of a site's accounts, while it is open. */
    private var choosing: AlertDialog? = null

    private fun offerToFill(p: Page) {
        val a = p.activity
        auto?.let(main::removeCallbacks)
        // Behind a pop-up: not what the user sees.
        if (front[a].let { it != null && it !== p.web }) return
        // An offer to save is not pushed away by the next page.
        if (offered?.activity === a) return
        val mine = if (p.fill && p.doc != closedFor && !AppLock.isCovered(a)) Secrets.passwords(a).filter { it.origin == p.origin }.sortedByDescending { it.created } else emptyList()
        if (mine.isEmpty()) { if (bar?.activity === a) hideBar(); return }
        val title = a.getString(R.string.pk_sign_in, hostOf(p.origin))
        val one = mine.singleOrNull()
        show(a, SecretsBar.FILL, if (one == null || one.user.isEmpty()) title else title + "\n" + short(one.user), listOf((if (one != null) R.string.pw_fill else R.string.pw_choose) to {
            if (one != null) fill(p, one)
            else AlertDialog.Builder(a).setTitle(title)
                .setItems(mine.map { short(it.user).ifEmpty { hostOf(it.origin) } }.toTypedArray()) { _, i -> fill(p, mine[i]) }
                .setOnCancelListener { offerToFill(p) }.show().also { choosing = it }
        })) { closedFor = p.doc }
        if (one != null && p.auto) askSoon(p, one)
    }

    /**
     * The unlock question without a tap on the bar (which stays when there is none): once for a page, not again after the
     * user's no until the app is opened anew, and not when the form is back at once (the site refused the password).
     */
    private fun askSoon(p: Page, s: Secrets.Password) {
        val a = p.activity
        val r = Runnable {
            val last = asked[p.origin]
            val now = SystemClock.elapsedRealtime()
            // The window's focus: the app is what the user sees, with nothing of ours or of the site's over it.
            if (pages[p.web] !== p || p.doc == closedFor || bar?.kind != SecretsBar.FILL || !a.hasWindowFocus() || AppLock.isCovered(a) || Secrets.isAsking) return@Runnable
            if (last != null && (last.refused || last.doc == p.doc || now - last.at < KEEP_MS)) return@Runnable
            asked[p.origin] = Asked(p.doc, now)
            hideBar()
            fill(p, s, byItself = true)
        }
        auto = r
        main.postDelayed(r, AUTO_MS)
    }

    private fun fill(p: Page, s: Secrets.Password, byItself: Boolean = false) {
        val a = p.activity
        Secrets.unlock(a, a.getString(R.string.pk_sign_in, hostOf(p.origin)), short(s.user), CancellationSignal(), { byUser ->
            if (byItself) asked[p.origin]?.refused = true else if (!byUser) Secrets.say(a, a.getString(R.string.pk_failed))
            offerToFill(p)
        }, confirm = byItself) { opened ->
            // The page may have moved on to its password field meanwhile (the same page, another message).
            val now = pages[p.web]?.takeIf { it.doc == p.doc && it.origin == p.origin } ?: p
            // The page moved to another site, or its certificate came into doubt.
            val shown = android.net.Uri.parse(p.web.url.orEmpty()).let { "${it.scheme}://${it.encodedAuthority}" }
            if (shown != p.origin || ConnectionProblems.isDoubtful(p.origin)) { Log.i(Secrets.TAG, "password: the page was left"); return@unlock }
            val o = JSONObject().put("user", s.user)
            if (now.password) o.put("password", Secrets.open(s, opened).password)
            filled[p.origin] = s.user
            runCatching { now.reply.postMessage(o.toString()) }
        }
    }

    // ---- The bar ----

    private fun show(a: Activity, kind: Int, text: String, actions: List<Pair<Int, () -> Unit>>, closed: () -> Unit) {
        hideBar()
        val root = a.findViewById<android.view.ViewGroup>(android.R.id.content)?.getChildAt(0) as? FrameLayout ?: return
        bar = SecretsBar(a, kind, text, actions.map { (label, run) -> label to { hideBar(); run() } }) { hideBar(); closed() }.also { it.showIn(root) }
    }

    /** With the bar goes what it held. */
    private fun hideBar() { bar?.hide(); bar = null; offered = null }

    // ---- The app's screens ----

    /** [web] is now what the user sees in [a]: a pop-up opened, or closed over the page under it. */
    fun inFront(a: Activity, web: WebView) {
        if (front.put(a, web) === web) return
        if (bar?.kind == SecretsBar.FILL && bar?.activity === a) hideBar()
        pages[web]?.let(::offerToFill)
    }

    /** A pop-up closed. One that closed itself after a sign-in was given: the site took it. */
    fun closed(web: WebView) {
        pages.remove(web)
        if (typed?.web === web) { main.removeCallbacks(decide); main.postDelayed(decide, SETTLED_MS) }
    }

    /** The app was left: what was typed is not kept past it, and no offer waits over its lock. */
    fun onLeft(a: Activity) {
        if (typed?.activity === a) { main.removeCallbacks(decide); typed = null }
        if (name?.activity === a) name = null
        if (bar?.activity === a) hideBar()
        auto?.let(main::removeCallbacks)
        choosing?.let { d -> runCatching { d.dismiss() } }
        choosing = null
    }

    /** Back in the app: the page still has its form, and it will not say so again. */
    fun onBack(a: Activity) = AppLock.whenOpen(a, "fill") { (front[a] ?: pages.values.lastOrNull { it.activity === a }?.web)?.let { pages[it] }?.let(::offerToFill) }

    /** The screen is gone, and its pages with it. */
    fun closed(a: Activity) {
        onLeft(a)
        if (a.isFinishing && a.isTaskRoot) asked.clear()
        front.remove(a)
        pages.values.removeAll { it.activity === a }
    }

    private fun short(user: String) = if (user.length > 60) user.take(59) + "…" else user

    /** The site's name as shown to the user; one without encryption says so. */
    fun hostOf(origin: String): String = android.net.Uri.parse(origin).let { (if (it.scheme == "http") "http://" else "") + it.host.orEmpty().removePrefix("www.") + (if (it.port != -1) ":${it.port}" else "") }

    /** The page's side (tested on many kinds of forms outside the app). */
    private val SCRIPT = """
        (function(){
          var port = window.wrappliPasswords;
          if (window.top !== window || !port || window.__wrappliPasswords || !/^https?:$/.test(location.protocol)) return;
          Object.defineProperty(window, '__wrappliPasswords', { value: true });
          var secret = new WeakSet(), told = null, sent = '', timer = 0, doc = Math.random().toString(36).slice(2);
          function send(o){ o.d = doc; port.postMessage(JSON.stringify(o)); }
          // Every field of the page, those inside components too (open shadow roots).
          function fields(){
            var out = [];
            (function walk(root){
              root.querySelectorAll('*').forEach(function(e){ if (e.tagName === 'INPUT') out.push(e); else if (e.shadowRoot) walk(e.shadowRoot); });
            })(document);
            return out.filter(function(e){
              if (e.type === 'password') secret.add(e);
              if (e.disabled || e.readOnly) return false;
              var r = e.getBoundingClientRect(); if (r.width < 8 || r.height < 8) return false;
              var s = getComputedStyle(e); return s.visibility !== 'hidden' && s.opacity !== '0';
            });
          }
          function hint(e){ return (e.getAttribute('autocomplete') || '').toLowerCase(); }
          // A code from a message, a card's number on its back, a PIN: hidden while typed, but no account's password.
          function isCode(e){
            var max = e.maxLength;
            return /one-time-code|cc-/.test(hint(e)) || (max > 0 && max <= 4) || (max > 0 && max <= 8 && /numeric|decimal|tel/.test(e.inputMode));
          }
          function isName(e){ return !secret.has(e) && /^(text|email|tel)$/.test(e.type) && !/one-time-code|cc-|search/.test(hint(e)); }
          function look(){
            var all = fields(), p = all.filter(function(e){ return secret.has(e) && !isCode(e); }), first = p[0], name = null;
            if (first) {
              var before = all.slice(0, all.indexOf(first)).filter(function(e){ return isName(e) && (!first.form || !e.form || e.form === first.form); });
              name = before.filter(function(e){ return /username|email/.test(hint(e)); }).pop() || before.pop() || null;
            } else name = all.filter(function(e){ return isName(e) && (/username/.test(hint(e)) || /^(username|user|login|identifier|loginfmt)$/i.test(e.name || e.id)); })[0] || null;
            // Choosing a password, not giving it: two fields for the new one, or the site says so.
            return { p: p, name: name, fresh: !!first && (/new-password/.test(hint(first)) || p.length > 1) };
          }
          // What the page has now: a password to give, a name to give, or neither.
          function tell(){
            timer = 0;
            var l = look(), now = { k: 'form', p: l.p.length > 0, u: !!l.name, fill: !l.fresh && !!(l.p.length || l.name) }, s = JSON.stringify(now);
            if (s !== told) { told = s; now.empty = !(l.p[0] && l.p[0].value); send(now); }
          }
          function soon(ms){ if (!timer) timer = setTimeout(tell, ms); }
          // Sent (perhaps): what was typed. Whether the site took it shows in what comes next.
          function given(){
            var l = look(), full = l.p.filter(function(e){ return e.value; }), user = l.name ? l.name.value.trim() : '';
            if (!full.length) { if (user && !l.p.length) send({ k: 'user', user: user }); return; }
            var fresh = full.filter(function(e){ return /new-password/.test(hint(e)); });
            // Changing a password: old, new, new again. The new one is what counts.
            var e = fresh[0] || (full.length > 1 ? full[full.length - 1] : full[0]), s = user + '\n' + e.value;
            if (s === sent) return;
            sent = s; send({ k: 'given', user: user, password: e.value });
          }
          document.addEventListener('submit', given, true);
          document.addEventListener('keydown', function(e){
            if (e.key !== 'Enter') return;
            var l = look(), t = e.composedPath()[0]; if (t === l.name || l.p.indexOf(t) >= 0) given();
          }, true);
          function isButton(x){ return !!x.tagName && (x.tagName === 'BUTTON' || (x.tagName === 'INPUT' && /submit|button|image/.test(x.type)) || (!!x.getAttribute && x.getAttribute('role') === 'button')); }
          function words(x){ return (x.value && x.tagName === 'INPUT' ? x.value : x.textContent || '').trim(); }
          // A button of the sign-in itself: of its form, or, with no form, of the nearest part of the page that holds the
          // fields and a button with words. Not the X of the window around it.
          function ofSignIn(button){
            var l = look(), f = l.p[0] || l.name; if (!f) return false;
            if (f.form && button.form === f.form) return true;
            if (words(button).length < 2) return false;
            if (f.form) return f.form.contains(button);
            var up = f.parentNode;
            while (up && up !== document && !(up.contains && (!l.name || up.contains(l.name)) && Array.prototype.some.call(up.querySelectorAll('button,input,[role=button]'), function(x){ return isButton(x) && words(x).length > 1; }))) up = up.parentNode;
            return !!up && up.contains(button);
          }
          document.addEventListener('click', function(e){ var x = e.composedPath().filter(isButton)[0]; if (x && ofSignIn(x)) given(); }, true);
          document.addEventListener('input', function(){ sent = ''; }, true);
          document.addEventListener('focusin', function(){ soon(100); }, true);
          function put(e, v){
            e.focus();
            Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, 'value').set.call(e, v);
            e.dispatchEvent(new Event('input', { bubbles: true, composed: true }));
            e.dispatchEvent(new Event('change', { bubbles: true, composed: true }));
          }
          port.onmessage = function(e){
            var m = JSON.parse(e.data), l = look(); if (l.fresh) return;
            if (l.name && m.user) put(l.name, m.user);
            if (l.p[0] && m.password) put(l.p[0], m.password);
          };
          function start(){
            new MutationObserver(function(){ soon(400); }).observe(document.documentElement, { childList: true, subtree: true, attributes: true, attributeFilter: ['type', 'style', 'class', 'hidden', 'disabled'] });
            soon(600);
          }
          if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', start); else start();
          // Back to a page kept whole: it says again what it has.
          window.addEventListener('pageshow', function(e){ if (e.persisted) { told = null; soon(100); } });
        })();
    """.trimIndent()
}
