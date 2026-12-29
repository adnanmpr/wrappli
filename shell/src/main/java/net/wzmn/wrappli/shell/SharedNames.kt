package net.wzmn.wrappli.shell

/** Names declared at the top of one script and used by another, for scripts that each run inside a block of their own. */
object SharedNames {
    private val DECLARING = setOf("const", "let", "class", "function")
    private val RESERVED = ("await break case catch class const continue debugger default delete do else enum export extends false finally for function if implements import in " +
        "instanceof interface let new null package private protected public return static super switch this throw true try typeof var void while with yield arguments eval async of").split(' ').toSet()

    /** For each of [codes], the names it may declare that one of the others mentions. */
    fun of(codes: List<String>): List<Set<String>> {
        if (codes.count { it.isNotEmpty() } < 2) return codes.map { emptySet() }
        val used = codes.map { HashSet<String>() }
        val declared = codes.map { LinkedHashSet<String>() }
        codes.forEachIndexed { i, c -> words(c) { word, maybe -> used[i] += word; if (maybe && word !in RESERVED) declared[i] += word } }
        return declared.mapIndexed { i, d -> d.filterTo(LinkedHashSet()) { n -> used.withIndex().any { (j, u) -> j != i && n in u } } }
    }

    private fun part(ch: Char) = ch in 'a'..'z' || ch in 'A'..'Z' || ch == '_' || ch == '$' || ch in '0'..'9'

    /**
     * Every word of [code], and whether it stands where a declaration can put a name: after `const`, `let`, `class` or
     * `function`, or anywhere in a list. Loose: the script itself tells which are really its own ([export]). By hand and
     * in one pass: Kotlin's Regex.findAll copies the whole text for each word on Android, minutes for a big script.
     */
    private fun words(code: String, found: (String, Boolean) -> Unit) {
        var before = ' '
        var last = ""
        var i = 0
        while (i < code.length) {
            val ch = code[i]
            if (!part(ch)) { if (!ch.isWhitespace()) { if (ch != '*') last = ""; before = ch }; i++; continue }
            val from = i
            while (i < code.length && part(code[i])) i++
            if (ch in '0'..'9') { last = ""; before = '0'; continue }
            val word = code.substring(from, i)
            found(word, last in DECLARING || before == ',' || before == '{' || before == '[')
            last = word; before = 'a'
        }
    }

    /**
     * Put at the start of a block that may declare [names]: those it does declare can then be used outside it, always at
     * their present value. Asking for the type of a `const`, `let` or `class` before its line throws, and of a name
     * that is not the block's own never does; a function is there from the start.
     */
    fun export(names: Set<String>): String = names.joinToString("") { n ->
        "try { var __wxOwn = false; try { __wxOwn = typeof $n === 'function' && globalThis.$n !== $n; } catch (e) { __wxOwn = true; } " +
            "if (__wxOwn) Object.defineProperty(globalThis, '$n', {configurable: true, get: function(){ return $n; }, set: function(v){ $n = v; }}); } catch (e) {}\n"
    }
}
