package net.wzmn.wrappli.manager

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.util.Log
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import net.wzmn.wrappli.webmanifest.Json
import net.wzmn.wrappli.webmanifest.LinkDomains
import java.io.File
import java.io.IOException

/**
 * Icons by name from public collections: Dashboard Icons (Apache-2.0) and selfh.st/icons (CC BY 4.0), in color, Simple Icons
 * (CC0) and Material Design Icons (Apache-2.0), one color; all through jsDelivr. Only when the user asks. The lists of names are downloaded and
 * searched on the phone, so what is typed goes nowhere; the pictures shown are then fetched one by one.
 */
object IconSearch {
    /**
     * [title]: the name shown; [url]: its picture; [color]: the brand's color, for a one-color drawing, else null;
     * [filled]: the drawing in white (or black) on the whole icon in that color, instead of in the color on nothing.
     */
    data class Found(val source: String, val title: String, val url: String, val color: Int?, val filled: Boolean = false)

    private const val DASHBOARD = "https://cdn.jsdelivr.net/gh/homarr-labs/dashboard-icons"
    private const val SIMPLE = "https://cdn.jsdelivr.net/npm/simple-icons"
    private const val SELFHST = "https://cdn.jsdelivr.net/gh/selfhst/icons"
    private const val MATERIAL = "https://cdn.jsdelivr.net/npm/@mdi/svg@7"

    /** For a symbol that is no brand's. */
    private const val PLAIN_COLOR = 0xff455a64.toInt()
    private const val MAX_LIST = 6 * 1024 * 1024
    private const val FILLED_SIZE = 0.56f
    private const val KEEP_MS = 7 * 24 * 3600_000L
    private const val EACH = 12

    private class Entry(val found: Found, val key: String)

    @Volatile private var lists: Pair<Long, List<List<Entry>>>? = null
    private val pictures = Semaphore(4)

    /** Letters and digits only: "YouTube Music" and "youtube-music" are one name. */
    internal fun key(s: String): String = s.lowercase().filter { it.isLetterOrDigit() }

    /** How well a name answers [q] (both as [key]): 0 the same, then what starts with it, then what holds it; null: not at all. */
    internal fun rank(name: String, q: String): Int? = when {
        q.isEmpty() -> null
        name == q -> 0
        name.startsWith(q) -> 100 + name.length - q.length
        q.length >= 3 && q in name -> 1000 + name.length - q.length
        else -> null
    }

    internal fun dashboard(json: String): List<Found> =
        (Json.parseObject(json)["png"] as? List<*>).orEmpty().filterIsInstance<String>().filter { it.endsWith(".png") }
            .map { Found("Dashboard Icons", it.removeSuffix(".png"), "$DASHBOARD/png/$it", null) }

    internal fun simple(json: String): List<Found> {
        val v = Json.parse(json)
        return ((v as? List<*>) ?: ((v as? Map<*, *>)?.get("icons") as? List<*>)).orEmpty().mapNotNull { i ->
            val o = i as? Map<*, *> ?: return@mapNotNull null
            val slug = (o["slug"] as? String)?.takeIf(::plainName) ?: return@mapNotNull null
            val color = (o["hex"] as? String)?.toIntOrNull(16) ?: 0
            Found("Simple Icons", o["title"] as? String ?: slug, "$SIMPLE/icons/$slug.svg", 0xff000000.toInt() or color)
        }
    }

    internal fun selfhst(json: String): List<Found> = (Json.parse(json) as? List<*>).orEmpty().mapNotNull { i ->
        val o = i as? Map<*, *> ?: return@mapNotNull null
        val name = (o["Reference"] as? String)?.takeIf { plainName(it) && o["PNG"] == "Yes" } ?: return@mapNotNull null
        Found("selfh.st/icons", o["Name"] as? String ?: name, "$SELFHST/png/$name.png", null)
    }

