package app.vivy.android

import android.os.SystemClock
import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject

private fun JSONObject.label(zh: Boolean, active: Boolean, streaming: Boolean = false): String {
    fun t(en: String, cn: String) = if (zh) cn else en
    return when (optString("kind")) {
        "end" -> t("Stopped", "已停止")
        "note" -> optString("note")
        "model" -> when {
            !active -> t("Model request", "请求模型")
            streaming -> t("Responding", "正在回复")
            else -> t("Waiting for model", "等待模型回复")
        }
        "prepare" -> t("Preparing context", "整理上下文")
        "resume" -> t("Resuming work", "从中断处继续")
        "retry" -> {
            val seconds=(optLong("delayMs")+999)/1000
            t("Retrying after $seconds s", "${seconds} 秒后重试")
        }
        "compress" -> t("Condensing context", "精简上下文")
        "inspect" -> t("Inspecting project", "检查项目结构")
        "edit" -> t("Updating draft", "更新草稿")
        "test" -> t("Running checks", "运行验证")
        "repair" -> t("Investigating a problem", "定位问题")
        "observe" -> t("Checking coverage", "检查验证范围")
        "query" -> t("Reading remote data", "读取远端数据")
        "request" -> t("Sending remote request", "提交远端请求")
        "repositories" -> t("Finding writable repositories", "查找可写入的仓库")
        "compare" -> t("Comparing project files", "对比项目文件")
        "publish" -> t("Publishing changes", "正在发布改动")
        "review" -> t("Reviewing results", "复核结果")
        "build" -> t("Building update", "构建更新")
        "package" -> t("Checking exported build", "核验导出的安装包")
        "install" -> t("Submitting installation", "提交安装")
        "tool" -> when (optString("op")) {
            "answer", "chat", "clarify", "blocked", "finish" -> t("Preparing reply", "整理回复")
            "goal", "plan" -> t("Planning the work", "制订计划")
            "history" -> t("Looking up history", "查阅历史")
            "android_shell" -> t("Running Android command", "运行 Android 命令")
            "read", "list", "inspect", "tree", "paths", "stat" -> t("Reading project files", "读取项目文件")
            "search", "grep", "find" -> t("Searching project", "搜索项目")
            "git_grep" -> "Git grep"
            "git_diff", "diff" -> t("Comparing changes", "对比改动")
            "skill" -> t("Using a skill", "调用技能")
            "project" -> t("Using the workspace", "操作工作空间")
            "batch" -> t("Running tools", "批量执行工具")
            "write", "edit", "patch", "apply", "remove", "move" -> t("Editing draft", "修改草稿")
            "run" -> t("Running a local task", "执行本地任务")
            "verify", "execute", "agent_test" -> t("Running checks", "运行验证")
            "ui_inspect", "outline" -> t("Inspecting the interface", "查看界面结构")
            "knowledge" -> t("Looking up sources", "查阅资料")
            "provider", "config" -> t("Checking settings", "查看配置")
            "document", "image" -> t("Handling an attachment", "处理附件")
            "screenshot" -> t("Capturing the interface", "截取应用界面")
            "state", "capabilities", "discover", "prompt_trace" -> t("Inspecting capabilities", "检查可用工具")
            "acceptance" -> t("Reviewing checks", "查阅验收结果")
            "memory" -> t("Checking preferences", "查看偏好")
            "resume" -> t("Loading draft", "加载草稿")
            "recover" -> t("Opening recovery", "打开版本恢复")
            "invoke" -> t("Using an app feature", "调用应用功能")
            "install_update" -> t("Checking update request", "检查更新请求")
            "export_apk" -> t("Preparing APK export", "准备导出 APK")
            "apply_patch" -> t("Applying patch", "应用补丁")
            "build", "deliver" -> t("Preparing a build", "准备构建")
            else -> if (optString("op").startsWith("skill.")) t("Using a skill", "调用技能")
                else t("Using a tool", "调用工具")
        }
        else -> t("Working", "处理中")
    } + listOf("file","range","count").map { optString(it) }
        .filter { it.isNotBlank() }.distinct().joinToString(" · ").let { if (it.isEmpty()) "" else " · $it" }
}

