package app.vivy.android

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

internal data class InstalledSkill(
    val id: String, val version: String, val name: String, val description: String,
    val starter: String, val icon: String?, val actions: List<String>,
    val tools: List<String>, val scripts: List<String>, val agentGuide: String,
    val resources: Map<String,String>, val actionSpecs: JSONObject, val binding: String, val extensions: List<TextAction>,
    val members:List<String> = emptyList(), val pages:List<String> = emptyList(),
    val hostTools:List<String> = emptyList(),val requires:List<String> = emptyList(), val home:String="overview",
    val visible:Boolean=true
) {
    val workspace get() = WorkspacePath.HOST + "/application/skills/" + id
    fun manifest(): JSONObject = JSONObject().put("id", id).put("version", version)
        .put("name", name).put("description", description).put("workspace",workspace)
        .put("members",JSONArray(members)).put("hostTools",JSONArray(hostTools)).put("requires",JSONArray(requires))
        .put("actions", JSONArray(actions)).put("tools", JSONArray(tools)).put("scripts", JSONArray(scripts))
        .put("resources",JSONObject(resources)).put("agentGuide", agentGuide).put("actionSpecs", actionSpecs)
}

internal fun interface SkillSource {
    fun installed(): List<InstalledSkill>
}

internal class LiveSkillSource(private val host: Main) : SkillSource {
    private val svg = Regex("[a-zA-Z0-9_-]{1,48}[.]svg")
    private var revision: JSONObject? = null
    private var chinese = false
    private var cached: List<InstalledSkill> = emptyList()

    private fun digest(source: JSONObject, base: String): String {
        val hash = MessageDigest.getInstance("SHA-256")
        for (path in source.keys().asSequence().filter { it.startsWith(base) }.sorted()) {
            for (text in listOf(path, source.getString(path))) {
                val bytes = text.toByteArray()
                hash.update(java.nio.ByteBuffer.allocate(4).putInt(bytes.size).array())
                hash.update(bytes)
            }
        }
        return android.util.Base64.encodeToString(hash.digest(), android.util.Base64.NO_WRAP)
    }

    override fun installed(): List<InstalledSkill> {
        val source = host.versions.live
        val zh = host.resources.configuration.locales[0].language == "zh"
        if (revision === source && chinese == zh) return cached
        val next = source.keys().asSequence().sorted().mapNotNull { path ->
            val id = SkillAssembly.appId(path) ?: return@mapNotNull null
            val root = "application/skills/$id/"
            runCatching {
                val entry = JSONObject(source.getString(path))
                val schema = entry.getInt("schema")
                require(id != "constructor" && entry.getString("id") == id && (schema == 1 ||
                    (schema == 2 && entry.getInt("hostApi") == 1)))
                fun label(key: String): String {
                    val text = entry.optString(key).trim()
                    return if (zh) entry.optString(key + "Zh").trim().ifBlank { text } else text
                }
                val name = label("name")
                require(name.isNotEmpty())
                val icon = entry.optString("icon").takeIf(svg::matches)?.let { source.optString(root + it) }
                val binding = digest(source, root)
                val native = if (schema == 2 && entry.optString("runtime") == "compiled") {
                    requireNotNull(host.skills.module(id))
                } else null
                val actions = entry.optJSONArray("actions") ?: JSONArray()
                val names = List(actions.length()) { actions.getString(it) }.distinct()
                val active = names.filter { native?.actions?.contains(it) == true }
                val specs = JSONObject()
                for (action in active) specs.put(action,entry.optJSONObject("actionSpecs")?.optJSONObject(action))
                val refs = entry.optJSONObject("resources") ?: JSONObject()
                val docs = refs.keys().asSequence().associateWith { key ->
                    val file = refs.getString(key)
                    require(file.matches(Regex("""(?:[\w-]{1,48}/){0,3}[\w-]{1,48}[.]json""")))
                    JSONObject(source.getString(root + file)).getString("description")
                }
                fun namesOf(a:JSONArray?)=List(a?.length()?:0){a!!.getString(it)}
                InstalledSkill(id, entry.getString("version"), name, label("description"),
                    label("starter"), icon, active,
                    entry.optJSONObject("tools")?.keys()?.asSequence()?.sorted()?.toList().orEmpty(),
                    entry.optJSONObject("scripts")?.keys()?.asSequence()?.sorted()?.toList().orEmpty(),
                    label("agentGuide"), docs, specs, binding, TextAction.parse(entry,source,zh,binding),
                    namesOf(entry.optJSONArray("members")),namesOf(entry.optJSONObject("ui")?.optJSONArray("pages")),
                    namesOf(entry.optJSONArray("hostTools")),namesOf(entry.optJSONArray("requires")),
                    entry.optJSONObject("ui")?.optString("home","overview") ?: "overview", entry.opt("ui") != false)
            }.getOrNull()
        }.toList()
        cached = next
        revision = source
        chinese = zh
        return next
    }
}

internal class SkillLibrary(private val host: Main, private val source: SkillSource = LiveSkillSource(host)) {
    var revision by mutableIntStateOf(0)
        private set

    fun installed() = source.installed()
    fun bindings(): JSONObject = JSONObject().apply {
        for (entry in installed()) put(entry.id, entry.binding)
    }

    fun forTurn(): List<InstalledSkill> {
        val pinned = if (host.running) host.task.optJSONObject("skillBindings") else null
        return installed().filter { pinned == null || it.binding == pinned.optString(it.id) }
    }

    fun directory():JSONArray {
        val chosen=if(host.running)host.task.optJSONArray("attachedSkills") else attached()
        val ids=List(chosen?.length()?:0){chosen!!.optString(it)}.toSet()
        return JSONArray(forTurn().map { it.manifest().put("selected",it.id in ids) })
    }
    fun catalog() = JSONArray(forTurn().map { it.manifest() })
    private var selection: Set<String> = emptySet()

    fun restoreSelection(text: String) {
        val saved = runCatching { JSONArray(text) }
            .getOrElse { JSONArray() }
        selection = List(saved.length()) { saved.optString(it) }.toSet()
    }

    fun selected(entries: List<InstalledSkill>): Set<String> {
        return entries.filter { it.visible }.map { it.id }.filterTo(linkedSetOf(), selection::contains)
    }

    fun attached() = JSONArray(selected(installed()))

    fun setAttached(id: String, enabled: Boolean) {
        val all = installed()
        require(all.any { it.id == id })
        val before = selected(all)
        val after = if (enabled) before + id else before - id
        if (before == after) return
        host.versions.put("skills.attached", JSONArray(after).toString())
        selection = after
        revision++
    }
}
