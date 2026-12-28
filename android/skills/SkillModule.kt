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

internal interface MessageSource : SkillModule {
    val types:Set<String>
    companion object {
        private val name=Regex("[a-z][a-z0-9_]{0,30}")
        fun valid(value:String)=name.matches(value)
    }
}

internal interface AccountService {
    fun disconnectLabel(host: Main, zh: Boolean): String? = null
    fun disconnect(host: Main) {}
}

internal interface RepositoryService {
    fun repository(host: Main): SkillRepository.Fetch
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
    // The provider is optional. Resolving it again at each read also checks
    // scoped skill references, active-turn pins and revocation.
    private fun readerBinding(): String {
        if (!host.access.full() || host.isFinishing || host.isDestroyed)
            throw SkillImport.Conflict("auth")
        return host.skills.library.forTurn().singleOrNull {
            it.id == "git" && "query" in it.actions && "credentials.use" in it.requires && "network.https" in it.requires
        }?.binding ?: throw SkillImport.Conflict("auth")
    }

    fun repositoryPermission(): () -> Unit {
        val thread = host.thread
        val target = host.space.target().getString("id")
        val binding = readerBinding()
        return {
            if (thread != host.thread || target != host.space.target().getString("id") || binding != readerBinding())
                throw SkillImport.Conflict("stale")
        }
    }

    fun repository(address: String, ref: String, connected: Boolean, current: () -> Boolean = { true }): SkillRepository {
        if (!current()) throw SkillImport.Conflict("stale")
        val fetch = if (!connected) SkillRepository.PUBLIC else {
            readerBinding()
            val service = host.skills.module("git") as? RepositoryService ?: throw SkillImport.Conflict("auth")
            service.repository(host)
        }
        return SkillRepository(address, ref, SkillRepository.guarded(fetch) { current() })
    }

    /** Capture the originating screen, not its text. A Skill can suggest an editable
     * message on a user gesture, never read the draft or submit a turn here. */
    fun chatDraft(): (String) -> Unit {
        val screen = host.live
        val thread = host.thread
        val scope = host.space.observe()
        return append@{ request ->
            val zh = host.resources.configuration.locales[0].language == "zh"
            if (screen == null || !screen.current() || screen.trial || host.thread != thread ||
                host.space.observe() != scope || !host.pages.active || host.isDestroyed || host.isFinishing) {
                host.message(if (zh) "请在当前会话重新打开技能。" else "Reopen the skill in the current chat.")
                return@append
            }
            if (request.isBlank()) return@append
            val before = screen.draft
            val next = if (before.isEmpty()) request else before + "\n\n" + request
            if (next.length > 4000) {
                host.message(if (zh) "输入框最多 4000 字，原文已保留。请先缩短草稿。"
                    else "Your draft is unchanged. Shorten it to fit the 4,000 character limit.")
                return@append
            }
            screen.draft = next
            host.sessions.queueInput()
            host.pages.clear()
        }
    }

    fun localVersions(): JSONObject = LocalEditions.list(host)
    fun localBranches(pageBusy: Boolean = false): JSONObject = LocalBranches.listPage(host, pageBusy)
    fun branchPageBusy(): Boolean =
        host.running || host.busy || (host.live?.pending() == true)
    fun workingSource(): JSONObject {
        val target = WorkspacePath.resolve(host.space.target().getString("path"))
        return if (target.host()) target.snapshot(host.versions.draft) else host.space.snapshot()
    }

    fun pin(export: String = "release"): SkillSnapshot {
        val thread = host.thread
        val target = host.space.target()
        require(!target.optBoolean("unavailable"))
        val id = target.getString("id")
        val revision = target.getString("revision")
        val path = target.getString("path")
        val selected = !WorkspacePath.resolve(path).host()
        val name = if (path == WorkspacePath.HOST) "Vivy · Build ${host.versions.code} · r$revision"
            else "$path · " + revision.take(9)
        val root = path == WorkspacePath.HOST
        require(root || export == "release")
        val draft = host.versions.draft
        val input = if (root && export != "release") draft else host.space.snapshot()
        val clean = if (root && export in setOf("release", "candidate"))
            LocalEditions.distribution(host, input) else input
        val source = when {
            !root -> input
            export.startsWith("bundle:") -> LocalEditions.bundle(host, input, export.removePrefix("bundle:"))
            else -> SkillExport.select(clean, export)
        }
        val files = source.keys().asSequence().associateWith { path ->
            require(ProjectFiles.safe(path))
            source.getString(path)
        }
        val snapshot = SkillSnapshot("$name · $export", revision, selected, files) {
            val now = host.space.target()
            (!root || export == "release" || draft === host.versions.draft) &&
            thread == host.thread && !now.optBoolean("unavailable") && now.optString("id") == id &&
                now.optString("revision") == revision
        }
        require(snapshot.current())
        return snapshot
    }
}
