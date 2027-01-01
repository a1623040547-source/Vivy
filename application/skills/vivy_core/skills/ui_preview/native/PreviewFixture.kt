package app.vivy.android

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.function.Function

/** Explicit dependencies for one trusted test adapter. Never intercept a process or device API. */
internal class PreviewFixture(
    script: JSONArray,
    private val stream: Function<JSONObject, JSONObject>? = null
) : Function<String, JSONObject> {
    private val steps = List(script.length().also { require(it in 1..32) }) { index ->
        val step = script.getJSONObject(index)
        val allowed = when (step.getString("kind")) {
            "network", "storage" -> emptySet()
            "model" -> {
                require(stream != null && step.get("wire") is String && step.getString("wire").length <= 8192)
                require(!step.has("end") || step.getString("end") in setOf("eof", "timeout", "disconnect"))
                if (step.has("tools")) {
                    val names = step.getJSONArray("tools")
                    require(names.length() <= 64 && (0 until names.length()).all { names.get(it) is String })
                }
                setOf("wire", "tools", "end")
            }
            "response" -> {
                require(step.get("status") is Number && step.getInt("status") in 100..599 && step.get("status").toString().toIntOrNull()!=null)
                require(!step.has("body") || (step.get("body") is String && step.getString("body").length <= 4096))
                setOf("status", "body")
            }
            "clock" -> {
                require(step.get("nowMs") is Number && (step.get("nowMs").toString().toLongOrNull() ?: -1) >= 0)
                setOf("nowMs")
            }
            "lifecycle" -> {
                require(step.getString("event") in setOf("start","resume","pause","stop","destroy","recreate"))
                setOf("event")
            }
            else -> error("Unknown fixture kind at $index")
        }
        require(step.keys().asSequence().all { it == "kind" || it in allowed })
        JSONObject(step.toString())
    }
    private var next = 0
    private var mismatch = false

    @Synchronized override fun apply(kind: String): JSONObject {
        val step = steps.getOrNull(next)
        if (step == null || step.getString("kind") != kind || mismatch) {
            mismatch = true
            error("Unexpected fixture call at $next")
        }
        next++
        return when (kind) {
            "model" -> stream!!.apply(step)
            "network" -> throw IOException("Offline (test)")
            "storage" -> throw IOException("No space left on device (test)")
            else -> step
        }
    }

    @Synchronized fun report() = JSONObject().put("planned", steps.size).put("consumed", next)
        .put("matched", !mismatch && next == steps.size)

    companion object {
        fun options(input: JSONObject): JSONObject? {
            val data = input.optJSONObject("data") ?: return null
            if (!data.has("_verification")) return null
            val options = data.getJSONObject("_verification")
            require(options.keys().asSequence().all { it == "sample" || it == "faults" })
            require(!options.has("sample") || options.get("sample") is Boolean)
            require(options.has("faults") || options.optBoolean("sample"))
            require(!data.has("_fixture"))
            data.remove("_verification")
            return options
        }
    }
}
