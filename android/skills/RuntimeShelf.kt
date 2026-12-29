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
            val stream = disk.startWrite()
            try {
                stream.write(next.records.toString().toByteArray())
                if (!current()) throw SkillImport.Conflict("stale")
                disk.finishWrite(stream)
            } catch (e: Exception) {
                disk.failWrite(stream)
                throw e
            }
            packages = next
            generation.value++
            loaded = generation.value
        }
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
