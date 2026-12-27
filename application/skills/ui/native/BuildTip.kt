package app.vivy.android

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ResultReceiver
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** Main owns the presentation. The compiler process reports steps for one launch only. */
internal class BuildTip(private val host: Main) {
    private val ui = Handler(Looper.getMainLooper())
    private var active: ResultReceiver? = null
    private var code by mutableIntStateOf(0)
    private var label by mutableStateOf("")
    private var step by mutableIntStateOf(0)
    private val expire = Runnable { clear() }
    val compiling get() = code != 0

    fun launch(intent: Intent, request: Int) {
        check(!compiling)
        clear()
        code = request
        val title = if (host.outcomes.chinese()) "正在编译" else "Building"
        label = title
        active = object : ResultReceiver(ui) {
            override fun onReceiveResult(number: Int, data: Bundle?) {
                if (this !== active || host.isDestroyed || host.isFinishing) return
                step = number
                label = title + " · " + data?.getString("phase").orEmpty()
            }
        }
        try {
            host.startActivityForResult(intent.putExtra("progress", active), request)
        } catch (failure: Exception) {
            clear()
            throw failure
        }
    }

    fun returned(request: Int) {
        if (compiling && request == code) clear()
    }

    fun stop() {
        if (!compiling) return
        val request = code
        active = null
        host.finishActivity(request)
        if (request == LocalBuild.REQUEST && host.live?.working == true) host.tasks.cancel()
    }

    private fun clear() {
        ui.removeCallbacks(expire)
        active = null
        code = 0
        label = ""
        step = 0
    }

    private fun display(title: String, detail: String, timeout: Long) {
        if (host.isDestroyed || host.isFinishing || compiling) return
        clear()
        label = listOf(title, detail).filter(String::isNotBlank).joinToString(" · ")
        if (timeout > 0) ui.postDelayed(expire, timeout)
    }

    companion object {
        @JvmStatic fun show(a: Main, title: String, detail: String) =
            a.runOnUiThread { a.buildTip.display(title, detail, 0) }
        @JvmStatic fun finish(a: Main, title: String, detail: String, success: Boolean) =
            a.runOnUiThread { a.buildTip.display(title, detail, if (success) 4000 else 8000) }
        @JvmStatic fun hide(a: Main) = a.runOnUiThread {
            if (!a.buildTip.compiling) a.buildTip.clear()
        }
    }

    @Composable fun Status(ink: Color) {
        Column(Modifier.fillMaxWidth().animateContentSize()) {
            if (label.isNotBlank()) Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(label, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.bodyMedium, color = ink,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (step > 0) LinearProgressIndicator(
                    progress = { (step / 7f).coerceIn(0f,1f) },
                    modifier = Modifier.fillMaxWidth().height(2.dp), color = ink,
                    trackColor = ink.copy(alpha = .12f))
            }
        }
    }
}
