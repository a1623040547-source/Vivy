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

private fun JSONObject.label(ctx: android.content.Context, active: Boolean, streaming: Boolean = false): String {
    return when (optString("kind")) {
        "end" -> ctx.getString(R.string.vi_activity_stopped)
        "note" -> optString("note")
        "model" -> when {
            !active -> ctx.getString(R.string.vi_activity_request)
            streaming -> ctx.getString(R.string.vi_activity_responding)
            else -> ctx.getString(R.string.vi_activity_waiting_model)
        }
        "prepare" -> ctx.getString(R.string.vi_activity_prepare)
        "resume" -> ctx.getString(R.string.vi_activity_resume_work)
        "retry" -> {
            val seconds=(optLong("delayMs")+999)/1000
            ctx.getString(R.string.vi_activity_retry_after, seconds)
        }
        "compress" -> ctx.getString(R.string.vi_activity_compress)
        "inspect" -> ctx.getString(R.string.vi_activity_inspect)
        "edit" -> ctx.getString(R.string.vi_activity_update_draft)
        "test" -> ctx.getString(R.string.vi_activity_checks)
        "repair" -> ctx.getString(R.string.vi_activity_investigate)
        "observe" -> ctx.getString(R.string.vi_activity_coverage)
        "query" -> ctx.getString(R.string.vi_activity_remote_read)
        "request" -> ctx.getString(R.string.vi_activity_remote_request)
        "repositories" -> ctx.getString(R.string.vi_activity_repositories)
        "compare" -> ctx.getString(R.string.vi_activity_compare_files)
        "publish" -> ctx.getString(R.string.vi_activity_publish)
        "review" -> ctx.getString(R.string.vi_activity_review)
        "build" -> ctx.getString(R.string.vi_activity_build)
        "package" -> ctx.getString(R.string.vi_activity_verify_export)
        "install" -> ctx.getString(R.string.vi_activity_install)
        "tool" -> when (optString("op")) {
            "answer", "chat", "clarify", "blocked", "finish" -> ctx.getString(R.string.vi_activity_reply)
            "goal", "plan" -> ctx.getString(R.string.vi_activity_planning)
            "history" -> ctx.getString(R.string.vi_activity_history)
            "android_shell" -> ctx.getString(R.string.vi_activity_shell)
            "read", "list", "inspect", "tree", "paths", "stat" -> ctx.getString(R.string.vi_activity_read)
            "search", "grep", "find" -> ctx.getString(R.string.vi_activity_search)
            "git_grep" -> "Git grep"
            "git_diff", "diff" -> ctx.getString(R.string.vi_activity_diff)
            "skill" -> ctx.getString(R.string.vi_activity_skill)
            "project" -> ctx.getString(R.string.vi_activity_workspace)
            "batch" -> ctx.getString(R.string.vi_activity_tools)
            "write", "edit", "patch", "apply", "remove", "move" -> ctx.getString(R.string.vi_activity_edit_draft)
            "run" -> ctx.getString(R.string.vi_activity_local_run)
            "verify", "execute", "agent_test" -> ctx.getString(R.string.vi_activity_checks)
            "ui_inspect", "outline" -> ctx.getString(R.string.vi_activity_inspect_ui)
            "knowledge" -> ctx.getString(R.string.vi_activity_sources)
            "provider", "config" -> ctx.getString(R.string.vi_activity_settings)
            "document", "image" -> ctx.getString(R.string.vi_activity_attachment)
            "screenshot" -> ctx.getString(R.string.vi_activity_screenshot)
            "state", "capabilities", "discover", "prompt_trace" -> ctx.getString(R.string.vi_activity_capabilities)
            "acceptance" -> ctx.getString(R.string.vi_activity_review_checks)
            "memory" -> ctx.getString(R.string.vi_activity_preferences)
            "resume" -> ctx.getString(R.string.vi_activity_load_draft)
            "recover" -> ctx.getString(R.string.vi_activity_recovery)
            "invoke" -> ctx.getString(R.string.vi_activity_app_feature)
            "install_update" -> ctx.getString(R.string.vi_activity_check_install)
            "export_apk" -> ctx.getString(R.string.vi_activity_prepare_export)
            "apply_patch" -> ctx.getString(R.string.vi_activity_patch)
            "build", "deliver" -> ctx.getString(R.string.vi_activity_prepare_build)
            else -> if (optString("op").startsWith("skill.")) ctx.getString(R.string.vi_activity_skill)
                else ctx.getString(R.string.vi_activity_tool)
        }
        else -> ctx.getString(R.string.vi_activity_working)
    } + listOf("file","range","count").map { optString(it) }
        .filter { it.isNotBlank() }.distinct().joinToString(" · ").let { if (it.isEmpty()) "" else " · $it" }
}

