package app.vivy.android

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.delay
import java.util.Locale

/** Only final text may leave this foreground session. No submission or audio storage. */
internal interface DraftRecognizer {
    fun start(listener: RecognitionListener)
    fun finish()
    fun close()
}

private class LocalDictation(private val context: Context) : DraftRecognizer {
    private var speech: SpeechRecognizer? = null
    override fun start(listener: RecognitionListener) {
        check(Build.VERSION.SDK_INT >= 31)
        val engine = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        speech = engine
        engine.setRecognitionListener(listener)
        engine.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        })
    }
    override fun finish() { speech?.stopListening() }
    override fun close() {
        val engine = speech ?: return
        speech = null
        try { engine.cancel() } finally { engine.destroy() }
    }
}

private enum class VoicePhase { Idle, Permission, Starting, Listening, Finishing }

@Composable
internal fun hasDictation(host: Main): Boolean = remember(host) {
    Build.VERSION.SDK_INT >= 31 &&
        runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(host) }.getOrDefault(false)
}

@Composable
internal fun VoiceDraftButton(host: Main, owner: Any, draft: String, limit: Int, ink: Color,
                             enabled: Boolean, current: () -> Boolean, edit: (String) -> Unit) {
    if (!hasDictation(host)) return
    key(owner) {
        val text by rememberUpdatedState(draft)
        val valid by rememberUpdatedState(current)
        val write by rememberUpdatedState(edit)
        var phase by remember { mutableStateOf(VoicePhase.Idle) }
        var active by remember { mutableStateOf<DraftRecognizer?>(null) }
        var original by remember { mutableStateOf("") }
        fun cancel() {
            val old = active
            active = null
            phase = VoicePhase.Idle
            runCatching { old?.close() }
        }
        fun fail(message: String) {
            cancel()
            if (valid()) host.message(message)
        }
        val denied = host.getString(R.string.vi_dictation_denied)
        val failure = host.getString(R.string.vi_dictation_failure)
        val language = host.getString(R.string.vi_dictation_language)
        val silence = host.getString(R.string.vi_dictation_silence)
        val mismatch = host.getString(R.string.vi_dictation_mismatch)
        val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            if (phase == VoicePhase.Permission) {
                if (it) phase = VoicePhase.Starting else fail(denied)
            }
        }
        DisposableEffect(host) {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_STOP) cancel()
            }
            host.lifecycle.addObserver(observer)
            onDispose { host.lifecycle.removeObserver(observer); cancel() }
        }
        LaunchedEffect(phase, enabled, draft) {
            if (phase == VoicePhase.Idle) return@LaunchedEffect
            if (!enabled || !valid()) { cancel(); return@LaunchedEffect }
            if (draft != original) { fail(mismatch); return@LaunchedEffect }
            if (phase == VoicePhase.Permission) return@LaunchedEffect
            if (phase == VoicePhase.Starting && active == null) {
                val engine = LocalDictation(host)
                active = engine
                try {
                    engine.start(object : RecognitionListener {
                        override fun onReadyForSpeech(params: Bundle?) {
                            if (active === engine && phase == VoicePhase.Starting) phase = VoicePhase.Listening
                        }
                        override fun onEndOfSpeech() {
                            if (active === engine) phase = VoicePhase.Finishing
                        }
                        override fun onError(error: Int) {
                            if (active !== engine) return
                            fail(when (error) {
                                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> denied
                                SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE, SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> language
                                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> silence
                                else -> failure
                            })
                        }
                        private var segments = ""
                        private fun transcript(result: Bundle?) =
                            result?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                                ?.firstOrNull()?.trim().orEmpty()

                        override fun onSegmentResults(segmentResults: Bundle) {
                            if (active !== engine) return
                            segments = VoiceText.append(segments, transcript(segmentResults))
                            if (segments.length > limit) fail(host.getString(R.string.vi_dictation_limit, limit))
                        }
                        override fun onEndOfSegmentedSession() = commit(segments)
                        override fun onResults(results: Bundle?) = commit(transcript(results).ifEmpty { segments })
                        private fun commit(spoken: String) {
                            if (active !== engine) return
                            if (!valid()) { cancel(); return }
                            if (text != original) { fail(mismatch); return }
                            if (spoken.isEmpty()) { fail(silence); return }
                            val next = VoiceText.append(original, spoken)
                            if (next.length > limit) {
                                fail(host.getString(R.string.vi_dictation_limit, limit))
                                return
                            }
                            cancel()
                            write(next)
                        }
                        override fun onBeginningOfSpeech() {}
                        override fun onRmsChanged(rmsdB: Float) {}
                        override fun onBufferReceived(buffer: ByteArray?) {}
                        override fun onPartialResults(partialResults: Bundle?) {}
                        override fun onEvent(eventType: Int, params: Bundle?) {}
                    })
                } catch (_: SecurityException) { fail(denied) }
                  catch (_: Exception) { fail(failure) }
            }
            delay(if (phase == VoicePhase.Listening) 60000L else 10000L)
            if (phase != VoicePhase.Idle) fail(failure)
        }
        IconButton(enabled=enabled && phase == VoicePhase.Idle, onClick={
            if (valid()) {
                original = draft
                if (host.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
                    phase = VoicePhase.Starting
                else {
                    phase = VoicePhase.Permission
                    try { permission.launch(Manifest.permission.RECORD_AUDIO) }
                    catch (_: Exception) { fail(denied) }
                }
            }
        }, modifier=Modifier.size(48.dp).semantics { contentDescription=host.getString(R.string.vi_dictation_name) }) {
            Canvas(Modifier.size(22.dp)) {
                val c = if (enabled) ink else ink.copy(alpha=.35f)
                val u = size.width/24
                drawRoundRect(c, Offset(9*u,2*u),Size(6*u,13*u),CornerRadius(3*u),style=Stroke(1.8f*u))
                drawArc(c,0f,180f,false,Offset(5*u,4*u),Size(14*u,14*u),style=Stroke(1.8f*u,cap=StrokeCap.Round))
                drawLine(c,Offset(12*u,18*u),Offset(12*u,22*u),1.8f*u,StrokeCap.Round)
            }
        }
        if (phase != VoicePhase.Idle && phase != VoicePhase.Permission) {
            AlertDialog(onDismissRequest=::cancel, title={Text(when (phase) {
                VoicePhase.Listening -> host.getString(R.string.vi_dictation_listening)
                VoicePhase.Finishing -> host.getString(R.string.vi_dictation_finishing)
                else -> host.getString(R.string.vi_dictation_starting)
            })}, confirmButton={
                if (phase == VoicePhase.Listening) TextButton(onClick={
                    phase = VoicePhase.Finishing
                    try { active?.finish() } catch (_: Exception) { fail(failure) }
                }) { Text(host.getString(R.string.vi_dictation_done)) }
            }, dismissButton={TextButton(onClick=::cancel) { Text(host.getString(R.string.vi_dictation_cancel)) }})
        }
    }
}
