package app.vivy.android

import org.json.JSONArray
import org.json.JSONObject
import java.util.ArrayDeque

/**
 * An optional business rule is a pure function update({data, state, messages, event}).
 * Return only changed fields: data (persistent), state (bindings), draft, messages.
 * No Android objects or bridge enter the isolated evaluation. Render only in Compose.
 */
internal class Behavior(private val screen: ChatScreen, source: JSONObject) {
    companion object { const val PATH = "application/behavior/update.js" }
    private val host = screen.host
    private val script = source.optString(PATH)
    private val inputs = ArrayDeque<JSONObject>()
    val pending get() = inputs.isNotEmpty()
    private var job: java.util.concurrent.Future<*>? = null

    fun dispose() {
        job?.cancel(true)
        job = null
        inputs.clear()
    }

    fun submit(type: String, id: String = "", value: String = "", key: String = "") {
        if (!screen.current()) return
        if (script.isBlank()) {
            if (type == "start") screen.ready()
            return
        }
        if (type == "input" && inputs.size > 1) {
            val last = inputs.last.getJSONObject("event")
            if (last.optString("type") == type && last.optString("id") == id && last.optString("key") == key)
                inputs.removeLast()
        }
        if (inputs.size >= 24) {
            screen.failed("Too many pending UI events")
            return
        }
        val event = JSONObject().put("type",type).put("id",id).put("value",value)
        if (key.isNotEmpty()) event.put("key",key)
        inputs.add(JSONObject().put("event",event).put("messages",screen.messages))
        if (inputs.size == 1) evaluate()
    }

    private fun evaluate() {
        val input = inputs.first.put("data",screen.data()).put("state",screen.bindings)
        val encoded = JSONObject.quote(input.toString())
        val task = "(()=>{'use strict';\n$script\n;return JSON.stringify(update(JSON.parse($encoded)))})()"
        // Share the single Android isolate slot with local tools. Never block the UI thread.
        job = host.io.submit {
            val result = runCatching {
                check(host.local.available()) { "No isolated runtime on this device" }
                val output = host.local.evaluate(task)
                require(output.length <= 320000) { "Behavior result too large" }
                JSONObject(output)
            }
            host.runOnUiThread {
                if (!screen.current()) return@runOnUiThread
                job = null
                val submitted = inputs.removeFirst()
                val type = submitted.getJSONObject("event").getString("type")
                result.mapCatching { apply(it, type, submitted.getJSONArray("messages")) }.onFailure {
                    inputs.clear()
                    screen.failed(it.message?.take(220) ?: "Invalid behavior result")
                    return@runOnUiThread
                }
                if (type == "start") screen.ready()
                if (pending) evaluate()
            }
        }
    }

    private fun apply(result: JSONObject, type: String, submitted: JSONArray) {
        require(result.keys().asSequence().all { it in setOf("state","data","messages","draft") })
        val state = if (result.has("state")) result.getJSONObject("state") else null
        val data = if (result.has("data")) result.getJSONObject("data") else null
        val draft = if (result.has("draft")) result.get("draft") as String else null
        val messages = if (result.has("messages")) result.getJSONArray("messages") else null
        if (state != null) {
            // Don't let an older async update erase newer typing or reopen a
            // dismissed panel while its close event is waiting in the queue.
            for (pending in inputs) {
                val event = pending.getJSONObject("event")
                when (event.getString("type")) {
                    "input" -> {
                        val tag = event.getString("id") +
                            if (event.has("key")) "[${event.getString("key")}]" else ""
                        state.put(tag,event.getString("value"))
                    }
                    "close" -> state.put("panel","")
                }
            }
            require(state.toString().length <= 64000)
            val panel = state.optString("panel")
            require(panel.isEmpty() || screen.spec.panels.any { it.id == panel }) { "Unknown panel $panel" }
            screen.spec.checkExpansion(state)
            for (item in screen.spec.components) if (state.has(item.id)) {
                if (item.kind == "list" || item.kind == "repeat") {
                    val rows = state.getJSONArray(item.id)
                    require(rows.length() <= 250)
                    val keys = mutableSetOf<String>()
                    for (i in 0 until rows.length()) {
                        val row = rows.getJSONObject(i)
                        if (item.kind == "list") {
                            require(row.getString("label").length <= 500 && row.getString("key").length <= 100)
                        } else {
                            val key = row.get("key") as String
                            require(key.length in 1..100 && key.all { it.isLetterOrDigit() || it in "._-" }
                                && keys.add(key)) { "Invalid or duplicate key in ${item.id}" }
                        }
                    }
                } else if (!item.definition.container) {
                    require(state.get(item.id) is String && state.getString(item.id).length <= 4000)
                }
            }
        }
        if (messages != null) {
            require(type in setOf("start","click","new") && messages.toString().length <= 90000 && messages.length() <= 60)
            for (i in 0 until messages.length()) {
                val msg = messages.getJSONObject(i)
                require(msg.length() == 2 && msg.getString("role") in setOf("user","assistant") &&
                    msg.get("text") is String)
            }
        }
        if (draft != null) require(draft.length <= 4000 && type == "click")
        // Echoing the input of an async click must never undo a reply that arrived meanwhile.
        val replacement = messages?.takeUnless {
            it.toString() == submitted.toString() || it.toString() == screen.messages.toString()
        }
        if (replacement != null && type == "click" && !screen.trial) {
            if (!host.sessions.available()) return
            val before = host.thread
            host.sessions.importTranscript(replacement)
            if (host.thread == before) return
            if (data != null) host.versions.store(data, false)
            if (draft != null) host.versions.put("composer", draft)
            host.sessions.restore()
            host.sessions.changed()
            host.restart()
            return
        }
        if (data != null) screen.store(data)
        if (state != null) screen.bindings = state
        if (replacement != null && screen.trial) screen.replace(replacement)
        if (draft != null) screen.draft = draft
    }
}
