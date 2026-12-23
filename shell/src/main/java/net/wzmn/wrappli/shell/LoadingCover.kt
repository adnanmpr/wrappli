package net.wzmn.wrappli.shell

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Path
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.AnimatedVectorDrawable
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.TextView

/**
 * Over the page from the moment the app opens until the site has drawn something (its first text or
 * picture, which the engine reports as "first-contentful-paint"), in place of an empty white page:
 * the app's icon, as on Android's own opening screen just before, with a ring turning around it.
 */
class LoadingCover(context: Context, private val web: WebView, config: ShellConfig, withIcon: Boolean, accent: Int, private val over: () -> Boolean) : FrameLayout(context) {
    private val density = resources.displayMetrics.density
    private val shownAt = SystemClock.uptimeMillis()
    private val status = TextView(context)
    private var asking = false
    private var finishedAt = 0L
    private var leaving = false

    private val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    private var emblem: Emblem? = null
    /**
     * Always the color of Android's opening screen (the theme's window background), which comes just before when the app
     * is opened from its icon: opened any other way (by Wrappli after an update) it looks the same, and nothing changes
     * when this one takes Android's place. The site's color is on the ring.
     */
    private val back = TypedValue().takeIf { context.theme.resolveAttribute(android.R.attr.windowBackground, it, true) && it.type in TypedValue.TYPE_FIRST_COLOR_INT..TypedValue.TYPE_LAST_COLOR_INT }?.data
        ?: if (night) 0xff121212.toInt() else Color.WHITE

    init {
        setBackgroundColor(back)
        // What is under it cannot be seen, so it cannot be touched either.
        isClickable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
        contentDescription = config.name
        // The app's color, darker or lighter when too close to the background (as the loading line).
        val ring = LineColor.readable(config.themeColor ?: accent, back)
        val icon = if (withIcon) runCatching { context.packageManager.getApplicationIcon(context.applicationInfo) }.getOrNull() else null
        // Android's own opening screen shows the icon 192dp wide (ICON_DP): the same size here, so nothing jumps.
        val size = ((if (withIcon) ICON_DP + 2 * (GAP_DP + 3.5f + ROOM_DP) else 48f) * density).toInt()
        addView(emblem ?: Emblem(context, icon, ring, back).also { emblem = it }, LayoutParams(size, size, Gravity.CENTER))
        if (withIcon) Remembered.load(context)?.let { show(it, null) }
        addView(status.apply {
            setTextColor(if (Color.luminance(back) > 0.5f) 0xff5f6368.toInt() else 0xffc4c7c5.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            gravity = Gravity.CENTER
            alpha = 0f
            translationY = size / 2 + (36 - if (withIcon) ROOM_DP else 0f) * density
        }, LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.CENTER).apply { marginStart = (32 * density).toInt(); marginEnd = marginStart })
    }

    /**
     * Android's own opening screen as it leaves (Android 12+): its icon, exactly as Android drew it ([picture], at [at] in
     * the window), takes the place of this cover's own drawing of it, and the cover takes the color around it. Android
     * decides the icon's background, size and shape, which differ between phones; nothing is guessed then.
     */
    fun adopt(picture: android.graphics.Bitmap, at: android.graphics.Rect) {
        show(picture, at)
        Remembered.save(context, picture)
    }

    private fun show(picture: android.graphics.Bitmap, at: android.graphics.Rect?) {
        emblem?.adopt(picture, at)
        val around = picture.getPixel(1, 1)
        if (Color.alpha(around) == 255) setBackgroundColor(around)
    }

    /**
     * The icon of Android's opening screen as it was last copied for this app, this version, theme and screen: shown
     * from the first moment, in the middle of the screen as Android places it, so also when Android's opening screen
     * comes without an icon (opened by another app on some versions) the cover looks the same.
     */
    private object Remembered {
        private fun key(c: Context): String {
            val dm = c.resources.displayMetrics
            @Suppress("DEPRECATION") val version = runCatching { c.packageManager.getPackageInfo(c.packageName, 0).longVersionCode }.getOrDefault(0L)
            val night = c.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK
            return "splash-icon-$version-$night-${dm.widthPixels}x${dm.heightPixels}-${dm.densityDpi}.png"
        }

        fun load(c: Context): android.graphics.Bitmap? = runCatching { java.io.File(c.filesDir, key(c)).takeIf { it.isFile }?.let { android.graphics.BitmapFactory.decodeFile(it.path) } }.getOrNull()

