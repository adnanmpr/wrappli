package net.wzmn.wrappli.manager

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import net.wzmn.wrappli.apkengine.LauncherIcon
import net.wzmn.wrappli.webmanifest.CssColor
import java.io.ByteArrayOutputStream

object Icons {
    /** Background behind an icon when neither the user nor the site gave one. */
    const val DEFAULT_BACKGROUND = 0xffffffff.toInt()

    /** Adaptive icon layer size: 108dp at xxxhdpi. */
    private const val LAYER = 432
    /**
     * Share of the layer a non-maskable icon takes. Launchers show the middle 72dp of the 108dp
     * layer, often cut to a circle: a square fits that circle up to 72/√2 ≈ 51dp (47%). A bit
     * less leaves a margin, so logos that reach their corners are not cut.
     */
    private const val PLAIN_ICON_SHARE = 0.42f
    private const val MAX_SOURCE_PX = 512
    const val MIN_SCALE = 0.5f
    const val MAX_SCALE = 2.5f
    /** The part of the layer launchers show: 72dp of 108dp. */
    private const val VISIBLE = LAYER * 72 / 108
    /**
     * Rounded square that still fits a round mask (72dp across): 60dp with 18dp corners reaches
     * 12·√2 + 18 ≈ 35dp from the center, just inside the 36dp radius.
     */
    private const val ROUNDED_SIDE = LAYER * 60 / 108
    private const val ROUNDED_CORNER = 0.3f

