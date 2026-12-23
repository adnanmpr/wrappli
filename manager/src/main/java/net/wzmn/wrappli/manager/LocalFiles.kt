package net.wzmn.wrappli.manager

import net.wzmn.wrappli.webmanifest.LocalPage

/**
 * Apps made from an HTML file (a GitHub request, #2): the file goes into the app, which shows it at a private
 * address of its own, `https://<name>-<code>.file.wrappli.invalid/` (no network has `.invalid`). The address
 * never changes, so what the page saves stays across updates of the file.
 */
object LocalFiles {
    const val MAX_BYTES = 50 * 1024 * 1024
    const val HOST_SUFFIX = ".wrappli.invalid"
    private const val FILE_HOST = ".file$HOST_SUFFIX"

    class Page(val title: String, val startUrl: String, val themeColor: Int?, val iconPng: ByteArray?)

    fun read(bytes: ByteArray, fileName: String): Page {
        val p = runCatching { LocalPage.read(head(bytes)) }.getOrNull()
        val title = p?.title ?: fileName.substringBeforeLast('.').ifEmpty { fileName }
        val icon = p?.iconDataUrls?.firstNotNullOfOrNull(::decode) ?: letter(title, p?.themeColor)
        return Page(title, newAddress(title), p?.themeColor, icon)
    }

    /** Name, color and icon are in the page's head: a large file (pictures, data) is not parsed whole. */
    private fun head(bytes: ByteArray): String {
        val text = bytes.decodeToString(0, minOf(bytes.size, 4 * 1024 * 1024))
        val end = Regex("</head\\s*>", RegexOption.IGNORE_CASE).find(text)?.range?.last ?: return text
        return text.substring(0, end + 1)
    }

    /** Whether [url] is such an app's own address. */
    fun isFileAddress(url: String) = runCatching { android.net.Uri.parse(url).host.orEmpty().endsWith(FILE_HOST) }.getOrDefault(false)

    private fun newAddress(title: String): String {
        val slug = java.text.Normalizer.normalize(title.lowercase(), java.text.Normalizer.Form.NFD)
            .replace(Regex("[^a-z0-9]+"), "-").trim('-').take(24).trim('-').ifEmpty { "page" }
        val code = (1..4).map { "abcdefghijklmnopqrstuvwxyz0123456789".random() }.joinToString("")
        return "https://$slug-$code$FILE_HOST/"
    }

    /** No picture in the file: its first letter on its color (or one taken from its name). */
    private fun letter(title: String, color: Int?): ByteArray {
        val size = 512
        val bmp = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(bmp)
        val hues = floatArrayOf((title.hashCode() and 0x7fffffff) % 360f, 0.55f, 0.55f)
        c.drawColor(color ?: android.graphics.Color.HSVToColor(hues))
        val text = title.trim().firstOrNull()?.uppercase() ?: "?"
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            this.color = android.graphics.Color.WHITE
            textSize = size * 0.5f
            textAlign = android.graphics.Paint.Align.CENTER
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
        val y = size / 2f - (paint.descent() + paint.ascent()) / 2
        c.drawText(text, size / 2f, y, paint)
        return java.io.ByteArrayOutputStream().also { bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    private fun decode(dataUrl: String): ByteArray? = runCatching {
        val comma = dataUrl.indexOf(',')
        val meta = dataUrl.substring(5, comma)
        val body = dataUrl.substring(comma + 1)
        val raw = if (meta.endsWith(";base64", true)) android.util.Base64.decode(body, android.util.Base64.DEFAULT)
            else java.net.URLDecoder.decode(body, "UTF-8").toByteArray()
        // A picture Android can draw (svg is not: it stays the letter icon).
        Icons.normalize(raw)
    }.getOrNull()
}
