package app.vivy.android

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal fun Main.copyTraceId(label: String, id: String?, zh: Boolean) {
    if (id.isNullOrBlank()) {
        message(if (zh) "暂无可复制的 $label" else "$label unavailable")
        return
    }
    val clipboard = getSystemService(android.content.ClipboardManager::class.java)
    val copied = clipboard != null && runCatching {
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText(label, id))
    }.isSuccess
    if (!copied) message(if (zh) "复制失败" else "Couldn't copy $label")
    else if (android.os.Build.VERSION.SDK_INT < 33) message(if (zh) "已复制 $label" else "$label copied")
}

// Positive IDs are stable message sequence numbers. The editable input occupies slot zero.
internal class TextExtensions(val screen: ChatScreen, val zh: Boolean, private val scope: CoroutineScope) {
    private fun extensions(target: String) =
        if (screen.trial) emptyList() else screen.host.skills.text.actions(target)
    val selected = extensions("selection")
    val messages = extensions("message")
    val drafts = extensions("draft")

    class Result(val action: TextAction, val original: String, val range: TextRange?) {
        var job: Job? = null
        var output by mutableStateOf<String?>(null)
        var error by mutableStateOf<String?>(null)
        var revealed = false
    }

    private val active = mutableStateMapOf<Int, Result>()
    fun result(seq: Int) = active[seq]
    fun dismiss(seq: Int) { active.remove(seq)?.job?.cancel() }
    fun dispose() { lookup?.cancel(); active.values.forEach { it.job?.cancel() } }

    fun run(seq: Int, action: TextAction, source: String, input: String = source, range: TextRange? = null) {
        if (screen.trial || !screen.current() || input.isBlank()) return
        if (seq == 0 && screen.draft != source) return
        dismiss(seq)
        val entry = Result(action, source, range)
        active[seq] = entry
        entry.job = scope.launch {
            try {
                val value = screen.host.skills.text.perform(action, input)
                if (screen.current() && active[seq] === entry) {
                    if (value.isBlank()) entry.error = if (zh) "没有返回内容" else "No result"
                    else entry.output = value
                }
            } catch (stop: CancellationException) {
                if (active[seq] === entry) active.remove(seq)
                throw stop
            } catch (problem: Exception) {
                if (screen.current() && active[seq] === entry)
                    entry.error = problem.message ?: if (zh) "操作未完成" else "Couldn’t finish this action"
            }
        }
    }

    private var lookup: Job? = null
    fun copyTurnId(seq: Int) {
        if (screen.trial || !screen.current() || seq <= 0) return
        val host = screen.host
        val thread = host.thread
        lookup?.cancel()
        lookup = scope.launch {
            val id = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { TraceLinks.turnId(host, thread, seq) }.getOrNull()
            }
            if (screen.current() && host.thread == thread) host.copyTraceId("Turn ID", id, zh)
        }
    }

    fun replace(entry: Result) {
        if (active[0] !== entry || screen.draft != entry.original || !screen.current() || screen.trial) return
        val output = entry.output ?: return
        val next = entry.range?.let { entry.original.replaceRange(it.min, it.max, output) } ?: output
        if (next.length > 4000) {
            screen.host.message(if (zh) "替换后超过 4000 字，已保留草稿。" else "Over 4,000 characters. Draft kept.")
            return
        }
        dismiss(0)
        screen.draft = next
    }
}

@Composable
internal fun rememberTextExtensions(s: ChatScreen, zh: Boolean): TextExtensions {
    val scope = rememberCoroutineScope()
    val packages = if (s.trial) null else s.host.skills.library.shelf.snapshot()
    val extensions = remember(s, zh, packages) { TextExtensions(s, zh, scope) }
    DisposableEffect(extensions) { onDispose { extensions.dispose() } }
    if (extensions.result(0) != null) LaunchedEffect(s.draft) {
        if (extensions.result(0)?.original != s.draft) extensions.dismiss(0)
    }
    return extensions
}

