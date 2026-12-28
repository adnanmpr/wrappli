package net.wzmn.wrappli.manager

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Which of a site's pictures makes its app's icon, and how a picture that was not made for Android is laid out in an
 * adaptive icon. Worked out on 55 sites' pictures (2026-12-19): the picture itself is never smeared or stretched.
 *
 * By its outline:
 * - a full square (opaque to its edges): fills the icon; on one plain background color, shrunk until what is drawn on it
 *   fits the round shape;
 * - a circle or a rounded square on a see-through background: grown to the icon's edge, on the color of its own edge
 *   (sampled inside it, at the middle of each side), so no see-through corner is left; holes cut through it (Spotify's
 *   stripes) get black or white, whichever stands out;
 * - anything else (a bare logo): on a white plate, inside the part Android never cuts; a white logo gets a dark plate.
 */
object IconRules {
    enum class Outline { FULL, SQUARE, CIRCLE, LOGO }

    /** A picture the site offers, read: where it came from, and how good an icon it makes ([score]). */
    class Choice(val url: String, val png: ByteArray, val maskable: Boolean, val kind: Kind) {
        val side: Int = SiteFetcher.iconSide(png)
        val score: Int by lazy { score(this) }

        /** The icon it makes, as a home screen shows it, small; null when it makes none. */
        internal val look: IntArray? by lazy {
            runCatching {
                Icons.launcherIcon(png, maskable, null, IconShape.FULL, userBackground = false)?.let { Icons.preview(it, LOOK) }
                    ?.let { b -> IntArray(LOOK * LOOK).also { b.getPixels(it, 0, LOOK, 0, 0, LOOK, LOOK) } }
            }.getOrNull()
        }
    }

    private const val LOOK = 48

    /** The same icon in several sizes is one choice: the sharpest of them, where the best of them stood. */
    fun merged(all: List<Choice>): List<Choice> {
        val groups = ArrayList<ArrayList<Choice>>()
        for (c in all.sortedByDescending { it.score }) {
            groups.firstOrNull { g -> sameLook(g[0].look, c.look) }?.add(c) ?: groups.add(arrayListOf(c))
        }
        return groups.map { g -> g.maxBy { it.side } }
    }

    /** Alike but for the blur of another size; a small part that differs (a badge) makes another icon. */
    internal fun sameLook(a: IntArray?, b: IntArray?): Boolean {
        if (a == null || b == null || a.size != b.size) return false
        var diff = 0L
        for (i in a.indices) diff += dist(a[i], b[i])
        return diff < a.size * 8L
    }

    /** [MONO]: a one-color silhouette, only for the user to choose. */
    enum class Kind { MANIFEST, APPLE, LINK, SHARE, MONO }

    private const val A = 256

    private class Pixels(val w: Int, val h: Int, val p: IntArray) {
        fun a(x: Int, y: Int) = p[y * w + x] ushr 24
        fun rgb(x: Int, y: Int) = p[y * w + x]
    }

    private fun pixels(png: ByteArray): Pixels? {
        val b = BitmapFactory.decodeByteArray(png, 0, png.size) ?: return null
        val s = Bitmap.createScaledBitmap(b, A, A, true)
        val p = IntArray(A * A); s.getPixels(p, 0, A, 0, 0, A, A)
        return Pixels(A, A, p)
    }

    private fun isSquare(png: ByteArray): Boolean {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(png, 0, png.size, o)
        return o.outWidth > 0 && abs(o.outWidth - o.outHeight) <= max(o.outWidth, o.outHeight) * 0.05
    }

    /** See-through anywhere along its edges: a "maskable" icon like that was not really made to fill the shape. */
    fun reallyMaskable(png: ByteArray): Boolean {
        val px = pixels(png) ?: return false
        for (i in 0 until A step 4) if (px.a(i, 0) < 200 || px.a(i, A - 1) < 200 || px.a(0, i) < 200 || px.a(A - 1, i) < 200) return false
        return true
    }

