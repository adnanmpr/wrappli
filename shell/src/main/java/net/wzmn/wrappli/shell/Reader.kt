package net.wzmn.wrappli.shell

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.Html
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject

/**
 * Reader view: the article of the page alone, with plain type, in a screen of its own. Mozilla's
 * Readability (the code of Firefox's Reader View, in the app's assets) finds the article.
 * Offered on every page; a page without enough text says so.
 */
internal object Reader {
    private var readability: String? = null

    private fun asset(ctx: Context, name: String) = ctx.assets.open("reader/$name").use { it.readBytes().toString(Charsets.UTF_8) }

    /** Opens the article of the page in [w] in the reader screen. */
    fun open(activity: Activity, w: WebView, requestCode: Int) {
        find(activity, w) { a, url ->
            if (a == null || url == null) Toast.makeText(activity, R.string.reader_failed, Toast.LENGTH_SHORT).show()
            else show(activity, a, url, requestCode, back = false)
        }
    }

    /** The article of the page in [w], or null. */
    fun find(activity: Activity, w: WebView, then: (JSONObject?, String?) -> Unit) {
        val code = readability ?: asset(activity, "Readability.js").also { readability = it }
        // links: how much of the text is links (a page that is a list of links is no article).
        val js = "(function(){$code\nvar a = new Readability(document.cloneNode(true)).parse();" +
            "if (!(a && a.textContent && a.textContent.trim().length > 140)) return null;" +
            "var d = new DOMParser().parseFromString(a.content, 'text/html'), n = 0; d.querySelectorAll('a').forEach(function(l){n += l.textContent.trim().length;});" +
            "return JSON.stringify({title: a.title, byline: a.byline, siteName: a.siteName, content: a.content, dir: a.dir, lang: a.lang, links: n / a.textContent.trim().length});})()"
        val url = w.url
        w.evaluateJavascript(js) { r ->
            val json = runCatching { JSONObject(JSONObject("{\"v\":$r}").getString("v")) }.getOrNull()
            if (!activity.isFinishing && !activity.isDestroyed) then(json, url)
        }
    }

    /** @param back Back in the reader goes to the page before, not to this page as the site shows it. */
    @Suppress("DEPRECATION")
    fun show(activity: Activity, article: JSONObject, url: String, requestCode: Int, back: Boolean) {
        ReaderActivity.article = article
        activity.startActivityForResult(Intent(activity, ReaderActivity::class.java).putExtra(ReaderActivity.EXTRA_URL, url).putExtra(ReaderActivity.EXTRA_BACK, back), requestCode)
    }
}

/**
 * Pages that open in the reader by themselves: all of them ([always]; not one that is
 * mostly links, as many start pages are), or those reached from a link in the reader ([links]). While such a page
 * loads, a plain cover in the reader's color hides it, so the site does not flash in between.
 * Back in the reader then goes to the page before; ✕ shows the page itself.
 */
