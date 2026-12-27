package app.vivy.android

import org.json.JSONObject

/** Relations order assembly, not discovery, permissions or membership in the library. */
internal object SkillRelations {
    @JvmStatic fun validate(source: JSONObject): Map<String, String> {
        val specs = source.keys().asSequence().mapNotNull { key ->
            SkillAssembly.appId(key)?.let { it to JSONObject(source.getString(key)) }
        }.toMap()
        val graph = mutableMapOf<String, List<String>>()
        val replacements = mutableMapOf<String, String>()
        for ((id, spec) in specs) {
            require(!spec.has("composition") || spec.opt("composition") == 1) { "Unsupported composition: $id" }
            val edges = linkedSetOf<String>()
            spec.optJSONArray("members")?.let { a -> repeat(a.length()) { edges.add(a.getString(it)) } }
            if (spec.has("relations")) {
                require(spec.getInt("composition") == 1)
                val entries = spec.getJSONArray("relations")
                val seen = mutableSetOf<String>()
                repeat(entries.length()) { i ->
                    val edge = entries.getJSONObject(i)
                    val kind = edge.getString("kind")
                    require(kind in setOf("depends", "extends", "customizes", "replaces"))
                    val target = edge.getString("skill")
                    val provider = requireNotNull(specs[target]) { "$id requires $target" }
                    val cap = edge.getString("capability")
                    val key = "$target:$cap"
                    require(seen.add("$kind:$key")) { "Duplicate relation: $id $key" }
                    val provided = provider.getJSONArray("provides")
                    require((0 until provided.length()).any { provided.getString(it) == cap }) { "Missing $key" }
                    val version = provider.getString("version")
                    val expected = edge.getString("version")
                    require(version == expected || expected == version.substringBefore('.') + ".x") { "Incompatible $key: $version" }
                    if (kind == "replaces") {
                        require(replacements.put(key, id) == null) { "Conflicting replacement: $key" }
                        val offered = spec.getJSONArray("provides")
                        require((0 until offered.length()).any { offered.getString(it) == cap })
                    }
                    edges.add(target)
                }
            }
            graph[id] = edges.toList()
        }
        SkillAssembly.checkMembers(graph)
        return replacements
    }
}
