package app.vivy.android

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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

/** Cards are native metadata linked to durable turn numbers, never parsed from model output. */
@Composable
internal fun revisionFor(screen: ChatScreen, seq: Int, text: String): JSONObject? {
    if (screen.trial || !screen.current()) return null
    val host = screen.host
    val thread = host.thread
    val dispatcher = remember(screen) { host.workspace.asCoroutineDispatcher() }
    return key(screen, thread, seq, text, host.previews.revision) {
        produceState<JSONObject?>(null, thread) {
            val card = withContext(dispatcher) { host.workspaces.linkedCard(thread, seq, text) }
            if (card != null && host.thread == thread && screen.current())
                value = host.workspaces.describe(card)
        }.value
    }
}

private fun stateLabel(status: String, zh: Boolean) = when (status) {
    "Ready" -> if (zh) "待审核" else "Ready for review"
    "Applied" -> if (zh) "已应用" else "Applied"
    "Archived" -> if (zh) "历史修订" else "Earlier revision"
    "Conflict" -> if (zh) "存在冲突" else "Changes conflict"
    "Expired" -> if (zh) "预览已过期" else "Preview expired"
    "Failed" -> if (zh) "检查未通过" else "Checks failed"
    "Merged" -> if (zh) "已合并" else "Merged"
    "Discarded" -> if (zh) "已放弃" else "Discarded"
    else -> if (zh) "待验证" else "Checks pending"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PreviewCard(screen: ChatScreen, card: JSONObject, zh: Boolean) {
    val host = screen.host
    val focus = LocalFocusManager.current
    val ink = Color(screen.spec.ink)
    val border = ink.copy(alpha = .13f)
    val state = card.optString("status")
    val open = card.optBoolean("preview", true) && state != "Expired" && state != "Discarded"
    val edit = card.optBoolean("continue")
    val apply = card.optBoolean("apply")
    val canChange = !screen.working
    val label = if (zh) "预览" else "Preview"
    fun act(action: String) {
        if (!screen.current() || (action != "open" && screen.working)) return
        focus.clearFocus()
        host.previewAction(card.getString("id"), action)
    }
    val shape = RoundedCornerShape(20.dp)
    val base = Modifier.fillMaxWidth().clip(shape).border(1.dp, border, shape)
    val surface = if (open) base.clickable(
        onClickLabel = label, role = Role.Button) { act("open") } else base
    Column(surface.padding(start = 15.dp, end = 12.dp, top = 9.dp, bottom = 12.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(33.dp).background(ink.copy(alpha = .055f), RoundedCornerShape(10.dp)),
                contentAlignment = Alignment.Center) { Glyph("layers", ink, Modifier.size(20.dp)) }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(card.optString("title").ifBlank { if (zh) "应用改动" else "App changes" },
                    fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold,
                    color = ink, maxLines = 3, overflow = TextOverflow.Ellipsis)
                Text(stateLabel(state, zh), fontSize = 13.sp, lineHeight = 19.sp,
                    color = when (state) {
                        "Ready", "Applied", "Merged" -> Color(0xff10765a)
                        "Conflict", "Failed" -> Color(0xff9d4817)
                        else -> ink.copy(alpha = .64f)
                    })
            }
            if (apply || edit) IconButton(onClick = { act("discard") }, enabled = canChange,
                modifier = Modifier.semantics { contentDescription = if (zh) "放弃" else "Discard" }
            ) { Glyph("delete", ink.copy(alpha = .55f), Modifier.size(18.dp)) }
        }
        val detail = card.optString("detail")
        if (detail.isNotBlank()) {
            Text(detail, Modifier.padding(top = 6.dp, bottom = 2.dp), color = ink.copy(alpha = .72f),
                fontSize = 14.sp, lineHeight = 20.sp, maxLines = 4, overflow = TextOverflow.Ellipsis)
        }
        if (open || edit || apply) {
            FlowRow(Modifier.fillMaxWidth().padding(top = 7.dp),
                horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                @Composable
                fun action(label: String, key: String, primary: Boolean = false) {
                    val interactive = key == "open" || canChange
                    val fill = if (primary) Color(screen.spec.accent) else ink.copy(alpha = .055f)
                    Box(Modifier.heightIn(min = 48.dp).clip(CircleShape)
                        .clickable(role = Role.Button, enabled = interactive) { act(key) },
                        contentAlignment = Alignment.Center) {
                        Text(label, Modifier.background(fill, CircleShape)
                            .padding(horizontal = 14.dp, vertical = 9.dp),
                            fontSize = 14.sp, fontWeight = FontWeight.Medium, lineHeight = 19.sp,
                            color = (if (primary) MaterialTheme.colorScheme.surface else ink).copy(alpha = if (interactive) 1f else .5f))
                    }
                }
                if (open) action(label, "open", true)
                if (edit) action(if (zh) "继续修改" else "Continue editing", "continue")
                if (apply) action(if (zh) "应用" else "Apply", "apply", !open)
            }
        }
    }
}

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
