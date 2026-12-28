package net.wzmn.wrappli.manager

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import net.wzmn.wrappli.apkengine.LauncherIcon
import net.wzmn.wrappli.webmanifest.CssColor
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/** An icon in one color: the plate's and the logo's own colors, or the wallpaper's when null; [flat]: with no shades of it. */
data class MinimalLook(val plate: Int?, val ink: Int?, val flat: Boolean = false)

/** The colors of the icon in one color while it is being edited. The user's own stay here also while the phone's are chosen. */
class MinimalColors {
    var custom by mutableStateOf(false)
    var plateHex by mutableStateOf("")
    var inkHex by mutableStateOf("")
    var flat by mutableStateOf(false)
    val plate: Int? get() = if (custom) CssColor.parse(plateHex) else null
    val ink: Int? get() = if (custom) CssColor.parse(inkHex) else null
    val look: MinimalLook get() = MinimalLook(plate, ink, flat)

    fun take(r: AppRecord) {
        custom = r.iconPlate != null && r.iconInk != null
        plateHex = r.iconPlate?.let(CssColor::toHex).orEmpty()
        inkHex = r.iconInk?.let(CssColor::toHex).orEmpty()
        flat = r.iconFlat
    }
}

/**
 * The icon in the wallpaper's colors, chosen in Wrappli or painted so by the launcher (Android 13 and up): the logo cut
 * out of the launcher icon where it differs from the color around it. Its main part is painted in full, and the parts lighter
 * or darker than that in weaker shades of the same color, so what is drawn inside the logo (a play sign) stays seen. Flat, on
 * request: no shades, and such parts closed inside the logo are cut out of it.
 */
object ThemedIcon {
    /** Android gives the wallpaper's colors from 12 on. */
    val supported: Boolean get() = Build.VERSION.SDK_INT >= 31

    /** [png]: the one-color layer, as large as the icon's other layers; [clear]: the logo should be recognized by it; [plate], [ink]: the icon's own colors, around the logo and the logo's main one. */
    class Shape(val png: ByteArray, val clear: Boolean, val plate: Int, val ink: Int)

