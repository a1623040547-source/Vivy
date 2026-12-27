package app.vivy.android

import org.json.JSONObject

fun relationCheck(): Boolean {
    fun manifest(id: String, target: String = "", kind: String = "depends", version: String = "1.x"): String {
        val spec = JSONObject().put("id", id).put("version", "1.2.0").put("composition", 1)
            .put("provides", org.json.JSONArray().put("face"))
        if (target.isNotEmpty()) spec.put("relations", org.json.JSONArray().put(JSONObject().put("skill", target)
            .put("kind", kind).put("capability", "face").put("version", version)))
        return spec.toString()
    }
    fun test(vararg items: String) = runCatching {
        val source = JSONObject()
        for (item in items) source.put("application/skills/${JSONObject(item).getString("id")}/skill.json", item)
        SkillRelations.validate(source)
    }
    val base = manifest("base")
    check(test(JSONObject(base).put("composition", "1").toString()).isFailure)
    check(test(JSONObject(base).put("composition", 2).toString()).isFailure)
    val alt = manifest("alt", "base", "replaces")
    check(test(base, alt).getOrThrow()["base:face"] == "alt")
    check(test(alt).isFailure && test(base, alt, manifest("other", "base", "replaces")).isFailure)
    check(test(base, manifest("a", "base", version = "2.x")).isFailure)
    check(test(manifest("a", "b"), manifest("b", "a")).isFailure)
    return test(base, manifest("style", "base", "customizes")).isSuccess
}
