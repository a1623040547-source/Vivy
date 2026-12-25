package app.vivy.android

import android.content.ClipData
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

private val severity = listOf("TRACE", "DEBUG", "INFO", "WARN", "ERROR", "FATAL")

private fun Long.displayTime(zh: Boolean) = when {
    this < 1000 -> "$this ms"
    this < 60000 -> "${this / 1000}.${this / 100 % 10}" + if (zh) " 秒" else " s"
    else -> activityTime(zh)
}

@Composable
private fun Metric(name: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(name, Modifier.weight(1f), fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun Usage(zh: Boolean, totals: JSONObject, current: JSONObject?, now: Long) {
    fun t(en: String, cn: String) = if (zh) cn else en
    val live = current?.activityDuration(now, true) ?: 0L
    val bucket = current?.let { TaskTrace.bucket(it) }
    fun time(name: String) = totals.optLong(name) + if (bucket == name) live else 0L
    val total = totals.optLong("elapsedMs") + live
    val model = time("modelMs")
    val tool = time("toolMs")
    val prepare = time("prepareMs")
    val requests = totals.optLong("requests")
    fun amount(value: String, reported: String): String {
        val samples = totals.optLong(reported)
        if (samples == 0L || !totals.has(value)) return "—"
        val coverage = if (samples < requests) "  ($samples/$requests)" else ""
        return totals.optLong(value).toString() + coverage
    }
    Column(Modifier.fillMaxWidth()) {
        Metric(t("Total time", "总耗时"), total.displayTime(zh))
        Metric(t("Model requests", "模型请求"), "$requests  ·  " + model.displayTime(zh))
        Metric(t("Tools", "工具执行"), tool.displayTime(zh))
        Metric(t("Context preparation", "整理上下文"), prepare.displayTime(zh))
        Metric(t("Other phases", "其他阶段"), (total - model - tool - prepare).coerceAtLeast(0L).displayTime(zh))
        Metric(t("Retries / error events", "重试 / 错误记录"), "${totals.optInt("retries")} / ${totals.optInt("errors")}")
        if (totals.has("pauseReviews"))
            Metric(t("Pause requests reviewed", "暂停请求复核"), totals.optLong("pauseReviews").toString())
        Metric(t("Context reductions", "上下文压缩"), totals.optInt("compressions").toString())
        HorizontalDivider(Modifier.padding(vertical = 10.dp))
        Metric(t("Input tokens", "输入 Token"), amount("inputTokens", "inputsReported"))
        Metric(t("Output tokens", "输出 Token"), amount("outputTokens", "outputsReported"))
        val input = totals.optLong("cacheInputTokens")
        val hits = amount("hitTokens", "hitsReported")
        val ratio = if (input > 0 && hits != "—") "  ·  ${100 * totals.optLong("hitTokens") / input}%" else ""
        Metric(t("Cached tokens", "缓存命中 Token"), hits + ratio)
        Text(t("— means unavailable. Fractions show reporting requests. Cache rate uses those requests only.",
            "— 表示未上报。括号内为上报次数 / 请求总数。命中率仅统计有缓存数据的请求。"),
            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, lineHeight = 18.sp,
            modifier = Modifier.padding(top = 5.dp))
    }
}

@Composable
private fun LogFilter(label: String, options: List<String>, selected: String,
                      modifier: Modifier, tag: String, select: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth().semantics { testTag = tag },
            contentPadding = PaddingValues(horizontal = 12.dp)) {
            Text(selected.ifEmpty { label }, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Glyph("arrow", LocalContentColor.current, Modifier.size(14.dp))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (option in listOf("") + options) {
                DropdownMenuItem(text = { Text(option.ifEmpty { label }) }, onClick = {
                    select(option)
                    open = false
                })
            }
        }
    }
}

@Composable
private fun DiagnosticEvent(row: JSONObject, zh: Boolean, active: Boolean, now: Long) {
    val level = row.optString("level")
    val detail = buildList {
        add(row.optString("op").ifBlank { row.optString("kind") })
        if (row.has("code")) add(row.optString("code"))
        if (row.has("http")) add("HTTP ${row.optInt("http")}")
        if (row.has("attempt")) add((if (zh) "请求 " else "Attempt ") + row.optInt("attempt"))
        if (row.has("chars")) add(row.optInt("chars").toString() + if (zh) " 字符" else " chars")
        if (row.has("inputTokens")) add((if (zh) "输入 " else "In ") + row.optLong("inputTokens"))
        if (row.has("outputTokens")) add((if (zh) "输出 " else "Out ") + row.optLong("outputTokens"))
        if (row.has("hitTokens")) add((if (zh) "命中 " else "Cached ") + row.optLong("hitTokens"))
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 9.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(level, color = if (level == "ERROR" || level == "FATAL") MaterialTheme.colorScheme.error
                else LocalContentColor.current, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
            Text(row.optString("module"), Modifier.weight(1f), fontSize = 14.sp, fontWeight = FontWeight.Medium)
            val value = row.activityDuration(now, active).displayTime(zh)
            Text(if (active) "●  $value" else value, fontSize = 12.sp)
        }
        val step = row.optInt("step")
        val run = row.optInt("runId")
        val prefix = if (zh) "第 ${run} 轮 · 步骤 $step" else "Run $run · Step $step"
        Text(prefix + "  ·  " + detail.joinToString("  ·  "), fontSize = 12.sp, lineHeight = 18.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    HorizontalDivider()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ActivityDiagnostics(
    zh: Boolean, rows: List<JSONObject>, totals: JSONObject, current: JSONObject?, now: Long,
    close: () -> Unit
) {
    var module by rememberSaveable { mutableStateOf("") }
    var level by rememberSaveable { mutableStateOf("") }
    val events = remember(rows) { rows.filter { it.has("level") && it.has("module") && it.optString("kind") != "note" } }
    val modules = remember(events) { events.map { it.optString("module") }.distinct().sorted() }
    val filtered = remember(events, module, level) {
        events.filter { (module.isEmpty() || it.optString("module") == module) &&
            (level.isEmpty() || it.optString("level") == level) }
    }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var result by remember(module, level) { mutableStateOf("") }
    LaunchedEffect(result) {
        if (result.isNotEmpty()) {
            delay(2500)
            result = ""
        }
    }
    val ink = MaterialTheme.colorScheme.onSurface
    ModalBottomSheet(onDismissRequest = close,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface, contentColor = ink,
        scrimColor = Color.Black.copy(alpha = .28f),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)) {
        LazyColumn(Modifier.fillMaxWidth().semantics { testTagsAsResourceId = true },
            contentPadding = PaddingValues(start = 22.dp, end = 22.dp, bottom = 32.dp)) {
            item {
                Text(if (zh) "任务性能" else "Task performance", fontSize = 21.sp,
                    fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 12.dp))
                Usage(zh, totals, current, now)
            }
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text((if (zh) "最近日志" else "Recent logs") + "  ${filtered.size}/${events.size}",
                        Modifier.weight(1f), fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    TextButton(onClick = {
                        scope.launch {
                            try {
                                val data = JSONArray(filtered).put(JSONObject().put("totals", totals))
                                val safe = TaskActivity.export(data)
                                check(safe.length() > 0)
                                clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("Vivy", safe.toString())))
                                result = if (zh) "已复制" else "Copied"
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                result = if (zh) "复制失败" else "Copy failed"
                            }
                        }
                    }, modifier = Modifier.semantics { testTag = "copyDiagnostics" }) {
                        Text(if (zh) "复制脱敏数据" else "Copy redacted data", fontSize = 13.sp)
                    }
                }
                Text(result.ifEmpty { if (zh) "复制任务统计和筛选后的日志，不含消息、文件和工作摘要。"
                    else "Copies totals and filtered logs. Messages, files and work notes are excluded." },
                    fontSize = 12.sp, lineHeight = 18.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LogFilter(if (zh) "全部模块" else "All modules", modules, module,
                        Modifier.weight(1.3f), "logModule") { module = it }
                    LogFilter(if (zh) "全部级别" else "All levels", severity, level,
                        Modifier.weight(1f), "logLevel") { level = it }
                }
                if (filtered.isEmpty()) Text(if (zh) "没有匹配的日志" else "No matching events", fontSize = 14.sp)
            }
            items(filtered.asReversed()) { DiagnosticEvent(it, zh, it === current, now) }
        }
    }
}
