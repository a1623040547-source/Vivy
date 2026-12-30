package app.vivy.android

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// Render common chat formatting locally. Never load remote images, markup or
// embedded links. Original message text stays intact in history and model input.
// Keep local references legible without opening arbitrary URIs or reading paths.
private val localPath = Regex("""(?:file://)?/(?:data|storage|sdcard|vivy|local|workspace|Users|home|mnt)/[^\s`<>，。；、！？）\])]+""")
private fun concise(raw: String) = localPath.replace(raw) {
    it.value.trimEnd('/').substringAfterLast('/').takeLast(64)
}
private val inline = Regex("""\[([^\]\n]{1,300})\]\((?:(?:file://)?/[^\n)]*|attachment:[a-fA-F0-9]{64})\)|\*\*([^*\n]+)\*\*|`([^`\n]+)`|(?<!!)\[([^\]\n]{1,300})\]\((https://[^\s()<>]{1,2048})\)""")
private val heading = Regex("""^(#{1,4})\s+(.+)$""")

private fun prose(value: String, spec: ScreenSpec): AnnotatedString = buildAnnotatedString {
    for ((i, raw) in value.lineSequence().withIndex()) {
        if (i > 0) append('\n')
        val title = heading.matchEntire(raw)
        val bullet = raw.startsWith("- ") || raw.startsWith("* ")
        val line = title?.groupValues?.get(2) ?: if (bullet) "•  " + raw.drop(2) else raw
        if (title != null) pushStyle(SpanStyle(fontWeight = FontWeight.SemiBold,
            fontSize = (spec.body + 5 - title.groupValues[1].length).sp))
        var cursor = 0
        for (match in inline.findAll(line)) {
            append(concise(line.substring(cursor, match.range.first)))
            val code = match.groups[3]?.value
            val url = match.groups[5]?.value
            if (url != null) {
                // Presentation only. Do not resolve remote resources or dispatch intents.
                val host = runCatching { java.net.URI(url) }.getOrNull()
                    ?.takeIf { it.rawUserInfo == null }?.host
                if (host == null) append(match.value)
                else {
                    val label = concise(match.groupValues[4].trim())
                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(label) }
                    if (!label.equals(host, ignoreCase = true)) append(" · "+host)
                }
            }
            else if (code != null) withStyle(SpanStyle(fontFamily = FontFamily.Monospace,
                fontSize = (spec.body - 1).sp)) { append(concise(code)) }
            else withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(concise((match.groups[1]?.value ?: match.groupValues[2]).trim('`'))) }
            cursor = match.range.last + 1
        }
        append(concise(line.substring(cursor)))
        if (title != null) pop()
    }
}

private val separator = Regex(":?-{3,}:?")
private val quote = Regex("^ {0,3}> ?(.*)$")

// Only consider pipes outside inline code. Keep the source untouched for copy/history.
private fun cells(source: String): List<String> {
    val line = source.trim()
    if ('|' !in line) return emptyList()
    val result = mutableListOf<String>()
    var code = false
    var start = if (line.startsWith('|')) 1 else 0
    for (i in start until line.length) {
        if (i > 0 && line[i - 1] == '\\') continue
        if (line[i] == '`') code = !code
        if (!code && line[i] == '|') {
            result.add(line.substring(start, i).trim().replace("\\|", "|"))
            start = i + 1
        }
    }
    if (start < line.length) result.add(line.substring(start).trim().replace("\\|", "|"))
    return result
}

private data class Block(val body: String, val quoted: Boolean = false,
                         val rows: List<List<String>> = emptyList())

