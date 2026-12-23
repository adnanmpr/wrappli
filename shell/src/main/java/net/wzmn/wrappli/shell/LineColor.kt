package net.wzmn.wrappli.shell

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.View

/**
 * The loading line and the pull-to-refresh arrow in the app's color, kept visible on what is under
 * them: when the app's color is too close to it, the same hue made darker or lighter.
 */
object LineColor {
    /** Enough to see a thin line (WCAG's 3:1 for parts of the interface). */
    private const val MIN_CONTRAST = 3.0

    /** [color], or the nearest darker / lighter shade of it that stands out on [under]. */
    fun readable(color: Int, under: Int): Int {
        val c = color or 0xff000000.toInt()
        if (contrast(c, under) >= MIN_CONTRAST) return c
        val hsl = FloatArray(3)
        androidx.core.graphics.ColorUtils.colorToHSL(c, hsl)
        val darker = luminance(under) > 0.5
        var l = hsl[2]
        while (if (darker) l > 0f else l < 1f) {
            l = if (darker) (l - 0.04f).coerceAtLeast(0f) else (l + 0.04f).coerceAtMost(1f)
            val next = androidx.core.graphics.ColorUtils.HSLToColor(floatArrayOf(hsl[0], hsl[1], l))
            if (contrast(next, under) >= MIN_CONTRAST) return next
        }
        return if (darker) Color.BLACK else Color.WHITE
    }

    /** For an app whose site has no color: the main color of its own icon; gray when the icon has none. */
    fun ofIcon(context: android.content.Context): Int {
        val icon = runCatching { context.packageManager.getApplicationIcon(context.applicationInfo) }.getOrNull() ?: return GRAY
        val layers = (icon as? android.graphics.drawable.AdaptiveIconDrawable)?.let { listOfNotNull(it.background, it.foreground) } ?: listOf(icon)
        val n = 32
        val counts = HashMap<Int, Int>()
        for (d in layers) {
            val bmp = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
            d.setBounds(0, 0, n, n); d.draw(android.graphics.Canvas(bmp))
            val px = IntArray(n * n).also { bmp.getPixels(it, 0, n, 0, 0, n, n) }
            bmp.recycle()
            val hsv = FloatArray(3)
            for (c in px) {
                if (c ushr 24 < 200) continue
                Color.colorToHSV(c, hsv)
                // A color, not black, white or gray.
                if (hsv[1] < 0.25f || hsv[2] < 0.15f) continue
                val key = c and 0xf0f0f0 or 0xff080808.toInt()
                counts[key] = (counts[key] ?: 0) + 1
            }
        }
        return counts.maxByOrNull { it.value }?.takeIf { it.value >= 12 }?.key ?: GRAY
    }

    private const val GRAY = 0xff808080.toInt()

    private fun luminance(c: Int): Double = androidx.core.graphics.ColorUtils.calculateLuminance(c or 0xff000000.toInt())

    private fun contrast(a: Int, b: Int): Double {
        val x = luminance(a); val y = luminance(b)
        return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05)
    }

    /**
     * Reads the color most of a one-pixel row of the screen has, [below] pixels under the top of [view]
     * (what the user sees: darkened pages and pictures included), and gives it to [done].
     */
    fun sampleTop(activity: Activity, view: View, below: Int, done: (Int) -> Unit) {
        val w = view.width
        if (w <= 0 || view.height <= below || activity.isFinishing || activity.isDestroyed) return
        val loc = IntArray(2).also(view::getLocationInWindow)
        val y = loc[1] + below
        val bmp = Bitmap.createBitmap(w, 1, Bitmap.Config.ARGB_8888)
        runCatching {
            PixelCopy.request(activity.window, Rect(loc[0], y, loc[0] + w, y + 1), bmp, { result ->
                if (result == PixelCopy.SUCCESS) {
                    val px = IntArray(w).also { bmp.getPixels(it, 0, w, 0, 0, w, 1) }
                    px.asIterable().groupingBy { it or 0xff000000.toInt() }.eachCount().maxByOrNull { it.value }?.key?.let(done)
                }
                bmp.recycle()
            }, Handler(Looper.getMainLooper()))
        }.onFailure { bmp.recycle() }
    }
}