internal class AutoReader(
    private val activity: Activity,
    private val box: FrameLayout,
    private val web: WebView,
    private val always: () -> Boolean,
    private val links: () -> Boolean,
    private val requestCode: Int,
) {
    /** The next page to load was reached from the reader. */
    private var following = false
    /** Links followed from reader to reader since it was opened by hand. */
    private var depth = 0
    private var load = 0
    private var cover: View? = null

    /** Opened from the menu or by pulling down. */
    fun openedByHand() { depth = 0; following = false }

    /** A link tapped in the reader; the caller loads it. */
    fun onLink() {
        following = links()
        if (following) { depth++; cover() }
    }

    /** Back pressed in a reader that opened by itself. */
    fun onBack() {
        if (!web.canGoBack()) return
        if (depth > 0) { depth--; following = true; cover() }
        web.goBack()
    }

    /** The same page is loaded again: it stays as the user left it, reader or not. */
    fun onReload() { again = true }
    private var again = false

    /** The reader was closed to see the page itself. */
    fun onClosed() { depth = 0 }

    fun onPageStarted(url: String?) {
        val n = ++load
        val uri = url?.let(Uri::parse) ?: return
        if (again) { again = false; return }
        val wanted = following || always()
        if (!wanted || uri.scheme?.startsWith("http") != true) { uncover(); return }
        look(n, 0)
    }

    /** Reads the page as soon as its text is there, before all its pictures and ads. */
    private fun look(n: Int, tries: Int) {
        box.postDelayed({
            if (n != load || activity.isFinishing || activity.isDestroyed) return@postDelayed
            web.evaluateJavascript("document.readyState") { state ->
                if (n != load) return@evaluateJavascript
                if (state?.contains("loading") != false) { if (tries < 40) look(n, tries + 1) else give(n); return@evaluateJavascript }
                Reader.find(activity, web) { a, url ->
                    if (n != load) return@find
                    if (a != null && url != null && (following || a.optDouble("links", 0.0) < 0.5)) {
                        load++
                        val back = web.canGoBack() && (depth > 0 || always())
                        following = false
                        Reader.show(activity, a, url, requestCode, back)
                        box.postDelayed(::uncover, 600)
                    } else if (state.contains("complete") || tries >= 40) give(n)
                    else look(n, tries + 1)
                }
            }
        }, 350)
    }

    /** No article there: the page as it is. */
    private fun give(n: Int) {
        if (n != load) return
        following = false; depth = 0
        uncover()
    }

    private fun cover() {
        if (cover != null) return
        val night = (activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val v = FrameLayout(activity).apply {
            setBackgroundColor(ReaderActivity.background(night))
            isClickable = true
            val size = (40 * resources.displayMetrics.density).toInt()
            addView(ProgressBar(activity), FrameLayout.LayoutParams(size, size, Gravity.CENTER))
        }
        box.addView(v, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        cover = v
        // Whatever happens to the load, the page is not hidden for long.
        v.postDelayed({ if (cover === v) uncover() }, 15_000)
    }

    private fun uncover() { cover?.let(box::removeView); cover = null }
}

/** The reader screen: a bar (close, smaller and larger text) over the article, without scripts. */
class ReaderActivity : Activity() {
    private lateinit var web: WebView
    private val prefs by lazy { getSharedPreferences("wrappli", MODE_PRIVATE) }

    override fun attachBaseContext(base: android.content.Context) = super.attachBaseContext(Appearance.wrap(AppLanguage.wrap(base)))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppLock.install(application)
        val a = article
        val url = intent.getStringExtra(EXTRA_URL)
        if (a == null || url == null) { finish(); return }
        val config = ShellConfig.load(this)
        Appearance.applyTheme(this, config)
        ScreenTurn.apply(this, config)
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val bg = background(night)
        val fg = if (night) 0xffe6e1e5.toInt() else 0xff1c1b1f.toInt()
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        web = WebView(this).apply {
            // On a TV the remote asks the page where its links are (TvRemote); the article itself
            // still runs no script: its page forbids them ([page]).
            settings.javaScriptEnabled = TvRemote.isTv(this@ReaderActivity)
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.safeBrowsingEnabled = false
            settings.textZoom = prefs.getInt(KEY_SIZE, 100)
            setBackgroundColor(bg)
            webViewClient = object : WebViewClient() {
                override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail) = RendererGone.survive().also { if (it) finish() }
                // A link in the article: back to the app, which opens it.
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    setResult(RESULT_OK, Intent().putExtra(EXTRA_URL, request.url.toString()))
                    finish()
                    return true
                }
            }
        }
        Identity.apply(web, config)

        fun button(icon: Int, label: Int, onClick: () -> Unit) = ImageButton(this).apply {
            setImageResource(icon)
            imageTintList = android.content.res.ColorStateList.valueOf(fg)
            contentDescription = getString(label)
            background = obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackgroundBorderless)).let { t -> try { t.getDrawable(0) } finally { t.recycle() } }
            setOnClickListener { onClick() }
            TvRemote.markFocus(this, fg)
        }
        val bar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, dp(4), 0)
            setBackgroundColor(bg)
            addView(button(R.drawable.ic_close, R.string.close) { finish() }, LinearLayout.LayoutParams(dp(48), dp(48)))
            addView(TextView(this@ReaderActivity).apply {
                setText(R.string.reader_view)
                setTextColor(fg)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                setPaddingRelative(dp(8), 0, 0, 0)
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(button(R.drawable.ic_text_smaller, R.string.text_smaller) { size(-10) }, LinearLayout.LayoutParams(dp(48), dp(48)))
            addView(button(R.drawable.ic_text_larger, R.string.text_larger) { size(10) }, LinearLayout.LayoutParams(dp(48), dp(48)))
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bg)
            addView(bar, LinearLayout.LayoutParams(MATCH_PARENT, dp(56)))
            addView(web, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            setOnApplyWindowInsetsListener { v, insets ->
                @Suppress("DEPRECATION")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val b = insets.getInsets(WindowInsets.Type.systemBars())
                    v.setPadding(b.left, b.top, b.right, b.bottom)
                } else v.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop, insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
                insets
            }
        }
        setContentView(root)
        if (TvRemote.isTv(this)) {
            tv = TvRemote(this, { web }, openMenu = { bar.getChildAt(bar.childCount - 1).requestFocus() }, passKeys = { false }, covered = { false }, reading = true)
        }
        if (intent.getBooleanExtra(EXTRA_BACK, false) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT) { toPageBefore() }
        }
        web.loadDataWithBaseURL(url, page(a, night), "text/html", "utf-8", null)
    }

    private var tv: TvRemote? = null

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean = tv?.onKey(event) == true || super.dispatchKeyEvent(event)

    private fun toPageBefore() { setResult(RESULT_BACK); finish() }

    @Deprecated("Used only below Android 13")
    override fun onBackPressed() {
        if (intent.getBooleanExtra(EXTRA_BACK, false)) toPageBefore() else @Suppress("DEPRECATION") super.onBackPressed()
    }

    private fun size(delta: Int) {
        val z = (web.settings.textZoom + delta).coerceIn(60, 250)
        web.settings.textZoom = z
        prefs.edit().putInt(KEY_SIZE, z).apply()
    }

    private fun page(a: JSONObject, night: Boolean): String {
        fun esc(s: String?) = Html.escapeHtml(s.orEmpty())
        val dir = a.optString("dir").takeIf { it == "rtl" || it == "ltr" } ?: "auto"
        val lang = a.optString("lang").takeIf { Regex("[A-Za-z-]{2,12}").matches(it) }.orEmpty()
        val (text, muted, link, line) = if (night) listOf("#e6e1e5", "#b0aab4", "#a8c7fa", "#49454f") else listOf("#1c1b1f", "#5f5b66", "#0b57d0", "#d8d3dc")
        val meta = listOfNotNull(a.optString("siteName").takeIf { it.isNotBlank() && it != "null" }, a.optString("byline").takeIf { it.isNotBlank() && it != "null" })
            .joinToString(" · ") { esc(it) }
        return """<!doctype html><html dir="$dir" lang="$lang"><head><meta charset="utf-8">
            <meta http-equiv="Content-Security-Policy" content="script-src 'none'; object-src 'none'">
            <meta name="viewport" content="width=device-width, initial-scale=1">
            <style>
              body { margin: 0; padding: 8px 20px 48px; font: 18px/1.65 sans-serif; color: $text; background: transparent; overflow-wrap: break-word; }
              main { max-width: 40em; margin: 0 auto; }
              h1 { font-size: 1.6em; line-height: 1.25; margin: 0.4em 0 0.3em; }
              .meta { color: $muted; font-size: 0.85em; margin-bottom: 1.5em; padding-bottom: 1em; border-bottom: 1px solid $line; }
              a { color: $link; }
              img, video, figure, iframe { max-width: 100%; height: auto; }
              figure { margin: 1em 0; } figcaption { color: $muted; font-size: 0.85em; }
              pre { overflow-x: auto; } table { display: block; overflow-x: auto; border-collapse: collapse; }
              blockquote { margin: 1em 0; padding-inline-start: 1em; border-inline-start: 3px solid $line; color: $muted; }
            </style></head><body><main>
            <h1>${esc(a.optString("title"))}</h1>
            ${if (meta.isNotEmpty()) "<div class=\"meta\">$meta</div>" else ""}
            ${a.optString("content")}
            </main></body></html>"""
    }

    override fun onDestroy() {
        if (isFinishing) article = null
        super.onDestroy()
    }

    companion object {
        const val EXTRA_URL = "net.wzmn.wrappli.extra.READER_URL"
        /** Back goes to the page before ([AutoReader]). */
        const val EXTRA_BACK = "net.wzmn.wrappli.extra.READER_BACK"
        const val RESULT_BACK = RESULT_FIRST_USER

        fun background(night: Boolean) = if (night) 0xff1c1b1f.toInt() else 0xfffbf9f5.toInt()
        private const val KEY_SIZE = "readerTextZoom"
        /** The article, from the page (in memory: it can be larger than an intent may carry). */
        internal var article: JSONObject? = null
    }
}
