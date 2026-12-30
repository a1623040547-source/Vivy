package app.vivy.android

import android.animation.ValueAnimator
import android.icu.text.BreakIterator
import android.os.SystemClock
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import java.util.Locale

// One clock per visible message. The wire and the saved message always keep full text.
internal class ReplyClock {
    private val breaks = BreakIterator.getCharacterInstance(Locale.ROOT)
    private var source = ""
    var end = 0
        private set
    private var due = 0L
    private var finishedAt: Long? = null

    fun advance(text:String, running:Boolean, now:Long):Long {
        if (source != text) {
            if (!text.regionMatches(0, source, 0, end)) end = 0
            source = text
            breaks.setText(text)
        }
        if (!running && finishedAt == null) finishedAt = now
        val left = ((finishedAt ?: now) + 520 - now).coerceAtLeast(0)
        if (left == 0L) end = text.length
        if (end >= text.length) return 0
        if (due > now) return minOf(due-now, left)
        val backlog = text.length-end
        val ascii = text[end].let { it.code < 128 && it.isLetterOrDigit() }
        val target = maxOf(if (ascii) 3 else 1, (backlog+34)/35,
            if (running) 1 else (backlog*30/left).toInt())
        val start = end
        var pause = 0L
        while (end < text.length && end-start < target) {
            val next = breaks.following(end)
            if (next <= end) break
            // A trailing partial surrogate or joiner is not a renderable character.
            if (running && next == text.length && (text.last().isHighSurrogate() || text.last() == '\u200d')) break
            pause = when(text[end]) {
                '。','？','！','!','?','\n','.' -> 85L
                '，','、',',','；',';',':','：' -> 42L
                else -> 0L
            }
            end = next
            if (pause > 0 && backlog < 60) break
        }
        if (start == end) return 0
        due = now + (if (ascii) 42 else 31) + (if (backlog < 60) pause else 0)
        return if (end == text.length) 0 else minOf(due-now,left)
    }
}

// Keep this call mounted from pending through final. History and reduced motion skip playback.
@Composable
internal fun RoomPort.PacedReply(text:String, id:String, running:Boolean, placeholder:@Composable ()->Unit = {}) {
    var instant by remember(id) { mutableStateOf(!running || text.isNotBlank() || !ValueAnimator.areAnimatorsEnabled()) }
    var visible by remember(id) { mutableStateOf("") }
    if (!instant) {
        val latest by rememberUpdatedState(text)
        val active by rememberUpdatedState(running)
        LaunchedEffect(id) {
            val clock = ReplyClock()
            while (true) {
                val value = latest
                val live = active
                val wait = clock.advance(value,live,SystemClock.uptimeMillis())
                visible = value.take(clock.end)
                if (wait > 0) delay(wait)
                else if (!live) { instant = true; break }
                else snapshotFlow { latest != value || !active }.first { it }
            }
        }
    }
    val shown = if (instant || !text.startsWith(visible)) text else visible
    Box(if (!instant && shown.length < text.length) Modifier.clickable { instant = true } else Modifier) {
        if (shown.isEmpty() && running && text.isBlank()) placeholder() else AssistantReply(shown)
    }
}

// Keep the cancellation target on the original send if another reply owns the dots.
@Composable
internal fun RoomPort.SentTurn(room:String?, uid:String, job:String, silent:Boolean,
                               label:String, content:@Composable ColumnScope.()->Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement=Arrangement.End,
        verticalAlignment=Alignment.CenterVertically) {
        Box(Modifier.width(48.dp)) {
            if(silent && room!=null && job.isNotBlank()) {
                var sent by remember(room,uid,job){mutableStateOf(false)}
                IconButton(onClick={sent=stopAgent(room,uid,job)}, enabled=!sent,
                    modifier=Modifier.size(48.dp).semantics{contentDescription=label}) {
                    Glyph("close", MaterialTheme.colorScheme.onSurfaceVariant, Modifier.size(16.dp))
                }
            }
        }
        Column(Modifier.weight(1f,fill=false),horizontalAlignment=Alignment.End,content=content)
    }
}
