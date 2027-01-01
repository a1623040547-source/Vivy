package app.vivy.android

import android.util.AtomicFile
import androidx.compose.runtime.mutableStateOf
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException

/** Never write data imports to the source checkout. A stale screen cannot overwrite a newer import. */
internal class RuntimeShelf(private val host: Main) {
    companion object {
        private val lock = Any()
        private val generation = mutableStateOf(0L)
    }
    private val disk by lazy { AtomicFile(File(host.filesDir, "skill-packages.json")) }
    private val migrations by lazy { AtomicFile(File(host.filesDir,"device-migrations.json")) }
    private var retiredBindings = JSONObject()
    private fun bindings() = try { JSONObject(migrations.readFully().decodeToString()) }
        catch (_: FileNotFoundException) { JSONObject() }

    fun retired(entry:InstalledSkill):Boolean = synchronized(lock) {
        snapshot()
        retiredBindings.optString(entry.id)==entry.binding
    }

    fun retire(entry:InstalledSkill) = synchronized(lock) {
        val next=bindings().put(entry.id,entry.binding)
        val stream=migrations.startWrite()
        try {
            stream.write(next.toString().encodeToByteArray())
            migrations.finishWrite(stream)
        } catch (e:Exception) {
            migrations.failWrite(stream)
            throw e
        }
        generation.value++
    }
    private var loaded = -1L
    private var packages = RuntimePackages("{}")

    fun snapshot(): RuntimePackages = synchronized(lock) {
        if (loaded != generation.value) {
            val raw = try { disk.readFully().decodeToString() } catch (_: FileNotFoundException) { "{}" }
            retiredBindings = bindings()
            packages = RuntimePackages(raw)
            loaded = generation.value
        }
        packages
    }

    private fun publish(expected: RuntimePackages, next: RuntimePackages, current: () -> Boolean) {
        synchronized(lock) {
            if (!current() || expected !== snapshot()) throw SkillImport.Conflict("stale")
            val payload=next.records.toString().toByteArray()
            val stream = disk.startWrite()
            try {
                stream.write(payload)
                if (!current()) throw SkillImport.Conflict("stale")
                stream.fd.sync()
                disk.finishWrite(stream)
            } catch (e: Exception) {
                disk.failWrite(stream)
                throw e
            }
            // AtomicFile may log a failed rename without throwing. A failed
            // readback must invalidate all cached views and cannot certify a write.
            generation.value++
            if (!disk.readFully().contentEquals(payload))
                throw java.io.IOException("Application commit unconfirmed")
            for (key in expected.records.keys()) if (!next.records.has(key))
                host.getSharedPreferences("local-app-flags",0).edit().remove(key).apply()
            packages = next
            loaded = generation.value
        }
    }

    fun saveFlags(expected:RuntimePackages,id:String,flags:Int) = synchronized(lock) {
        if (expected === snapshot() && expected.records.has(id))
            host.getSharedPreferences("local-app-flags",0).edit().putInt(id,flags).apply()
    }

    fun change(expected: RuntimePackages, id: String, enabled: Boolean?, current: () -> Boolean) {
        val digest = expected.records.getJSONObject(id).getString("digest")
        val live = host.versions.live
        val next = expected.change(id, digest, enabled, live)
        if (enabled != true) host.checkProjectPins(id, null)
        publish(expected, next) { current() && live === host.versions.live }
    }

    fun install(expected: RuntimePackages, plan: RuntimePackages.Plan, current: () -> Boolean) {
        require(current())
        val live = host.versions.live
        require(plan.belongsTo(expected) && plan.additions.isNotEmpty())
        // Only trusted, installed verifier source is evaluated. The package is a JSON value.
        val script = listOf("workspace", "extensions", "operations", "toolkit", "skills").joinToString("\n") {
            live.getString("application/evolution/$it.js")
        }
        for (item in plan.additions) {
            if (!current()) throw SkillImport.Conflict("stale")
            val root = SkillAssembly.roots(item.files.keys.iterator()).getValue(item.id)
            require(SkillAssembly.path(live.keys(),item.id)==null && live.keys().asSequence().none { SkillAssembly.owns(root,it) })
            val input = JSONObject.quote(JSONObject(item.files).toString())
            val program = "(()=>{const environment={register(){},catalog(){return []}};\n$script\n;skillPackage(JSON.parse($input),'${item.id}').validate();return 'ok'})()"
            require(host.local.evaluate(program) == "ok")
        }
        host.checkProjectPins(plan.additions.associate { it.id to it.version })
        publish(expected, plan.next) { current() && live === host.versions.live }
    }
}

