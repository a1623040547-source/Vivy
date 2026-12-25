package app.vivy.android

import android.view.View
import android.view.WindowManager
import androidx.activity.ComponentDialog
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import org.json.JSONObject

/** The window, routing and lifetime belong to the host, outside the candidate script. */
internal class PreviewHost(private val host: Main) {
    private var mounted: PreviewVisit? = null
    var revision by mutableIntStateOf(0)
        private set

    fun refresh() { revision++ }

    fun open(card: JSONObject, source: JSONObject) {
        if (host.isDestroyed || host.isFinishing || mounted != null) return
        val visit = PreviewVisit(host, card) { closed ->
            if (mounted === closed) mounted = null
        }
        mounted = visit
        try {
            ChatScreen(host, source, visit).start()
        } catch (e: Exception) {
            visit.release()
            throw e
        }
    }

    fun close(): Boolean {
        val visit = mounted ?: return false
        visit.release()
        return true
    }
}

/** A visit starts empty and never borrows the live or automated test data store. */
internal class PreviewVisit(
    private val host: Main,
    private val card: JSONObject,
    private val onRelease: (PreviewVisit) -> Unit
) {
    private val dialog = ComponentDialog(host, android.R.style.Theme_Material_Light_NoActionBar)
    private val thread = host.thread
    private val zh = host.resources.configuration.locales[0].language == "zh"
    private var screen: ChatScreen? = null
    private var closed = false
    private var failure by mutableStateOf(false)
    private var loaded by mutableStateOf(false)
    val active get() = !closed && host.thread == thread && !host.isDestroyed

    fun mount(candidate: ChatScreen) {
        screen = candidate
        dialog.setOnDismissListener { release() }
        dialog.window?.let { w ->
            @Suppress("DEPRECATION")
            w.statusBarColor = android.graphics.Color.WHITE
            @Suppress("DEPRECATION")
            w.navigationBarColor = android.graphics.Color.WHITE
            WindowCompat.setDecorFitsSystemWindows(w, false)
            WindowCompat.getInsetsController(w, w.decorView).apply {
                isAppearanceLightStatusBars = true
                isAppearanceLightNavigationBars = true
            }
            @Suppress("DEPRECATION")
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        val view = candidate.view
        view.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        view.setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = Ink, surface = Color.White)) {
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing)) {
                        Header()
                        HorizontalDivider(color = Ink.copy(alpha = .09f))
                        Box(Modifier.fillMaxWidth().weight(1f).clipToBounds(), Alignment.Center) {
                            if (failure) {
                                Text(if (zh) "预览遇到问题，请返回对话继续修改。" else
                                    "This preview failed. Return to the chat to revise it.",
                                    modifier = Modifier.padding(24.dp))
                            } else ConversationUI(candidate)
                        }
                    }
                }
            }
        }
        dialog.setContentView(view)
        dialog.show()
    }

    fun ready(candidate: ChatScreen) {
        if (!active || failure || candidate !== screen) return
        val route = card.optString("route")
        if (route.isNotEmpty()) {
            if (candidate.spec.panels.none { it.id == route }) return failed()
            candidate.bindings = JSONObject(candidate.bindings.toString()).put("panel", route)
        }
        loaded = true
    }

    fun failed() { failure = true }

    fun release() {
        if (closed) return
        closed = true
        onRelease(this)
        dialog.dismiss()
        screen?.dispose()
        screen = null
    }

    private fun act(action: String) {
        if (!active || host.live?.working != false) return
        release()
        host.previewAction(card.getString("id"), action)
    }

    @Composable
    private fun Header() {
        val canChange = host.live?.working == false
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = ::release, modifier = Modifier.semantics {
                contentDescription = if (zh) "关闭预览" else "Close preview"
            }) { Glyph("close", Ink, Modifier.size(21.dp)) }
            Column(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                Text(if (zh) "预览" else "Preview", fontSize = 16.sp, lineHeight = 21.sp,
                    color = Ink, fontWeight = FontWeight.SemiBold)
                Text(if (zh) "仅本地试用，退出后重置" else "Local only · Resets on exit",
                    color = Ink.copy(alpha = .60f), fontSize = 12.sp, lineHeight = 17.sp)
            }
            if (card.optBoolean("continue")) {
                IconButton(onClick = { act("continue") }, enabled = canChange, modifier = Modifier.semantics {
                    contentDescription = if (zh) "继续修改" else "Continue editing"
                }) { Glyph("new", Ink, Modifier.size(20.dp)) }
            }
            if (card.optBoolean("apply")) {
                Button(onClick = { act("apply") }, enabled = canChange && loaded && !failure, shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 15.dp, vertical = 7.dp)) {
                    Text(if (zh) "应用" else "Apply")
                }
            }
        }
    }

    private companion object {
        val Ink = Color(0xff191919)
    }
}
