package net.wzmn.wrappli.shell

import android.app.Activity
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView

/** An extension's own page over the app: the window its toolbar button opens, or its settings. Only its own addresses; others go to the browser. */
open class ExtensionActivity : Activity() {
    private var web: WebView? = null
    private lateinit var extension: String
    private var files: ValueCallback<Array<Uri>>? = null

    override fun attachBaseContext(base: android.content.Context) = super.attachBaseContext(Appearance.wrap(AppLanguage.wrap(base)))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppLock.install(application)
        extension = intent.getStringExtra(EXTRA_ID).orEmpty()
        val path = intent.getStringExtra(EXTRA_PATH).orEmpty()
        // The app was started anew by Android: its extensions are opened by its main screen.
        val origin = Extensions.originOf(extension) ?: run { finish(); return }
        Appearance.applyTheme(this, ShellConfig.load(this))
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val bg = if (night) 0xff1c1b1f.toInt() else 0xfffbf9f5.toInt()
        val fg = if (night) 0xffe6e1e5.toInt() else 0xff1c1b1f.toInt()
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val w = WebView(this)
        web = w
        w.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            builtInZoomControls = true
            displayZoomControls = false
        }
        w.webViewClient = object : WebViewClient() {
            override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail) = RendererGone.survive().also { if (it) finish() }
            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) = Extensions.intercept(request) ?: Extensions.crossSite(extension, request)
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val u = request.url
                if (u.toString().startsWith("$origin/")) return false
                if (u.scheme == "https" && request.isForMainFrame) runCatching { startActivity(Intent(Intent.ACTION_VIEW, u)) }
                return request.isForMainFrame
            }
        }
        w.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
                files?.onReceiveValue(null)
                files = callback
                return runCatching { startActivityForResult(params.createIntent(), REQUEST_FILES) }.onFailure { files = null }.isSuccess
            }
        }
        Extensions.attachWindow(extension, w, ::finish)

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
            addView(button(R.drawable.ic_close, R.string.close) { finish() }, LinearLayout.LayoutParams(dp(48), dp(48)))
            addView(TextView(this@ExtensionActivity).apply {
                text = Extensions.nameOf(extension)
                setTextColor(fg)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPaddingRelative(dp(8), 0, dp(8), 0)
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            val options = Extensions.optionsOf(extension)
            if (options != null && options.substringBefore('#') != path.substringBefore('#')) {
                addView(button(R.drawable.ic_settings, R.string.app_settings) { open(this@ExtensionActivity, extension, options) }, LinearLayout.LayoutParams(dp(48), dp(48)))
            }
        }
        val sheet = this is ExtensionSheetActivity
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            if (sheet) {
                background = android.graphics.drawable.GradientDrawable().apply { setColor(bg); val r = dp(20).toFloat(); cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f) }
                clipToOutline = true
                isClickable = true
            } else setBackgroundColor(bg)
            addView(bar, LinearLayout.LayoutParams(MATCH_PARENT, dp(56)))
            addView(w, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        }
        // The pop-up's panel: from the bottom, part of the height, the page dimmed above it; a tap there closes it.
        if (sheet) setContentView(android.widget.FrameLayout(this).apply {
            setBackgroundColor(0x66000000)
            setOnClickListener { finish() }
            val height = (resources.displayMetrics.heightPixels * 0.66f).toInt()
            addView(panel, android.widget.FrameLayout.LayoutParams(MATCH_PARENT, height, Gravity.BOTTOM))
            setOnApplyWindowInsetsListener { _, insets ->
                @Suppress("DEPRECATION")
                val b = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime()).bottom else insets.systemWindowInsetBottom
                panel.setPadding(0, 0, 0, b)
                insets
            }
            panel.translationY = height.toFloat()
            panel.animate().translationY(0f).setDuration(220).setInterpolator(android.view.animation.DecelerateInterpolator()).start()
        }) else setContentView(panel.apply {
            setOnApplyWindowInsetsListener { v, insets ->
                @Suppress("DEPRECATION")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                    v.setPadding(b.left, b.top, b.right, b.bottom)
                } else v.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop, insets.systemWindowInsetRight, insets.systemWindowInsetBottom)
                insets
            }
        })
        w.loadUrl("$origin/$path")
    }

    @Deprecated("The platform's way to get a picked file")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode != REQUEST_FILES) return
        files?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(resultCode, data))
        files = null
    }

    private var closing = false

    override fun finish() {
        // The panel slides down first.
        val panel = (findViewById<android.view.ViewGroup>(android.R.id.content)?.getChildAt(0) as? android.widget.FrameLayout)?.getChildAt(0)
        if (this is ExtensionSheetActivity && panel != null && !closing) {
            closing = true
            panel.animate().translationY(panel.height.toFloat()).setDuration(180).withEndAction { super.finish(); @Suppress("DEPRECATION") overridePendingTransition(0, 0) }.start()
            return
        }
        // Opened from Wrappli's extension page: the app goes behind first, so Wrappli shows again, not the site.
        if (intent.getBooleanExtra(EXTRA_BACK, false) && !isTaskRoot) moveTaskToBack(true)
        super.finish()
    }

    override fun onDestroy() {
        web?.let { Extensions.detachWindow(extension, it); (it.parent as? android.view.ViewGroup)?.removeView(it); it.destroy() }
        web = null
        super.onDestroy()
    }

    companion object {
        private const val EXTRA_ID = "net.wzmn.wrappli.extra.EXTENSION"
        private const val EXTRA_PATH = "net.wzmn.wrappli.extra.EXTENSION_PAGE"
        private const val REQUEST_FILES = 1

        private const val EXTRA_BACK = "net.wzmn.wrappli.extra.BACK_TO_WRAPPLI"

        fun open(activity: Activity, id: String, path: String, backToWrappli: Boolean = false, sheet: Boolean = false) =
            activity.startActivity(Intent(activity, if (sheet) ExtensionSheetActivity::class.java else ExtensionActivity::class.java).putExtra(EXTRA_ID, id).putExtra(EXTRA_PATH, path).putExtra(EXTRA_BACK, backToWrappli))
    }
}

/** The same window as a panel from the bottom over the page (the toolbar button's pop-up): a see-through screen. */
class ExtensionSheetActivity : ExtensionActivity()