internal fun taskStatusLabel(status: String, ctx: android.content.Context, fallback: String? = null): String {
    return when (status) {
        "Transferred" -> ctx.getString(R.string.vi_activity_transferred)
        "Interrupted" -> ctx.getString(R.string.vi_activity_interrupted)
        "Cancelled", "Declined" -> ctx.getString(R.string.vi_activity_stopped)
        "Paused" -> ctx.getString(R.string.vi_activity_paused)
        "Failed", "Provider failed" -> ctx.getString(R.string.vi_activity_failed)
        "Draft saved" -> ctx.getString(R.string.vi_activity_draft_saved)
        "Review required" -> ctx.getString(R.string.vi_activity_review_required)
        "Activated" -> ctx.getString(R.string.vi_activity_verified)
        "Exported" -> ctx.getString(R.string.vi_activity_exported)
        "Awaiting evidence" -> ctx.getString(R.string.vi_activity_awaiting_verification)
        "Awaiting install" -> ctx.getString(R.string.vi_activity_awaiting_install)
        "Installing" -> ctx.getString(R.string.vi_activity_installing)
        "Checking update" -> ctx.getString(R.string.vi_activity_checking)
        "Waiting" -> ctx.getString(R.string.vi_activity_waiting_user)
        else -> fallback ?: ctx.getString(R.string.vi_activity_activity)
    }
}

internal fun Long.activityTime(ctx: android.content.Context): String {
    val sec = coerceAtLeast(0L) / 1000L
    return when {
        sec < 1L -> ctx.getString(R.string.vi_activity_subsecond)
        sec < 60L -> ctx.getString(R.string.vi_activity_seconds, sec)
        else -> ctx.getString(R.string.vi_activity_minutes, sec / 60, sec % 60)
    }
}

internal fun JSONObject.activityDuration(now: Long, active: Boolean): Long {
    return if (active) (now - optLong("at", now)).coerceAtLeast(0L)
        else optLong("ms").coerceAtLeast(0L)
}

@Composable
private fun ActivityStep(
    row: JSONObject, active: Boolean, last: Boolean, now: Long, ctx: android.content.Context, ink: Color, count: Int = 1, streaming: Boolean = false
) {
    val note = row.optString("kind") == "note"
    val accent = if (active || note) ink else ink.copy(alpha = .68f)
    val attempt = row.optInt("attempt")
    val detail = when {
        row.optString("code") == "operation_failed" -> ctx.getString(R.string.vi_activity_incomplete)
        count > 1 -> null
        row.has("sameAs") -> ctx.getString(R.string.vi_activity_unchanged, row.optInt("sameAs"))
        row.has("savedFiles") -> ctx.getString(R.string.vi_activity_saved_files, row.optInt("savedFiles"))
        row.has("sourceChars") -> ctx.getString(R.string.vi_activity_characters, row.optInt("sourceChars"))
        row.has("matched") -> ctx.getString(R.string.vi_activity_matches, row.optInt("matched"))
        row.has("code") && row.optString("kind") == "model" -> null
        row.optString("code") == "truncated" -> ctx.getString(R.string.vi_activity_partial)
        attempt > 1 -> ctx.getString(R.string.vi_activity_attempt, attempt)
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
            Text(row.label(ctx, active, streaming) + repeat, color = accent,
                fontSize = if (note) 15.sp else 14.sp, lineHeight = if (note) 23.sp else 21.sp)
            if (detail != null) Text(detail, color = ink.copy(alpha = .58f), fontSize = 12.sp,
                lineHeight = 17.sp)
        }
        val time = row.activityDuration(now, active)
        if (count == 1 && time >= 1000) Text(time.activityTime(ctx), color = ink.copy(alpha = .58f),
            fontSize = 12.sp, lineHeight = 21.sp)
    }
}

