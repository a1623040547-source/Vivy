package app.vivy.android

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject

@Composable
internal fun EditingStrip(screen: ChatScreen, zh: Boolean) {
    if (screen.trial || !screen.current()) return
    val host = screen.host
    val thread = host.thread
    val dispatcher = remember(screen) { host.workspace.asCoroutineDispatcher() }
    val editing = key(screen, thread, host.previews.revision) {
        produceState<JSONObject?>(null, thread) {
            val card = withContext(dispatcher) { host.editingCard() }
            if (host.thread == thread && screen.current()) value = card
        }.value
    } ?: return
    val ink = Color(screen.spec.ink)
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 3.dp)
        .background(ink.copy(alpha = .05f), RoundedCornerShape(16.dp))
        .padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Glyph("layers", ink, Modifier.size(18.dp))
        Text((if (zh) "已选草稿 · " else "Selected draft · ") + editing.optString("title"),
            Modifier.weight(1f).padding(horizontal = 8.dp), maxLines = 1,
            overflow = TextOverflow.Ellipsis, fontSize = 14.sp, color = ink)
        IconButton(onClick = { if (screen.current() && !screen.working) host.stopEditing() },
            enabled = !screen.working,
            modifier = Modifier.semantics {
                contentDescription = if (zh) "取消关联" else "Stop editing"
            }
        ) { Glyph("close", ink, Modifier.size(18.dp)) }
    }
}
