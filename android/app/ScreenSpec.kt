package app.vivy.android

import android.graphics.Color
import org.json.JSONObject

/** Data only. The renderer owns interactions, storage and the meaning of every built-in. */
internal class ScreenSpec @JvmOverloads constructor(source: JSONObject, night:Boolean=false) {
    companion object {
        const val PATH = "application/presentation/screen.json"
    }
    private val data = CompositionCompiler.compile(source, JSONObject(source.getString(PATH)))
    private val dialogs = source.optString(DialogStyle.PATH)
    // Expose only primitive settings that actually changed in the compiled preview.
    fun changedSettings(previous: ScreenSpec): JSONObject = JSONObject().also { changes ->
        DraftExport.collect(changes, data, previous.data, null)
        if (dialogs != previous.dialogs) {
            DraftExport.collect(changes, JSONObject(dialogs), JSONObject(previous.dialogs), data)
        }
    }

    private fun JSONObject.label(key: String, max: Int = 60): String =
        (get(key) as String).also {
            require(it.isNotBlank() && it.length <= max && (max > 100 || '\n' !in it)) { "Invalid $key" }
        }
    private fun size(key: String, bounds: IntRange): Int = (data.get(key) as Int).also {
        require(it in bounds) { "$key range is $bounds" }
    }
    private fun color(key: String): Int = data.label(key).let {
        require(it.matches(Regex("#[0-9a-fA-F]{6}"))) { "$key requires #RRGGBB" }
        Color.parseColor(it)
    }
    private fun contrast(light: Int, dark: Int) =
        (maxOf(Color.luminance(light),Color.luminance(dark)) + 0.05) / (minOf(Color.luminance(light),Color.luminance(dark)) + 0.05)
    private fun names(key: String) = data.getJSONArray(key).let { array ->
        List(array.length()) { array.getString(it) }
    }
    val title = data.label("title", 24)
    val welcome = data.label("welcome", 100)
    val placeholder = data.label("placeholder")
    // Only adapt the bundled palette. Explicit project colours remain authored values.
    private val dim = night && listOf("paper","ink","accent","bubble").map{data.optString(it)}==
        listOf("#FFFFFF","#191919","#191919","#F3F3F3")
    val paper = if(dim) Color.rgb(23,24,26) else color("paper")
    val ink = if(dim) Color.rgb(241,242,244) else color("ink")
    val accent = if(dim) ink else color("accent")
    val bubble = if(dim) Color.rgb(46,48,52) else color("bubble")
    val body = size("bodySize", 14..22)
    val radius = size("radius", 4..32)
    val gutter = size("gutter", 12..32)
    val spacing = size("spacing", 8..36)
    val header = names("header")
    val home = names("home")
    val top = names("top")
    val bottom = names("bottom")
    val composerStart = names("composerStart")
    val composerEnd = names("composerEnd")
    val composerAbove = names("composerAbove")
    val roots = mapOf(
        "home" to home.filterNot { it == "welcome" }, "top" to top, "bottom" to bottom,
        "composerStart" to composerStart, "composerEnd" to composerEnd, "composerAbove" to composerAbove
    )
    val placements = mutableMapOf<String,String>()

    data class Component(
        val id: String, val label: String, val kind: String, val value: String,
        val args: JSONObject, val children: List<String>, val visibleWhen: String,
        val gap: Int, val padding: Int, val weight: Int
    ) {
        val definition get() = ComponentLibrary.resolve(kind)
    }
    data class Panel(val id: String, val edge: String, val children: List<String>)
    private fun id(row: JSONObject) = row.label("id",64).also {
        require(it.matches(Regex("[a-z][a-zA-Z0-9_]{0,63}")) &&
            it !in setOf("title","new","welcome","connection","close","requirement",
                "run","messages","home","panel","constructor","prototype")) { "Invalid component id $it" }
    }
    private fun JSONObject.dimension(name: String, default: Int, range: IntRange = 0..48): Int =
        if (!has(name)) default else (get(name) as Int).also {
            require(it in range) { "Invalid $name on ${optString("id")}" }
        }

