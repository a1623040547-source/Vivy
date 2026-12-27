package app.vivy.android

import org.json.JSONObject
import org.json.JSONArray

fun workspaceSourceCheck(): Boolean {
    val origin = JSONObject().put("id", "source").put("revision", "1")
    val active = JSONObject(origin.toString())
    check(WorkspaceAccess.sameOrigin(origin, active))
    check(!WorkspaceAccess.sameOrigin(origin, active.put("revision", "2")))
    check(!WorkspaceAccess.sameOrigin(origin, active.put("revision", "1").put("unavailable", true)))
    val task = JSONObject().put("taskId", "t")
    fun allowed(chat: String = "a", id: String = "t", full: Boolean = true,
                plan: Boolean = false, write: Boolean = true) =
        WorkspaceAccess.current(chat, id, "a", task, full, plan, write)
    check(allowed() && !allowed(chat = "b") && !allowed(id = "previous"))
    check(!allowed(full = false) && !allowed(plan = true) && allowed(plan = true, write = false))
    for (flag in listOf("readOnly", "planMode", "draftQuestion")) {
        task.put(flag, true)
        check(!allowed())
        task.remove(flag)
    }
    var saved = JSONObject().put("a", "first\nsecond")
    fun run(action: String, args: JSONObject = JSONObject()): JSONObject {
        val copy = JSONObject(saved.toString())
        val result = ProjectSnapshot.operate(copy, "v1", args.put("action", action), { it in setOf("a", "b") }, setOf("a"))
        if (action == "edit") saved = copy
        return result
    }
    fun edit(vararg steps: String, rev: String = "v1") = run("edit", JSONObject().put("revision", rev)
        .put("changes", JSONArray(steps.map { JSONObject(it) })))
    val write = "{op:write,path:b,body:new}"
    check(run("list").getJSONArray("files").getString(0) == "a")
    check(run("search", JSONObject().put("query", "second")).getJSONArray("matches").getJSONObject(0).getInt("line") == 2)
    check(runCatching { edit(write, rev = "old") }.isFailure)
    check(runCatching { edit(write, "{op:remove,path:a}") }.isFailure)
    check(runCatching { edit("{op:write,path:c,body:no}") }.isFailure)
    check(!saved.has("b"))
    edit(write, "{op:patch,path:a,find:second,replace:changed}")
    check(run("read", JSONObject().put("path", "a").put("offset", 6)).getString("body") == "changed")
    edit("{op:remove,path:b}")
    return !saved.has("b") && saved.length() == 1
}