@Composable
internal fun MessageTextActions(ext: TextExtensions, seq: Int, text: String, content: @Composable () -> Unit) {
    val canTrace = !ext.screen.trial && seq > 0
    if (!canTrace && ext.selected.isEmpty() && ext.messages.isEmpty()) {
        SelectionContainer { content() }
        return
    }
    val clipboard = LocalClipboard.current
    val sink = remember(clipboard) { SelectionSink(clipboard) }
    val focus = LocalFocusManager.current
    val turnLabel = if (ext.zh) "复制 Turn ID" else "Copy Turn ID"
    val trace = if (canTrace) listOf(SelectionAction(turnLabel) {
        focus.clearFocus()
        ext.copyTurnId(seq)
    }) else emptyList()
    val actions = trace + ext.selected.map { action ->
        SelectionAction(action.label) { copy ->
            val selection = sink.read(copy)
            focus.clearFocus()
            if (!selection.isNullOrBlank()) ext.run(seq, action, text, selection)
        }
    } + ext.messages.map { action ->
        val title = if (ext.zh) "${action.label}整条消息" else "${action.label} entire message"
        SelectionAction(title) {
            focus.clearFocus()
            ext.run(seq, action, text)
        }
    }
    Box(Modifier.semantics {
        customActions = trace.map { CustomAccessibilityAction(it.label) { ext.copyTurnId(seq); true } } +
            ext.messages.map { action ->
                CustomAccessibilityAction(action.label) { ext.run(seq, action, text); true }
            }
    }) {
        CompositionLocalProvider(LocalClipboard provides sink) {
            SelectionActions(actions) { SelectionContainer { content() } }
        }
    }
    TextExtensionResult(ext, seq, text)
}

@Composable
internal fun DraftSelectionActions(
    ext: TextExtensions, value: TextFieldValue, content: @Composable () -> Unit
) {
    val focus = LocalFocusManager.current
    val current by rememberUpdatedState(value)
    val actions = ext.selected.map { action ->
        SelectionAction(action.label) {
            val input = current
            val selection = input.selection
            if (!selection.collapsed) {
                focus.clearFocus()
                ext.run(0, action, input.text, input.text.substring(selection.min, selection.max), selection)
            }
        }
    }
    SelectionActions(actions, content)
}

@Composable
internal fun DraftTextActions(ext: TextExtensions, close: () -> Unit) {
    val s = ext.screen
    if (s.draft.isBlank() || ext.drafts.isEmpty()) return
    val ink = Color(s.spec.ink)
    for (action in ext.drafts) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp).clip(RoundedCornerShape(16.dp))
            .clickable(role = Role.Button) {
                close()
                ext.run(0, action, s.draft)
            }.padding(horizontal = 14.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Glyph("skills", ink, Modifier.size(21.dp))
            Text(action.label, Modifier.weight(1f), fontSize = 16.sp, color = ink)
            Text(if (ext.zh) "当前草稿" else "Draft", color = ink.copy(alpha = .58f), fontSize = 14.sp)
        }
    }
    Spacer(Modifier.height(12.dp))
}

@Composable
internal fun TextExtensionResult(ext: TextExtensions, seq: Int, original: String) {
    val entry = ext.result(seq)?.takeIf { it.original == original } ?: return
    val ink = Color(ext.screen.spec.ink)
    val muted = ink.copy(alpha = .62f)
    val result = entry.output
    val error = entry.error
    val anchor = remember(entry) { BringIntoViewRequester() }
    if (seq != 0) LaunchedEffect(entry) {
        if (!entry.revealed) {
            entry.revealed = true
            withFrameNanos { }
            anchor.bringIntoView()
        }
    }
    Column(Modifier.fillMaxWidth().bringIntoViewRequester(anchor)
        .background(ink.copy(alpha = .04f), RoundedCornerShape(16.dp))
        .padding(start = 14.dp, end = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(entry.action.label, Modifier.weight(1f), fontSize = 14.sp, color = muted,
                fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (result == null && error == null)
                CircularProgressIndicator(Modifier.size(16.dp), color = muted, strokeWidth = 2.dp)
            if (seq == 0 && result != null)
                TextButton({ ext.replace(entry) }) {
                    Text(if (ext.zh) "替换" else "Replace", color = ink, fontWeight = FontWeight.Medium)
                }
            IconButton({ ext.dismiss(seq) }, Modifier.size(42.dp).semantics {
                contentDescription = if (ext.zh) "关闭" else "Close"
            }) { Glyph("close", muted, Modifier.size(18.dp)) }
        }
        if (result != null || error != null) SelectionContainer {
            Text(error ?: result.orEmpty(), Modifier.padding(end = 10.dp, bottom = 12.dp)
                .heightIn(max = if (seq == 0) 112.dp else 280.dp)
                .verticalScroll(rememberScrollState()).semantics { liveRegion = LiveRegionMode.Polite },
                fontSize = 16.sp, lineHeight = 23.sp, color = if (error == null) ink else MaterialTheme.colorScheme.error)
        }
    }
}
