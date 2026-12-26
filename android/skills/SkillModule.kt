package app.vivy.android

import android.content.Intent
import org.json.JSONObject
import java.util.Base64

internal interface SkillModule {
    val id: String
    val actions: Set<String>
    fun status(host: Main): JSONObject = JSONObject().put("ok", true)
    fun execute(guide: SkillGuide, request: JSONObject)
    fun cancel(thread:String) {}
    fun onResult(host: Main, code: Int, result: Int) = false
}

internal interface AccountService {
    fun disconnectLabel(host: Main, zh: Boolean): String? = null
    fun disconnect(host: Main) {}
}

internal interface BrowserService {
    fun browserIntent(host: Main, url: String, brief: String): Intent? = null
    fun browse(host: Main, url: String, brief: String, done: (Boolean) -> Unit) = false
}

internal class SkillSnapshot(
    val label: String,
    val revision: String,
    val project: Boolean,
    private val entries: Map<String, String>,
    private val valid: () -> Boolean
) {
    fun current() = runCatching(valid).getOrDefault(false)
    fun files(): Map<String, ByteArray> = entries.mapValues { (path, data) ->
        if (!project && path.substringAfterLast('.') in setOf("png", "webp", "jpg") &&
            data.startsWith("base64:")) Base64.getDecoder().decode(data.substring(7))
        else data.toByteArray()
    }
}

internal class SkillWorkspace(private val host: Main) {
    fun workingSource(): JSONObject {
        val target = WorkspacePath.resolve(host.space.target().getString("path"))
        return if (target.host()) target.snapshot(host.versions.draft) else host.space.snapshot()
    }

    fun pin(): SkillSnapshot {
        val thread = host.thread
        val target = host.space.target()
        require(!target.optBoolean("unavailable"))
        val id = target.getString("id")
        val revision = target.getString("revision")
        val path = target.getString("path")
        val selected = !WorkspacePath.resolve(path).host()
        val name = if (path == WorkspacePath.HOST) "Vivy · Build ${host.versions.code} · r$revision"
            else "$path · " + revision.take(9)
        val source = host.space.snapshot()
        val files = source.keys().asSequence().associateWith { path ->
            require(ProjectFiles.safe(path))
            source.getString(path)
        }
        val snapshot = SkillSnapshot(name, revision, selected, files) {
            val now = host.space.target()
            thread == host.thread && !now.optBoolean("unavailable") && now.optString("id") == id &&
                now.optString("revision") == revision
        }
        require(snapshot.current())
        return snapshot
    }
}
