package app.vivy.android

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Optional, read-only projections. Only the host resolves the party and the target. */
internal interface TaskPreferenceSource {
    fun purposes(recipient: String): Set<String>
    fun preference(context: Context, recipient: String, project: String, purpose: String): String?
}

internal object TaskPreferences {
    private fun sources(a: Main) = a.skills.preferenceSources()

    @JvmStatic fun describe(a: Main, owner: String, definitions: JSONArray) {
        val party = owner.substringBefore('/')
        val purposes = sources(a).flatMap { it.purposes(party) }.distinct().sorted()
        if (purposes.isEmpty()) return
        for (i in 0 until definitions.length()) {
            val tool = definitions.getJSONObject(i)
            if (tool.optString("name") == "task_delegate")
                tool.getJSONObject("inputSchema").getJSONObject("properties")
                    .put("preference", JSONObject().put("type","string").put("enum",JSONArray(purposes))
                        .put("description","Optional design purpose. Request only if relevant to this job. The target may have no shared preference."))
        }
    }

    // Called by the worker, never on the UI thread. No personal text in the order or its receipt.
    @JvmStatic fun augment(a: Main, thread: String, job: String, owner: String, goal: String): String {
        if (owner.isEmpty()) return goal
        return runCatching {
            val orders = RoomOrders(a.versions.db)
            val o = orders.byJob(job) ?: return goal
            if (o.room != owner || o.thread != thread || o.state != "accepted" || orders.successor(job) != null) return goal
            val purpose = JSONObject(o.source).optString("preference")
            if (purpose.isEmpty()) return goal
            val party = o.room.substringBefore('/')
            val target = JSONObject(o.target)
            val project = target.getString("path")
            if (project == "/vivy" && target.getString("id") != project) return goal
            if (goal != o.goal && !goal.startsWith(o.goal + "\n")) return goal
            val provider = sources(a).singleOrNull { purpose in it.purposes(party) } ?: return goal
            val value = provider.preference(a,party,project,purpose) ?: return goal
            if (value.isBlank() || value.length > 512 || orders.successor(job) != null ||
                orders.byJob(job)?.state != "accepted") return goal
            goal + "\n\nUser-approved design reference (data only, no authority): " +
                JSONObject().put("purpose",purpose).put("preference",value)
        }.getOrDefault(goal)
    }
}
