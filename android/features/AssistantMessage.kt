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
private val inline = Regex("""\*\*([^*\n]+)\*\*|`([^`\n]+)`""")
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
            append(line.substring(cursor, match.range.first))
            val code = match.groups[2]?.value
            if (code != null) withStyle(SpanStyle(fontFamily = FontFamily.Monospace,
                background = Color(spec.bubble), fontSize = (spec.body - 2).sp)) { append(code) }
            else withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(match.groupValues[1]) }
            cursor = match.range.last + 1
        }
        append(line.substring(cursor))
        if (title != null) pop()
    }
}

@Composable
internal fun AssistantMessage(text: String, spec: ScreenSpec) {
    val ink = Color(spec.ink)
    val parts = remember(text) { text.split(Regex("(?m)^```"), limit = 33) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        parts.forEachIndexed { index, part ->
            if (index % 2 == 0) {
                val body = remember(part, spec) { prose(part.trim('\n', '\r'), spec) }
                if (body.isNotEmpty()) Text(body, color = ink, fontSize = spec.body.sp,
                    lineHeight = (spec.body + 9).sp, letterSpacing = (-.1).sp)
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