    /**
     * Higher is better; below 0 not a square picture at all, or one never taken by itself. A picture really made for Android first; then, from 128
     * pixels, the site's manifest, Apple's icon and a share picture, opaque squares before others; under 128, the largest.
     */
    fun score(c: Choice): Int {
        if (c.kind == Kind.MONO || !isSquare(c.png)) return -1
        val s = c.side
        if (c.maskable && reallyMaskable(c.png)) return 100_000 + s
        val k = when (c.kind) { Kind.MANIFEST -> 3; Kind.APPLE -> 2; Kind.LINK -> 1; else -> 0 }
        if (s < SiteFetcher.SMALL_ICON) return s * 10 + k
        val opaque = pixels(c.png)?.p?.all { (it ushr 24) > 250 } == true
        return 20_000 + k * 1000 + (if (opaque) 500 else 0) + min(s, 499)
    }

    /** The best of [choices], or null when none is a square picture. */
    fun best(choices: List<Choice>): Choice? = choices.filter { it.score >= 0 }.maxByOrNull { it.score }

    private class Shape(val outline: Outline, val x0: Int, val y0: Int, val x1: Int, val y1: Int)

    private fun shape(px: Pixels): Shape {
        var n = 0; var x0 = A; var y0 = A; var x1 = -1; var y1 = -1
        for (y in 0 until A) for (x in 0 until A) if (px.a(x, y) > 128) { n++; x0 = min(x0, x); y0 = min(y0, y); x1 = max(x1, x); y1 = max(y1, y) }
        if (n > A * A * 0.985) return Shape(Outline.FULL, 0, 0, A, A)
        if (n == 0) return Shape(Outline.LOGO, 0, 0, A, A)
        x1++; y1++
        val bw = x1 - x0; val bh = y1 - y0
        if (max(bw, bh).toFloat() / min(bw, bh) > 1.12f || max(bw, bh) < A * 0.6f) return Shape(Outline.LOGO, x0, y0, x1, y1)
        // A circle: its ring just inside the outline is solid, outside the circle (the bounding box's corners) see-through.
        val cx = (x0 + x1) / 2f; val cy = (y0 + y1) / 2f; val r = min(bw, bh) / 2f
        var ring = 0; var ringOn = 0; var out = 0; var outOn = 0
        for (y in y0 until y1) for (x in x0 until x1) {
            val d = sqrt((x + .5f - cx) * (x + .5f - cx) + (y + .5f - cy) * (y + .5f - cy))
            val on = px.a(x, y) > 128
            if (d < r * .97f && d > r * .85f) { ring++; if (on) ringOn++ }
            if (d > r * 1.03f) { out++; if (on) outOn++ }
        }
        if (ring > 0 && ringOn > ring * .97f && (out == 0 || outOn < out * .1f)) return Shape(Outline.CIRCLE, x0, y0, x1, y1)
        // A rounded square: the middle 60% of each side is solid (big rounded corners do not count).
        val m = max(2, bw / 12)
        var band = 0; var bandOn = 0
        for (t in (bw * 2 / 10) until (bw * 8 / 10)) for (i in 0 until m) {
            for ((x, y) in listOf(x0 + t to y0 + i, x0 + t to y1 - 1 - i, x0 + i to y0 + t, x1 - 1 - i to y0 + t)) {
                if (x in 0 until A && y in 0 until A) { band++; if (px.a(x, y) > 128) bandOn++ }
            }
        }
        if (band > 0 && bandOn > band * .97f) return Shape(Outline.SQUARE, x0, y0, x1, y1)
        return Shape(Outline.LOGO, x0, y0, x1, y1)
    }

    private fun dist(a: Int, b: Int) = max(abs(((a shr 16) and 255) - ((b shr 16) and 255)), max(abs(((a shr 8) and 255) - ((b shr 8) and 255)), abs((a and 255) - (b and 255))))

