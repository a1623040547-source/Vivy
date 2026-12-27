package app.vivy.android

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec

internal object GitHubAuthStore {
    private const val NAME = "vivy.github.account"
    private const val PROVIDER = "AndroidKeyStore"
    private fun prefs(context: Context) = context.getSharedPreferences(NAME, Context.MODE_PRIVATE)
    private fun keys() = KeyStore.getInstance(PROVIDER).apply { load(null) }

    fun seal(grant: GitHubAuthApi.Grant, login: String): String {
        val key = keys().getKey(NAME, null) ?: KeyGenerator.getInstance("AES", PROVIDER).run {
            init(KeyGenParameterSpec.Builder(NAME,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build())
            generateKey()
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val record = JSONObject().put("token", grant.token).put("login", login)
            .put("expiresAt", grant.expiresAt).toString().toByteArray()
        return Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + "." +
            Base64.encodeToString(cipher.doFinal(record), Base64.NO_WRAP)
    }

    fun store(context: Context, ciphertext: String) {
        prefs(context).edit().putString("account", ciphertext).apply()
    }

    // An existing grant's public IV changes on every replacement, even for
    // the same login. Do not cache a decrypted token in a repository object.
    fun identity(context: Context): String? =
        prefs(context).getString("account", null)?.substringBefore('.', "")?.takeIf { it.isNotEmpty() }

    fun read(context: Context, field: String): String? {
        val text = prefs(context).getString("account", null) ?: return null
        return runCatching {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            val iv = Base64.decode(text.substringBefore('.'), Base64.NO_WRAP)
            cipher.init(Cipher.DECRYPT_MODE, keys().getKey(NAME, null), GCMParameterSpec(128, iv))
            val value = cipher.doFinal(Base64.decode(text.substringAfter('.'), Base64.NO_WRAP))
            val account = JSONObject(String(value, Charsets.UTF_8))
            val expires = account.optLong("expiresAt")
            if (expires > 0L && expires <= System.currentTimeMillis()) null
            else account.getString(field).ifBlank { null }
        }.getOrNull()
    }

    fun clear(context: Context) {
        prefs(context).edit().clear().apply()
        runCatching { keys().deleteEntry(NAME) }
    }
}
