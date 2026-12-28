package app.vivy.android

import androidx.compose.runtime.Composable

/** Optional destination implemented by an installed native application. */
internal interface SideRoom {
    @Composable fun Content(host: Main, port: RoomPort, zh: Boolean)
}

/** Borrow the current Core turn without consuming another screen's draft or attachments. */
internal class RoomPort(private val screen: ChatScreen) {
    private val host = screen.host
    val thread = host.thread
    private val target = host.space.observe()

    fun current() = screen.current() && !screen.trial &&
        thread == host.thread && target == host.space.observe()

    fun job(): String = if (current()) host.task.optString("taskId") else ""

    fun active(job: String) = job.isNotBlank() && host.running && job == this.job()

    fun blocker(): String? = when {
        !current() || !host.pages.active -> "context"
        screen.draft.isNotBlank() -> "draft"
        host.attachments.hasPending() || host.attachments.awaitingRequest() -> "attachment"
        !host.gateway.ready() -> "connection"
        !screen.checked || !host.agent.checked() || host.agent.fault().isNotEmpty() -> "agent"
        host.tasks.busyForMessage() || host.tasks.queue.entries().isNotEmpty() -> "busy"
        else -> null
    }

    fun submit(text: String): Int {
        if (blocker() != null || text.isBlank() || text.length > 4000 ||
            text.trimStart().startsWith("/")) return -1
        val cursor = host.sessions.count()
        val previous = job()
        host.tasks.begin(text)
        val accepted = job()
        return if (accepted.isNotBlank() && accepted != previous &&
            host.task.optString("requirement") == text) cursor else -1
    }

    fun reply(start: Int, text: String, job: String): String? {
        if (start < 0 || job.isBlank() || job != this.job() || host.running ||
            host.task.optInt("historyEnd", -1) != start) return null
        val window = host.conversation
        val index = start - (host.sessions.count() - window.length())
        val sent = window.optJSONObject(index) ?: return null
        if (sent.optString("role") != "user" || sent.optString("text") != text) return null
        val answer = window.optJSONObject(index + 1) ?: return null
        return answer.optString("text").takeIf { it.isNotBlank() && answer.optString("role") == "assistant" }
    }
}