internal fun taskStatusLabel(status: String, zh: Boolean, fallback: String? = null): String {
    fun t(en: String, cn: String) = if (zh) cn else en
    return when (status) {
        "Transferred" -> t("Switched chat", "已切换会话")
        "Interrupted" -> t("Interrupted", "已中断")
        "Cancelled", "Declined" -> t("Stopped", "已停止")
        "Paused" -> t("Paused", "已暂停")
        "Failed", "Provider failed" -> t("Not completed", "未完成")
        "Draft saved" -> t("Draft saved", "草稿已保存")
        "Review required" -> t("Ready for review", "待审核")
        "Activated" -> t("Update verified", "更新验证通过")
        "Exported" -> t("Exported", "已导出")
        "Awaiting evidence" -> t("Awaiting verification", "待实测")
        "Awaiting install" -> t("Awaiting install", "等待安装")
        "Installing" -> t("Installing", "正在安装")
        "Checking update" -> t("Checking update", "验证更新")
        "Waiting" -> t("Awaiting your reply", "等待回复")
        else -> fallback ?: t("Activity", "执行记录")
    }
}

internal fun Long.activityTime(zh: Boolean): String {
    val sec = coerceAtLeast(0L) / 1000L
    return when {
        sec < 1L -> if (zh) "不足 1 秒" else "<1 s"
        sec < 60L -> if (zh) "$sec 秒" else "$sec s"
        else -> if (zh) "${sec / 60} 分 ${sec % 60} 秒" else "${sec / 60}m ${sec % 60}s"
    }
}

internal fun JSONObject.activityDuration(now: Long, active: Boolean): Long {
    return if (active) (now - optLong("at", now)).coerceAtLeast(0L)
        else optLong("ms").coerceAtLeast(0L)
}

@Composable
private fun ActivityStep(
    row: JSONObject, active: Boolean, last: Boolean, now: Long, zh: Boolean, ink: Color, count: Int = 1, streaming: Boolean = false
) {
    val note = row.optString("kind") == "note"
    val accent = if (active || note) ink else ink.copy(alpha = .68f)
    val attempt = row.optInt("attempt")
    val detail = when {
        row.optString("code") == "operation_failed" -> if (zh) "未完成" else "Did not complete"
        count > 1 -> null
        row.has("sameAs") -> if (zh) "与第 ${row.optInt("sameAs")} 步内容相同" else "Unchanged since step ${row.optInt("sameAs")}"
        row.has("savedFiles") -> if (zh) "已保存 ${row.optInt("savedFiles")} 个文件" else "Saved ${row.optInt("savedFiles")} files"
        row.has("sourceChars") -> if (zh) "已读取 ${row.optInt("sourceChars")} 个字符" else "Read ${row.optInt("sourceChars")} characters"
        row.has("matched") -> if (zh) "匹配 ${row.optInt("matched")} 项" else "${row.optInt("matched")} matches"
        row.has("code") && row.optString("kind") == "model" -> null
        row.optString("code") == "truncated" -> if (zh) "只收到了部分结果" else "Received a partial result"
        attempt > 1 -> if (zh) "第 $attempt 次请求" else "Attempt $attempt"
        else -> null
    }
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).semantics(mergeDescendants = true) {},
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.width(14.dp).fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
            if (!last) Box(Modifier.padding(top = 17.dp).width(1.dp).fillMaxHeight()
                .background(ink.copy(alpha = .15f)))
            Box(Modifier.padding(top = 8.dp).size(6.dp)
                .background(if (active) ink else ink.copy(alpha = .38f), CircleShape))
        }
        Column(Modifier.weight(1f).padding(bottom = if (last) 4.dp else 11.dp)) {
            val repeat = if (count > 1) "  ×$count" else ""
            Text(row.label(zh, active, streaming) + repeat, color = accent,
                fontSize = if (note) 15.sp else 14.sp, lineHeight = if (note) 23.sp else 21.sp)
            if (detail != null) Text(detail, color = ink.copy(alpha = .58f), fontSize = 12.sp,
                lineHeight = 17.sp)
        }
        val time = row.activityDuration(now, active)
        if (count == 1 && time >= 1000) Text(time.activityTime(zh), color = ink.copy(alpha = .58f),
            fontSize = 12.sp, lineHeight = 21.sp)
    }
}

