package app.vivy.android

import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.session.MediaSession
import android.media.session.PlaybackState
import org.json.JSONObject
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import java.util.Locale

/** All player calls, focus callbacks and decoder teardown share a single looper. */
private class Playback(host: Main, private val audio: AudioManager, private val file: LocalMediaSource,
                       private val update: (Int, Int, Float, Boolean, Boolean) -> Unit,
                       private val fail: () -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private val thread = HandlerThread("Vivy playback").apply { start() }
    private val io = Handler(thread.looper)
    private var player: MediaPlayer? = null
    @Volatile private var closed = false
    private var ready = false
    private var denied = false
    private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()
    private val request: AudioFocusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(attributes)
        .setOnAudioFocusChangeListener({ change -> if (change < 0) pause() }, io).build()
    private val clock: Runnable = Runnable { deliver() }

    private val control = ViewerControl(host, { io.post(it) }, ::command)
    private var session: MediaSession? = null
    init { control.mount() }

    private fun connect(host: Main) {
        val media = MediaSession(host, "Vivy viewer")
        session = media
        media.setCallback(object : MediaSession.Callback() {
            override fun onPlay() = play()
            override fun onPause() = pause()
        }, io)
        media.isActive = true
    }

    private fun command(action: String): JSONObject {
        val p = player ?: return ViewerControl.error("player_closed")
        if (!ready || !control.active()) return ViewerControl.error("player_not_ready")
        when (action) {
            "play" -> startPlaying(p)
            "pause" -> pausePlaying()
            "status" -> Unit
            else -> return ViewerControl.error("unknown_command")
        }
        val playing = p.isPlaying
        val result = JSONObject().put("playing",playing).put("positionMs",p.currentPosition)
            .put("durationMs",p.duration)
        if (action == "play" && !playing || action == "pause" && playing)
            return result.put("status","unavailable").put("reason",if (denied) "audio_focus_denied" else "state_unconfirmed")
        return result.put("status","ok")
    }

    private fun work(run: () -> Unit) {
        io.post {
            if (!closed) try { run() } catch (_: Exception) { error() }
        }
    }
    private fun error() {
        ready = false
        main.post { if (!closed) { close(); fail() } }
    }
    private fun deliver(): Unit = work {
        val p = player ?: return@work
        if (!ready) return@work
        val pos = p.currentPosition
        val duration = p.duration
        val ratio = if (p.videoHeight > 0) p.videoWidth.toFloat() / p.videoHeight else 1f
        val playing = p.isPlaying
        val noFocus = denied
        val state = if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED
        runCatching {
            session?.setPlaybackState(PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE)
                .setState(state, pos.toLong(), if (playing) 1f else 0f).build())
        }
        main.post { if (!closed) update(pos, duration, ratio, playing, noFocus) }
        io.removeCallbacks(clock)
        if (playing) io.postDelayed(clock, 250)
    }
    fun open(host: Main, surface: Surface?, start: Int, autoplay: Boolean) = work {
        val p = MediaPlayer()
        player = p
        p.setAudioAttributes(attributes)
        if (surface != null) p.setSurface(surface)
        p.setOnErrorListener { _, _, _ -> error(); true }
        p.setOnPreparedListener {
            if (!closed) {
                ready = true
                runCatching { connect(host) }
                if (start > 0) seek(start)
                if (autoplay) play() else deliver()
            }
        }
        p.setOnSeekCompleteListener { deliver() }
        p.setOnCompletionListener {
            audio.abandonAudioFocusRequest(request)
            deliver()
        }
        file.prepare(p)
        p.prepareAsync()
    }
    fun play() = work { if (ready && control.active()) player?.let { startPlaying(it) } }
    private fun startPlaying(p: MediaPlayer) {
        if (p.isPlaying) return
        denied = audio.requestAudioFocus(request) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if (!denied) {
            if (control.active()) p.start() else audio.abandonAudioFocusRequest(request)
        }
        deliver()
    }
    fun pause(): Unit = work { pausePlaying() }
    private fun pausePlaying() {
        if (ready && player?.isPlaying == true) player?.pause()
        audio.abandonAudioFocusRequest(request)
        deliver()
    }
    fun seek(ms: Int) = work {
        if (ready) player?.seekTo(ms.toLong(), MediaPlayer.SEEK_CLOSEST)
    }
    fun close() {
        if (closed) return
        closed = true
        control.unmount()
        io.post {
            io.removeCallbacksAndMessages(null)
            runCatching { audio.abandonAudioFocusRequest(request) }
            runCatching { session?.release() }
            runCatching { player?.release() }
            thread.quitSafely()
        }
    }
}

