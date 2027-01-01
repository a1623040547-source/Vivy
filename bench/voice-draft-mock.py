"""Print the Android QA replacement source. Never overwrite the input in place.

In a disposable test checkout, redirect stdout to a temporary file and move
it to android/app/DraftVoice.kt before building. Use a test device with a
local recognizer. Done should append once to the editable draft. Cancel or
leave Matsumoto and enter Ophelia within eight seconds. Neither draft may
receive the stale callback. No partial, cancelled or final result may send.
"""
from pathlib import Path

source = (Path(__file__).resolve().parents[1] / "android/app/DraftVoice.kt").read_text()
start = source.index("private class LocalDictation")
end = source.index("private enum class VoicePhase")
print(source[:start] + """private class LocalDictation(context: Context) : DraftRecognizer {
    private lateinit var listener: RecognitionListener
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private fun words(text: String) = Bundle().apply {
        putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(text))
    }
    override fun start(listener: RecognitionListener) {
        this.listener = listener
        listener.onReadyForSpeech(null)
        listener.onPartialResults(words("partial only"))
        repeat(80) { index ->
            main.postDelayed({ listener.onRmsChanged((index * 7 % 13).toFloat()) }, 50L * index)
        }
    }
    override fun finish() {
        listener.onEndOfSpeech()
        main.postDelayed({ listener.onResults(words("Blue river")) }, 1500)
    }
    override fun close() {
        main.postDelayed({
            android.util.Log.i("VoiceQATest", "late")
            listener.onResults(words("discard this late result"))
        }, 8000)
    }
}

""" + source[end:], end="")
