package app.vivy.android

import java.util.function.Function
import org.json.JSONObject

@Suppress("UNCHECKED_CAST")
fun receiptProbe(data: JSONObject): Boolean {
    val next = data.get("_fixture") as Function<String, JSONObject>
    val failures = data.getJSONArray("expectedErrors")
    for (i in 0 until failures.length()) {
        val failed = next.apply("model")
        if (failed.has("message") || failed.optString("error") != failures.getString(i) ||
            !failed.getBoolean("retry")) return false
    }
    val calls = next.apply("model").getJSONObject("message").getJSONArray("tool_calls")
    if (calls.length() != 1) return false
    val call = calls.getJSONObject(0)
    val function = call.getJSONObject("function")
    val asset = data.getString("asset")
    if (function.getString("name") != data.getString("tool") ||
        JSONObject(function.getString("arguments")).getString("asset") != asset) return false
    val service = next.apply("response")
    if (service.getInt("status") != 200) return false
    val receipt = JSONObject(service.getString("body"))
    if (!receipt.getBoolean("ok") || receipt.getString("id") != call.getString("id") ||
        receipt.getString("asset") != asset) return false
    val answer = next.apply("model")
    val message = answer.getJSONObject("message")
    val deltas = answer.getJSONArray("progress")
    val visible = (0 until deltas.length()).joinToString("") { deltas.getString(it) }
    return !message.has("tool_calls") && visible == message.getString("content") &&
        visible == data.getString("expectedReply")
}