@Composable
internal fun ActivityTimeline(
    s: ChatScreen, zh: Boolean, turn: JSONObject?, follow: Boolean, steered: Boolean = false, onExpanded: (Boolean) -> Unit = {}
) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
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
    val message = remember(steps) {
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
    val retry = if (current != null && !s.trial && !waiting && !streaming)
        s.host.requests.retryWait(if (turn == null) s.host.task.optString("taskId") else taskId)
        else null
    val seconds = retry?.seconds(now) ?: 0L
    val note = if (seconds > 0 && message.isBlank()) retry?.explanation.orEmpty() else message
    val title = when {
        (expanded && !(diagnostic && steered)) || waiting -> ctx.getString(R.string.vi_activity_activity)
        seconds > 0 -> ctx.getString(R.string.vi_activity_retry_after, seconds)
        running -> current?.label(ctx, true, streaming)?.substringBefore(" · ") ?: (ctx.getString(R.string.vi_activity_working))
        else -> taskStatusLabel(turn?.optString("status").orEmpty(), ctx)
    }
    val recent = remember(steps, current, running, zh, failure) {
        val groups = mutableListOf<Pair<JSONObject, Int>>()
        for (step in steps.asReversed()) {
            if (step.optString("kind") == "note" || (failure!=null && step.optString("kind")=="model")) continue
            if (!running && !step.has("code") && !step.has("reason") && (step.optString("kind")!="tool" || step.optString("op") in setOf("answer","chat","finish","clarify","blocked"))) continue
            if (step === current || step.optString("op").startsWith("skill.") && !step.has("code")) continue
            if (!step.has("code") && step.optString("kind") in setOf("model", "prepare", "progress")) continue
            val last = groups.lastOrNull()
            if (last != null && last.first.optString("op")==step.optString("op") && last.first.label(ctx, false) == step.label(ctx, false)) {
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
    val close = ctx.getString(R.string.vi_activity_close)
    val open = ctx.getString(R.string.vi_activity_open)
    // A correction and its outcome share the viewport. Keep secondary actions behind the disclosure.
    val deliveryUnknown = resume && failure == null && !s.trial && s.host.requests.deliveryUnknown(taskId)
    val interruptedResume = diagnostic && turn?.optString("status") == "Interrupted" &&
        resume && failure == null && !deliveryUnknown
    val emphasizeResume = interruptedResume && !s.working
    val compact = steered && diagnostic && !expanded
    val expandable = steps.isNotEmpty() || (steered && diagnostic)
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
                    stateDescription = if (expanded) (ctx.getString(R.string.vi_activity_expanded))
                        else (ctx.getString(R.string.vi_activity_collapsed))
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
                    Text("  ·  " + ctx.getString(R.string.vi_activity_total, elapsed.activityTime(ctx)), color = muted, fontSize = 13.sp, maxLines = 1)
                }
                if (expandable) {
                    Spacer(Modifier.width(4.dp))
                    val angle by animateFloatAsState(if (expanded) 0f else -90f, tween(160), label = "activity disclosure")
                    Glyph("arrow", muted, Modifier.size(16.dp).rotate(angle))
                }
            }
            if (diagnostic && failure?.optString("code")=="plan_limit") {
                TextButton(onClick={if(s.current())s.host.connections.manageUsage()}) {
                    Text(ctx.getString(R.string.vi_activity_manage_usage))
                }
            } else if (resume) TextButton(enabled = !s.working, onClick = {
                if (!s.trial && s.current() && !s.working) {
                    focus.clearFocus()
                    s.resumeTurn(taskId, retryEffort)
                }
            }, modifier = (if (interruptedResume) Modifier.sizeIn(minWidth=48.dp,minHeight=48.dp) else Modifier)
                .semantics { testTag = "resumeTurn" },
                contentPadding = if (interruptedResume) PaddingValues(horizontal=16.dp,vertical=8.dp)
                    else ButtonDefaults.TextButtonContentPadding,
                colors = if (emphasizeResume) ButtonDefaults.textButtonColors(
                    containerColor=ink, contentColor=Color(s.spec.paper)) else ButtonDefaults.textButtonColors()) {
                val label = if (retryEffort != null) {
                    val level = effortLabel(retryEffort, zh)
                    ctx.getString(R.string.vi_activity_retry, level)
                } else ctx.getString(R.string.vi_activity_resume)
                Text(label, fontSize = if (interruptedResume) 15.sp else 14.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        if (deliveryUnknown) {
            Text(ModelFailure("delivery_unknown").describe(zh), color=ink, fontSize=14.sp)
        }
        if (diagnostic) {
            val scope=terminal?.optString("scope").orEmpty()
            val surface = when {
                !steered -> "sessionDiagnostics"
                compact -> "steer-error/summary"
                else -> "steer-error/details"
            }
            Column(Modifier.fillMaxWidth().background(ink.copy(alpha=.045f),RoundedCornerShape(12.dp))
                .padding(horizontal=12.dp,vertical=if(compact) 8.dp else 12.dp).semantics { testTag=surface }) {
                if(failure!=null) {
                    val http=failure.optInt("http")
                    val provider=failure.optString("providerCode")
                    val reason=ModelFailure.describeReceipt(failure,zh)
                    val summary=if(http==400 && failure.optString("code")=="service")
                        ctx.getString(R.string.vi_activity_rejected) else reason
                    val message=if(compact) listOfNotNull(summary, "HTTP $http".takeIf { http>0 })
                        else listOfNotNull(if(http>0)"HTTP $http" else null,provider.takeIf { it.isNotEmpty() },reason)
                    Text(message.joinToString(" · "),color=ink,fontSize=14.sp,lineHeight=19.sp)
                }
                if (!compact) {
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
                            colors = if (emphasizeResume) ButtonDefaults.buttonColors(
                                containerColor=ink.copy(alpha=.075f), contentColor=ink)
                            else ButtonDefaults.buttonColors(containerColor=ink, contentColor=Color(s.spec.paper))) {
                            Glyph(if(linked==true) "steer" else "new", LocalContentColor.current, Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(when(linked) {
                                true -> ctx.getString(R.string.vi_activity_open_repair)
                                false -> ctx.getString(R.string.vi_activity_start_repair)
                                null -> ctx.getString(R.string.vi_activity_repair)
                            }, fontWeight=FontWeight.SemiBold)
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(top=4.dp), verticalAlignment=Alignment.CenterVertically) {
                        val busy=s.host.skills.exportBusy.value
                        Text(if(busy)(ctx.getString(R.string.vi_activity_exporting)) else ctx.getString(R.string.vi_activity_log), Modifier.weight(1f),color=muted,fontSize=14.sp)
                        val save=ctx.getString(R.string.vi_activity_save_log)
                        val share=ctx.getString(R.string.vi_activity_share_log)
                        IconButton(enabled=!busy,onClick={ if(s.current()) LogExport.open(s.host,scope,false) },
                            modifier=Modifier.semantics { contentDescription=save }) { Glyph("save",ink,Modifier.size(20.dp)) }
                        IconButton(enabled=!busy,onClick={ if(s.current()) LogExport.open(s.host,scope,true) },
                            modifier=Modifier.semantics { contentDescription=share }) { Glyph("share",ink,Modifier.size(20.dp)) }
                    }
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
                Text(ctx.getString(R.string.vi_activity_earlier), fontSize = 13.sp)
            }
            for (step in steps.takeLast(expandedCount))
                ActivityStep(step, step === current, step === steps.last(), now, ctx, ink, streaming = streaming)
        } else {
            if (running && !waiting && note.isNotBlank()) Text(note, Modifier.fillMaxWidth().padding(bottom = 8.dp)
                .semantics {
                    liveRegion = LiveRegionMode.Polite
                    testTag = "turnSummary"
                },
                color = ink, fontSize = 16.sp, lineHeight = 24.sp)
            if (running && !waiting && note.isBlank()) for ((step, count) in recent)
                ActivityStep(step, false, step === recent.last().first, now, ctx, ink, count)
          }
          }
        }
    }
}
