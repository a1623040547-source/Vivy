package app.vivy.android

import android.content.Intent
import android.net.Uri
import java.util.concurrent.atomic.AtomicLong

object GitHubAuth {
    private val generation = AtomicLong()
    private val route = ReturnToChat(48)
    internal fun epoch(): Long = generation.get()
    @JvmStatic fun token(host: Main): String? = GitHubAuthStore.read(host, "token")
    @JvmStatic fun login(host: Main): String? = GitHubAuthStore.read(host, "login")
    @JvmStatic fun connected(host: Main): Boolean = login(host) != null

    @JvmStatic fun disconnect(host: Main) {
        generation.incrementAndGet()
        GitHubAuthStore.clear(host)
    }

    internal fun tokenPage(repo: String): Uri {
        val uri = Uri.parse("https://github.com/settings/personal-access-tokens/new").buildUpon()
            .appendQueryParameter("name", "Vivy")
            .appendQueryParameter("expires_in", "30")
        if (repo.isNotEmpty()) uri.appendQueryParameter("target_name", repo.substringBefore('/'))
        return uri.build()
    }

    internal fun connect(host: Main, repo: String, done: (Boolean) -> Unit) {
        val request = Intent(host, GitHubSignInActivity::class.java)
        if (repo.matches(Regex("[A-Za-z0-9-]{1,39}/[A-Za-z0-9_.-]{1,100}")))
            request.putExtra("repo", repo)
        val page = tokenPage(request.getStringExtra("repo").orEmpty())
        val brief = if (host.resources.configuration.locales[0].language == "zh")
            "按任务选择所需权限，生成并复制令牌后点已完成。"
        else "Choose permissions for this task. Copy the generated token and tap Done."
        runCatching { host.skills.browserIntent(page.toString(), brief) }
            .getOrNull()?.let { request.putExtra("tokenBrowser", it) }
        if (!route.launch(host, request) { done(it && connected(host)) }) done(false)
    }

    @JvmStatic fun result(host: Main, code: Int, result: Int): Boolean = route.result(host, code, result)
}
