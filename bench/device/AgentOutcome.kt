package verification

import org.json.JSONObject

/** Project-owned ui_preview.check fixture. Replay observations without running a tool again. */
fun agentOutcome(data: JSONObject): Boolean {
    val spec = data.getJSONObject("case")
    val run = data.getJSONObject("run")
    for (key in listOf("project","revision","task","model","source")) {
        require(spec.getString(key).isNotBlank())
        if (spec.getString(key) != run.getString(key)) return false
    }
    require(spec.getString("source") in setOf("controlled","recorded","live"))
    val effects = spec.getJSONArray("effects")
    require(effects.length() in 1..128)
    val receipts = run.getJSONArray("receipts")
    val observations = run.getJSONObject("observed")
    val expected = spec.getJSONObject("outcomes")
    require(expected.length()>0)
    val ids = mutableSetOf<String>()
    val calls = mutableSetOf<String>()
    var index = 0
    for(i in 0 until receipts.length()) {
        val event = receipts.getJSONObject(i)
        if(event.getString("task")!=spec.getString("task")) return false
        val call = event.getString("call")
        if(call.isBlank() || !calls.add(call)) return false
        // Only independently confirmed non-effects may be retried.
        when(event.getString("result")) {
            "no_effect" -> continue
            "applied" -> {
                val id = event.getString("id")
                if(id.isBlank() || !ids.add(id) || index>=effects.length()) return false
                val effect = effects.getJSONObject(index++)
                if(effect.getString("action")!=event.getString("action")) return false
                // Match a read-back receipt, not the assistant's completion text.
                if(observations.getString(effect.getString("reference"))!=id) return false
            }
            else -> return false
        }
    }
    if(index!=effects.length()) return false
    return expected.keys().asSequence().all { k ->
        val value=expected.get(k)
        require(value is String || value is Boolean || value is Number)
        observations.has(k) && value==observations.get(k)
    }
}