    internal fun material(json: String): List<Found> = (Json.parse(json) as? List<*>).orEmpty().mapNotNull { i ->
        val name = ((i as? Map<*, *>)?.get("name") as? String)?.takeIf(::plainName) ?: return@mapNotNull null
        Found("Material Design Icons", name, "$MATERIAL/svg/$name.svg", PLAIN_COLOR, filled = true)
    }

    private fun plainName(s: String) = s.isNotEmpty() && s.all { it.isLetterOrDigit() || it == '_' || it == '-' }

    /** A brand's drawing is offered both ways; a Material one takes the brand's color where Simple Icons knows it. */
    internal fun variants(found: List<Found>, brands: Map<String, Int>): List<Found> = found.flatMap { f ->
        when {
            f.color == null -> listOf(f)
            f.filled -> listOf(f.copy(color = brands[key(f.title)] ?: f.color))
            else -> listOf(f.copy(filled = true), f)
        }
    }

    /**
     * The pictures for the first of [names] that has any, with that name; the closest first, colored ones before drawings.
     * @throws IOException when none of the lists could be had.
     */
    suspend fun search(ctx: Context, names: List<String>): Pair<String, List<Found>>? = withContext(Dispatchers.IO) {
        val all = entries(ctx)
        for (name in names) {
            val q = key(name)
            val hits = all.flatMap { l -> l.mapNotNull { e -> rank(e.key, q)?.let { it to e.found } }.sortedBy { it.first }.take(EACH).map { it.second } }
            if (hits.isNotEmpty()) {
                val brands = all.flatten().filter { it.found.color != null && !it.found.filled }.associate { it.key to it.found.color!! }
                return@withContext name to variants(hits, brands)
            }
        }
        null
    }

    private suspend fun entries(ctx: Context): List<List<Entry>> {
        lists?.takeIf { System.currentTimeMillis() - it.first < KEEP_MS }?.let { return it.second }
        val read = coroutineScope {
            val a = async { list(ctx, "dashboard", "$DASHBOARD/tree.json", ::dashboard) }
            val b = async { list(ctx, "simple", "$SIMPLE/data/simple-icons.json", ::simple) }
            val c = async { list(ctx, "selfhst", "$SELFHST/index.json", ::selfhst) }
            val d = async { list(ctx, "material", "$MATERIAL/meta.json", ::material) }
            listOf(a.await(), c.await(), b.await(), d.await())
        }
        if (read.all { it == null }) throw IOException("icon lists not read")
        val l = read.map { r -> r.orEmpty().map { Entry(it, key(it.title)) } }
        // One of them missing: used now, asked for again next time.
        if (read.none { it == null }) lists = System.currentTimeMillis() to l
        return l
    }

    /** A list of names, kept a week in the cache; an older copy is better than none. */
    private suspend fun list(ctx: Context, name: String, url: String, parse: (String) -> List<Found>): List<Found>? {
        val f = File(ctx.cacheDir, "icon-list-$name.json")
        fun kept() = runCatching { parse(f.readText()).ifEmpty { null } }.getOrNull()
        if (f.exists() && System.currentTimeMillis() - f.lastModified() < KEEP_MS) kept()?.let { return it }
        val fresh = SiteFetcher.file(ctx, url, MAX_LIST)?.decodeToString()
        val read = fresh?.let { t -> runCatching { parse(t).ifEmpty { null } }.onFailure { Log.w("Wrappli", "icon list $name: $it") }.getOrNull() }
        if (read != null) { runCatching { f.writeText(fresh) }; return read }
        return kept()
    }

    /** The picture itself, as an app's icon; null when it cannot be had. */
    suspend fun picture(ctx: Context, f: Found): ByteArray? = pictures.withPermit {
        withContext(Dispatchers.IO) {
            val bytes = SiteFetcher.file(ctx, f.url, 2 * 1024 * 1024) ?: return@withContext null
            runCatching { if (f.color != null) draw(bytes.decodeToString(), f.color, f.filled) else Icons.normalize(bytes) }
                .onFailure { Log.w("Wrappli", "icon ${f.url}: $it") }.getOrNull()
        }
    }