// Local projects contain a sandboxed document and optional private assets. Imported and compiled identities
// never participate in edits, even when they have the same display name.
internal object LocalApplications {
    private const val SOURCE = "Vivy local application"

    @JvmStatic fun confirms(host:Main, marker:JSONObject, token:String):Boolean =
        host.access.full() && SkillDelivery.currentApplication(marker,token,host.access.epoch(),
            host.skills.library.shelf.snapshot().records,SOURCE)

    private fun source(host:Main, item:InstalledSkill):JSONObject? {
        if (!item.portable || !item.application) return null
        val entry = host.skills.library.shelf.snapshot().records.optJSONObject(item.id) ?: return null
        if (entry.optString("source") != SOURCE || !entry.getBoolean("enabled") ||
            item.version != entry.getString("version")) return null
        return entry
    }

    // Shelf records are immutable and replaced on every commit.
    private val validity = java.util.WeakHashMap<JSONObject,Boolean>()
    fun available(host:Main, item:InstalledSkill):Boolean {
        val entry = source(host,item) ?: return false
        return synchronized(validity) {
            validity.getOrPut(entry) {
                try { ApplicationSnapshot.read(entry,RuntimePackages.path(item.id),false); true }
                catch (_:Exception) { false }
            }
        }
    }

    fun body(host:Main, item:InstalledSkill):String? {
        val entry = source(host,item) ?: return null
        return try { ApplicationSnapshot.read(entry,RuntimePackages.path(item.id),false).rendered }
        catch (_:Exception) { null }
    }

