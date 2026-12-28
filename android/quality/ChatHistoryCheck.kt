package app.vivy.android

import org.json.JSONArray
import org.json.JSONObject

fun chatHistoryCheck(): Boolean {
    val url = "data:image/png;base64," + "A".repeat(628000)
    val image = JSONObject().put("type", "input_image").put("image_url", url).put("detail", "high")
    val text = JSONObject().put("type", "input_text").put("text", "preview")
    val parts = JSONArray().put(text).put(image)
    val messages = JSONArray()
    val history = ChatHistory(messages)
    history.receipt(JSONObject().put("call_id", "a").put("output", parts))
    history.receipt(JSONObject().put("call_id", "b").put("output", "done"))
    history.flush()
    history.flush()
    val visual = messages.getJSONObject(2).getJSONArray("content")
    val next = JSONArray().put(image)
    history.receipt(JSONObject().put("call_id", "c").put("output", next))
    history.flush()
    val imageOnly = messages.getJSONObject(4).getJSONArray("content")
    val user = ChatHistory.user(parts) as JSONArray
    return messages.length() == 5 && messages.getJSONObject(0).getString("content") == "preview\n[Image attached]" &&
        messages.getJSONObject(3).getString("content") == "[Image attached]" &&
        imageOnly.length() == 2 && imageOnly.getJSONObject(0).getString("text").endsWith("call_id: c") &&
        imageOnly.getJSONObject(1).getJSONObject("image_url").getString("url") == url &&
        messages.getJSONObject(1).getString("tool_call_id") == "b" &&
        messages.getJSONObject(2).getString("role") == "user" &&
        visual.getJSONObject(0).getString("text").endsWith("call_id: a") &&
        visual.getJSONObject(1).getJSONObject("image_url").getString("url") == url &&
        user.getJSONObject(1).getJSONObject("image_url").getString("detail") == "high" &&
        ChatHistory.user(JSONArray().put(text)) == "preview" && !image.has("text")
}
