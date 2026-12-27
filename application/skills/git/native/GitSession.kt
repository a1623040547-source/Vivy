package app.vivy.android

import java.util.concurrent.Executors
import org.json.JSONObject

/** One agent-selected operation with a pinned connection and optional project snapshot. */
internal class GitSession(private val guide: SkillGuide, private val options: JSONObject) {
    companion object {
        private val executor = Executors.newFixedThreadPool(2)
    }

    private val host = guide.host
    private val action = options.getString("action")
    private var snapshot: SkillSnapshot? = null
    private val name get() = snapshot?.label.orEmpty()
    private val requested = options.optString("repo").trim()
    private val branch = options.optString("branch")
    private val prefix = options.optString("prefix")
    private val message get() = options.optString("message").trim().ifBlank { "Update $name" }
    private fun t(en: String, cn: String) = guide.t(en,cn)

    private fun live(token: String? = null): Boolean {
        if (!guide.current()) return false
        if (snapshot?.current() != false && (token == null || GitHubAuth.token(host) == token)) return true
        guide.fail("stale")
        return false
    }

    fun start() {
        if (!live()) return
        if (action == "connect") {
            val memo = t("Choose the access needed for this task in GitHub. Credentials stay on this device.",
                "在 GitHub 中选择本次任务需要的授权范围。登录凭据仅保存在此设备上。")
            guide.external(t("Connect your GitHub account", "连接 GitHub 账号"), memo,
                t("Connect GitHub", "连接 GitHub"), { done -> GitHubAuth.connect(host, requested, done) }) {
                guide.finish(JSONObject().put("ok", true).put("connected", true))
            }
            return
        }
        val token = GitHubAuth.token(host) ?: return guide.fail("auth")
        when (action) {
            "query", "request" -> rest(token)
            "repositories" -> repositories(token)
            "preview", "publish" -> if (requested.isBlank()) guide.fail("invalid") else {
                val path = guide.workspacePath
                executor.execute {
                    val pinned = runCatching { host.skills.workspace.pin(options.optString("export", "release")) }.getOrNull()
                    host.runOnUiThread {
                        if (!guide.current()) return@runOnUiThread
                        if (path != guide.workspacePath || pinned == null) return@runOnUiThread guide.fail("conflict")
                        snapshot = pinned
                        prepare(token, requested)
                    }
                }
            }
            else -> guide.fail("unavailable")
        }
    }

    private fun rest(token: String) {
        val call = try {
            GitRest(options, token)
        } catch (problem: GitHub.Failure) {
            return guide.fail(problem.code)
        }
        val read = action == "query"
        fun send() {
            if (!live(token)) return
            guide.phase(action)
            executor.execute {
                val result = call.send(token)
                host.runOnUiThread {
                    if (!guide.current()) return@runOnUiThread
                    if (GitHubAuth.token(host) != token) guide.fail(if (read) "stale" else "unconfirmed")
                    else guide.finish(result)
                }
            }
        }
        if (read) return send()
        val account = GitHubAuth.login(host) ?: return guide.fail("auth")
        val detail = listOf("@$account", "${call.method} https://api.github.com${call.path}",
            call.body.ifEmpty { t("No request body", "无请求正文") }).joinToString("\n\n")
        guide.confirm(t("Review GitHub request", "核对 GitHub 请求"), detail, t("Send request", "发送请求")) { send() }
    }

    private fun repositories(token: String) {
        val page = options.optString("page", "1").toIntOrNull() ?: return guide.fail("invalid")
        val filter = options.optString("filter")
        guide.phase("repositories")
        executor.execute {
            val result = GitRepositories.list(token, filter, page)
            host.runOnUiThread {
                if (live(token)) guide.finish(result)
            }
        }
    }

    private fun prepare(token: String, repo: String) {
        if (!live(token)) return
        val files = runCatching { requireNotNull(snapshot).files() }.getOrElse { return guide.fail("invalid") }
        fun attempt(preview: JSONObject?) {
            if (!live(token)) return
            val dry = preview == null
            if (dry) guide.phase("compare") else guide.phase("publish")
            executor.execute {
                val result = GitPublisher.publish(token, repo, preview?.getString("branch") ?: branch,
                    prefix, message, files, dry, preview?.getString("head"), preview?.getBoolean("private"))
                host.runOnUiThread {
                    if (!guide.current()) return@runOnUiThread
                    when {
                        !result.optBoolean("ok") -> guide.finish(result)
                        !dry -> guide.finish(result.put("changed",result.optString("status") == "published"))
                        !live(token) -> return@runOnUiThread
                        action == "preview" -> guide.finish(result)
                        result.optBoolean("verified") && !result.optBoolean("newBranch") &&
                            result.optInt("added") + result.optInt("updated") == 0 ->
                            guide.finish(result.put("status","unchanged").put("changed",false))
                        else -> confirm(result) { attempt(result) }
                    }
                }
            }
        }
        attempt(null)
    }

    private fun confirm(result: JSONObject, publish: () -> Unit) {
        val visibility = if (result.getBoolean("private")) t("Private","私有") else t("Public","公开")
        val repository = result.getString("repository")
        val branchName = result.getString("branch")
        val added = result.getInt("added")
        val updated = result.getInt("updated")
        val location = result.getString("prefix").ifEmpty { "/" }
        val stats = t("$added new · $updated modified","新增 $added 个文件 · 修改 $updated 个文件")
        val destination = if (result.optBoolean("newBranch")) t("New branch","新建分支") else t("Branch","分支")
        val text = listOf(name,"$repository · $visibility","$destination $branchName · $location",stats,message,
            t("Files only on GitHub will be kept.","保留仅存在于远端的文件。")).joinToString("\n")
        guide.confirm(t("Publish these changes?", "要发布这些改动吗？"), text, t("Publish","发布")) { publish() }
    }
}