    @JvmStatic fun call(host:Main, args:JSONObject, current:java.util.function.BooleanSupplier):JSONObject {
        val shelf = host.skills.library.shelf
        val old = shelf.snapshot()
        val live = host.versions.live
        fun allowed() = current.asBoolean && host.access.full() && live === host.versions.live
        fun error(code:String) = JSONObject().put("error",code)
        if (!allowed()) return error("inactive_or_access_required")
        fun discover(code:String, id:String? = null):JSONObject {
            val next = if (id == null) JSONObject().put("action","list")
                else JSONObject().put("action","read").put("id",id)
            return error(code).put("next",next)
        }
        val op = args.getString("action")
        val id = if (op == "read" && args.optString("id").isBlank() && args.optString("name").isNotBlank()) {
            val name = args.getString("name").trim()
            val matches = old.records.keys().asSequence().filter { key ->
                val record = old.records.getJSONObject(key)
                record.getString("source") == SOURCE && record.getString("name").equals(name, ignoreCase = true)
            }.take(2).toList()
            if (matches.isEmpty()) return discover("not_found")
            matches.singleOrNull() ?: return discover("ambiguous_name_list_ids")
        } else args.optString("id")
        fun info(key:String, record:JSONObject) = JSONObject().put("id",key)
            .put("name",record.getString("name")).put("revision",record.getString("digest"))
            .put("enabled",record.getBoolean("enabled")).put("version",record.getString("version"))
        if (op == "list") {
            val apps = org.json.JSONArray()
            for (key in old.records.keys()) {
                val entry = old.records.getJSONObject(key)
                if (entry.getString("source") == SOURCE) apps.put(info(key,entry))
            }
            return JSONObject().put("applications",apps)
        }
        if (id == "constructor" || !id.matches(Regex(SkillImport.ID))) return error("invalid_id")
        val prior = old.records.optJSONObject(id)
        if (SkillAssembly.path(live.keys(),id) != null || prior != null && prior.getString("source") != SOURCE)
            return error("reserved_identity")
        val path = RuntimePackages.path(id)
        if (op !in setOf("create","update","rollback","remove","read")) return error("invalid_action")
        if (op == "create" && prior != null) return discover("already_exists_read_first",id)
        if (op != "create" && prior == null) return discover("not_found")
        if (op != "create" && op != "read" && args.optString("revision") != prior!!.getString("digest"))
            return discover("read_current_revision",id)
        if (op == "remove") {
            shelf.change(old,id,null,::allowed)
            return JSONObject().put("removed",id)
        }
        val rollback = op == "rollback"
        if (rollback && listOf("html","find","replace","assets","name").any { args.has(it) })
            return error("invalid_rollback")
        val active = try { prior?.let { ApplicationSnapshot.read(it,path,false) } }
            catch (_:Exception) { if (!rollback) return error("invalid_snapshot").put("revision",prior!!.getString("digest"))
                .put("hasPrevious",ApplicationSnapshot.recoverable(prior,path)) else null }
        val selected = if (rollback) try { ApplicationSnapshot.read(prior!!,path,true) }
            catch (_:Exception) { return error("no_valid_previous_version") } else active
        val previous = selected?.spec
        if (op == "read") {
            val result = info(id,prior!!).put("html",selected!!.document)
                .put("hasPrevious",selected.spec.has("previousHash") && ApplicationSnapshot.recoverable(prior,path))
            selected.assets?.let { entries ->
                val assets = org.json.JSONArray()
                for (i in 0 until entries.length()) {
                    val row = entries.getJSONObject(i)
                    assets.put(if (args.optBoolean("includeAssets")) row else
                        JSONObject().put("path",row.getString("path")).put("mime",row.getString("mime")))
                }
                result.put("assets",assets)
            }
            return result
        }
        if (prior != null && !prior.getBoolean("enabled")) return error("disabled")
        val assets = if (args.has("assets")) args.optJSONArray("assets") ?: return error("invalid_assets")
            else selected?.assets
        val name = args.optString("name",previous?.getString("name").orEmpty()).trim()
        val html = if (rollback) selected!!.document else if (args.has("find") || args.has("replace")) {
            if (op != "update" || args.has("html") || previous == null) return error("invalid_edit")
            val find = args.opt("find") as? String ?: return error("invalid_edit")
            val replacement = args.opt("replace") as? String ?: return error("invalid_edit")
            val source = previous.getString("document")
            val at = source.indexOf(find)
            if (find.isEmpty() || at < 0 || at != source.lastIndexOf(find))
                return discover("read_and_match_once",id)
            source.replaceRange(at, at + find.length, replacement)
        } else if (args.has("assets") && !args.has("html") && selected != null) selected.document
        else args.opt("html") as? String ?: return error("missing_html")
        if (assets == null && "{{asset:" in html && html != selected?.document)
            return error("missing_asset")
        if (name.isBlank() || name.length > 80 || name.any { it.isISOControl() } ||
            !html.contains(Regex("<(html|body|!doctype|main|div|section|button|head|article)\\b",RegexOption.IGNORE_CASE)))
            return error("supply_name_and_html_document")
        val patch = prior?.getString("version")?.substringAfterLast('.')?.toInt() ?: -1
        val manifest = JSONObject().put("id",id).put("schema",2).put("hostApi",1).put("name",name)
            .put("description",name).put("version","1.0.${patch+1}").put("runtime","runtime")
            .put("placement","applications").put("document",html)
        val snapshot = try { ApplicationSnapshot.stage(path,manifest,assets,active) }
            catch (e:IllegalArgumentException) { return error(e.message ?: "invalid_assets") }
        val item = SkillImport(live,SOURCE,snapshot.revision,snapshot.files)
        val plan = old.plan(item,live,null)
        shelf.install(old,plan,::allowed)
        return info(id,plan.next.records.getJSONObject(id)).put("registered",true).put("location","Applications")
    }
}