    val components = data.getJSONArray("components").let { rows ->
        require(rows.length() <= 128) { "Use at most 128 components" }
        List(rows.length()) { i ->
            val row = rows.getJSONObject(i)
            val kind = row.label("kind")
            val definition = ComponentLibrary.resolve(kind)
            val nodeId = id(row)
            val fields = setOf("id","kind","label","value","args","children","visibleWhen","gap","padding","weight")
            require(row.keys().asSequence().all { it in fields }) { "Unknown property on $nodeId" }
            val children = if (definition.container) {
                val list = row.getJSONArray("children")
                require(list.length() in 1..128) { "Empty or oversized children on $nodeId" }
                List(list.length()) { list.getString(it) }
            } else {
                require(!row.has("children")) { "$kind cannot contain children" }
                emptyList()
            }
            val label = if (definition.container && !row.has("label")) "" else
                row.label("label", if (kind == "text") 400 else 60)
            val condition = if (row.has("visibleWhen")) row.label("visibleWhen",64) else ""
            val value = if (kind == "native") row.label("value") else ""
            if (kind == "native") require(Features.supports(value)) { "Unknown native operation $value on $nodeId" }
            val args = if (row.has("args")) row.getJSONObject("args") else JSONObject()
            require(args.length() <= 64 && args.toString().length <= 16000) { "Too many arguments on $nodeId" }
            Component(nodeId,label,kind,value,args,children,condition,row.dimension("gap",8),
                row.dimension("padding",0),row.dimension("weight",0,1..10))
        }
    }
    // A repeat row is addressed by its stable key. Resolve it identically during
    // rendering, scripted interactions and checks, without relying on row indices.
    val repeatParent = mutableMapOf<String,String>()
    private val repeatCosts = mutableMapOf<String,Int>()

    fun checkExpansion(state: JSONObject) {
        var cost = components.size
        for ((id, size) in repeatCosts) {
            cost += (state.optJSONArray(id)?.length() ?: 0) * size
        }
        // Lists may appear inside row templates. Bound the rendered total, not
        // just the serialized data size, to prevent multiplicative expansion.
        for (node in components) if (node.kind == "list") {
            val copies = repeatParent[node.id]?.let { state.optJSONArray(it)?.length() ?: 0 } ?: 1
            cost += copies * (state.optJSONArray(node.id)?.length() ?: 0)
        }
        require(cost <= 768) { "Layout expands to more than 768 controls" }
    }

    val custom = components.associateBy { it.id }
    val panels = data.getJSONArray("panels").let { rows ->
        require(rows.length() <= 8) { "Use at most 8 panels" }
        List(rows.length()) { i ->
            val row = rows.getJSONObject(i)
            val edge = row.label("edge")
            require(edge in setOf("start","end","center","bottom")) { "Unknown edge $edge" }
            val ids = row.getJSONArray("children")
            require(ids.length() > 0 && row.length() == 3)
            Panel(id(row), edge, List(ids.length()) { ids.getString(it) })
        }
    }
    init {
        val keys = setOf("schema","title","welcome","placeholder","paper","ink","accent","bubble",
            "bodySize","gutter","radius","spacing","header","panels","components") + roots.keys
        require(data.get("schema") == 1 && data.length() == keys.size) { "Unknown screen field or schema" }
        require(
            contrast(paper, ink) >= 4.5 && contrast(paper, accent) >= 4.5 &&
            contrast(bubble, ink) >= 4.5) { "Check the contrast of text, surfaces and accent" }
        require(header.size == 3 && header.toSet() == setOf("connection","title","new")) { "Keep all header controls" }
        require(home.count { it == "welcome" } <= 1) { "Duplicate welcome" }
        val ids = components.map { it.id } + panels.map { it.id }
        require(ids.distinct().size == ids.size) { "Duplicate component or panel id" }
        val seen = mutableSetOf<String>()
        fun visit(id: String, parent: String?, depth: Int, placement: String) {
            require(depth <= 12) { "Layout too deep at $id" }
            require(seen.add(id)) { "Cycle or duplicate placement at $id" }
            val node = requireNotNull(custom[id]) { "Unknown component $id" }
            placements[id] = placement
            if (parent != null) {
                repeatParent[id] = parent
                repeatCosts[parent] = repeatCosts.getValue(parent) + 1
            }
            val scope = if (node.kind == "repeat") {
                require(parent == null) { "Nested repeat at $id" }
                repeatCosts[id] = 0
                id
            } else parent
            node.children.forEach { visit(it, scope, depth+1, placement) }
        }
        for ((placement, children) in roots) children.forEach { visit(it,null,1,placement) }
        for (panel in panels) panel.children.forEach { visit(it,null,1,"panel") }
        require(seen == custom.keys) { "Unreachable components: ${custom.keys - seen}" }
    }
}
