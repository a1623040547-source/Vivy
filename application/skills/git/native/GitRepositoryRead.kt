package app.vivy.android

import java.util.function.BooleanSupplier
import org.json.JSONObject

/** Read only immutable Skill import inputs after resolving the selected ref. */
internal object GitRepositoryRead {
    fun open(host: Main): SkillRepository.Fetch {
        val granted = host.skills.workspace.repositoryPermission()
        val identity = GitHubAuthStore.identity(host) ?: throw SkillImport.Conflict("auth")
        return object : SkillRepository.Fetch {
            private fun validate(current: BooleanSupplier) {
                SkillRepository.checkCurrent(current)
                granted()
                if (identity != GitHubAuthStore.identity(host)) throw SkillImport.Conflict("auth")
            }

            override fun get(path: String): JSONObject = get(path, BooleanSupplier { true })

            override fun get(path: String, current: BooleanSupplier): JSONObject {
                SkillRepository.checkPath(path)
                validate(current)
                val http = GitHub.open("GET", "/repos/$path",
                    GitHubAuth.token(host) ?: throw SkillImport.Conflict("auth"))
                try {
                    http.connectTimeout = 8_000
                    http.readTimeout = 12_000
                    validate(current)
                    when (http.responseCode) {
                        200 -> Unit
                        else -> throw SkillImport.Conflict(SkillRepository.failure(http.responseCode,
                            http.getHeaderField("X-RateLimit-Remaining"),http.getHeaderField("Retry-After")))
                    }
                    val data = SkillRepository.readResponse(http.inputStream, current)
                    validate(current)
                    return data
                } finally {
                    http.disconnect()
                }
            }
        }
    }
}
