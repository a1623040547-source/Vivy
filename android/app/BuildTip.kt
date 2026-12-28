package app.vivy.android

import android.content.*
import android.os.*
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
    private var owner by mutableStateOf("")
    val occupied get() = code != 0
    val compiling get() = occupied && owner == host.thread

    private var link: ServiceConnection? = null
    @JvmOverloads fun launch(intent: Intent, request: Int, origin: String = host.thread) {
        check(!occupied)
        clear()
        owner = origin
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
        val device = host.builder.device
        val callback = object : ResultReceiver(ui) {
            override fun onReceiveResult(result: Int, data: Bundle?) {
                if (request != code || this !== done) return
                val response = data?.let { Intent().putExtras(it) }
                if (request == LocalBuild.REQUEST) {
                    clear()
                    host.requests.compiled(origin, device, result, response)
                } else host.onActivityResult(request, result, response)
            }
        }
        done = callback
        val connection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                if(link !== this) return
                val message = Message.obtain()
                message.data = intent.putExtra("progress",active).putExtra("done",callback).extras!!
                try { Messenger(binder).send(message) }
                catch (_: RemoteException) { onServiceDisconnected(name) }
            }
            override fun onServiceDisconnected(name: ComponentName) {
                callback.send(android.app.Activity.RESULT_FIRST_USER, Bundle().apply {
                    putString("diagnostic","Compiler process disconnected")
                })
            }
            override fun onBindingDied(name: ComponentName) = onServiceDisconnected(name)
            override fun onNullBinding(name: ComponentName) = onServiceDisconnected(name)
        }
        try {
            check(host.applicationContext.bindService(Intent(host,CompileService::class.java),connection,
                Context.BIND_AUTO_CREATE or Context.BIND_IMPORTANT))
            link=connection
            host.requests.protectTransfer()
        } catch (failure: Exception) {
            clear()
            throw failure
        }
    }
    private var done: ResultReceiver? = null

    fun returned(request: Int) {
        if (occupied && request == code) clear()
    }

    fun stop() {
        if (!compiling) return
        val request = code
        active = null
        done?.send(android.app.Activity.RESULT_CANCELED,null)
        if (request == LocalBuild.REQUEST && host.live?.working == true) host.tasks.cancel()
    }

    private fun clear() {
        ui.removeCallbacks(expire)
        active = null
        done=null
        link?.let { host.applicationContext.unbindService(it) }
        link=null
        owner = ""
        code = 0
        host.requests.protectTransfer()
        label = ""
        step = 0
    }

    private fun display(title: String, detail: String, timeout: Long) {
        if (host.isDestroyed || host.isFinishing || occupied) return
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
            if (!a.buildTip.occupied) a.buildTip.clear()
        }
    }

    @Composable fun Status(ink: Color) {
        Column(Modifier.fillMaxWidth().animateContentSize()) {
            if ((!occupied || compiling) && label.isNotBlank()) Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp),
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