        fun save(c: Context, picture: android.graphics.Bitmap) {
            val name = key(c)
            kotlin.concurrent.thread(name = "wrappli-splash-icon") {
                runCatching {
                    c.filesDir.listFiles { f -> f.name.startsWith("splash-icon-") && f.name != name }?.forEach { it.delete() }
                    val tmp = java.io.File(c.filesDir, "$name.tmp")
                    tmp.outputStream().use { picture.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                    tmp.renameTo(java.io.File(c.filesDir, name))
                }
            }
        }
    }

    /** Wrappli's mark and name at the foot, quiet, from the first moment. */
    private val brand: View? = if (!withIcon) null else android.widget.LinearLayout(context).apply {
        orientation = android.widget.LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        val c = if (Color.luminance(back) > 0.5f) 0x70000000 else 0x80ffffff.toInt()
        addView(android.widget.ImageView(context).apply { setImageResource(R.drawable.cover_brand); imageTintList = android.content.res.ColorStateList.valueOf(c) },
            android.widget.LinearLayout.LayoutParams((20 * density).toInt(), (23 * density).toInt()))
        addView(TextView(context).apply {
            text = "Wrappli"
            setTextColor(c)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            letterSpacing = 0.02f
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        }, android.widget.LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = (8 * density).toInt() })
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }?.also { addView(it, LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)) }

    /** In the middle of the screen, where Android's opening screen had it, not of the page under the bars. */
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        val at = IntArray(2).also(::getLocationInWindow)
        val screen = rootView.height
        if (screen <= 0) return
        val shift = screen / 2f - (at[1] + height / 2f)
        getChildAt(0).translationY = shift
        status.translationY = shift + getChildAt(0).height / 2 + 36 * density
        // At the same height on every app, from the screen's foot, above the navigation bar.
        brand?.let { v ->
            @Suppress("DEPRECATION") val nav = rootWindowInsets?.stableInsetBottom ?: 0
            v.translationY = (screen - nav - (40 * density)) - (at[1] + height) + 0f
        }
    }

    /** What the wait is for, under the ring, or null to take it off. False: the cover is gone already. */
    fun say(text: String?): Boolean {
        if (leaving || !isAttachedToWindow) return false
        if (text == null) { status.animate().alpha(0f).setDuration(200); return true }
        status.text = text
        status.animate().alpha(1f).setDuration(200)
        announceForAccessibility(text)
        return true
    }

    /** The page has loaded all it asked for: one that draws no text or picture (a canvas, a file) is shown soon after. */
    fun onPageFinished() { if (finishedAt == 0L) finishedAt = SystemClock.uptimeMillis() }

    private val look = object : Runnable {
        override fun run() {
            if (leaving) return
            val now = SystemClock.uptimeMillis()
            if (over() || now - shownAt > LONGEST_MS || (finishedAt != 0L && now - finishedAt > AFTER_FINISH_MS)) { leave(); return }
            if (!asking) {
                asking = true
                web.evaluateJavascript("performance.getEntriesByName('first-contentful-paint').length>0&&/^http/.test(location.protocol)") {
                    asking = false
                    if (it == "true") leave()
                }
            }
            postDelayed(this, LOOK_MS)
        }
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); post(look) }
    override fun onDetachedFromWindow() { removeCallbacks(look); leaving = true; super.onDetachedFromWindow() }

    /** Fades into the page, the icon growing a little on its way out. */
    private fun leave() {
        if (leaving) return
        leaving = true
        removeCallbacks(look)
        isClickable = false
        getChildAt(0).animate().scaleX(1.25f).scaleY(1.25f).setDuration(LEAVE_MS)
        animate().alpha(0f).setDuration(LEAVE_MS).withEndAction { visibility = GONE; post { (parent as? android.view.ViewGroup)?.removeView(this) } }
    }

    /**
     * The icon, still, and the ring turning around it. The ring is an animated vector ([R.drawable.cover_ring]):
     * Android runs it on its drawing thread, so it does not stutter while the main thread is busy with the site's first page
     * (drawn here by the clock, it did, just before the cover left).
     */
    private class Emblem(context: Context, private val icon: Drawable?, color: Int, back: Int) : View(context) {
        private val density = resources.displayMetrics.density
        private val ring = (context.getDrawable(R.drawable.cover_ring) as AnimatedVectorDrawable).apply { setTint(color); callback = this@Emblem }
        private val circle = Path()
        /**
         * Android's own opening screen draws only the icon's front layer when its background is one color and that color is
         * near the screen's, or is grey while the front stands out from the screen; else the whole icon (LinkedIn: its blue
         * square). The same rule here, so nothing changes when this cover takes its place. Wrappli gives one-color backgrounds
         * to Android as the opening screen's icon background, and Android then draws the whole icon: so does this cover.
         */
        private val foregroundOnly = if (splashIconBackground(context) != Color.TRANSPARENT) false else (icon as? AdaptiveIconDrawable)?.let { a ->
            val bg = a.background?.let(::colors) ?: return@let true
            val first = bg.first()
            fun near(c: Int) = listOf(16, 8, 0).all { sh -> kotlin.math.abs((c shr sh and 255) - (first shr sh and 255)) <= 12 }
            if (!bg.all(::near)) return@let false
            val fg = a.foreground?.let(::colors)?.filter { it ushr 24 >= 128 }?.groupingBy { it and 0xf0f0f0 }?.eachCount()?.maxByOrNull { it.value }?.key?.let { it or 0xff080808.toInt() }
            similar(back, first) || (grey(first) && (fg == null || !similar(back, fg)))
        } ?: true

        /** The color Wrappli set behind the icon on Android's opening screen (12+); with one, Android draws the whole icon. */
        private fun splashIconBackground(context: Context): Int =
            if (android.os.Build.VERSION.SDK_INT < 31) Color.TRANSPARENT
            else context.obtainStyledAttributes(intArrayOf(android.R.attr.windowSplashScreenIconBackgroundColor)).run {
                try { getColor(0, Color.TRANSPARENT) } finally { recycle() }
            }

        /** Room kept around the ring for a wider gap (an icon with corners); none without an icon (the ring alone). */
        private val room = if (icon != null) ROOM_DP * density else 0f
        /** The icon's radius as this view draws it itself. */
        private val iconRadius get() = width / 2f - (3.5f + GAP_DP) * density - room

        /**
         * How far the phone's icon shape reaches from its middle, against a circle in the same square: 1 for a circle (Pixel),
         * about 1.2 for a rounded square (Samsung). Taken from the shape Android declares for icons (the same one its opening
         * screen draws), not guessed from the picture.
         */
        private val reach: Float = (icon as? AdaptiveIconDrawable)?.let { runCatching { reachOf(it.iconMask) }.getOrNull() } ?: 1f

        /** Extra gap between the icon and the ring for a shape with corners, which otherwise come close to the ring. */
        private val extra = ((reach - 1f) * ICON_DP / 2f).coerceIn(0f, ROOM_DP) * density

        /**
         * Scale for the ring (drawn on the whole view) so it goes around an icon of [radius] with the usual gap, plus [extra];
         * the gap grows with the icon, as Android's picture may be larger or smaller than this view's own icon.
         */
        private fun ringScale(radius: Float): Float {
            val own = iconRadius
            if (own <= 0f) return 1f
            return radius / own * (own + (3.5f + GAP_DP) * density + extra) / (width / 2f)
        }

        /** Its pixels, drawn small. */
        private fun colors(d: Drawable): List<Int> {
            val n = 24
            val bmp = android.graphics.Bitmap.createBitmap(n, n, android.graphics.Bitmap.Config.ARGB_8888)
            d.setBounds(0, 0, n, n); d.draw(Canvas(bmp))
            return IntArray(n * n).also { bmp.getPixels(it, 0, n, 0, 0, n, n); bmp.recycle() }.toList()
        }

        private fun grey(c: Int) = FloatArray(3).also { Color.colorToHSV(c, it) }[1] < 0.1f

        /** Android's test (its splash screen's): little contrast, or close in hue, saturation and value. */
        private fun similar(a: Int, b: Int): Boolean {
            if ((a or 0xff000000.toInt()) == (b or 0xff000000.toInt())) return true
            val la = Color.luminance(a); val lb = Color.luminance(b)
            if ((maxOf(la, lb) + 0.05f) / (minOf(la, lb) + 0.05f) < 2f) return true
            val x = FloatArray(3).also { Color.colorToHSV(a, it) }; val y = FloatArray(3).also { Color.colorToHSV(b, it) }
            val angle = ((kotlin.math.abs(x[0] - y[0]).toInt() + 180) % 360 - 180) / 180f
            val d = (angle * angle + (x[1] - y[1]).let { it * it } + (x[2] - y[2]).let { it * it }) / 3f
            return kotlin.math.sqrt(d) < 0.1f
        }

        override fun verifyDrawable(who: Drawable) = who === ring || super.verifyDrawable(who)

        override fun onAttachedToWindow() { super.onAttachedToWindow(); ring.start() }
        override fun onDetachedFromWindow() { ring.stop(); super.onDetachedFromWindow() }

        private var adopted: android.graphics.Bitmap? = null
        private var adoptedAt: android.graphics.Rect? = null
        private val place = IntArray(2)

        /** [at]: in the window; null, in the middle of the screen, where Android puts it. */
        fun adopt(picture: android.graphics.Bitmap, at: android.graphics.Rect?) { adopted = picture; adoptedAt = at; invalidate() }

        override fun onDraw(canvas: Canvas) {
            val mid = width / 2f
            val picture = adopted
            val at = adoptedAt ?: picture?.let { p ->
                val cx = rootView.width / 2; val cy = rootView.height / 2
                android.graphics.Rect(cx - p.width / 2, cy - p.height / 2, cx - p.width / 2 + p.width, cy - p.height / 2 + p.height)
            }
            if (picture != null && at != null) {
                // Where Android had it, as it was; the ring around it at the usual gap (Android's icon view is the size of what
                // is seen of the icon: 192dp, not its layers' 288).
                getLocationInWindow(place)
                val r = android.graphics.RectF(at).apply { offset(-place[0].toFloat(), -place[1].toFloat()) }
                canvas.drawBitmap(picture, null, r, null)
                val k = ringScale(r.width() / 2f)
                canvas.save()
                canvas.translate(r.centerX() - mid, r.centerY() - height / 2f)
                canvas.scale(k, k, mid, height / 2f)
                ring.setBounds(0, 0, width, height)
                ring.draw(canvas)
                canvas.restore()
                return
            }
            // Android draws a whole icon smaller than a front layer alone: 160 against 192.
            val whole = icon is AdaptiveIconDrawable && !foregroundOnly
            if (whole) { canvas.save(); canvas.scale(160f / 192f, 160f / 192f, mid, height / 2f) }
            if (icon != null) {
                val s = iconRadius
                canvas.save()
                circle.rewind()
                circle.addCircle(mid, mid, s, Path.Direction.CW)
                canvas.clipPath(circle)
                if (icon is AdaptiveIconDrawable) {
                    // Its layers are half as large again as what is seen of them. The background only where Android's opening
                    // screen draws it ([foregroundOnly]).
                    val half = (s * 1.5f).toInt()
                    for (layer in if (foregroundOnly) listOf(icon.foreground) else listOf(icon.background, icon.foreground)) layer?.run { setBounds(mid.toInt() - half, mid.toInt() - half, mid.toInt() + half, mid.toInt() + half); draw(canvas) }
                } else icon.run { setBounds((mid - s).toInt(), (mid - s).toInt(), (mid + s).toInt(), (mid + s).toInt()); draw(canvas) }
                canvas.restore()
            }
            canvas.save()
            ringScale(iconRadius).let { canvas.scale(it, it, mid, height / 2f) }
            ring.setBounds(0, 0, width, height)
            ring.draw(canvas)
            canvas.restore()
            if (whole) canvas.restore()
        }
    }

    private companion object {
        const val ICON_DP = 192f
        /** At most this much extra gap for icons with corners (a square reaches 1.41 times a circle's radius). */
        const val ROOM_DP = 16f
        /** Between the icon and the ring. */
        const val GAP_DP = 10f
        const val LOOK_MS = 80L
        const val LEAVE_MS = 260L
        const val AFTER_FINISH_MS = 2_500L
        /** A page that never comes nor fails: its own state, with the loading line, says more by then. */
        const val LONGEST_MS = 30_000L
    }
}

/** Farthest point of an icon [shape] from the middle of its square, against half the square's side. */
private fun reachOf(shape: Path): Float {
    val b = android.graphics.RectF().also { shape.computeBounds(it, true) }
    val half = maxOf(b.width(), b.height()) / 2f
    if (half <= 0f) return 1f
    val cx = b.centerX(); val cy = b.centerY()
    val m = android.graphics.PathMeasure(shape, false)
    val pt = FloatArray(2)
    var far = 0f
    do {
        val len = m.length
        for (i in 0..200) if (m.getPosTan(len * i / 200f, pt, null)) far = maxOf(far, kotlin.math.hypot(pt[0] - cx, pt[1] - cy))
    } while (m.nextContour())
    return (far / half).coerceIn(1f, 1.5f)
}
