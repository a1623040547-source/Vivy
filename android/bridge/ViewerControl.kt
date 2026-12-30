package app.vivy.android

import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

/** Only the player mounted by the visible chat. Never dispatch a global media key. */
internal class ViewerControl(
    private val host: Main,
    private val dispatch: (Runnable) -> Boolean,
    private val command: (String) -> JSONObject
) {
    private val thread = host.thread
    private val visit = host.foregroundEpoch
    private val ref = UUID.randomUUID().toString()
    @Volatile private var closed = false

    fun mount() { host.viewerControl = this }
    fun unmount() {
        closed = true
        if (host.viewerControl === this) host.viewerControl = null
    }

    fun active() = !closed && host.viewerControl === this && host.visible() &&
        host.foregroundEpoch == visit && host.thread == thread

    fun matches(id: String) = id == ref && active()

    fun run(scope: AndroidEnvironment.Scope, action: String, input: JSONObject): JSONObject {
        val query = action == "status"
        if (query && input.length() != 0 || !query && (input.length() != 1 || input.opt("ref") != ref))
            return error("invalid_player_reference")
        val operation = FutureTask {
            if (!active() || !scope.authorized()) error("player_closed")
            else command(action).put("ref", ref)
        }
        if (!dispatch(operation)) return error("player_closed")
        return try { operation.get(2, TimeUnit.SECONDS) }
        catch (_: Exception) { operation.cancel(false); error("check_player_state") }
    }

    companion object {
        fun error(reason: String) = JSONObject().put("status","unavailable").put("reason",reason)
    }
}
