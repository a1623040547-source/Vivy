package app.vivy.android

import org.json.JSONObject

internal class GitModule : SkillModule, AccountService {
    override val id = "git"
    override val actions = setOf("status", "connect", "query", "request", "repositories", "preview", "publish")

    override fun status(host: Main): JSONObject {
        val source = runCatching { if (host.skills.workspace.pin().project) "workspace" else "live" }
            .getOrDefault("unavailable")
        return JSONObject().put("ok", true).put("connected", GitHubAuth.connected(host))
            .put("provider", "github").put("source", source)
    }

    override fun execute(guide: SkillGuide, request: JSONObject) {
        GitSession(guide, request).start()
    }

    override fun onResult(host: Main, code: Int, result: Int) = GitHubAuth.result(host, code, result)

    override fun disconnectLabel(host: Main, zh: Boolean): String? {
        if (!GitHubAuth.connected(host)) return null
        return if (zh) "断开 GitHub 连接" else "Disconnect GitHub"
    }

    override fun disconnect(host: Main) = GitHubAuth.disconnect(host)
}
