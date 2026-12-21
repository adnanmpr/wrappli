package net.wzmn.wrappli.shell

import android.net.Uri
import android.util.Log
import android.view.autofill.AutofillManager
import android.webkit.WebMessage
import android.webkit.WebMessagePort
import android.webkit.WebView

/**
 * Tells the phone's password manager (Android's autofill service: Google's, Samsung Pass, Bitwarden,
 * KeePassDX…) that a sign-in is over, so it offers to save the password.
 *
 * The engine says so by itself only when a page sends a classic form. Many sites sign in by script, with
 * no form sent, and the manager never heard that the sign-in ended: no offer to save (a Samsung user,
 * 2026-12-20). A small script notes that a password was typed, and then that the sign-in moved on: the
 * password field left the page or was hidden, or the page is being left.
 * Then [AutofillManager.commit] ends the autofill session, which is when the manager asks to save. With
 * nothing typed in fields it knows, the manager asks nothing. The page can only send the one word.
 */
class LoginWatch(private val activity: android.app.Activity) {
    /** A password was typed on the page now shown: the next page start also counts as the end of a sign-in. */
    private var typed = false

    fun attach(view: WebView) {
        val url = view.url?.let(Uri::parse)?.takeIf { it.scheme == "https" } ?: return
        val channel = view.createWebMessageChannel()
        channel[0].setWebMessageCallback(object : WebMessagePort.WebMessageCallback() {
            override fun onMessage(port: WebMessagePort, message: WebMessage) {
                when (message.data) {
                    "typed" -> typed = true
                    "done" -> done("the sign-in moved on")
                }
            }
        })
        view.evaluateJavascript(SCRIPT) {
            view.postWebMessage(WebMessage(TOKEN, arrayOf(channel[1])), Uri.parse("https://${url.authority}"))
        }
    }

    /** A new page starts: after a typed password, the sign-in was sent the classic way or by script. */
    fun onPageStarted() { if (typed) done("a new page") }

    private fun done(why: String) {
        typed = false
        val autofill = activity.getSystemService(AutofillManager::class.java) ?: return
        if (!autofill.isEnabled) return
        Log.i("Wrappli", "sign-in over ($why): the password manager may offer to save")
        autofill.commit()
    }

    private companion object {
        const val TOKEN = "wrappli-login"

        val SCRIPT = """
            (function(){
              if (window.__wrappliLogin) return; window.__wrappliLogin = true;
              var port = null, field = null, sent = false;
              function send(s){ if (port) port.postMessage(s); }
              window.addEventListener('message', function(e){
                if (e.data === '$TOKEN' && e.ports && e.ports[0]) { port = e.ports[0]; e.stopImmediatePropagation(); if (field) send('typed'); }
              }, true);
              function over(){ if (field && !sent) { sent = true; send('done'); } }
              document.addEventListener('input', function(e){
                var t = e.target;
                if (t && t.tagName === 'INPUT' && t.type === 'password' && t.value) { field = t; sent = false; send('typed'); }
              }, true);
              // Gone from the page or hidden: the site went on past its sign-in form.
              setInterval(function(){
                if (!field || sent) return;
                if (!field.isConnected || !field.offsetParent) over();
              }, 1000);
              window.addEventListener('pagehide', over, true);
            })();
        """.trimIndent()
    }
}
