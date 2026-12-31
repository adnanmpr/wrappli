package net.wzmn.wrappli.shell

import android.graphics.RectF
import android.net.Uri
import android.webkit.WebMessage
import android.webkit.WebMessagePort
import android.webkit.WebView
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import net.wzmn.wrappli.webmanifest.Json

/**
 * What the page is playing, for Android's "now playing" card ([MediaService]) and the floating
 * window (picture-in-picture, [FloatingVideo]). A page script reports audible audio or video starting and stopping
 * (with the title the site gives in its Media Session, else the page title) through a
 * [WebMessagePort], and takes play/pause/next/previous back. The floating window is for a
 * video that plays in sight, in full screen or not: while it is open ("float") the script paints the video's
 * pictures on a layer over everything, and the site's own buttons are not in it. Muted videos (a feed's silent
 * autoplay) do not count, as in Chrome. The cover, album and position are the site's own Media Session
 * ones when it gives them, as in Chrome; without a position of its own, the player's.
 *
 * Every frame is watched, not only the page: a video embedded from another site (an X post or a
 * YouTube player on a forum page) plays in that site's frame, which the page cannot see into; it
 * got neither the card nor the floating window (2026-12-01). Each frame reports through a message
 * listener ([install]), and the card's buttons go back to the frame that is playing. A frame can
 * only claim that something plays: the worst a lying one does is show the card or let the
 * full-screen view float.
 */
class MediaWatch(private val onFloat: (RectF, mainFrame: Boolean) -> Unit, private val onFull: (width: Int, height: Int) -> Unit, private val onState: (State) -> Unit) {
    class State(
        val playing: Boolean,
        val video: Boolean,
        val width: Int,
        val height: Int,
        val title: String,
        val artist: String,
        val hasNext: Boolean,
        val hasPrevious: Boolean,
        val album: String = "",
        /** Address of the cover picture (https or data:), "" without one. */
        val artwork: String = "",
        /** In milliseconds; -1 when not known (a live stream). */
        val position: Long = -1,
        val duration: Long = -1,
        val rate: Float = 1f,
        /** Where the video is, in fractions of the page as seen; null: out of sight, small, or in a frame of another site. */
        val place: RectF? = null,
        /** The page that played was left. */
        val over: Boolean = false,
    )

    /** The frame painting the floating window's picture. */
    private var floatFrame: JavaScriptReplyProxy? = null

    /** The floating window opened or closed: only the video, over the whole page. */
    fun float(view: WebView, on: Boolean) {
        if (on) { floatFrame = playingFrame; control(view, "float") }
        else floatFrame?.let { f -> runCatching { f.postMessage("unfloat") } } ?: Companion.control(view, "unfloat")
        if (!on) floatFrame = null
    }

    /** The page that played last: the app's own, or the pop-up's (a site opened over the app). */
    var playingView: WebView? = null
        private set

    /** The frame playing now, for the card's buttons; null: the page itself (or nothing). */
    private var playingFrame: JavaScriptReplyProxy? = null
    private var installed = false

