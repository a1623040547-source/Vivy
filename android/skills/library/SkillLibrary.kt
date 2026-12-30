package app.vivy.android

import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

internal data class InstalledSkill(
    val id: String, val version: String, val name: String, val description: String,
    val global: Boolean, val icon: String?, val actions: List<String>,
    val tools: List<String>, val scripts: List<String>, val agentGuide: String,
    val resources: Map<String,String>, val actionSpecs: JSONObject, val binding: String, val extensions: List<TextAction>,
    val members:List<String> = emptyList(), val pages:List<String> = emptyList(),
    val hostTools:List<String> = emptyList(),val requires:List<String> = emptyList(), val home:String="overview",
    val visible:Boolean=true, val rootOnly:Boolean=false, val minApi:Int=1,
    val entrySpecs:JSONObject=JSONObject(), val portable:Boolean=false,
    val dependencies:Map<String,String> = emptyMap(), val application:Boolean=false, val root:String, val searchAliases:String=""
) {
    val workspace get() = WorkspacePath.HOST + "/" + root.removeSuffix("/")
    fun manifest(): JSONObject = JSONObject().put("id", id).put("version", version)
        .put("name", name).put("description", description).put("workspace",if (portable) null else workspace)
        .put("members",JSONArray(members)).put("hostTools",JSONArray(hostTools)).put("requires",JSONArray(requires))
        .put("actions", JSONArray(actions)).put("tools", JSONArray(tools)).put("scripts", JSONArray(scripts))
        .put("entrySpecs",entrySpecs).put("resources",JSONObject(resources)).put("agentGuide", agentGuide).put("actionSpecs", actionSpecs)
}

internal fun interface SkillSource {
    fun installed(): List<InstalledSkill>
}

internal class LiveSkillSource(private val host: Main) : SkillSource {
    private var revision: JSONObject? = null
    private var installedData: RuntimePackages? = null
    private var chinese = false
    private var cached: List<InstalledSkill> = emptyList()

    private fun digest(source: JSONObject, base: String): String {
        val hash = MessageDigest.getInstance("SHA-256")
        for (path in source.keys().asSequence().filter { SkillAssembly.owns(base,it) }.sorted()) {
            for (text in listOf(path, source.getString(path))) {
                val bytes = text.toByteArray()
                hash.update(java.nio.ByteBuffer.allocate(4).putInt(bytes.size).array())
                hash.update(bytes)
            }
        }
        return android.util.Base64.encodeToString(hash.digest(), android.util.Base64.NO_WRAP)
    }

    @Synchronized override fun installed(): List<InstalledSkill> {
        val live = host.versions.live
        val packages = host.skills.library.shelf.snapshot()
        val zh = host.resources.configuration.locales[0].language == "zh"
        if (revision === live && installedData === packages && chinese == zh) return cached
        val installedRoots = SkillAssembly.roots(live.keys())
        // An older portable copy cannot shadow a newly shipped host identity.
        val roots = SkillAssembly.roots(packages.active.keys()) + installedRoots
        val next = roots.toSortedMap().mapNotNull { (id,root) ->
            val path = root + "skill.json"
            val source = if (id in installedRoots) live else packages.active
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
                val icon = skillArtwork(root) { source.optString(it) }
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
                    require(!file.startsWith("skills/") && file.matches(Regex("""(?:[\w-]{1,48}/){0,3}[\w-]{1,48}[.]json""")))
                    JSONObject(source.getString(root + file)).getString("description")
                }
                val entries = JSONObject()
                for (kind in listOf("tools","scripts")) {
                    val definitions = entry.optJSONObject(kind) ?: continue
                    for (name in definitions.keys()) {
                        val file = definitions.getString(name)
                        require(!file.startsWith("skills/") && file.matches(Regex("""(?:[\w-]{1,48}/){0,3}[\w-]{1,48}[.]json""")))
                        val data = JSONObject(source.getString(root + file))
                        entries.put(name,JSONObject().put("description",data.getString("description"))
                            .put("inputs",data.getJSONObject("inputs")))
                    }
                }
                fun namesOf(a:JSONArray?)=List(a?.length()?:0){a!!.getString(it)}
                // Resolve identities once per immutable catalog. A source upgrade may
                // have replaced an originally portable provider with a different release.
                val dependencies = RuntimePackages.pins(entry).associate { pin ->
                    val provider = packages.records.optJSONObject(pin.id)
                    val matches = pin.url.isEmpty() || (provider != null &&
                        pin.id !in installedRoots && pin.matches(provider))
                    pin.id to if (matches) pin.version else ""
                }
                InstalledSkill(id, entry.getString("version"), name, label("description"),
                    entry.optString("scope") == "host", icon, active,
                    entry.optJSONObject("tools")?.keys()?.asSequence()?.sorted()?.toList().orEmpty(),
                    entry.optJSONObject("scripts")?.keys()?.asSequence()?.sorted()?.toList().orEmpty(),
                    label("agentGuide"), docs, specs, binding, TextAction.parse(entry,source,zh,binding,root),
                    namesOf(entry.optJSONArray("members")),namesOf(entry.optJSONObject("ui")?.optJSONArray("pages")),
                    namesOf(entry.optJSONArray("hostTools")),namesOf(entry.optJSONArray("requires")),
                    entry.optJSONObject("ui")?.optString("home","overview") ?: "overview", entry.opt("ui") != false,
                    entry.optBoolean("projectRootOnly"),entry.optInt("minApi",1),entries,source !== live,dependencies,
                    entry.optString("placement") == "applications",root,
                    listOf("name","description").mapNotNull { key ->
                        entry.optString(if(zh) key else key+"Zh").trim().takeIf { it.isNotEmpty() && it!=label(key) }
                    }.plus(entry.optString("searchAliases").take(256)).joinToString(" ").trim())
            }.getOrNull()
        }.toList()
        cached = next
        installedData = packages
        revision = live
        chinese = zh
        return next
    }
}

