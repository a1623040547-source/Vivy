package app.vivy.android

import android.net.Uri
import org.json.JSONObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One review is bound to the project, active revision and conversation that requested it. */
internal class SkillReview(private val host: Main) {
    private val owner = host.thread
    private val revision = host.versions.id
    private val base = host.versions.live
    private val cache = host.cacheDir.toPath()
    private val git = host.applicationInfo.nativeLibraryDir + "/libgit.so"
    private var reviewed: SkillImport? = null
    val target get() = "/vivy · r$revision"

    suspend fun fromRepo(repo: SkillRepository, id: String) = withContext(Dispatchers.IO) {
        repo.prepare(id, base, cache, git)
    }.also { reviewed = it }

    suspend fun fromFile(uri: Uri) = withContext(Dispatchers.IO) {
        require(uri.scheme == "content")
        val raw = requireNotNull(host.contentResolver.openInputStream(uri)).use {
            SkillImport.read(it, SkillImport.LIMIT)
        }
        val text = SkillImport.text(raw)
        if (text.startsWith("---")) SkillDocument.prepare(base, "SKILL.md", raw)
        else if (text.trimStart().startsWith("{")) {
            val id = JSONObject(text).getString("id")
            require(id.matches(Regex(SkillImport.ID)))
            SkillImport(base, "skill.json", SkillImport.sha(raw),
                mapOf("application/skills/$id/skill.json" to text))
        } else SkillImport.patch(base, "Git patch", raw, cache, git)
    }.also { reviewed = it }

    fun install(item: SkillImport) {
        if (owner != host.thread || revision != host.versions.id || item !== reviewed)
            throw SkillImport.Conflict("stale")
        host.tasks.installSkill(item)
        reviewed = null
    }
}
