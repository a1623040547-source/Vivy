package app.vivy.android

import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URL
import java.net.URLEncoder
import javax.net.ssl.HttpsURLConnection

/** Only the three fixed GitHub endpoints can receive these credentials. */
internal class GitHubAuthApi {
    class Rejected(val code: String) : IOException()
    class Grant(val token: String, val expiresAt: Long = 0)

    @Volatile private var cancelled = false
    @Volatile private var connection: HttpsURLConnection? = null

    fun close() {
        cancelled = true
        connection?.let { pending -> Thread { runCatching { pending.disconnect() } }.start() }
    }

    private suspend fun request(path: String, fields: Map<String, String> = emptyMap(),
                                secret: String? = null) = withContext(Dispatchers.IO) {
        val endpoint = when (path) {
            "device" -> "https://github.com/login/device/code"
            "token" -> "https://github.com/login/oauth/access_token"
            "user" -> "https://api.github.com/user"
            else -> throw IOException()
        }
        val http = URL(endpoint).openConnection() as HttpsURLConnection
        connection = http
        try {
            if (cancelled) throw IOException()
            http.instanceFollowRedirects = false
            http.useCaches = false
            http.connectTimeout = 12_000
            http.readTimeout = 20_000
            http.setRequestProperty("User-Agent", "Vivy-Android")
            http.setRequestProperty("Accept", "application/json")
            if (secret != null) {
                check(path == "user")
                http.setRequestProperty("Authorization", "Bearer $secret")
            }
            if (fields.isNotEmpty()) {
                val body = fields.entries.joinToString("&") {
                    it.key + "=" + URLEncoder.encode(it.value, "UTF-8")
                }.toByteArray()
                http.requestMethod = "POST"
                http.doOutput = true
                http.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                http.setFixedLengthStreamingMode(body.size)
                http.outputStream.use { it.write(body) }
            }
            val status = http.responseCode
            if (status == 401) throw Rejected("invalid_token")
            if (status == 403 || status == 429) throw Rejected("limited")
            if (status !in 200..299 && !(status == 400 && path != "user")) throw IOException()
            val stream = (if (status == 400) http.errorStream else http.inputStream) ?: throw IOException()
            val data = ByteArrayOutputStream()
            stream.use {
                val buffer = ByteArray(4096)
                while (true) {
                    val n = it.read(buffer)
                    if (n < 0) break
                    if (cancelled || data.size() + n > 128 * 1024) throw IOException()
                    data.write(buffer, 0, n)
                }
            }
            JSONObject(data.toString("UTF-8"))
        } finally {
            connection = null
            http.disconnect()
        }
    }

    suspend fun login(grant: Grant): String {
        if (!grant.token.matches(Regex("[a-zA-Z0-9_\\-.]{16,1024}"))) throw Rejected("invalid_token")
        val user = request("user", secret = grant.token)
        return user.getString("login").takeIf { it.matches(Regex("[a-zA-Z0-9_-]{1,100}")) }
            ?: throw IOException()
    }

    suspend fun device(client: String, privateRepos: Boolean, showCode: (String) -> Unit): Grant {
        val start = request("device", mapOf("client_id" to client,
            "scope" to if (privateRepos) "repo" else "public_repo"))
        if (start.has("error")) throw Rejected("client")
        if (start.getString("verification_uri") != "https://github.com/login/device") throw IOException()
        val code = start.getString("user_code")
        if (!code.matches(Regex("[A-Za-z0-9-]{4,24}"))) throw IOException()
        val parameters = mapOf("client_id" to client, "device_code" to start.getString("device_code"),
            "grant_type" to "urn:ietf:params:oauth:grant-type:device_code")
        val deadline = SystemClock.elapsedRealtime() + start.getLong("expires_in").coerceIn(1L, 1800L) * 1000
        var interval = start.optLong("interval", 5).coerceAtLeast(1L)
        showCode(code)
        while (!cancelled && interval in 1..1800 && SystemClock.elapsedRealtime() < deadline) {
            delay(interval * 1000)
            if (SystemClock.elapsedRealtime() >= deadline) break
            val result = request("token", parameters)
            when (val reason = result.optString("error")) {
                "authorization_pending" -> continue
                "slow_down" -> interval = maxOf(interval + 5, result.optLong("interval"))
                "" -> {
                    if (!result.optString("token_type").equals("bearer", true)) throw IOException()
                    val ttl = result.optLong("expires_in")
                    return Grant(result.getString("access_token"),
                        if (ttl > 0) System.currentTimeMillis() + ttl * 1000L else 0L)
                }
                "access_denied", "expired_token" -> throw Rejected(reason)
                else -> throw Rejected("client")
            }
        }
        throw Rejected("expired_token")
    }
}
