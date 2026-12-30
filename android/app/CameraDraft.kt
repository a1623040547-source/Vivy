package app.vivy.android

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import java.io.File

/** Single-use output. Never adopt a camera result URI, thumbnail or pending capture from another window. */
internal class CameraDraft private constructor(private val file: File, val uri: Uri) {
    private var launcher: ActivityResultLauncher<Uri>? = null

    val key get() = file.name

    fun launch(screen: ShellActivity, done: (Boolean) -> Unit) = register(screen, done).launch(uri)

    fun register(screen: ShellActivity, done: (Boolean) -> Unit): ActivityResultLauncher<Uri> {
        val contract = object : ActivityResultContracts.TakePicture() {
            override fun createIntent(context: Context, input: Uri): Intent =
                super.createIntent(context, input).apply {
                    clipData = ClipData.newRawUri("Photo", input)
                    addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
        }
        // register may synchronously deliver a saved result before returning the launcher.
        val next = screen.activityResultRegistry.register(key, contract) { ok ->
            screen.window.decorView.post { done(ok) }
        }
        launcher = next
        return next
    }

    fun revoke(context: Context) {
        // AndroidX removes the launched key after the result callback returns.
        launcher?.let { pending -> android.os.Handler(android.os.Looper.getMainLooper()).post { pending.unregister() } }
        launcher = null
        runCatching { context.revokeUriPermission(uri, Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION) }
    }

    fun discard() { file.delete() }

    companion object {
        private const val DIR = "camera-draft"
        const val MAX_BYTES = 12_000_000L

        fun prepare(context: Context): CameraDraft {
            val dir = File(context.cacheDir.canonicalFile, DIR)
            check(dir.canonicalFile == dir && (dir.mkdirs() || dir.isDirectory))
            val file = File.createTempFile("photo-", ".jpg", dir)
            try {
                return output(context, file)
            } catch (e: Exception) {
                file.delete()
                throw e
            }
        }

        private fun output(context: Context, file: File) = CameraDraft(file,
            FileProvider.getUriForFile(context, context.packageName + ".diagnostics", file, "Camera.jpg"))

        private const val MAX_AGE = 24L * 60 * 60 * 1000

        fun restore(context: Context, key: String): CameraDraft? {
            if (!Regex("photo-[A-Za-z0-9_-]+[.]jpg").matches(key)) return null
            val file = File(File(context.cacheDir.canonicalFile, DIR), key)
            if (file != file.canonicalFile || !file.isFile ||
                System.currentTimeMillis() - file.lastModified() !in 0..MAX_AGE) return null
            return output(context, file)
        }

        // Called once on the serial imports executor, before the first launch in a new process.
        fun prune(context: Context) {
            val dir = File(context.cacheDir.canonicalFile, DIR)
            if (dir.canonicalFile != dir) return
            dir.listFiles()?.forEach { file ->
                if (file.name.startsWith("photo-") && file.name.endsWith(".jpg") &&
                    System.currentTimeMillis() - file.lastModified() > MAX_AGE) {
                    runCatching { output(context, file).revoke(context) }
                    file.delete()
                }
            }
        }
    }
}