internal class SkillLibrary(private val host: Main, private val source: SkillSource = LiveSkillSource(host)) {
    val shelf = RuntimeShelf(host)
    // Retire only the exact, migrated code snapshot. Neither the local Git worktree
    // nor a package's business data is rewritten by installing or removing an app.
    fun installed() = source.installed().filterNot {
        !it.portable && shelf.retired(it)
    }
    fun retire(entry:InstalledSkill) {
        require(!entry.portable && source.installed().single { it.id==entry.id }.binding==entry.binding)
        shelf.retire(entry)
    }
    fun assets(item: InstalledSkill): JSONObject {
        val source = if (item.portable) shelf.snapshot().active else host.versions.live
        require(forTurn().any { it.id == item.id && it.binding == item.binding })
        return source
    }

    // The host version owns code. The active directory can reference or narrow it, never supply code.
    private fun resolve(directory: JSONArray? = null, pin: Boolean = true): List<InstalledSkill> {
        val target = host.space.target()
        val task = if (pin && host.running) host.task else null
        if (target.optBoolean("unavailable") || (task != null && target.getString("id") != task.optString("targetId")))
            return emptyList()
        val path = WorkspacePath.resolve(target.getString("path"))
        val source = if (path.host()) host.versions.live else {
            val names = host.space.projectInfo().getJSONArray("files")
            if ((0 until names.length()).any { names.getString(it).endsWith(SkillScope.FILE) })
                host.space.projectSnapshot() else JSONObject()
        }
        val retired = mutableMapOf<String,String>()
        val entries = this.source.installed().filterNot {
            val hidden = !it.portable && shelf.retired(it)
            if (hidden && path.host()) retired[it.id] = it.version
            hidden
        }
        val scope = SkillScope(source,path.root,retired)
        val available = entries.associateBy { it.id }
        val evaluated = mutableMapOf<String,String>()
        fun reasonFor(item: InstalledSkill): String {
            evaluated[item.id]?.let { return it }
            evaluated[item.id] = "dependency_cycle"
            val reason = scope.reason(item.id,item.version,item.global || (item.portable && path.host())).ifEmpty {
                when {
                    task != null && task.optJSONObject("skillBindings")?.optString(item.id) != item.binding -> "not_in_turn"
                    item.rootOnly && path.root.isNotEmpty() -> "project_root_required"
                    android.os.Build.VERSION.SDK_INT < item.minApi -> "unsupported_device"
                    item.dependencies.any { (id, version) ->
                        val provider = available[id]
                        provider == null || provider.version != version || reasonFor(provider).isNotEmpty()
                    } -> "dependency_unavailable"
                    else -> ""
                }
            }
            evaluated[item.id] = reason
            return reason
        }
        val active = entries.filter { item ->
            val reason = reasonFor(item)
            if (directory != null && reason != "outside_project") {
                directory.put(if (reason.isEmpty()) item.manifest().put("searchAliases",item.searchAliases) else
                    JSONObject().put("id",item.id).put("name",item.name).put("version",item.version).put("reason",reason))
            }
            reason.isEmpty()
        }
        if (directory != null) for (id in scope.requested()) {
            if (entries.none { it.id == id }) directory.put(JSONObject().put("id",id).put("reason","not_installed"))
        }
        return active
    }

    fun bindings(): JSONObject = JSONObject().apply {
        for (entry in resolve(pin=false)) put(entry.id, entry.binding)
    }

    fun forProject() = resolve(pin=false)
    fun forTurn() = resolve()
    fun directory() = JSONArray().also { resolve(it) }
    fun catalog() = JSONArray(forTurn().map { it.manifest() })
}