    /** A drawing of one path on a 24 by 24 square (the rule of both one-color collections), in [color] or on it. */
    private fun draw(svg: String, color: Int, filled: Boolean): ByteArray? {
        val data = Regex("""<path[^>]*\sd="([^"]+)"""").find(svg)?.groupValues?.get(1) ?: return null
        val path = PathParser().parsePathString(plainPath(data)).toPath().asAndroidPath()
        val side = 512
        val b = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.scale(side / 24f, side / 24f)
        if (filled) { c.drawColor(color); c.scale(FILLED_SIZE, FILLED_SIZE, 12f, 12f) }
        val ink = if (!filled) color else if (android.graphics.Color.luminance(color) > 0.6f) android.graphics.Color.BLACK else android.graphics.Color.WHITE
        c.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = ink })
        return java.io.ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    private val PATH_ARGS = mapOf('M' to 2, 'L' to 2, 'H' to 1, 'V' to 1, 'C' to 6, 'S' to 4, 'Q' to 4, 'T' to 2, 'A' to 7, 'Z' to 0)
    private val PATH_NUMBER = Regex("""[-+]?(?:\d+\.?\d*|\.\d+)(?:[eE][-+]?\d+)?""")

    /**
     * An SVG path written out in full, for a parser that gets two short forms wrong: a move relative to a shape just closed
     * (it starts from that shape's beginning, not its last point), and an arc's two flags written with no space after them.
     */
    internal fun plainPath(d: String): String {
        val out = StringBuilder()
        var i = 0
        var cmd = ' '
        var x = 0.0; var y = 0.0
        var startX = 0.0; var startY = 0.0
        var closed = false
        fun skip() { while (i < d.length && (d[i].isWhitespace() || d[i] == ',')) i++ }
        while (true) {
            skip()
            if (i >= d.length) break
            if (d[i].isLetter()) cmd = d[i++]
            else if (cmd == 'm') cmd = 'l' else if (cmd == 'M') cmd = 'L'
            val up = cmd.uppercaseChar()
            val count = PATH_ARGS[up] ?: break
            if (up == 'Z') { out.append("Z "); x = startX; y = startY; closed = true; cmd = ' '; continue }
            val a = ArrayList<String>(count)
            while (a.size < count) {
                skip()
                if (up == 'A' && (a.size == 3 || a.size == 4)) { a += (d.getOrNull(i) ?: return out.toString()).toString(); i++; continue }
                val n = PATH_NUMBER.matchAt(d, i) ?: return out.toString()
                a += n.value
                i = n.range.last + 1
            }
            val rel = cmd.isLowerCase()
            val fromX = if (rel) x else 0.0
            val fromY = if (rel) y else 0.0
            if (up == 'M') {
                x = fromX + a[0].toDouble(); y = fromY + a[1].toDouble()
                startX = x; startY = y
                out.append("M $x $y ")
            } else {
                if (closed) out.append("M $x $y ")
                out.append(cmd).append(' ').append(a.joinToString(" ")).append(' ')
                if (up != 'V') x = fromX + a[if (up == 'H') 0 else count - 2].toDouble()
                if (up != 'H') y = fromY + a[count - 1].toDouble()
            }
            closed = false
        }
        return out.toString()
    }

    /** What to look for before the user types: the app's name, then its site's ("open.spotify.com" → spotify). */
    internal fun firstNames(label: String, url: String): List<String> {
        val host = runCatching { java.net.URI(url).host }.getOrNull()?.takeUnless { h -> h.endsWith(".invalid") || h.all { it.isDigit() || it == '.' || it == ':' } }
        val site = host?.let { LinkDomains.registrable(it).substringBefore('.') }
        return listOfNotNull(label.trim(), site).filter { key(it).isNotEmpty() }.distinctBy(::key)
    }
}

/**
 * "Search for more icons" on the icon screen: a button, then a field with the app's name and the icons found for it.
 * [current] is the icon in use, marked among them.
 */
