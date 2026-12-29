package app.vivy.android

import android.app.AlertDialog
import android.os.SystemClock
import android.security.KeyChain
import org.json.JSONObject
import java.security.interfaces.RSAPublicKey
import java.util.Base64
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** References are scoped to one task and access generation. No private key bytes or aliases in receipts. */
internal object AndroidSsh {
    private data class Grant(val owner: String, val target: SshTransport.Target, val pin: String,
                             val alias: String, val expires: Long)
    private val grants = ConcurrentHashMap<String, Grant>()
    private fun result(status: String) = JSONObject().put("status", status)

    private fun authorize(scope: AndroidEnvironment.Scope, input: JSONObject): JSONObject {
        val target = SshTransport.Target(input.getString("user"), input.getString("host"),
            input.optInt("port", 22), input.getString("directory"))
        if (AndroidEnvironment.onMain { scope.current() } == null) return result("foreground_required")
        val check = SshTransport(target, null, null).run("probe", "", null, 10000, scope::authorized)
        if (check.status != "verify_host") return result(check.status)
        val alias = CompletableFuture<String?>()
        val dialog = AndroidEnvironment.onMain {
            val screen = scope.current()?.permissionWindow() ?: return@onMain null
            AlertDialog.Builder(screen)
                .setTitle("Verify SSH host")
                .setMessage("${target.user}@${target.host}:${target.port}\n${target.directory}\n\n" +
                    "${check.fingerprint}\n\nCheck this fingerprint against a trusted source. " +
                    "This task can run commands as this account and transfer files. " +
                    "The starting directory does not restrict commands.")
                .setNegativeButton(android.R.string.cancel) { _, _ -> alias.complete(null) }
                .setOnCancelListener { alias.complete(null) }
                .setPositiveButton("Choose RSA key") { _, _ ->
                    if (alias.isDone || scope.current()?.permissionWindow() !== screen) alias.complete(null)
                    else try {
                        KeyChain.choosePrivateKeyAlias(screen, { alias.complete(it) }, arrayOf("RSA"),
                            null, target.host, target.port, null)
                    } catch (_: Exception) { alias.completeExceptionally(IllegalStateException()) }
                }.show()
        } ?: return result("foreground_required")
        val selected = try {
            val end = SystemClock.elapsedRealtime() + 90000
            while (!alias.isDone && scope.authorized() && SystemClock.elapsedRealtime() < end) Thread.sleep(150)
            if (!alias.isDone) return result("authorization_expired")
            alias.get() ?: return result("declined")
        } finally {
            alias.cancel(false)
            dialog.window?.decorView?.post { if (dialog.isShowing) dialog.dismiss() }
        }
        if (!scope.authorized()) return result("cancelled")
        val ref = UUID.randomUUID().toString()
        grants[ref] = Grant(scope.owner, target, check.fingerprint, selected,
            SystemClock.elapsedRealtime() + TimeUnit.MINUTES.toMillis(15))
        return result("authorized").put("ref", ref).put("authenticated", false)
    }

    fun call(host: Main, scope: AndroidEnvironment.Scope, op: String, input: JSONObject): JSONObject {
        try {
            grants.entries.removeIf { it.value.expires <= SystemClock.elapsedRealtime() }
            if (!scope.authorized()) return result("task_access")
            if (op == "authorize") return authorize(scope, input)
            val ref = input.optString("ref")
            val grant = grants[ref]?.takeIf { it.owner == scope.owner } ?: return result("authorization_required")
            if (op == "close") {
                grants.remove(ref, grant)
                return result("closed")
            }
            val value = input.getString(if (op == "exec") "command" else "name")
            if (value.isBlank() || value.length > 8192 || '\u0000' in value) return result("invalid_input")
            val data = if (op == "put") {
                val encoded = input.getString("base64")
                if (encoded.length > 21848) return result("too_large")
                Base64.getDecoder().decode(encoded)
            } else null
            val key = KeyChain.getPrivateKey(host, grant.alias) ?: return result("key_unavailable")
            val publicKey = KeyChain.getCertificateChain(host, grant.alias)?.firstOrNull()?.publicKey
                as? RSAPublicKey ?: return result("key_unavailable")
            val identity = SshTransport.Credential(key, publicKey)
            val reply = SshTransport(grant.target, grant.pin, identity).run(op, value, data,
                input.optInt("timeoutMs", 15000).coerceIn(1000, 60000)) {
                scope.authorized() && grants[ref] === grant && SystemClock.elapsedRealtime() < grant.expires
            }
            if (reply.status in setOf("auth_failed", "host_changed")) grants.remove(ref, grant)
            val out = result(reply.status).put("dispatched", reply.dispatched)
            if (reply.status == "executed") out.put("exit", reply.exit).put("stdout", reply.output)
                .put("stderr", reply.error).put("truncated", reply.truncated)
            reply.bytes?.let { out.put("base64", Base64.getEncoder().encodeToString(it)) }
            return out
        } catch (_: org.json.JSONException) { return result("invalid_input") }
          catch (_: IllegalArgumentException) { return result("invalid_input") }
          catch (_: InterruptedException) { Thread.currentThread().interrupt(); return result("cancelled") }
          catch (_: android.security.KeyChainException) { return result("key_unavailable") }
          catch (_: Exception) { return result("unavailable") }
    }
}