    /** The color of the shape's own edge, inside it: the most common around its middle (a stripe on one side does not win). */
    private fun edgeColor(px: Pixels, s: Shape): Int {
        val bw = s.x1 - s.x0; val m = max(3, bw / 16)
        val pts = ArrayList<Pair<Int, Int>>()
        if (s.outline == Outline.CIRCLE) {
            val cx = (s.x0 + s.x1) / 2.0; val cy = (s.y0 + s.y1) / 2.0; val r = bw / 2.0 - m
            for (i in 0 until 48) { val t = i * Math.PI * 2 / 48; pts += (cx + r * Math.cos(t)).toInt() to (cy + r * Math.sin(t)).toInt() }
        } else if (s.outline == Outline.FULL) {
            for (i in 0 until A step 4) { pts += i to 0; pts += i to A - 1; pts += 0 to i; pts += A - 1 to i }
        } else {
            for (k in 0..8) { val t = .3 + .4 * k / 8; val v = (t * bw).toInt()
                pts += s.x0 + v to s.y0 + m; pts += s.x0 + v to s.y1 - 1 - m; pts += s.x0 + m to s.y0 + v; pts += s.x1 - 1 - m to s.y0 + v }
        }
        val cols = pts.filter { (x, y) -> x in 0 until A && y in 0 until A && px.a(x, y) > 200 }.map { (x, y) -> px.rgb(x, y) or 0xff000000.toInt() }
        if (cols.isEmpty()) return 0xffffffff.toInt()
        // The color with the most others near it, then their average.
        val center = cols.maxBy { c -> cols.count { dist(it, c) < 40 } }
        val near = cols.filter { dist(it, center) < 40 }
        val r = near.sumOf { (it shr 16) and 255 } / near.size; val g = near.sumOf { (it shr 8) and 255 } / near.size; val b = near.sumOf { it and 255 } / near.size
        return 0xff000000.toInt() or (r shl 16) or (g shl 8) or b
    }

    private fun luminance(c: Int): Double {
        fun ch(v: Int): Double { val x = v / 255.0; return if (x <= 0.03928) x / 12.92 else Math.pow((x + 0.055) / 1.055, 2.4) }
        return 0.2126 * ch((c shr 16) and 255) + 0.7152 * ch((c shr 8) and 255) + 0.0722 * ch(c and 255)
    }

    private fun contrast(a: Int, b: Int): Double { val x = luminance(a); val y = luminance(b); return (max(x, y) + .05) / (min(x, y) + .05) }

    /** The background the rule puts behind [png] (for the color picker's "current"), or null for a picture made for Android. */
    fun background(png: ByteArray): Int? {
        val px = pixels(png) ?: return null
        val s = shape(px)
        return when (s.outline) { Outline.LOGO -> plateFor(px); else -> edgeColor(px, s) }
    }

    private fun plateFor(px: Pixels): Int {
        var n = 0; var lum = 0.0; var sat = 0
        for (c in px.p) if ((c ushr 24) > 128) {
            val r = (c shr 16) and 255; val g = (c shr 8) and 255; val b = c and 255
            n++; lum += .299 * r + .587 * g + .114 * b; sat += max(r, max(g, b)) - min(r, min(g, b))
        }
        return if (n > 0 && lum / n > 200 && sat / n < 40) DARK_PLATE else 0xffffffff.toInt()
    }

    private const val DARK_PLATE = 0xff202124.toInt()

