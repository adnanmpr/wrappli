package net.wzmn.wrappli.webmanifest

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import net.wzmn.wrappli.webmanifest.AdFilters.Hide
import net.wzmn.wrappli.webmanifest.AdFilters.Line
import net.wzmn.wrappli.webmanifest.AdFilters.NetRule
import net.wzmn.wrappli.webmanifest.AdFilters.PageException

/**
 * The rules of [AdFilters] in one file with an index, which Wrappli makes once and every app maps:
 * its pages are in the phone's memory once for all the apps, and an app makes objects only of the
 * rules a request or a page really needs. Those are read by the same code as a list's text
 * ([AdFilters.line]), so both ways decide the same.
 *
 * The file: a header (magic, format, length, number of rules, and each section's count and place),
 * the sections (sorted 64-bit hashes of what a rule is found by, then where each one's text is), and
 * the texts (length, UTF-8).
 */
internal class MappedAdRules(private val file: ByteBuffer) : AdFilters.Rules {
    override val size: Int = file.getInt(12)

    private val addressRules = ConcurrentHashMap<String, List<NetRule>>()
    private val pages = ConcurrentHashMap<String, List<PageException>>()
    private val looseRules by lazy { looseOf(LOOSE) }
    private val looseExceptions by lazy { looseOf(LOOSE + 1) }

    override fun ofHost(host: String, exception: Boolean) = net(if (exception) HOST + 1 else HOST, host) { it.host == host }

    override fun ofToken(token: String, exception: Boolean) = net(if (exception) TOKEN + 1 else TOKEN, token) { it.token == token }

    override fun loose(exception: Boolean) = if (exception) looseExceptions else looseRules

    override fun pageExceptions(host: String): List<PageException> = pages[host] ?: find(PAGE, host)
        .mapNotNull { (it as? Line.Page)?.takeIf { p -> p.host == host }?.rule }.also { keep(pages, host, it) }

    override fun hides(host: String): List<Hide> = find(SITE_HIDE, host)
        .mapNotNull { (it as? Line.Cosmetic)?.takeIf { c -> host in c.on }?.let { c -> Hide(c.selector, c.notOn) } }

    override fun hideExceptions(host: String): Collection<String> = find(HIDE_EXCEPTION, host)
        .mapNotNull { (it as? Line.Cosmetic)?.takeIf { c -> host in (if (c.exception) c.on else c.notOn) }?.selector }

    override fun generic(): List<String> = all(GENERIC)

    override fun genericExceptions(): Collection<String> = all(GENERIC_EXCEPTION)

    private fun net(section: Int, key: String, same: (Line.Net) -> Boolean): List<NetRule> {
        val id = "$section $key"
        return addressRules[id] ?: find(section, key).mapNotNull { (it as? Line.Net)?.takeIf(same)?.rule }.also { keep(addressRules, id, it) }
    }

    private fun looseOf(section: Int) = all(section).mapNotNull { (AdFilters.line(it) as? Line.Net)?.rule }

    /** Remembers rules that were needed (they are likely to be again), not the many keys that have none. */
    private fun <T> keep(cache: ConcurrentHashMap<String, List<T>>, key: String, rules: List<T>) {
        if (rules.isEmpty()) return
        if (cache.size >= KEPT) cache.clear()
        cache[key] = rules
    }

    private fun count(section: Int) = file.getInt(HEADER + section * 8)
    private fun place(section: Int) = file.getInt(HEADER + section * 8 + 4)

