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
    private var loaded = -1L
    private var packages = RuntimePackages("{}")

    fun snapshot(): RuntimePackages = synchronized(lock) {
        if (loaded != generation.value) {
            val raw = try { disk.readFully().decodeToString() } catch (_: FileNotFoundException) { "{}" }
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
        publish(expected, expected.change(id, digest, enabled), current)
    }

    fun install(expected: RuntimePackages, item: SkillImport, current: () -> Boolean) {
        require(current())
        val next = expected.install(item)
        val live = host.versions.live
        val root = SkillImport.ROOT + item.id + "/"
        require(live.keys().asSequence().none { it.startsWith(root) })
        // Only trusted, installed verifier source is evaluated. The package is a JSON value.
        val script = listOf("workspace", "extensions", "operations", "toolkit", "skills").joinToString("\n") {
            live.getString("application/evolution/$it.js")
        }
        val input = JSONObject.quote(JSONObject(item.files).toString())
        val program = "(()=>{const environment={register(){},catalog(){return []}};\n$script\n;skillPackage(JSON.parse($input),'${item.id}').validate();return 'ok'})()"
        require(host.local.evaluate(program) == "ok")
        publish(expected, next) { current() && live === host.versions.live }
    }
}