    /**
     * The whole icon on one layer of [layer] pixels (Android's 108 dp, of which the middle 72 show), by the rule above.
     * [size]: the picture larger or smaller than the rule makes it, on the same background. Null when the picture cannot be read.
     */
    fun layer(png: ByteArray, layer: Int, size: Float = 1f): Bitmap? {
        val src = BitmapFactory.decodeByteArray(png, 0, png.size) ?: return null
        val px = pixels(png) ?: return null
        val s = shape(px)
        val vis = layer * 72f / 108f
        val out = Bitmap.createBitmap(layer, layer, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        // Coordinates of the analysed 256-pixel picture mapped to the source's own.
        val fx = src.width / A.toFloat(); val fy = src.height / A.toFloat()
        when (s.outline) {
            Outline.LOGO -> {
                c.drawColor(plateFor(px))
                val bw = (s.x1 - s.x0).toFloat(); val bh = (s.y1 - s.y0).toFloat()
                // Inside the round part Android never cuts (66 of 72 dp), with room around it.
                val k = vis * .62f / max(bw, bh) * size
                val w = bw * k; val h = bh * k
                c.drawBitmap(src, android.graphics.Rect((s.x0 * fx).toInt(), (s.y0 * fy).toInt(), (s.x1 * fx).toInt(), (s.y1 * fy).toInt()),
                    RectF(layer / 2f - w / 2, layer / 2f - h / 2, layer / 2f + w / 2, layer / 2f + h / 2), paint)
            }
            else -> {
                val bg = edgeColor(px, s)
                c.drawColor(bg)
                var k = vis / (s.x1 - s.x0)
                if (s.outline == Outline.FULL) {
                    // One plain background: what is drawn on it must fit the round shape.
                    var border = 0; var same = 0
                    for (i in 0 until A step 2) for ((x, y) in listOf(i to 0, i to A - 1, 0 to i, A - 1 to i)) { border++; if (dist(px.rgb(x, y), bg) < 40) same++ }
                    if (same > border * .9f) {
                        var r2 = 0f
                        for (y in 0 until A) for (x in 0 until A) if (dist(px.rgb(x, y), bg) > 40) r2 = max(r2, (x - 127.5f) * (x - 127.5f) + (y - 127.5f) * (y - 127.5f))
                        val r = sqrt(r2) * k
                        if (r > vis / 2 * .98f) k *= vis / 2 * .98f / r
                    }
                }
                k *= size
                val holes = if (s.outline == Outline.FULL) null else holes(px, s)
                val cx = (s.x0 + s.x1) / 2f; val cy = (s.y0 + s.y1) / 2f
                val dst = RectF(layer / 2f - cx * k, layer / 2f - cy * k, layer / 2f + (A - cx) * k, layer / 2f + (A - cy) * k)
                if (holes != null) {
                    // Holes cut through the shape: black or white under them, whichever stands out against the shape.
                    val fill = if (contrast(bg, 0xff000000.toInt()) >= contrast(bg, 0xffffffff.toInt())) 0xff000000.toInt() else 0xffffffff.toInt()
                    val hb = Bitmap.createBitmap(A, A, Bitmap.Config.ARGB_8888)
                    hb.setPixels(IntArray(A * A) { if (holes[it]) fill else 0 }, 0, A, 0, 0, A, A)
                    c.drawBitmap(hb, null, dst, paint)
                }
                c.drawBitmap(src, null, dst, paint)
            }
        }
        return out
    }

    /** See-through pixels inside the shape's outline, not reached from outside it. */
    private fun holes(px: Pixels, s: Shape): BooleanArray? {
        val see = BooleanArray(A * A) { (px.p[it] ushr 24) < 128 }
        val outside = BooleanArray(A * A)
        val q = ArrayDeque<Int>()
        for (i in 0 until A) for (j in listOf(i, (A - 1) * A + i, i * A, i * A + A - 1)) if (see[j] && !outside[j]) { outside[j] = true; q.add(j) }
        while (q.isNotEmpty()) {
            val j = q.removeFirst(); val x = j % A; val y = j / A
            for ((nx, ny) in listOf(x + 1 to y, x - 1 to y, x to y + 1, x to y - 1)) {
                if (nx !in 0 until A || ny !in 0 until A) continue
                val n = ny * A + nx
                if (see[n] && !outside[n]) { outside[n] = true; q.add(n) }
            }
        }
        var any = false
        val h = BooleanArray(A * A) { val y = it / A; val x = it % A; (see[it] && !outside[it] && x in s.x0 until s.x1 && y in s.y0 until s.y1).also { v -> if (v) any = true } }
        return if (any) h else null
    }

    /** Two icons look alike (one picture saved again, or moved to another address): no "new icon" to offer. */
    fun looksSame(a: ByteArray?, b: ByteArray?): Boolean {
        if (a == null || b == null) return false
        val la = layer(a, 96) ?: return false
        val lb = layer(b, 96) ?: return false
        val pa = IntArray(96 * 96).also { la.getPixels(it, 0, 96, 0, 0, 96, 96) }
        val pb = IntArray(96 * 96).also { lb.getPixels(it, 0, 96, 0, 0, 96, 96) }
        var diff = 0L
        for (i in pa.indices) diff += dist(pa[i], pb[i])
        return diff / pa.size < 12
    }
}