    /** Watches every frame of [view], from the start of each page. Without support, [attach] does the page only. */
    fun install(view: WebView) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) ||
            !WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) return
        runCatching {
            WebViewCompat.addWebMessageListener(view, BRIDGE, setOf("*")) { from, message, _, mainFrame, reply ->
                val m = runCatching { Json.parseObject(message.data ?: "") }.getOrNull() ?: return@addWebMessageListener
                (m["float"] as? List<*>)?.let { l -> rect(l)?.let { onFloat(it, mainFrame) }; return@addWebMessageListener }
                (m["full"] as? List<*>)?.let { l -> full(l); return@addWebMessageListener }
                val playing = m["state"] == "playing"
                // A pause from a frame other than the one playing changes nothing.
                if (!playing && playingFrame != null && reply !== playingFrame) return@addWebMessageListener
                playingFrame = if (playing) reply else null
                if (playing) playingView = from
                onState(state(m, mainFrame))
            }
            WebViewCompat.addDocumentStartJavaScript(view, SCRIPT, setOf("*"))
            installed = true
        }
    }

    /** Another page opened: the one that played ends without a word. */
    fun onPageStarted(was: State?) {
        playingFrame = null
        playingView = null
        if (was != null && !was.over) onState(State(false, was.video, was.width, was.height, was.title, was.artist, false, false, was.album, was.artwork, over = true))
    }

    /** play, pause, nexttrack, previoustrack, seekto:<seconds>, say (tell the state again), to the frame that is playing. */
    fun control(view: WebView, action: String) {
        val frame = playingFrame
        // After a pause no frame plays: to the page that played last, which may be the pop-up's, not [view] (play did
        // nothing there, 2026-12-19).
        if (installed && frame != null) runCatching { frame.postMessage(action) } else Companion.control(playingView ?: view, action)
    }

    /** The size of the video now in full screen (0, 0: not known yet, or nothing there is a video). */
    private fun full(l: List<*>) {
        val n = l.map { (it as? Number)?.toInt()?.coerceIn(-1, 100_000) ?: return }
        if (n.size == 2) onFull(n[0], n[1])
    }

    private fun rect(l: List<*>?): RectF? {
        val n = l?.map { (it as? Number)?.toFloat() ?: return null }?.takeIf { it.size == 4 } ?: return null
        return RectF(n[0].coerceIn(0f, 1f), n[1].coerceIn(0f, 1f), (n[0] + n[2]).coerceIn(0f, 1f), (n[1] + n[3]).coerceIn(0f, 1f)).takeIf { it.width() > 0 && it.height() > 0 }
    }

    private fun state(m: Map<String, Any?>, mainFrame: Boolean = true): State {
        fun num(k: String) = (m[k] as? Number)?.toInt() ?: 0
        return State(
            playing = m["state"] == "playing",
            video = m["video"] == true,
            width = num("w"), height = num("h"),
            title = (m["title"] as? String).orEmpty().take(200),
            artist = (m["artist"] as? String).orEmpty().take(200),
            hasNext = m["next"] == true, hasPrevious = m["previous"] == true,
            album = (m["album"] as? String).orEmpty().take(200),
            artwork = (m["art"] as? String).orEmpty().takeIf { it.startsWith("https://") || it.startsWith("data:image/") }.orEmpty(),
            position = millis(m["pos"]), duration = millis(m["dur"]),
            rate = (m["rate"] as? Number)?.toFloat()?.takeIf { it > 0f && it <= 16f } ?: 1f,
            place = if (mainFrame) rect(m["place"] as? List<*>) else null,
        )
    }

    private fun millis(v: Any?): Long = (v as? Number)?.toDouble()?.takeIf { it >= 0 && it < 1e7 }?.let { (it * 1000).toLong() } ?: -1

    fun attach(view: WebView) {
        if (installed) return
        val url = view.url?.let(Uri::parse)?.takeIf { it.scheme == "https" } ?: return
        val channel = view.createWebMessageChannel()
        channel[0].setWebMessageCallback(object : WebMessagePort.WebMessageCallback() {
            override fun onMessage(port: WebMessagePort, message: WebMessage) {
                val m = runCatching { Json.parseObject(message.data ?: return) }.getOrNull() ?: return
                (m["float"] as? List<*>)?.let { l -> rect(l)?.let { onFloat(it, true) }; return }
                (m["full"] as? List<*>)?.let { l -> full(l); return }
                onState(state(m))
            }
        })
        view.evaluateJavascript(SCRIPT) {
            view.postWebMessage(WebMessage(TOKEN, arrayOf(channel[1])), Uri.parse("https://${url.authority}"))
        }
    }

    companion object {
        private const val TOKEN = "wrappli-media"
        private const val BRIDGE = "__wrappliMediaBridge"

        /** play, pause, nexttrack, previoustrack: the site's own handler if it set one. */
        fun control(view: WebView, action: String) =
            view.evaluateJavascript("window.__wrappliMedia && window.__wrappliMedia.control(${Json.write(action)})", null)

        private val SCRIPT = """
            (function(){
              var M = window.__wrappliMedia;
              if (!M) {
                M = window.__wrappliMedia = {el: null, port: null, handlers: {}};
                // The engine has no Media Session in an app (Chrome does): sites then have no one to give
                // the title, artist and cover to. Ours keeps what they say; the card is the app's.
                if (window.isSecureContext && !('mediaSession' in navigator)) {
                  var MD = window.MediaMetadata = class MediaMetadata {
                    constructor(i) {
                      i = i || {};
                      this.title = String(i.title || ''); this.artist = String(i.artist || ''); this.album = String(i.album || '');
                      this.artwork = Array.from(i.artwork || [], function(a){ return {src: new URL(a.src, document.baseURI).href, sizes: String(a.sizes || ''), type: String(a.type || '')}; });
                    }
                  };
                  var data = null;
                  var MS = window.MediaSession = class MediaSession {
                    get metadata() { return data; }
                    set metadata(v) { if (v !== null && !(v instanceof MD)) throw new TypeError('not a MediaMetadata'); data = v; }
                    setActionHandler() {}
                    setPositionState() {}
                    setMicrophoneActive() {}
                    setCameraActive() {}
                  };
                  var own = new MS(); own.playbackState = 'none';
                  Object.defineProperty(Navigator.prototype, 'mediaSession', {configurable: true, enumerable: true, get: function(){ return own; }});
                }
                var ms = navigator.mediaSession;
                if (ms && ms.setActionHandler) {
                  var set = ms.setActionHandler.bind(ms);
                  ms.setActionHandler = function(a, h){ M.handlers[a] = h; M.soon(); return set(a, h); };
                }
                // The next song of a list often starts with no event of the player: the site changes the details.
                var md0 = ms && Object.getOwnPropertyDescriptor(MediaSession.prototype, 'metadata');
                if (md0 && md0.set) Object.defineProperty(ms, 'metadata', {configurable: true, enumerable: true,
                  get: function(){ return md0.get.call(ms); }, set: function(v){ md0.set.call(ms, v); M.soon(); }});
                if (ms && ms.setPositionState) {
                  var sps = ms.setPositionState.bind(ms);
                  ms.setPositionState = function(p){
                    var r = sps.apply(null, arguments);
                    M.pos = p && p.duration > 0 ? {d: p.duration, p: p.position || 0, r: p.playbackRate || 1, at: performance.now(), set: performance.now(), on: M.state === 'playing'} : null;
                    M.soon(); return r;
                  };
                }
                // Several changes at once are told once.
                M.soon = function(){
                  if (M.timer || !M.state) return;
                  M.timer = setTimeout(function(){ M.timer = 0; if (M.state) M.send(M.state); }, 250);
                };
                // The cover: the largest up to 1024 px, else the last one named (the largest, by custom).
                M.art = function(md){
                  var best = null, size = 0;
                  [].forEach.call(md && md.artwork || [], function(a){
                    var n = parseInt(a.sizes, 10) || 1;
                    if (a.src && n <= 1024 && n >= size) { best = a.src; size = n; }
                  });
                  if (!best) return '';
                  if (best.indexOf('blob:') !== 0) return best;
                  if (M.blob === best) return M.blobData || '';
                  M.blob = best; M.blobData = '';
                  fetch(best).then(function(r){ return r.blob(); }).then(function(b){
                    if (b.size > 3000000) return;
                    var f = new FileReader(); f.onload = function(){ if (M.blob === best) { M.blobData = f.result; M.soon(); } }; f.readAsDataURL(b);
                  }).catch(function(){});
                  return '';
                };
                // The video in full screen: the element itself, or the one inside a site's own player. Its size goes to the
                // app, which turns the screen by it ([Fullscreen]); told again when it is known, or changes.
                M.full = function(){
                  var f = document.fullscreenElement; if (!f) return null;
                  for (var i = 0; i < 5 && f.shadowRoot && f.shadowRoot.fullscreenElement; i++) f = f.shadowRoot.fullscreenElement;
                  if (f.tagName === 'VIDEO') return f;
                  if (M.el && M.el.tagName === 'VIDEO' && f.contains(M.el)) return M.el;
                  var best = null, size = -1;
                  [].forEach.call(f.querySelectorAll('video'), function(v){ var n = v.clientWidth * v.clientHeight; if (n > size) { best = v; size = n; } });
                  return best;
                };
                M.tellFull = function(){
                  var f = document.fullscreenElement; if (!f || f.tagName === 'IFRAME' || !M.port) return;
                  var v = M.full();
                  M.port.postMessage(JSON.stringify({full: v ? [v.videoWidth, v.videoHeight] : [-1, -1]}));
                };
                document.addEventListener('fullscreenchange', M.tellFull, true);
                // The engine moves the page to its top as full screen begins. Put back in the same frame, before the page
                // is laid out: a feed that drops what is far from sight, or loads by it, never sees it at the top.
                // ([KeptScroll] is for what this misses.)
                M.at = [0, 0];
                window.addEventListener('scroll', function(){ if (!document.fullscreenElement) M.at = [window.scrollX, window.scrollY]; }, {capture: true, passive: true});
                document.addEventListener('fullscreenchange', function(){
                  if (document.fullscreenElement && window.scrollY === 0 && M.at[1] > 0) window.scrollTo({left: M.at[0], top: M.at[1], behavior: 'instant'});
                }, true);
                ['loadedmetadata', 'resize'].forEach(function(t){ document.addEventListener(t, function(e){ if (e.target === M.full()) M.tellFull(); }, true); });
                // The engine leaves full screen when the phone is turned away from the video's shape ("done watching"):
                // to landscape under a tall one, upright under a wide one; and enters it when turned to the shape, so
                // also when the screen turns back right after Back. Turning only turns the picture here; Back leaves.
                // The engine listens on the window; which of the two events it takes has changed over time.
                M.leftFull = -1e9;
                document.addEventListener('fullscreenchange', function(){ if (!document.fullscreenElement) M.leftFull = performance.now(); }, true);
                M.turned = function(e){
                  var v = M.full(), o = window.screen && screen.orientation;
                  if (v ? o && v.videoWidth !== v.videoHeight && (v.videoWidth > v.videoHeight) !== /^landscape/.test(o.type)
                    : performance.now() - M.leftFull < 1500) e.stopImmediatePropagation();
                };
                window.addEventListener('orientationchange', M.turned, true);
                if (window.screen && screen.orientation && screen.orientation.addEventListener) screen.orientation.addEventListener('change', M.turned, true);
                function audible(el){ return el && !el.muted && el.volume > 0; }
                M.send = function(state){
                  var el = M.el; if (!M.port || !el) return;
                  M.state = state;
                  var P = M.pos, d = P ? P.d : el.duration, r = P ? P.r : el.playbackRate;
                  // The site tells its position only now and then: it moves on while playing, and stands while paused.
                  if (P) { var now = performance.now(); if (P.on) P.p = Math.min(P.d, P.p + (now - P.at) / 1000 * P.r); P.at = now; P.on = state === 'playing'; }
                  var p = P ? P.p : el.currentTime;
                  if (!isFinite(d) || !(d > 0)) { d = -1; p = -1; }
                  var md = navigator.mediaSession && navigator.mediaSession.metadata;
                  var v = el.tagName === 'VIDEO';
                  M.port.postMessage(JSON.stringify({state: state, video: v, w: v ? el.videoWidth : 0, h: v ? el.videoHeight : 0,
                    title: (md && md.title) || document.title || '', artist: (md && md.artist) || '',
                    album: (md && md.album) || '', art: M.art(md), place: v ? M.place(el) : null, pos: p, dur: d, rate: r,
                    next: !!M.handlers.nexttrack, previous: !!M.handlers.previoustrack}));
                };
                // Every player is heard once: from the page, and from the player itself ([hear]).
                var seen = new WeakSet(), heard = new WeakSet();
                function once(f){ return function(e){ if (!seen.has(e)) { seen.add(e); f(e); } }; }
                var on = {
                  playing: function(e){
                    if (!(e.target instanceof HTMLMediaElement) || !audible(e.target)) return;
                    // Another player: what the site said of the one before is of no use.
                    if (M.el && M.el !== e.target && M.pos && performance.now() - M.pos.set > 2000) M.pos = null;
                    M.el = e.target; M.send('playing'); M.look(M.el);
                    // The next video: the floating window goes on with it.
                    if (M.floating && M.floating.el !== M.el) M.float();
                  },
                  volumechange: function(e){
                    var el = e.target; if (!(el instanceof HTMLMediaElement) || el.paused) return;
                    if (audible(el)) { M.el = el; M.send('playing'); } else if (el === M.el) M.send('paused');
                  }
                };
                ['pause', 'ended', 'emptied'].forEach(function(t){ on[t] = function(e){ if (e.target === M.el) M.send('paused'); }; });
                ['seeked', 'ratechange', 'durationchange'].forEach(function(t){ on[t] = function(e){ if (e.target === M.el) M.soon(); }; });
                Object.keys(on).forEach(function(t){ on[t] = once(on[t]); document.addEventListener(t, on[t], true); });
                // A player kept out of the page (music sites: new Audio(), createElement) or in a shadow
                // tree: the page never sees its events.
                function hear(el){ if (heard.has(el)) return; heard.add(el); Object.keys(on).forEach(function(t){ el.addEventListener(t, on[t]); }); }
                ['play', 'load'].forEach(function(k){
                  var was = HTMLMediaElement.prototype[k];
                  HTMLMediaElement.prototype[k] = function(){ hear(this); return was.apply(this, arguments); };
                });
                // Where a video in sight is, in fractions of what is seen of the page; null when it is
                // mostly out of sight, small or hidden (a music site's player behind its cover).
                // What is seen of the page, in its pixels. Not visualViewport's height: in the floating window the
                // engine says only a part of the page is seen (371 of 838 on a Pixel 7, 2026-12-19), though the page
                // keeps its whole size there; the picture was drawn in that part and the window showed the page under it.
                M.seen = function(){ var q = window.visualViewport; return {W: innerWidth / q.scale, H: innerHeight / q.scale}; };
                M.place = function(v){
                  if (!v.videoWidth || !v.isConnected) return null;
                  if (v.checkVisibility && !v.checkVisibility({opacityProperty: true, visibilityProperty: true})) return null;
                  var vv = window.visualViewport, S = M.seen(), W = S.W, H = S.H, b = v.getBoundingClientRect();
                  // The picture itself: without the bars its box leaves beside it.
                  var a = v.videoWidth / v.videoHeight, w = b.width, h = b.height, x = b.left - vv.offsetLeft, y = b.top - vv.offsetTop;
                  if (getComputedStyle(v).objectFit !== 'cover') {
                    if (w / h > a) { x += (w - h * a) / 2; w = h * a; } else { y += (h - w / a) / 2; h = w / a; }
                  }
                  var l = Math.max(0, x), t = Math.max(0, y), sw = Math.min(W, x + w) - l, sh = Math.min(H, y + h) - t;
                  if (sw <= 0 || sh <= 0 || sw * sh < w * h * 0.5 || (sw < W * 0.45 && sh < H * 0.45)) return null;
                  return [l / W, t / H, sw / W, sh / H];
                };
                // Told again when it comes into sight or leaves it.
                M.look = function(v){
                  if (v.tagName !== 'VIDEO' || M.looked === v || !window.IntersectionObserver) return;
                  M.looked = v;
                  if (M.eye) M.eye.disconnect();
                  M.eye = new IntersectionObserver(function(){ if (M.state === 'playing') M.soon(); }, {threshold: [0, 0.5, 1]});
                  M.eye.observe(v);
                };
                var moved = 0;
                addEventListener('scroll', function(){ clearTimeout(moved); moved = setTimeout(function(){ if (M.state === 'playing' && M.el.tagName === 'VIDEO') M.soon(); }, 300); }, true);
                // A frame taken out of the page while it plays: its player ends with no event.
                addEventListener('pagehide', function(){ if (M.state === 'playing') M.send('paused'); });
                // The floating window: the video's pictures alone, on a layer of ours over everything. The
                // site's own elements are not touched, and its full screen goes on under it.
                // While the window floats the engine says only a part of the page is seen (379 of 838), though the page
                // keeps its whole size: Facebook's reels player then paused the reel as one scrolled away (2026-12-19).
                // The page is told the size it had: visualViewport's width and height, and none of its resize events.
                (function(){
                  var VP = window.VisualViewport && VisualViewport.prototype; if (!VP) return;
                  ['width', 'height'].forEach(function(k){
                    var d = Object.getOwnPropertyDescriptor(VP, k); if (!d || !d.get) return;
                    Object.defineProperty(VP, k, {configurable: true, enumerable: d.enumerable, get: function(){
                      return M.floating ? (k === 'width' ? innerWidth : innerHeight) / this.scale : d.get.call(this);
                    }});
                  });
                  var add = EventTarget.prototype.addEventListener, rem = EventTarget.prototype.removeEventListener, wraps = new WeakMap();
                  VP.addEventListener = function(t, l, o){
                    if ((t === 'resize' || t === 'scroll') && l && !l.wrappliOwn) {
                      var w = wraps.get(l);
                      if (!w) { w = function(e){ if (M.floating) return; return typeof l === 'function' ? l.call(this, e) : l.handleEvent(e); }; wraps.set(l, w); }
                      return add.call(this, t, w, o);
                    }
                    return add.call(this, t, l, o);
                  };
                  VP.removeEventListener = function(t, l, o){ return rem.call(this, t, (l && wraps.get(l)) || l, o); };
                })();
                M.float = function(){
                  M.unfloat();
                  var v = M.el; if (!v || v.tagName !== 'VIDEO' || !v.videoWidth || !M.port) return;
                  function say(r){ if (r) M.port.postMessage(JSON.stringify({float: r})); }
                  // A protected film cannot be painted: its place on the page, as it is.
                  if (v.mediaKeys) { M.floating = {el: v, stop: function(){}}; say(M.place(v)); return; }
                  var vv = window.visualViewport, host = document.createElement('div'), c = document.createElement('canvas'), g = c.getContext('2d');
                  function s(e, o){ for (var k in o) e.style.setProperty(k, o[k], 'important'); }
                  s(host, {all: 'initial', position: 'fixed', inset: 'auto', margin: '0', padding: '0', border: '0', display: 'block', 'max-width': 'none', 'max-height': 'none',
                    overflow: 'hidden', 'z-index': '2147483647', 'pointer-events': 'none',
                    // Not quite opaque: the engine shows fewer pictures of a video it knows to be covered.
                    background: 'rgba(0,0,0,.996)'});
                  function fit(){
                    if (!v.videoWidth) return;
                    var S = M.seen(), W = S.W, H = S.H, a = v.videoWidth / v.videoHeight, w = Math.min(W, H * a), h = w / a, x = 0, y = 0;
                    // Where the video itself is, when all of it is in sight: the window was cut to that place while it
                    // shrank, so the picture stays there and nothing jumps (it flickered, 2026-12-19). Else the corner.
                    var b = v.getBoundingClientRect(), bx = b.left - vv.offsetLeft, by = b.top - vv.offsetTop, bw = b.width, bh = b.height;
                    if (getComputedStyle(v).objectFit !== 'cover' && bw > 0 && bh > 0) {
                      if (bw / bh > a) { bx += (bw - bh * a) / 2; bw = bh * a; } else { by += (bh - bw / a) / 2; bh = bw / a; }
                      if (bx >= -1 && by >= -1 && bx + bw <= W + 1 && by + bh <= H + 1 && bw * bh >= W * H * 0.15) { x = Math.max(0, bx); y = Math.max(0, by); w = Math.min(bw, W - x); h = Math.min(bh, H - y); }
                    }
                    s(host, {left: vv.offsetLeft + 'px', top: vv.offsetTop + 'px', width: W + 'px', height: H + 'px'});
                    s(c, {display: 'block', position: 'absolute', left: x + 'px', top: y + 'px', width: w + 'px', height: h + 'px'});
                    var k = Math.min(1, 1280 / Math.max(v.videoWidth, v.videoHeight));
                    c.width = Math.round(v.videoWidth * k); c.height = Math.round(v.videoHeight * k);
                    draw(); say([x / W, y / H, w / W, h / H]);
                  }
                  var on = true, last = 0;
                  function draw(){ last = performance.now(); if (v.readyState >= 2) try { g.drawImage(v, 0, 0, c.width, c.height); } catch (e) {} }
                  function next(){ if (!on) return; draw(); v.requestVideoFrameCallback(next); }
                  function tick(){ if (!on) return; if (performance.now() - last > 200) draw(); requestAnimationFrame(tick); }
                  host.attachShadow({mode: 'closed'}).appendChild(c);
                  document.documentElement.appendChild(host);
                  if (host.showPopover) { host.setAttribute('popover', 'manual'); try { host.showPopover(); } catch (e) {} }
                  fit.wrappliOwn = true; v.addEventListener('resize', fit); vv.addEventListener('resize', fit);
                  M.floating = {el: v, stop: function(){ on = false; v.removeEventListener('resize', fit); vv.removeEventListener('resize', fit); host.remove(); }};
                  fit(); if (v.requestVideoFrameCallback) v.requestVideoFrameCallback(next); tick();
                };
                M.unfloat = function(){ if (M.floating) { M.floating.stop(); M.floating = null; } };
                M.control = function(a){
                  if (a === 'float') { M.float(); return; }
                  if (a === 'unfloat') { M.unfloat(); return; }
                  if (a === 'say') { if (M.state) M.send(M.state); return; }
                  if (a.indexOf('seekto:') === 0) {
                    var to = parseFloat(a.slice(7));
                    if (M.handlers.seekto) { try { M.handlers.seekto({action: 'seekto', seekTime: to}); return; } catch (e) {} }
                    if (M.el) M.el.currentTime = to;
                    return;
                  }
                  if (M.handlers[a]) { try { M.handlers[a]({action: a}); return; } catch (e) {} }
                  if (!M.el) return;
                  if (a === 'play') M.el.play(); else if (a === 'pause') M.el.pause();
                };
                // Every frame (install): the app's listener object, in place of a port.
                var B = window.$BRIDGE;
                if (B) { M.port = B; B.onmessage = function(e){ M.control(e.data); }; }
                window.addEventListener('message', function(e){
                  if (e.data === '$TOKEN' && e.ports && e.ports[0]) {
                    M.port = e.ports[0]; e.stopImmediatePropagation();
                    if (M.el && !M.el.paused && audible(M.el)) M.send('playing');
                  }
                }, true);
              }
            })();
        """.trimIndent()
    }
}