@Composable
internal fun IconSearchPart(label: String, url: String, current: ByteArray?, badge: ((net.wzmn.wrappli.apkengine.LauncherIcon) -> Bitmap?)?, onPick: (ByteArray) -> Unit) {
    val ctx = LocalContext.current
    val focus = LocalFocusManager.current
    val first = remember { IconSearch.firstNames(label, url) }
    var open by rememberSaveable { mutableStateOf(false) }
    var text by rememberSaveable { mutableStateOf(first.firstOrNull().orEmpty()) }
    // The first search tries the app's name and its site's; after that, only what is in the field.
    var typed by rememberSaveable { mutableStateOf(false) }
    var asked by rememberSaveable { mutableIntStateOf(0) }
    var looking by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var found by remember { mutableStateOf<List<IconSearch.Found>?>(null) }
    if (!open) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            OutlinedButton(onClick = { open = true; if (text.isNotBlank()) asked++ }) { Text(stringResource(R.string.iconsearch_button)) }
        }
        return
    }
    LaunchedEffect(asked) {
        if (asked == 0) return@LaunchedEffect
        looking = true; failed = false; found = null
        try {
            val r = IconSearch.search(ctx, if (typed) listOf(text) else first)
            if (r != null) text = r.first
            found = r?.second.orEmpty()
        } catch (e: IOException) {
            failed = true
        }
        looking = false
    }
    val go = { if (text.isNotBlank()) { focus.clearFocus(); asked++ } }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionLabel(stringResource(R.string.iconsearch_button))
        OutlinedTextField(
            value = text, onValueChange = { text = it; typed = true }, singleLine = true,
            label = { Text(stringResource(R.string.iconsearch_label)) },
            trailingIcon = {
                if (looking) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                else IconButton(onClick = go) { Icon(UiIcons.Search, contentDescription = stringResource(R.string.iconsearch_button)) }
            },
            keyboardOptions = remoteKeyboard(KeyboardOptions(imeAction = ImeAction.Search)),
            keyboardActions = KeyboardActions(onSearch = { go() }),
            modifier = Modifier.fillMaxWidth().remoteLeavesField(),
        )
        val list = found
        if (failed) Text(stringResource(R.string.iconsearch_failed), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
        else if (list != null && list.isEmpty()) Text(stringResource(R.string.iconsearch_none), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (!list.isNullOrEmpty()) for ((source, part) in list.groupBy { it.source }) {
            Text(source, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (f in part) key(f.url, f.filled) { FoundIcon(f, current, badge, onPick) }
            }
        }
    }
}

/** One icon found: a spinner until its picture is here; one that cannot be read is left out. */
@Composable
private fun FoundIcon(f: IconSearch.Found, current: ByteArray?, badge: ((net.wzmn.wrappli.apkengine.LauncherIcon) -> Bitmap?)?, onPick: (ByteArray) -> Unit) {
    val ctx = LocalContext.current
    var png by remember { mutableStateOf<ByteArray?>(null) }
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    var gone by remember { mutableStateOf(false) }
    var layers by remember { mutableStateOf<net.wzmn.wrappli.apkengine.LauncherIcon?>(null) }
    val small by produceState<Bitmap?>(null, layers, badge != null) { value = layers?.let { l -> badge?.let { withContext(Dispatchers.Default) { it(l) } } } }
    LaunchedEffect(Unit) {
        val p = IconSearch.picture(ctx, f)
        layers = p?.let { withContext(Dispatchers.Default) { runCatching { Icons.launcherIcon(it, false, null, IconShape.FULL, userBackground = false) }.getOrNull() } }
        preview = layers?.let { withContext(Dispatchers.Default) { Icons.preview(it, 144) } }
        png = p
        gone = p == null || preview == null
    }
    if (gone) return
    val on = current != null && png?.contentEquals(current) == true
    Column(
        Modifier.clip(RoundedCornerShape(12.dp)).clickable(enabled = png != null) { png?.let(onPick) }
            .then(if (on) Modifier.background(MaterialTheme.colorScheme.secondaryContainer) else Modifier).padding(6.dp).width(72.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (png == null) Box(Modifier.size(56.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) }
        else OfferedIcon(preview, small)
        Text(f.title, modifier = Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}