@Composable
internal fun ActivityTimeline(
    s: ChatScreen, zh: Boolean, turn: JSONObject?, follow: Boolean, onExpanded: (Boolean) -> Unit = {}
) {
    val running = turn == null || turn.optString("status") == "Running"
    val taskId = turn?.optString("taskId").orEmpty()
    val asking = running && !s.trial && s.publicRows.values.any { items ->
        items.any { it.key.startsWith("$taskId/ask:") && s.host.requests.question(it.key)!=null }
    }
    val waiting = asking || running && !s.trial && s.host.skills.awaiting(s.host.thread) && (turn==null || taskId==s.host.task.optString("taskId"))
    val resume = turn?.optBoolean("resumable") == true && taskId.isNotBlank() && !running
    val log = if (turn == null) s.activityLog
        else turn.optJSONArray("activity")
    val rows = remember(log) {
        if (log == null) emptyList() else List(log.length()) { log.optJSONObject(it) }.filterNotNull()
    }
    val terminal=rows.lastOrNull()
    val failure=terminal?.optJSONObject("failure")
    val retryEffort = if (resume && failure?.optString("code") == "effort_unavailable")
        s.host.sessions.effort() else null
    val diagnostic=!running && !s.trial && turn?.optString("status") in setOf("Failed","Provider failed","Interrupted")
    val totals = rows.lastOrNull()?.optJSONObject("totals")
    val steps = remember(rows,diagnostic) {
        rows.filter { !(diagnostic && it.optString("kind")=="end") && it.optString("kind") != "handoff" && !(it.optString("kind") == "end" && it.optString("code") in setOf("", "completed")) }
    }
    val note = remember(steps) {
        steps.lastOrNull()?.optString("preview")?.takeIf { it.isNotBlank() }
            ?: steps.lastOrNull()?.takeIf { it.optString("kind") == "note" }?.optString("note").orEmpty()
    }
    if (steps.isEmpty() && (!running || waiting) && !resume && !diagnostic) return
    val current = steps.lastOrNull()?.takeIf { running && !it.has("ms") }
    var expanded by rememberSaveable(taskId) { mutableStateOf(false) }
    var expandedCount by rememberSaveable(taskId) { mutableIntStateOf(8) }
    val ink = Color(s.spec.ink)
    val muted = ink.copy(alpha = .64f)
    val focus = LocalFocusManager.current
    val requester = remember { BringIntoViewRequester() }
    var reveal by remember(taskId) { mutableStateOf(false) }
    var now by remember(taskId) { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(running, current, waiting) {
        if (current != null && !waiting) while (true) {
            now = SystemClock.elapsedRealtime()
            delay(1000)
        }
    }
    val streaming = running && s.streamingSeq > 0 && (turn == null || taskId == s.host.task.optString("taskId"))
    val title = when {
        expanded || waiting -> if (zh) "执行记录" else "Activity"
        running -> current?.label(zh, true, streaming)?.substringBefore(" · ") ?: (if (zh) "处理中" else "Working")
        else -> taskStatusLabel(turn?.optString("status").orEmpty(), zh)
    }
    val recent = remember(steps, current, running, zh, failure) {
        val groups = mutableListOf<Pair<JSONObject, Int>>()
        for (step in steps.asReversed()) {
            if (step.optString("kind") == "note" || (failure!=null && step.optString("kind")=="model")) continue
            if (!running && !step.has("code") && !step.has("reason") && (step.optString("kind")!="tool" || step.optString("op") in setOf("answer","chat","finish","clarify","blocked"))) continue
            if (step === current || step.optString("op").startsWith("skill.") && !step.has("code")) continue
            if (!step.has("code") && step.optString("kind") in setOf("model", "prepare", "progress")) continue
            val last = groups.lastOrNull()
            if (last != null && last.first.optString("op")==step.optString("op") && last.first.label(zh, false) == step.label(zh, false)) {
                groups[groups.lastIndex] = last.first to last.second + 1
            } else if (groups.size < 2) groups.add(step to 1)
            else break
        }
        groups.asReversed()
    }
    // The host rotates old rows, but retains the full elapsed time of closed phases.
    val elapsed = if (totals?.has("elapsedMs") == true) {
        totals.optLong("elapsedMs") + (current?.activityDuration(now, true) ?: 0L)
    } else steps.sumOf { it.activityDuration(now, it === current) }
    val close = if (zh) "收起" else "Close"
    val open = if (zh) "展开执行记录" else "Show activity"
    val expandable = steps.isNotEmpty()
    LaunchedEffect(expanded, note, follow, diagnostic, if (running && follow && !expanded) recent.size else -1) {
        if (reveal || ((running || diagnostic) && !waiting && follow && !expanded)) {
            withFrameNanos { }
            if (!reveal && !follow) return@LaunchedEffect
            requester.bringIntoView()
            reveal = false
        }
    }
    Column(Modifier.fillMaxWidth().bringIntoViewRequester(requester).semantics { testTagsAsResourceId = true }) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f)
                .semantics {
                    testTag = "turnActivity"
                    contentDescription = if (expanded) close else title
                    stateDescription = if (expanded) (if (zh) "已展开" else "Expanded")
                        else (if (zh) "已收起" else "Collapsed")
                }
                .clickable(enabled = expandable, role = Role.Button, onClickLabel = if (expanded) close else open) {
                    expanded = !expanded
                    reveal = expanded
                    onExpanded(expanded)
                }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                if (running && !waiting) {
                    // The elapsed clock and tool events already convey liveness. Do not
                    // invalidate the entire chat window every vsync while the model waits.
                    Box(Modifier.size(8.dp).background(ink, CircleShape))
                    Spacer(Modifier.width(8.dp))
                }
                Text(title, Modifier.weight(1f, fill = false), color = if (running) ink else muted,
                    fontWeight = FontWeight.Medium, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!waiting && elapsed > 0 && (!running || elapsed >= 1000)) {
                    Text((if (zh) "  ·  总计 " else "  ·  Total ") + elapsed.activityTime(zh), color = muted, fontSize = 13.sp, maxLines = 1)
                }
                if (expandable) {
                    Spacer(Modifier.width(4.dp))
                    val angle by animateFloatAsState(if (expanded) 0f else -90f, tween(160), label = "activity disclosure")
                    Glyph("arrow", muted, Modifier.size(16.dp).rotate(angle))
                }
            }
            if (diagnostic && failure?.optString("code")=="plan_limit") {
                TextButton(onClick={if(s.current())s.host.connections.manageUsage()}) {
                    Text(if(zh)"管理用量" else "Manage usage")
                }
            } else if (resume) TextButton(enabled = !s.working, onClick = {
                if (!s.trial && s.current() && !s.working) {
                    focus.clearFocus()
                    s.resumeTurn(taskId, retryEffort)
                }
            }, modifier = Modifier.semantics { testTag = "resumeTurn" }) {
                val label = if (retryEffort != null) {
                    val level = effortLabel(retryEffort, zh)
                    if (zh) "重试 · $level" else "Retry · $level"
                } else if (zh) "继续" else "Resume"
                Text(label, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        if (resume && failure == null && !s.trial && s.host.requests.deliveryUnknown(taskId)) {
            Text(ModelFailure("delivery_unknown").describe(zh), color=ink, fontSize=14.sp)
        }
        if (diagnostic) {
            val scope=terminal?.optString("scope").orEmpty()
            Column(Modifier.fillMaxWidth().background(ink.copy(alpha=.045f),RoundedCornerShape(12.dp))
                .padding(12.dp).semantics { testTag="sessionDiagnostics" }) {
                if(failure!=null) {
                    val http=failure.optInt("http")
                    val provider=failure.optString("providerCode")
                    Text(listOfNotNull(if(http>0)"HTTP $http" else null,provider.takeIf { it.isNotEmpty() },
                        ModelFailure(failure.optString("code")).describe(zh)).joinToString(" · "),color=ink,fontSize=14.sp)
                }
                if (taskId.isNotBlank() && !s.host.sessions.repairChat) {
                    val source=s.host.thread
                    val linked by produceState<Boolean?>(null, source, taskId) {
                        val db=s.host.versions.db
                        value=kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            runCatching { TraceLinks.hasRepair(db,source,taskId) }.getOrNull()
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    Button(onClick = {
                        if (s.current()) {
                            focus.clearFocus()
                            TraceLinks.repair(s.host, s.host.thread, taskId)
                        }
                    }, modifier = Modifier.fillMaxWidth().heightIn(min=48.dp).semantics { testTag="repairChat" },
                        colors = ButtonDefaults.buttonColors(containerColor=ink, contentColor=Color(s.spec.paper))) {
                        Glyph(if(linked==true) "steer" else "new", Color(s.spec.paper), Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(when(linked) {
                            true -> if(zh) "打开修复会话" else "Open repair chat"
                            false -> if(zh) "新建修复会话" else "Start a repair chat"
                            null -> if(zh) "修复会话" else "Repair chat"
                        }, fontWeight=FontWeight.SemiBold)
                    }
                }
                Row(Modifier.fillMaxWidth().padding(top=4.dp), verticalAlignment=Alignment.CenterVertically) {
                    val busy=s.host.skills.exportBusy.value
                    Text(if(busy)(if(zh)"导出中…" else "Exporting…") else if(zh)"本会话日志" else "Chat log", Modifier.weight(1f),color=muted,fontSize=14.sp)
                    val save=if(zh)"保存日志" else "Save log"
                    val share=if(zh)"分享日志" else "Share log"
                    IconButton(enabled=!busy,onClick={ if(s.current()) LogExport.open(s.host,scope,false) },
                        modifier=Modifier.semantics { contentDescription=save }) { Glyph("save",ink,Modifier.size(20.dp)) }
                    IconButton(enabled=!busy,onClick={ if(s.current()) LogExport.open(s.host,scope,true) },
                        modifier=Modifier.semantics { contentDescription=share }) { Glyph("share",ink,Modifier.size(20.dp)) }
                }
            }
        }
        AnimatedContent(expanded && expandable, transitionSpec = {
            (fadeIn(tween(130)) togetherWith fadeOut(tween(90))).using(
                SizeTransform { _, _ -> tween(180) })
        }, label = "tool activity") { showAll ->
          Column(Modifier.fillMaxWidth()) {
          if (showAll) {
            if (steps.size > expandedCount) TextButton(onClick = { expandedCount += 12 }) {
                Text(if (zh) "查看更早步骤" else "Show earlier steps", fontSize = 13.sp)
            }
            for (step in steps.takeLast(expandedCount))
                ActivityStep(step, step === current, step === steps.last(), now, zh, ink, streaming = streaming)
        } else {
            if (running && !waiting && note.isNotBlank()) Text(note, Modifier.fillMaxWidth().padding(bottom = 8.dp)
                .semantics {
                    liveRegion = LiveRegionMode.Polite
                    testTag = "turnSummary"
                },
                color = ink, fontSize = 16.sp, lineHeight = 24.sp)
            if (running && !waiting && note.isBlank()) for ((step, count) in recent)
                ActivityStep(step, false, step === recent.last().first, now, zh, ink, count)
          }
          }
        }
    }
}