    /** Null when there is nothing to draw (an icon of one color). */
    fun of(icon: LauncherIcon, flat: Boolean = false): Shape? {
        val bg = BitmapFactory.decodeByteArray(icon.backgroundPng, 0, icon.backgroundPng.size) ?: return null
        val fg = BitmapFactory.decodeByteArray(icon.foregroundPng, 0, icon.foregroundPng.size) ?: return null
        val whole = Bitmap.createBitmap(N, N, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        val all = RectF(0f, 0f, N.toFloat(), N.toFloat())
        Canvas(whole).apply { drawBitmap(bg, null, all, paint); drawBitmap(fg, null, all, paint) }
        val px = IntArray(N * N).also { whole.getPixels(it, 0, N, 0, 0, N, N) }
        val cut = cutOut(px, N, flat) ?: return null
        for (i in px.indices) px[i] = (cut.alpha[i] shl 24) or 0xffffff
        val out = Bitmap.createBitmap(px, N, N, Bitmap.Config.ARGB_8888)
        return Shape(ByteArrayOutputStream().also { out.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray(), cut.clear, cut.plate, cut.ink)
    }

    /** As a launcher shows it: the shape on a plate, in the colors Android makes of the wallpaper, light or dark as the phone is. */
    fun preview(ctx: Context, shape: Shape, px: Int = 192, look: MinimalLook? = null): Bitmap? {
        val layer = BitmapFactory.decodeByteArray(shape.png, 0, shape.png.size) ?: return null
        val (plate, ink) = colors(ctx, look)
        val out = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.clipPath(Path().apply { addCircle(px / 2f, px / 2f, px / 2f, Path.Direction.CW) })
        c.drawColor(plate)
        val inset = px * (18f / 72f)
        c.drawBitmap(layer, null, RectF(-inset, -inset, px + inset, px + inset), Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG).apply {
            colorFilter = PorterDuffColorFilter(ink, PorterDuff.Mode.SRC_IN)
        })
        return out
    }

    /** [icon] as the app shows it: with [look] its logo in those colors, else as it is. */
    fun shown(ctx: Context, icon: LauncherIcon, look: MinimalLook?): LauncherIcon {
        if (look == null || !supported) return icon
        val layer = runCatching { of(icon, look.flat) }.getOrNull()?.let { BitmapFactory.decodeByteArray(it.png, 0, it.png.size) } ?: return icon
        val (plate, ink) = colors(ctx, look)
        fun png(draw: (Canvas) -> Unit): ByteArray {
            val b = Bitmap.createBitmap(N, N, Bitmap.Config.ARGB_8888)
            draw(Canvas(b))
            return ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        }
        return LauncherIcon(png { it.drawBitmap(layer, 0f, 0f, Paint().apply { colorFilter = PorterDuffColorFilter(ink, PorterDuff.Mode.SRC_IN) }) }, png { it.drawColor(plate) })
    }

    /** Plate and shape, as Android's own launcher takes them. The phone's own light or dark, not Wrappli's: it is about the home screen. */
    fun colors(ctx: Context, look: MinimalLook? = null): Pair<Int, Int> {
        if (look?.plate != null && look.ink != null) return look.plate to look.ink
        val dark = Resources.getSystem().configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        if (Build.VERSION.SDK_INT < 31) return if (dark) 0xff1f3a4a.toInt() to 0xffb7dcf0.toInt() else 0xffc5e7fa.toInt() to 0xff0b4f6c.toInt()
        return if (dark) ctx.getColor(android.R.color.system_accent2_800) to ctx.getColor(android.R.color.system_accent1_200)
            else ctx.getColor(android.R.color.system_accent1_100) to ctx.getColor(android.R.color.system_accent1_700)
    }

    /** Side of the layers here; the launcher shows the middle two thirds. */
    private const val N = 432
    /** Farther than this from the color around it, a pixel is the logo's. */
    private const val INK = 60
    /** Up to this far in lightness from the logo's main part, still painted in full. */
    private const val SAME = 24

    internal class Cut(val alpha: IntArray, val clear: Boolean, val plate: Int, val ink: Int)

    /** [px]: the whole icon, [n] by [n] (a multiple of 3), what launchers cut included. Works on plain numbers, for the tests. */
    internal fun cutOut(px: IntArray, n: Int, flat: Boolean = false): Cut? {
        val c = n / 2f
        val r = n / 3f
        // The color around the logo: just inside the launcher's circle, or further in when the user's own shape ends before it.
        var ring = emptyList<Int>()
        for (share in floatArrayOf(0.94f, 0.8f, 0.7f)) {
            ring = (0 until 120).map { i ->
                val a = i * Math.PI / 60
                px[(c + r * share * sin(a)).toInt() * n + (c + r * share * cos(a)).toInt()]
            }.filter { it ushr 24 > 200 }
            if (ring.size >= 100) break
        }
        if (ring.size < 60) return null
        val back = ring.maxBy { q -> ring.count { dist(q, it) < 24 } }
        val even = ring.count { dist(back, it) < 24 } / 120f

        val far = IntArray(px.size) { i -> if (px[i] ushr 24 < 40) 0 else dist(px[i], back) }
        val alpha = IntArray(px.size) { i -> ((far[i] - 36) * 255 / 48).coerceIn(0, 255) * (px[i] ushr 24) / 255 }
        val seen = BooleanArray(px.size) { i -> val x = i % n - c; val y = i / n - c; x * x + y * y <= r * r }
        val total = seen.count { it }
        val inked = px.indices.filter { seen[it] && far[it] >= INK }
        if (inked.isEmpty()) return null
        val share = inked.size.toFloat() / total

        // How much of the logo its two main colors make, shades of one color together.
        val bins = HashMap<Int, Int>()
        fun bin(p: Int) = ((p shr 16 and 255) / 48 shl 8) or ((p shr 8 and 255) / 48 shl 4) or ((p and 255) / 48)
        for (i in inked) bins.merge(bin(px[i]), 1, Int::plus)
        val groups = ArrayList<IntArray>()
        for ((bin, count) in bins.entries.sortedByDescending { it.value }) {
            val g = groups.firstOrNull { g -> (0..8 step 4).all { abs((g[0] shr it and 15) - (bin shr it and 15)) <= 1 } }
            if (g != null) g[1] += count else groups += intArrayOf(bin, count)
        }
        val two = groups.map { it[1] }.sortedDescending().take(2).sum().toFloat() / inked.size

        val most = bins.maxBy { it.value }.key
        val main = inked.filter { bin(px[it]) == most }.map { px[it] }
        val ink = intArrayOf(16, 8, 0).fold(0xff) { c, s -> (c shl 8) or main.map { it shr s and 255 }.average().toInt() }

        if (flat) cutInner(px, n, far, inked, total, alpha) else shade(px, inked, alpha)
        return Cut(alpha, clear = even >= 0.8f && share in 0.03f..0.6f && two >= 0.75f, plate = back or 0xff000000.toInt(), ink = ink)
    }

    /** Clears the parts closed inside the logo whose lightness is far from the logo's main one. */
    private fun cutInner(px: IntArray, n: Int, far: IntArray, inked: List<Int>, total: Int, alpha: IntArray) {
        val light = IntArray(32)
        for (i in inked) light[luma(px[i]) / 8]++
        val main = (0 until 32).maxBy { k -> (max(0, k - 4)..minOf(31, k + 4)).sumOf { light[it] } } * 8 + 4
        val other = BooleanArray(px.size)
        for (i in inked) other[i] = abs(luma(px[i]) - main) > 70
        val mark = IntArray(px.size)
        var round = 0
        for (start in inked) {
            if (!other[start] || mark[start] != 0) continue
            round++
            val part = ArrayList<Int>()
            part += start
            mark[start] = round
            var at = 0
            while (at < part.size) near(part[at++], n) { if (other[it] && mark[it] == 0) { mark[it] = round; part += it } }
            if (part.size <= total / 500) continue
            // Some pixels out of it: the logo is still all around, or the icon's background already (then it is part of the outline).
            var front: List<Int> = part
            val passed = HashSet<Int>()
            repeat(max(2, n / 72)) {
                val next = ArrayList<Int>()
                for (i in front) near(i, n) { if (mark[it] != round && passed.add(it)) next += it }
                front = next
            }
            if (front.isNotEmpty() && front.count { far[it] < INK } < front.size * 0.2f) for (i in part) alpha[i] = 0
        }
    }

    private inline fun near(i: Int, n: Int, use: (Int) -> Unit) {
        val x = i % n
        if (x > 0) use(i - 1)
        if (x < n - 1) use(i + 1)
        if (i >= n) use(i - n)
        if (i < n * (n - 1)) use(i + n)
    }

    /** Weakens each pixel by how far its lightness is from the logo's main one, never down to nothing. */
    private fun shade(px: IntArray, inked: List<Int>, alpha: IntArray) {
        val light = IntArray(32)
        for (i in inked) light[luma(px[i]) / 8]++
        val most = (0 until 32).maxBy { k -> (max(0, k - 3)..minOf(31, k + 3)).sumOf { light[it] } }
        val main = inked.filter { abs(luma(px[it]) / 8 - most) <= 3 }.map { luma(px[it]) }.average().toInt()
        for (i in alpha.indices) {
            if (alpha[i] == 0) continue
            val away = max(0, abs(luma(px[i]) - main) - SAME) / 150f
            alpha[i] = (alpha[i] * (1 - minOf(0.75f, away))).toInt()
        }
    }

    private fun luma(p: Int) = ((p shr 16 and 255) * 299 + (p shr 8 and 255) * 587 + (p and 255) * 114) / 1000
    private fun dist(a: Int, b: Int) = max(abs((a shr 16 and 255) - (b shr 16 and 255)), max(abs((a shr 8 and 255) - (b shr 8 and 255)), abs((a and 255) - (b and 255))))
}
