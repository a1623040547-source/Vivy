package app.vivy.android

import java.io.ByteArrayInputStream
import java.net.SocketException
import java.net.SocketTimeoutException
import java.util.function.Function
import org.json.JSONArray
import org.json.JSONObject

/** One installed codec, synthetic transport, virtual retry clock. No dispatch or credentials. */
internal class ModelStreamFixture : Function<JSONObject, JSONObject> {
    private var retry = ModelFailure.Retry()
    private var now = 0L

    override fun apply(step: JSONObject): JSONObject {
        val end = step.optString("end", "eof")
        val names = step.optJSONArray("tools") ?: JSONArray()
        val allowed = (0 until names.length()).map { names.getString(it) }.toSet()
        val input = object : ByteArrayInputStream(step.getString("wire").toByteArray()) {
            override fun read(buffer: ByteArray, off: Int, len: Int): Int {
                if (available() == 0 && len > 0) when (end) {
                    "timeout" -> throw SocketTimeoutException()
                    "disconnect" -> throw SocketException()
                }
                return super.read(buffer, off, minOf(3, len))
            }
        }
        val progress = JSONArray()
        val result = JSONObject().put("progress", progress)
        return try {
            val message = ModelAdapter.stream(input, false, allowed) { progress.put(it) }
                .getJSONArray("choices").getJSONObject(0).getJSONObject("message")
            retry = ModelFailure.Retry()
            result.put("message", message)
        } catch (problem: Exception) {
            val error = ModelFailure.classify(problem)
            val again = retry.scheduleRoom(error, now, true)
            val delay = if (again) retry.remaining(now) else 0L
            if (delay > 0) ModelFailure.Retry.await(delay, { now }, { true }) { now += it }
            result.put("error", error.code).put("retry", again).put("delayMs", delay)
        }
    }
}