@Composable internal fun LocalPlayback(host: Main, file: LocalMediaSource, video: Boolean, zh: Boolean,
                                     pauseSignal: Int, prepared: () -> Unit, failure: () -> Unit) {
    fun time(ms: Int) = String.format(Locale.ROOT, "%d:%02d", ms / 60000, ms / 1000 % 60)
    var surface by remember { mutableStateOf<Surface?>(null) }
    var player by remember { mutableStateOf<Playback?>(null) }
    var playing by remember { mutableStateOf(false) }
    var denied by remember { mutableStateOf(false) }
    var duration by remember { mutableIntStateOf(0) }
    var position by remember { mutableIntStateOf(0) }
    var ratio by remember { mutableFloatStateOf(1f) }
    var drag by remember { mutableStateOf<Float?>(null) }
    var visit by remember { mutableStateOf<Long?>(null) }
    var first by remember { mutableStateOf(true) }
    DisposableEffect(host) {
        val life = host.lifecycle
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) visit = host.foregroundEpoch
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                visit = null
                player?.pause()
            }
        }
        life.addObserver(observer)
        onDispose { life.removeObserver(observer) }
    }
    LaunchedEffect(pauseSignal) { if (pauseSignal > 0) player?.pause() }
    DisposableEffect(surface, visit, file) {
        val active = if (visit != null && (!video || surface != null)) {
            Playback(host, host.getSystemService(AudioManager::class.java)!!, file, { pos, length, aspect, live, noFocus ->
                if (length <= 0) failure() else {
                    position = pos.coerceIn(0, length)
                    duration = length
                    ratio = aspect.coerceIn(.05f, 20f)
                    playing = live
                    denied = noFocus
                    prepared()
                }
            }, failure).also {
                player = it
                it.open(host, surface, position, first)
                first = false
            }
        } else null
        onDispose {
            active?.close()
            player = null
            playing = false
        }
    }
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().weight(1f),contentAlignment = Alignment.Center) {
            if (video) AndroidView(factory = { context ->
                SurfaceView(context).apply {
                    holder.addCallback(object : SurfaceHolder.Callback {
                        override fun surfaceCreated(holder: SurfaceHolder) { surface = holder.surface }
                        override fun surfaceChanged(holder: SurfaceHolder, format: Int, w: Int, h: Int) = Unit
                        override fun surfaceDestroyed(holder: SurfaceHolder) { surface = null }
                    })
                }
            }, modifier = Modifier.aspectRatio(ratio))
            else if (duration > 0) Text(time(drag?.toInt() ?: position), color = Color.White,
                style = MaterialTheme.typography.displayMedium)
            if (duration == 0) CircularProgressIndicator(color = Color.White)
        }
        if (denied) Text(if (zh) "其他应用正在使用音频" else "Audio is in use", color = Color.White)
        Slider(value = drag ?: position.toFloat(), onValueChange = { drag = it },
            onValueChangeFinished = { drag?.let { player?.seek(it.toInt()) }; drag = null },
            enabled = duration > 0, valueRange = 0f..duration.coerceAtLeast(1).toFloat(),
            modifier = Modifier.padding(horizontal = 16.dp),
            colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Color.White,
                inactiveTrackColor = Color.DarkGray))
        Row(Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text(time(drag?.toInt() ?: position), color = Color.White)
            Button(onClick = { if (playing) player?.pause() else player?.play() }, enabled = duration > 0,
                colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black)) {
                Text(if (playing) { if (zh) "暂停" else "Pause" } else if (zh) "播放" else "Play")
            }
            Text(time(duration), color = Color.White)
        }
    }
}