    /** The lines filed under [key] (or another key with the same hash: the caller looks at what they say). */
    private fun find(section: Int, key: String): List<Line> {
        val n = count(section)
        val at = place(section)
        val h = DomainSet.hash(key, 0)
        var lo = 0
        var hi = n
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (file.getLong(at + mid * 8) < h) lo = mid + 1 else hi = mid
        }
        if (lo == n || file.getLong(at + lo * 8) != h) return emptyList()
        val out = ArrayList<Line>()
        while (lo < n && file.getLong(at + lo * 8) == h) { AdFilters.line(text(file.getInt(at + n * 8 + lo * 4)))?.let(out::add); lo++ }
        return out
    }

    private fun all(section: Int): List<String> {
        val n = count(section)
        val at = place(section) + n * 8
        return List(n) { text(file.getInt(at + it * 4)) }
    }

    private fun text(at: Int): String {
        val bytes = ByteArray(file.getInt(at))
        // A view of its own: requests come on several threads, and a position is shared.
        file.duplicate().apply { position(at + 4) }.get(bytes)
        return String(bytes, Charsets.UTF_8)
    }

    internal companion object {
        private const val MAGIC = 0x57524146 // "WRAF"

        /** To grow with any change of the file or of what [AdFilters.line] understands: it is then made again. */
        const val FORMAT = 1

        private const val HEADER = 16
        private const val HOST = 0 // and its exceptions, 1
        private const val TOKEN = 2 // 3
        private const val LOOSE = 4 // 5
        private const val PAGE = 6
        private const val SITE_HIDE = 7
        private const val HIDE_EXCEPTION = 8
        private const val GENERIC = 9
        private const val GENERIC_EXCEPTION = 10
        private const val SECTIONS = 11
        private const val KEPT = 400

        /** Rules from a file written by [write] (a mapped file, or bytes); null when it is not one, or not whole. */
        fun read(buffer: ByteBuffer): MappedAdRules? {
            val b = buffer.slice()
            val start = HEADER + SECTIONS * 8
            if (b.capacity() < start || b.getInt(0) != MAGIC || b.getInt(4) != FORMAT || b.getInt(8) != b.capacity()) return null
            for (s in 0 until SECTIONS) {
                val n = b.getInt(HEADER + s * 8)
                val at = b.getInt(HEADER + s * 8 + 4)
                if (n < 0 || at < start || at + n * 12L > b.capacity()) return null
            }
            return MappedAdRules(b)
        }

        /** Writes the rules of a list's [text]; @return how many. */
        fun write(text: String, out: OutputStream): Int {
            val sections = Array(SECTIONS) { Section() }
            val texts = ByteArrayOutputStream()
            val data = DataOutputStream(texts)
            fun put(s: String): Int = data.size().also { val b = s.toByteArray(Charsets.UTF_8); data.writeInt(b.size); data.write(b) }
            val generic = HashSet<String>()
            var size = 0
            for (raw in text.lineSequence()) {
                val l = AdFilters.line(raw) ?: continue
                size++
                // Written once, however many sites it is filed under.
                val at by lazy(LazyThreadSafetyMode.NONE) { put(raw.trim()) }
                when (l) {
                    is Line.Net -> {
                        val e = if (l.exception) 1 else 0
                        if (l.host != null) sections[HOST + e].add(l.host, at)
                        else if (l.token != null) sections[TOKEN + e].add(l.token, at)
                        else sections[LOOSE + e].add("", at)
                    }
                    is Line.Page -> sections[PAGE].add(l.host, at)
                    is Line.Cosmetic -> when {
                        l.exception && l.on.isEmpty() -> sections[GENERIC_EXCEPTION].add("", put(l.selector))
                        l.exception -> l.on.forEach { sections[HIDE_EXCEPTION].add(it, at) }
                        l.on.isEmpty() -> {
                            if (generic.add(l.selector)) sections[GENERIC].add("", put(l.selector))
                            l.notOn.forEach { sections[HIDE_EXCEPTION].add(it, at) }
                        }
                        else -> l.on.forEach { sections[SITE_HIDE].add(it, at) }
                    }
                }
            }
            val start = HEADER + SECTIONS * 8
            val textsAt = start + sections.sumOf { it.entries.size } * 12
            val d = DataOutputStream(out.buffered())
            d.writeInt(MAGIC)
            d.writeInt(FORMAT)
            d.writeInt(textsAt + texts.size())
            d.writeInt(size)
            var at = start
            for (s in sections) { d.writeInt(s.entries.size); d.writeInt(at); at += s.entries.size * 12 }
            for (s in sections) {
                // Stable: rules of one key stay in the list's order.
                val sorted = s.entries.sortedBy { it.first }
                sorted.forEach { d.writeLong(it.first) }
                sorted.forEach { d.writeInt(textsAt + it.second) }
            }
            texts.writeTo(d)
            d.flush()
            return size
        }

        private class Section {
            val entries = ArrayList<Pair<Long, Int>>()
            fun add(key: String, at: Int) { entries += DomainSet.hash(key, 0) to at }
        }
    }
}

/** Makes and opens the file of [MappedAdRules]. */
object AdRulesFile {
    /** Part of the file's name, so that one of another format is not taken. */
    const val FORMAT = MappedAdRules.FORMAT

    /** The rules of a file written by [write] (mapped, or bytes); null when it is not one, or not whole. */
    fun read(buffer: ByteBuffer): AdFilters? = MappedAdRules.read(buffer)?.let(::AdFilters)

    /** Writes the rules of a list's [text]; @return how many. */
    fun write(text: String, out: OutputStream): Int = MappedAdRules.write(text, out)
}
