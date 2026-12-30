package net.wzmn.wrappli.shell

import android.webkit.WebView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/**
 * A small script in every page and frame, for downloads the WebView cannot hand over by address alone:
 * - the file behind each `blob:` address is remembered, and given to the app from here. Asking for the address
 *   itself fails where the site's own policy (Content-Security-Policy, connect-src) does not list `blob:`, and
 *   for a file made in a frame, which only that frame can read. Many pages also revoke the address right after
 *   the click, before the app can read it: revocation waits a minute.
 * - the name a link gives its file (`<a download="report.csv">`) is remembered per address.
 * - the function of the "save as" window, which never works in a WebView, is taken away: sites then download.
 * - the time and address of the last POST form, only to recognize a download that answers it
 *   (not supported, see [Downloads]); no field values are kept.
 * The page sees `window.__wrappliDl`; nothing in it reaches the app unless the app asks.
 */
object DownloadHooks {
    /** From the start of each page, in its frames too. */
    fun prepare(view: WebView) {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT))
            runCatching { WebViewCompat.addDocumentStartJavaScript(view, SCRIPT, setOf("*")) }
    }

    /** Once the page is there, for a WebView without scripts from the start: the page itself only. */
    fun install(view: WebView) = view.evaluateJavascript(SCRIPT, null)

    /** How long an address is still its own key; a file inside the address (`data:`) can be megabytes. */
    private const val LONG = 2000

    private fun key(url: String) = if (url.length > LONG) "${url.length}:${url.take(200)}${url.takeLast(200)}" else url

    private val SCRIPT = """
        (function(){
          if (window.__wrappliDl) return;
          var D = window.__wrappliDl = {names: {}, post: null, blobs: new Map()};
          // The WebView has the "save as" window's function but answers every call "the user aborted" (seen in 138 and 159),
          // about which sites say nothing: the button does nothing. Without it they make an ordinary download, as for
          // browsers that do not have it.
          try { delete window.showSaveFilePicker; delete Window.prototype.showSaveFilePicker; } catch (e) {}
          function key(u){ return u.length > $LONG ? u.length + ':' + u.slice(0, 200) + u.slice(-200) : u; }
          var create = URL.createObjectURL.bind(URL), revoke = URL.revokeObjectURL.bind(URL);
          URL.createObjectURL = function(o){ var u = create(o); if (o instanceof Blob) D.blobs.set(u, o); return u; };
          URL.revokeObjectURL = function(u){ setTimeout(function(){ revoke(u); D.blobs.delete(String(u)); }, 60000); };
          function note(a){ if (a && typeof a.href === 'string' && a.href) D.names[key(a.href)] = a.getAttribute('download') || ''; }
          document.addEventListener('click', function(e){
            var a = e.target && e.target.closest ? e.target.closest('a[href]') : null; note(a);
          }, true);
          var click = HTMLAnchorElement.prototype.click;
          HTMLAnchorElement.prototype.click = function(){ note(this); return click.apply(this, arguments); };
          // A link that was never put in the page, clicked by an event (FileSaver.js does so): the document hears nothing.
          var dispatch = EventTarget.prototype.dispatchEvent;
          HTMLAnchorElement.prototype.dispatchEvent = function(e){ if (e && e.type === 'click') note(this); return dispatch.apply(this, arguments); };
          function record(f, submitter){
            try {
              if ((f.method || '').toLowerCase() !== 'post') return;
              D.post = {action: f.action, t: Date.now()};
            } catch (e) {}
          }
          document.addEventListener('submit', function(e){ record(e.target, e.submitter); }, true);
          var submit = HTMLFormElement.prototype.submit;
          HTMLFormElement.prototype.submit = function(){ record(this, null); return submit.apply(this, arguments); };

          // The file as a JSON header (type, size, name); once the app answers "GO" (the user may be asked first),
          // base64 chunks prefixed "D", then "END" (or "ERR"). Held here meanwhile, also if the page revokes its address.
          function give(b, u, port){
            var CH = 512 * 1024, off = 0;
            function next(){
              if (off >= b.size) { port.postMessage('END'); return; }
              var fr = new FileReader();
              fr.onload = function(){ var s = fr.result; port.postMessage('D' + s.substring(s.indexOf(',') + 1)); off += CH; next(); };
              fr.onerror = function(){ port.postMessage('ERR'); };
              fr.readAsDataURL(b.slice(off, off + CH));
            }
            port.onmessage = function(e){ if (e.data === 'GO') { port.onmessage = null; next(); } };
            port.postMessage(JSON.stringify({type: b.type || '', size: b.size, name: D.names[u] || ''}));
          }
          // The file is in one of the frames, or in a frame of theirs: the one that has it answers.
          function ask(u, port){
            var from = null;
            port.onmessage = function(e){ if (from) from.port1.postMessage(e.data); };
            for (var i = 0; i < window.frames.length; i++) (function(w){
              var c = new MessageChannel();
              c.port1.onmessage = function(e){ if (!from) from = c; if (from === c) port.postMessage(e.data); };
              try { w.postMessage({__wrappliBlob: u}, '*', [c.port2]); } catch (e) {}
            })(window.frames[i]);
            return function(){ return !!from; };
          }
          window.addEventListener('message', function(e){
            var u = e.data && typeof e.data === 'object' && e.data.__wrappliBlob, p = e.ports && e.ports[0];
            if (typeof u !== 'string' || !p || e.source !== window.parent) return;
            e.stopImmediatePropagation();
            if (D.blobs.has(u)) give(D.blobs.get(u), u, p); else ask(u, p);
          }, true);
          D.read = function(u, port){
            if (D.blobs.has(u)) { give(D.blobs.get(u), u, port); return; }
            var found = ask(u, port);
            // Made where this script is not (a worker): by its address, as far as the site's policy lets it.
            setTimeout(function(){
              if (!found()) fetch(u).then(function(r){ return r.blob(); }).then(function(b){ give(b, u, port); }).catch(function(){ port.postMessage('ERR'); });
            }, window.frames.length ? 1000 : 0);
          };
        })();
    """.trimIndent()

    /** What the page knows about a download at [url]: its link's name and, if recent, the form behind it. */
    fun query(url: String) = """
        (function(u){
          var D = window.__wrappliDl; if (!D) return null;
          var p = D.post && (Date.now() - D.post.t < 15000) && D.post.action.split('#')[0] === u.split('#')[0] ? D.post : null;
          return JSON.stringify({name: D.names[u] || '', post: p});
        })(${quote(key(url))})
    """.trimIndent()

    /** Reads the `blob:` [url] in the page or its frames and sends it through the port that arrives with [token] (see `give`). */
    fun readBlob(url: String, token: String) = """
        (function(u, tok){
          window.addEventListener('message', function h(e){
            if (e.data === tok && e.ports && e.ports[0]) {
              window.removeEventListener('message', h, true); e.stopImmediatePropagation();
              var D = window.__wrappliDl; if (D && D.read) D.read(u, e.ports[0]); else e.ports[0].postMessage('ERR');
            }
          }, true);
        })(${quote(url)}, ${quote(token)})
    """.trimIndent()

    private fun quote(s: String) = net.wzmn.wrappli.webmanifest.Json.write(s)
}