private fun blocks(source: String): List<Block> = buildList {
    val lines = source.lines()
    var start = 0
    fun flush(i: Int) {
        val body = lines.subList(start, i).joinToString("\n").trim('\n')
        if (body.isNotEmpty()) add(Block(body))
    }
    var i = 0
    while (i < lines.size) {
        if (quote.matches(lines[i])) {
            flush(i)
            val body = mutableListOf<String>()
            while (i < lines.size) {
                val match = quote.matchEntire(lines[i]) ?: break
                body.add(match.groupValues[1])
                i++
            }
            add(Block(body.joinToString("\n"), true))
        } else {
            val head = cells(lines[i])
            val rule = if (head.size >= 2 && i + 1 < lines.size) cells(lines[i + 1]) else emptyList()
            if (rule.isEmpty() || rule.size != head.size || !rule.all(separator::matches)) {
                i++
                continue
            }
            flush(i)
            val rows = mutableListOf(head)
            i += 2
            while (i < lines.size && '|' in lines[i] && !quote.matches(lines[i])) {
                rows.add(cells(lines[i++]))
            }
            // Bound layout to actual input even for malformed, very wide tables.
            if (rows.size.toLong() * head.size > 4096) {
                add(Block(rows.joinToString("\n") { it.joinToString("  ") }))
            } else add(Block("", rows = rows))
        }
        start = i
    }
    flush(i)
}

@Composable
private fun MessageBlock(block: Block, spec: ScreenSpec) {
    val ink = Color(spec.ink)
    if (block.rows.isEmpty()) {
        val body = remember(block.body, spec) { prose(block.body, spec) }
        val style = if (!block.quoted) Modifier else Modifier.fillMaxWidth()
            .background(Color(spec.bubble), RoundedCornerShape(10.dp)).padding(12.dp)
        Text(body, style, color = ink, fontSize = spec.body.sp,
            lineHeight = (spec.body + 9).sp, letterSpacing = (-.1).sp)
        return
    }
    val count = block.rows.first().size
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = maxOf(maxWidth / count, 112.dp)
        // A short row label should not consume half the line beside a paragraph.
        val compactKey = count == 2 && block.rows.all { it.firstOrNull().orEmpty().length <= 16 }
            && block.rows.any { it.getOrNull(1).orEmpty().length > 60 }
        val keyWidth = maxOf(100.dp, maxWidth * .33f)
        Column(Modifier.horizontalScroll(rememberScrollState())) {
            block.rows.forEachIndexed { index, row ->
                Row(Modifier.background(if (index == 0) Color(spec.bubble) else Color.Transparent)) {
                    repeat(count) { col ->
                        Text(prose(row.getOrNull(col).orEmpty(), spec), Modifier.width(if (!compactKey) width else if (col==0) keyWidth else maxOf(150.dp,this@BoxWithConstraints.maxWidth-keyWidth)).padding(9.dp),
                            color = ink, fontSize = (spec.body - 1).sp, lineHeight = (spec.body + 6).sp,
                            fontWeight = if (index == 0) FontWeight.SemiBold else FontWeight.Normal)
                    }
                }
                Spacer(Modifier.width(width * count).height(1.dp).background(ink.copy(alpha = .12f)))
            }
        }
    }
}

@Composable
internal fun AssistantMessage(text: String, spec: ScreenSpec) {
    val ink = Color(spec.ink)
    val parts = remember(text) { text.split(Regex("(?m)^```"), limit = 33) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        parts.forEachIndexed { index, part ->
            if (index % 2 == 0) {
                remember(part) { blocks(part) }.forEach { MessageBlock(it, spec) }
            } else {
                val header = part.substringBefore('\n', "").trim()
                val language = header.takeIf { it.matches(Regex("[a-zA-Z0-9+#._-]{1,24}")) }
                val code = if (language == null && header.isNotEmpty()) part else part.substringAfter('\n')
                Column(Modifier.fillMaxWidth().background(Color(spec.bubble), RoundedCornerShape(16.dp))
                    .padding(horizontal = 15.dp, vertical = 13.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    language?.let { Text(it, color = ink.copy(alpha = .64f), fontSize = 13.sp, fontWeight = FontWeight.Medium) }
                    Text(code.trimEnd('\r', '\n'), Modifier.horizontalScroll(rememberScrollState()),
                        color = ink, fontSize = (spec.body - 3).sp, lineHeight = (spec.body + 5).sp,
                        fontFamily = FontFamily.Monospace)
                }
            }
        }
    }
}