    /** Any image Android can decode, as a PNG of at most 512 px. Same steps as in the shell app. */
    fun normalize(bytes: ByteArray): ByteArray? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SOURCE_PX) sample *= 2
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: return null
        val scale = minOf(1f, MAX_SOURCE_PX.toFloat() / maxOf(bmp.width, bmp.height))
        val scaled = if (scale < 1f) {
            Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt().coerceAtLeast(1), (bmp.height * scale).toInt().coerceAtLeast(1), true)
        } else bmp
        return png(scaled)
    }

    /**
     * Builds the two adaptive-icon layers.
     *
     * The launcher shows only the middle 72dp of the 108dp layers ([VISIBLE] px here), cut to its
     * own shape. [shape] decides what is drawn there:
     * - [IconShape.FULL]: the background color fills everything; the launcher's shape is the outline.
     * - [IconShape.CIRCLE] / [IconShape.ROUNDED]: a plate of that shape on a transparent layer.
     *   A rounded square must fit inside a round mask, so it is smaller ([ROUNDED_SIDE]).
     *
     * A "fill" (maskable) image covers the whole plate; any other image sits in its middle.
     */
    /**
     * @param userBackground [backgroundColor] was chosen by the user. Otherwise a "maskable" image
     * whose edge, where launchers cut the icon, is one solid color (a round logo that almost fills
     * it, like Facebook's) gets that color behind it: another color would show as a thin ring.
     * A fully transparent [backgroundColor] ([CssColor.TRANSPARENT], from earlier versions) draws
     * none, but Android paints black behind every adaptive icon, so it is no longer offered.
     * @param scale size of the image, 1 = the usual size. Some "maskable" images keep the logo
     * small inside a wide margin of their own; a larger scale makes it bigger.
     */
    fun launcherIcon(iconPng: ByteArray, maskable: Boolean, backgroundColor: Int?, shape: String = IconShape.FULL, userBackground: Boolean = true, scale: Float = 1f, cutout: String = IconCutout.UNSET, tint: Int? = null, tintMode: String = IconTintMode.FILL): LauncherIcon? {
        // No background chosen and none cut out: the picture is laid out by [IconRules], on its own background,
        // whatever its size, shape and color overlay.
        // Not for a picture really made for Android (it fills the icon as it is).
        if (!userBackground && IconCutout.effective(cutout, false) == IconCutout.NONE && !(maskable && IconRules.reallyMaskable(iconPng))) {
            val picture = if (tint == null) iconPng else png(tinted(BitmapFactory.decodeByteArray(iconPng, 0, iconPng.size) ?: return null, tint or 0xff000000.toInt(), tintMode))
            val one = IconRules.layer(picture, LAYER, scale.coerceIn(MIN_SCALE, MAX_SCALE)) ?: return null
            return LauncherIcon(png(Bitmap.createBitmap(LAYER, LAYER, Bitmap.Config.ARGB_8888)), png(shaped(one, shape)))
        }
        val decoded = BitmapFactory.decodeByteArray(iconPng, 0, iconPng.size) ?: return null
        // A background the user chose replaces the one drawn inside the image itself (a solid
        // frame around the logo, like a dark square), so the chosen color shows.
        val removal = IconCutout.effective(cutout, userBackground && backgroundColor != null)
        val cleared = if (removal != IconCutout.NONE) removeBackground(decoded, removal) else decoded
        // "Icon image color overlay": the color blended into the image, its shape (alpha) kept.
        val src = tint?.let { tinted(cleared, it or 0xff000000.toInt(), tintMode) } ?: cleared
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        val fg = Bitmap.createBitmap(LAYER, LAYER, Bitmap.Config.ARGB_8888)
        val bg = Bitmap.createBitmap(LAYER, LAYER, Bitmap.Config.ARGB_8888)
        val edge = if (maskable && !userBackground) edgeColor(src) else null
        val color = edge ?: backgroundColor?.let { if (CssColor.isTransparent(it)) it else it or 0xff000000.toInt() } ?: DEFAULT_BACKGROUND
        val k = scale.coerceIn(MIN_SCALE, MAX_SCALE)
        val c = LAYER / 2f

        val plateSide = plateSide(shape)
        val bgCanvas = Canvas(bg)
        bgCanvas.clipPath(outline(shape))
        if (!CssColor.isTransparent(color)) bgCanvas.drawColor(color)
        if (maskable) {
            val half = plateSide * k / 2
            bgCanvas.drawBitmap(src, null, RectF(c - half, c - half, c + half, c + half), paint)
        } else {
            val box = (if (shape == IconShape.ROUNDED) plateSide * 0.7f else LAYER * PLAIN_ICON_SHARE) * k
            val s = box / maxOf(src.width, src.height)
            val w = src.width * s
            val h = src.height * s
            Canvas(fg).drawBitmap(src, null, RectF(c - w / 2, c - h / 2, c + w / 2, c + h / 2), paint)
        }
        return LauncherIcon(png(fg), png(bg))
    }

    /** The plate's side: where the icon lives. */
    private fun plateSide(shape: String): Float = (if (shape == IconShape.ROUNDED) ROUNDED_SIDE else VISIBLE).toFloat()

    /** The plate's outline. */
    private fun outline(shape: String): Path {
        val c = LAYER / 2f
        val side = plateSide(shape)
        return Path().apply {
            when (shape) {
                IconShape.CIRCLE -> addCircle(c, c, side / 2, Path.Direction.CW)
                IconShape.ROUNDED -> addRoundRect(RectF(c - side / 2, c - side / 2, c + side / 2, c + side / 2), side * ROUNDED_CORNER, side * ROUNDED_CORNER, Path.Direction.CW)
                else -> addRect(0f, 0f, LAYER.toFloat(), LAYER.toFloat(), Path.Direction.CW)
            }
        }
    }

    /** A whole layer cut to [shape], what it shows made to fit the plate. */
    private fun shaped(layer: Bitmap, shape: String): Bitmap {
        if (shape != IconShape.CIRCLE && shape != IconShape.ROUNDED) return layer
        val out = Bitmap.createBitmap(LAYER, LAYER, Bitmap.Config.ARGB_8888)
        val c = LAYER / 2f
        val half = c * plateSide(shape) / VISIBLE
        val canvas = Canvas(out)
        canvas.clipPath(outline(shape))
        canvas.drawBitmap(layer, null, RectF(c - half, c - half, c + half, c + half), Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        return out
    }

    /**
     * For the color picker: the plate (where the background color shows, white, to be tinted)
     * and the image over it, both as [preview] draws them. The image is prepared as for a
     * background the user picks (its own solid frame removed), so any tint is what the launcher
     * will show. [own]: no background was picked (another color is); the icon on its own one, [automatic] if it has none.
     */
    fun pickerLayers(iconPng: ByteArray, maskable: Boolean, shape: String, scale: Float, px: Int = 192, cutout: String = IconCutout.UNSET, tint: Int? = null, tintMode: String = IconTintMode.FILL, own: Boolean = false, automatic: Int? = null): PickerLayers? {
        val image = launcherIcon(iconPng, maskable, if (own) automatic else CssColor.TRANSPARENT, shape, userBackground = !own, scale = scale, cutout = cutout, tint = tint, tintMode = tintMode) ?: return null
        val blank = png(Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888))
        val plate = launcherIcon(blank, false, 0xffffffff.toInt(), shape, userBackground = false) ?: return null
        return PickerLayers(preview(plate, px), preview(image, px))
    }

    /** See [pickerLayers]. */
    class PickerLayers(val plate: Bitmap, val image: Bitmap)

    /** Roughly what a round launcher will show, for the preview screen. */
    fun preview(icon: LauncherIcon, px: Int = 192): Bitmap {
        val out = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val clip = Path().apply { addCircle(px / 2f, px / 2f, px / 2f, Path.Direction.CW) }
        c.clipPath(clip)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        // The launcher shows the middle 72dp of the 108dp layers.
        val inset = px * (18f / 72f)
        val dst = RectF(-inset, -inset, px + inset, px + inset)
        for (layer in listOf(icon.backgroundPng, icon.foregroundPng)) {
            BitmapFactory.decodeByteArray(layer, 0, layer.size)?.let { c.drawBitmap(it, null, dst, paint) }
        }
        return out
    }

    /**
     * The main colors of a logo, most used first. Pixels are counted in small color bins
     * (16 levels per channel); the biggest bins win, skipping ones too close to a color already
     * taken (shades of the same color, edge blends). Bins under 3% of the logo are left out.
     */
    fun logoColors(png: ByteArray, max: Int = 4): List<Int> {
        val src = BitmapFactory.decodeByteArray(png, 0, png.size) ?: return emptyList()
        // Nearest-neighbour sampling: no new in-between colors from scaling.
        val b = Bitmap.createScaledBitmap(src, 64, 64, false)
        class Bin { var n = 0; var r = 0; var g = 0; var bl = 0 }
        val bins = HashMap<Int, Bin>()
        for (y in 0 until b.height) for (x in 0 until b.width) {
            val c = b.getPixel(x, y)
            if ((c ushr 24) < 200) continue
            val r = (c shr 16) and 0xff; val g = (c shr 8) and 0xff; val bl = c and 0xff
            val bin = bins.getOrPut(((r shr 4) shl 8) or ((g shr 4) shl 4) or (bl shr 4)) { Bin() }
            bin.n++; bin.r += r; bin.g += g; bin.bl += bl
        }
        val total = bins.values.sumOf { it.n }.coerceAtLeast(1)
        val picked = ArrayList<IntArray>()
        for (bin in bins.values.sortedByDescending { it.n }) {
            if (bin.n * 33 < total || picked.size == max) break
            val c = intArrayOf(bin.r / bin.n, bin.g / bin.n, bin.bl / bin.n)
            if (picked.none { p -> (0..2).sumOf { (p[it] - c[it]) * (p[it] - c[it]) } < 60 * 60 }) picked += c
        }
        return picked.map { android.graphics.Color.rgb(it[0], it[1], it[2]) }
    }

    /**
     * The color of a maskable image just inside the circle launchers cut it to (72 of 108dp, so a
     * radius of a third of the image), when it is solid and the same all around; else null.
     */
    fun edgeColor(src: Bitmap): Int? {
        val n = 48
        val cx = src.width / 2f; val cy = src.height / 2f
        val r = minOf(src.width, src.height) * 0.31f
        var sr = 0; var sg = 0; var sb = 0
        val px = IntArray(n) { i ->
            val a = 2 * Math.PI * i / n
            src.getPixel((cx + r * Math.cos(a)).toInt().coerceIn(0, src.width - 1), (cy + r * Math.sin(a)).toInt().coerceIn(0, src.height - 1))
        }
        for (c in px) {
            if ((c ushr 24) < 230) return null
            sr += (c shr 16) and 0xff; sg += (c shr 8) and 0xff; sb += c and 0xff
        }
        val avg = intArrayOf(sr / n, sg / n, sb / n)
        val same = px.all { c -> ((c shr 16 and 0xff) - avg[0]).let { it * it } + ((c shr 8 and 0xff) - avg[1]).let { it * it } + ((c and 0xff) - avg[2]).let { it * it } < 30 * 30 }
        return if (same) android.graphics.Color.rgb(avg[0], avg[1], avg[2]) else null
    }

    /**
     * Makes the image's own background transparent: the solid color around its border, and every
     * pixel of about that color reachable from the border (so the same color inside the logo
     * stays). Pixels on the logo's edge, half background, get part of the transparency and lose
     * the background's tint. An image with its own shape (a rounded square on clear corners) counts
     * too: its color is taken at the middle of each side. Returns [src] unchanged when there is no one
     * solid color.
     */
    fun removeBackground(src: Bitmap, method: String = IconCutout.AUTO): Bitmap {
        val w = src.width; val h = src.height
        if (w < 3 || h < 3 || method == IconCutout.NONE) return src
        val px = IntArray(w * h).also { src.getPixels(it, 0, w, 0, 0, w, h) }
        val border = ArrayList<Int>()
        for (x in 0 until w) { border += x; border += (h - 1) * w + x }
        for (y in 1 until h - 1) { border += y * w; border += y * w + w - 1 }
        // The background's color: from the whole border; or, when the image has its own shape (a
        // rounded square with clear corners and margin, Yahoo's), from the middle half of each side,
        // at the first solid pixel looking inward. The fill then starts from those pixels.
        val middles = ArrayList<Int>()
        fun inward(start: Int, step: Int, limit: Int) {
            var i = start
            repeat(limit) { if ((px[i] ushr 24) >= 230) { middles += i; return }; i += step }
        }
        for (x in w / 4 until w - w / 4) { inward(x, w, h / 4); inward((h - 1) * w + x, -w, h / 4) }
        for (y in h / 4 until h - h / 4) { inward(y * w, 1, w / 4); inward(y * w + w - 1, -1, w / 4) }
        val wholeBorder = border.count { (px[it] ushr 24) >= 230 } >= border.size * 0.9
        val samples = when (method) {
            IconCutout.EDGES -> if (wholeBorder) border else return src
            IconCutout.SIDES -> middles
            else -> if (wholeBorder) border else middles
        }
        val opaque = samples.filter { (px[it] ushr 24) >= 230 }
        if (opaque.size < samples.size * 0.9 || opaque.size < (w + h) / 2) return src
        val bg = intArrayOf(
            opaque.sumOf { (px[it] shr 16) and 0xff } / opaque.size,
            opaque.sumOf { (px[it] shr 8) and 0xff } / opaque.size,
            opaque.sumOf { px[it] and 0xff } / opaque.size,
        )
        fun dist(c: Int): Int {
            val dr = ((c shr 16) and 0xff) - bg[0]; val dg = ((c shr 8) and 0xff) - bg[1]; val db = (c and 0xff) - bg[2]
            return Math.sqrt((dr * dr + dg * dg + db * db).toDouble()).toInt()
        }
        if (opaque.count { dist(px[it]) < SOLID } < samples.size * 0.9) return src

        val seen = BooleanArray(w * h)
        val queue = IntArray(w * h)
        var head = 0; var tail = 0
        for (i in samples) if (!seen[i] && (px[i] ushr 24) >= 230 && dist(px[i]) < EDGE) { seen[i] = true; queue[tail++] = i }
        while (head < tail) {
            val i = queue[head++]
            val c = px[i]
            val d = dist(c)
            if ((c ushr 24) < 230) {
                // The soft edge of the image's own shape: clear if it is the background's color; it leads nowhere.
                if (d < EDGE) px[i] = 0
                continue
            }
            if (d < SOLID) {
                px[i] = 0
            } else {
                // Partly background: keep the share that is logo, with the background taken out.
                val a = ((d - SOLID).toFloat() / (EDGE - SOLID)).coerceIn(0f, 1f)
                fun ch(v: Int, b: Int) = ((v - (1 - a) * b) / a).toInt().coerceIn(0, 255)
                px[i] = (Math.round(a * 255) shl 24) or (ch((c shr 16) and 0xff, bg[0]) shl 16) or (ch((c shr 8) and 0xff, bg[1]) shl 8) or ch(c and 0xff, bg[2])
                continue // the logo starts here: do not spread past it
            }
            val x = i % w; val y = i / w
            for (n in intArrayOf(if (x > 0) i - 1 else -1, if (x < w - 1) i + 1 else -1, if (y > 0) i - w else -1, if (y < h - 1) i + w else -1)) {
                if (n >= 0 && !seen[n] && (px[n] ushr 24) > 0 && dist(px[n]) < EDGE) { seen[n] = true; queue[tail++] = n }
            }
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }
    private const val SOLID = 28
    private const val EDGE = 90

    private fun tinted(b: Bitmap, color: Int, mode: String): Bitmap {
        if (mode == IconTintMode.NOT_LIGHTEST || mode == IconTintMode.NOT_DARKEST) return tintedButExtreme(b, color, mode == IconTintMode.NOT_LIGHTEST)
        IconTintMode.kept(mode)?.let { return tintedBut(b, color, it) }
        val out = Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        if (android.os.Build.VERSION.SDK_INT < 29) {
            blendMode(mode)?.let { return blended(b, color, it) }
            canvas.drawBitmap(b, 0f, 0f, Paint().apply { colorFilter = android.graphics.PorterDuffColorFilter(color, android.graphics.PorterDuff.Mode.SRC_IN) })
            return out
        }
        val blend = when (mode) {
            IconTintMode.MULTIPLY -> android.graphics.BlendMode.MULTIPLY
            IconTintMode.SCREEN -> android.graphics.BlendMode.SCREEN
            IconTintMode.OVERLAY -> android.graphics.BlendMode.OVERLAY
            IconTintMode.COLOR -> android.graphics.BlendMode.COLOR
            else -> null
        }
        if (blend == null) {
            canvas.drawBitmap(b, 0f, 0f, Paint().apply { colorFilter = android.graphics.PorterDuffColorFilter(color, android.graphics.PorterDuff.Mode.SRC_IN) })
            return out
        }
        // The color over the image (the blend fills clear pixels too), then the image's own
        // transparency put back.
        canvas.drawBitmap(b, 0f, 0f, Paint().apply { colorFilter = android.graphics.BlendModeColorFilter(color, blend) })
        canvas.drawBitmap(b, 0f, 0f, Paint().apply { xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN) })
        return out
    }

    /** Android 9 has no "Color" blend, and its others are drawn the older way: [tinted]'s modes, pixel by pixel. */
    private fun blendMode(mode: String): ((FloatArray, FloatArray) -> FloatArray)? {
        fun each(f: (Float, Float) -> Float) = { p: FloatArray, c: FloatArray -> FloatArray(3) { f(p[it], c[it]) } }
        fun lum(v: FloatArray) = .3f * v[0] + .59f * v[1] + .11f * v[2]
        return when (mode) {
            IconTintMode.MULTIPLY -> each { p, c -> p * c }
            IconTintMode.SCREEN -> each { p, c -> p + c - p * c }
            IconTintMode.OVERLAY -> each { p, c -> if (p <= .5f) 2 * p * c else 1 - 2 * (1 - p) * (1 - c) }
            // The color with the picture's own lightness, brought back into range as the W3C's compositing rules do.
            IconTintMode.COLOR -> { p, c ->
                val l = lum(p); val v = FloatArray(3) { c[it] + l - lum(c) }
                val lo = v.min(); val hi = v.max()
                if (lo < 0) for (i in 0..2) v[i] = l + (v[i] - l) * l / (l - lo)
                if (hi > 1) for (i in 0..2) v[i] = l + (v[i] - l) * (1 - l) / (hi - l)
                v
            }
            else -> null
        }
    }

    private fun blended(b: Bitmap, color: Int, f: (FloatArray, FloatArray) -> FloatArray): Bitmap {
        fun parts(p: Int) = floatArrayOf((p shr 16 and 255) / 255f, (p shr 8 and 255) / 255f, (p and 255) / 255f)
        val w = b.width; val h = b.height
        val px = IntArray(w * h).also { b.getPixels(it, 0, w, 0, 0, w, h) }
        val c = parts(color)
        for (i in px.indices) if (px[i] ushr 24 != 0) {
            val v = f(parts(px[i]), c)
            px[i] = (px[i] and 0xff000000.toInt()) or v.fold(0) { a, x -> (a shl 8) or Math.round(x.coerceIn(0f, 1f) * 255) }
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    /**
     * Every pixel in [color] except those of the image's lightest (or darkest) color, with a soft
     * step between them so edges stay smooth. Lightness is measured on the visible pixels only.
     */
    private fun tintedButExtreme(b: Bitmap, color: Int, keepLightest: Boolean): Bitmap {
        val w = b.width; val h = b.height
        val px = IntArray(w * h).also { b.getPixels(it, 0, w, 0, 0, w, h) }
        fun luma(p: Int) = (((p shr 16) and 0xff) * 299 + ((p shr 8) and 0xff) * 587 + (p and 0xff) * 114) / 1000
        var lo = 255; var hi = 0
        for (p in px) if ((p ushr 24) >= 128) { val l = luma(p); if (l < lo) lo = l; if (l > hi) hi = l }
        if (lo > hi) return b.copy(Bitmap.Config.ARGB_8888, true)
        val band = maxOf(16, (hi - lo) / 6).toFloat()
        val cr = (color shr 16) and 0xff; val cg = (color shr 8) and 0xff; val cb = color and 0xff
        for (i in px.indices) {
            val p = px[i]
            if ((p ushr 24) == 0) continue
            val d = if (keepLightest) hi - luma(p) else luma(p) - lo
            val t = (d / band).coerceIn(0f, 1f)
            if (t == 0f) continue
            fun mix(a: Int, c: Int) = (a + (c - a) * t).toInt().coerceIn(0, 255)
            px[i] = (p and 0xff000000.toInt()) or (mix((p shr 16) and 0xff, cr) shl 16) or (mix((p shr 8) and 0xff, cg) shl 8) or mix(p and 0xff, cb)
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    /**
     * Every pixel in [color] except those of exactly [keep] (the user's pick): nothing near it is
     * kept, and edge pixels blended with it take the color too.
     */
    private fun tintedBut(b: Bitmap, color: Int, keep: Int): Bitmap {
        val w = b.width; val h = b.height
        val px = IntArray(w * h).also { b.getPixels(it, 0, w, 0, 0, w, h) }
        val k = keep and 0xffffff
        val c = color and 0xffffff
        for (i in px.indices) {
            val p = px[i]
            if ((p ushr 24) == 0 || (p and 0xffffff) == k) continue
            px[i] = (p and 0xff000000.toInt()) or c
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    /**
     * The image's own colors, exactly (no merging of shades), most used first: those a "keep one
     * color" choice can name. Taken after the background removal the icon gets, so a removed
     * background is not offered. Colors on very few pixels (edge blends) are left out.
     */
    fun imageColors(iconPng: ByteArray, cutout: String, userBackground: Boolean, max: Int = 32): List<Int> {
        val decoded = BitmapFactory.decodeByteArray(iconPng, 0, iconPng.size) ?: return emptyList()
        val removal = IconCutout.effective(cutout, userBackground)
        val b = if (removal != IconCutout.NONE) removeBackground(decoded, removal) else decoded
        val px = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
        val counts = HashMap<Int, Int>()
        var total = 0
        for (p in px) if ((p ushr 24) >= 128) { counts.merge(p and 0xffffff, 1, Int::plus); total++ }
        val least = maxOf(2, total / 1000)
        return counts.entries.filter { it.value >= least }.sortedByDescending { it.value }.take(max).map { it.key or 0xff000000.toInt() }
    }

    /** The opposite color: each channel inverted (white ↔ black, blue ↔ orange). */
    fun inverse(c: Int): Int = (c xor 0x00ffffff) or 0xff000000.toInt()

    private fun png(b: Bitmap) = ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()

    /** Whether the icon's outer ring of visible pixels is nearly white: it would have no edge on a light screen. */
    fun paleEdge(b: android.graphics.Bitmap): Boolean {
        val w = b.width; val h = b.height
        if (w < 8 || h < 8) return false
        var seen = 0; var pale = 0
        val cx = w / 2f; val cy = h / 2f
        // From the middle of each of 32 directions outward: the last visible pixel is the edge.
        for (k in 0 until 32) {
            val a = k * Math.PI * 2 / 32
            val dx = Math.cos(a).toFloat(); val dy = Math.sin(a).toFloat()
            var edge = -1
            var r = minOf(cx, cy) - 1
            while (r > 0) {
                val x = (cx + dx * r).toInt().coerceIn(0, w - 1); val y = (cy + dy * r).toInt().coerceIn(0, h - 1)
                val p = b.getPixel(x, y)
                if ((p ushr 24) > 200) { edge = p; break }
                r -= 1f
            }
            if (edge == -1) continue
            seen++
            if (android.graphics.Color.red(edge) > 235 && android.graphics.Color.green(edge) > 235 && android.graphics.Color.blue(edge) > 235) pale++
        }
        return seen > 0 && pale * 2 > seen
    }
}
