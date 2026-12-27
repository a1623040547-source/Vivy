package app.vivy.android

import org.json.JSONObject

internal object SkillExport {
    fun select(input: JSONObject, export: String): JSONObject {
        if (export == "composition") return input
        val result = JSONObject()
        val root = "application/skills/"
        if (export.startsWith("skill:")) {
            val id = export.removePrefix("skill:")
            require(id.matches(Regex("[a-z][a-z0-9_]{0,30}")))
            val base = "$root$id/"
            require(JSONObject(input.getString(base + "skill.json")).getString("id") == id)
            for (key in input.keys()) if (key.startsWith(base)) result.put(key, input.getString(key))
            return result
        }
        require(export == "release" || export == "candidate")
        val list = JSONObject(input.getString("application/distribution.json")).getJSONArray("skills")
        val ids = (0 until list.length()).map { list.getString(it) }.toSet()
        require(ids.isNotEmpty() && ids.size == list.length())
        for (id in ids) {
            require(id.matches(Regex("[a-z][a-z0-9_]{0,30}")))
            require(JSONObject(input.getString("$root$id/skill.json")).getString("id") == id)
        }
        for (key in input.keys()) {
            if (key == ".skill/skills.json" || key.endsWith("/.skill/skills.json")) continue
            if (key.startsWith(root) && key.removePrefix(root).substringBefore('/') !in ids) continue
            result.put(key, input.getString(key))
        }
        SkillRelations.validate(result)
        return result
    }
}
