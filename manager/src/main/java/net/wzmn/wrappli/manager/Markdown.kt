package net.wzmn.wrappli.manager

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp

/**
 * The basics of Markdown, as release notes on GitHub are written: headings (#), list items (- or *),
 * **bold**, *italic*, `code`, and [links](…) shown as their text. Anything else stays as written.
 */
@Composable
fun MarkdownText(text: String, modifier: Modifier = Modifier) {
    val body = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Content)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (raw in text.lines()) {
            val line = raw.trimEnd()
            if (line.isBlank()) continue
            val heading = Regex("^(#{1,6})\\s+(.*)$").find(line)
            val item = Regex("^(\\s*)[-*+]\\s+(.*)$").find(line)
            when {
                heading != null -> Text(
                    inline(heading.groupValues[2]), Modifier.fillMaxWidth().padding(top = 6.dp),
                    style = (if (heading.groupValues[1].length <= 2) MaterialTheme.typography.titleMedium else MaterialTheme.typography.titleSmall)
                        .copy(fontWeight = FontWeight.Bold, textDirection = TextDirection.Content),
                )
                item != null -> Row(Modifier.fillMaxWidth().padding(start = (8 + 12 * (item.groupValues[1].length / 2)).dp)) {
                    Text("•", style = body, modifier = Modifier.padding(end = 8.dp))
                    Text(inline(item.groupValues[2]), Modifier.weight(1f), style = body)
                }
                else -> Text(inline(line), Modifier.fillMaxWidth(), style = body)
            }
        }
    }
}

private val INLINE = Regex("\\*\\*(.+?)\\*\\*|__(.+?)__|`([^`]+)`|\\[([^\\]]+)]\\(([^)]+)\\)|(?<![\\w*])\\*([^*\\s][^*]*?)\\*(?![\\w*])")

internal fun inline(s: String): AnnotatedString = buildAnnotatedString {
    var at = 0
    for (m in INLINE.findAll(s)) {
        append(s.substring(at, m.range.first))
        val g = m.groupValues
        when {
            g[1].isNotEmpty() || g[2].isNotEmpty() -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(inline(g[1].ifEmpty { g[2] })) }
            g[3].isNotEmpty() -> withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { append(g[3]) }
            g[4].isNotEmpty() -> append(inline(g[4]))
            else -> withStyle(SpanStyle(fontStyle = androidx.compose.ui.text.font.FontStyle.Italic)) { append(g[6]) }
        }
        at = m.range.last + 1
    }
    append(s.substring(at))
}
