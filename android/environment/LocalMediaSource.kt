package app.vivy.android

import android.content.ClipData
import android.content.Intent
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.os.Handler
import android.os.Looper
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import java.util.UUID
import android.media.MediaPlayer
import android.net.Uri
import kotlinx.coroutines.*

/** Origin checked at open and again for each export or playback. Never accepts message paths. */
internal class LocalMediaSource private constructor(private val locate: () -> File) {
    private val original = locate()
    private fun verified(): File {
        val file = locate()
        check(file == original && file.isFile && file.length() > 0 && file == file.canonicalFile)
        return file
    }
    fun previewText(): TextExcerpt = textExcerpt(verified())
    fun picture(host: Main, edge: Int = 2560) = AttachmentFiles(host).decode(verified(), edge)
    fun type(kind: String) = MediaShare.type(verified(), kind)
    fun prepare(player: MediaPlayer) = verified().inputStream().use { player.setDataSource(it.fd) }
    suspend fun chooser(host: Main, mime: String) = MediaShare.chooser(host, verified(), mime)
    suspend fun save(host: Main, uri: Uri) {
        val source = verified()
        check(uri.scheme == "content" && uri.authority != host.packageName + ".diagnostics")
        requireNotNull(host.contentResolver.openOutputStream(uri, "wt")).use { MediaShare.copy(source, it) }
    }
    companion object {
        fun comparison(host:Main,owner:String,item:org.json.JSONObject,side:String) = LocalMediaSource {
            RoomComparisons.file(host,owner,item,side)
        }
        fun roomDelivery(host:Main,item:RoomDocument):LocalMediaSource {
            val verified=item.verifiedMedia(host)
            return LocalMediaSource { item.mediaFile(host).also { check(it==verified) } }
        }
        fun roomSent(host:Main,owner:String,uid:String,entry:RoomShares.Sent) = LocalMediaSource {
            RoomShares.sentFile(host,owner,uid,entry)
        }
        fun room(host:Main,owner:String,id:String,ref:String) = LocalMediaSource {
            RoomShares.preview(host,owner,id,ref)
        }
        fun draft(host: Main, thread: String, item: AttachmentFiles.Item) = LocalMediaSource {
            val file = File(AttachmentFiles(host).root(thread), item.sha)
            check(host.thread == thread && file == item.file && file == file.canonicalFile)
            file
        }
        fun card(host: Main, thread: String, seq: Int, ref: Attachments.Ref) = LocalMediaSource {
            AttachmentFiles(host).resolve(thread, seq, ref)
        }
        fun render(host: Main, token: String) = LocalMediaSource { renderFile(host, token) }
    }
}

/** Only a one-off read-only copy enters FileProvider. Purge again on cold start after process death. */
internal object MediaShare {
    private const val lifetime = 15 * 60 * 1000L
    private fun directory(cache: File): File {
        val dir = File(cache.canonicalFile, "media-share")
        check(dir == dir.canonicalFile)
        return dir
    }
    fun prune(cache: File) {
        val now = System.currentTimeMillis()
        directory(cache).listFiles()?.forEach { file ->
            if (file == file.canonicalFile && file.isFile && now - file.lastModified() !in 0L..lifetime) file.delete()
        }
    }
    fun playbackMime(file: File): String? {
        val reader = MediaMetadataRetriever()
        try {
            file.inputStream().use { reader.setDataSource(it.fd) }
            return AudioContainer.playbackMime(
                reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE),
                reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes",
                reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes")
        } finally { reader.release() }
    }
    fun type(file: File, kind: String): String {
        // Old attachment rows may have the wrong audio/video hint. Recheck without rewriting history.
        if (kind == "AUDIO" || kind == "VIDEO")
            return playbackMime(file) ?: throw IOException("Unknown media tracks")
        val mime = run {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            bounds.outMimeType
        } ?: throw IOException("Unknown media format")
        require(mime.startsWith(kind.lowercase(java.util.Locale.ROOT) + "/"))
        return mime
    }
    fun exportName(mime: String): String {
        val stamp = java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH.mm.ss", java.util.Locale.ROOT))
        return "Vivy $stamp." + extension(mime)
    }
    private fun extension(mime: String) = AudioContainer.values().firstOrNull { it.mime == mime }?.extension
        ?: MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)
        ?.takeIf { it.matches(Regex("[A-Za-z0-9]{1,12}")) } ?: throw IOException("Unknown media type")

    suspend fun copy(file: File, output: java.io.OutputStream) {
        val bytes = file.length()
        check(file == file.canonicalFile && file.isFile && bytes > 0)
        file.inputStream().use { input ->
            val buffer = ByteArray(65536)
            var count = 0L
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = input.read(buffer)
                if (n < 0) break
                count += n
                check(count <= bytes)
                output.write(buffer, 0, n)
            }
            check(count == bytes)
        }
    }
    suspend fun chooser(host: Main, file: File, mime: String): Intent {
        val extension = extension(mime)
        prune(host.cacheDir)
        val dir = directory(host.cacheDir)
        check(dir.isDirectory || dir.mkdirs())
        val bytes = file.length()
        check(bytes in 1L..(dir.usableSpace - 64L * 1024 * 1024))
        val copy = File(dir, "${UUID.randomUUID()}.$extension")
        check(copy.createNewFile())
        try {
            copy.outputStream().use { MediaShare.copy(file, it) }
            check(copy.setReadOnly())
            val uri = FileProvider.getUriForFile(host, host.packageName + ".diagnostics", copy, exportName(mime))
            val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply { clipData = ClipData.newRawUri(null, uri) }
            val app = host.applicationContext
            Handler(Looper.getMainLooper()).postDelayed({
                runCatching { app.revokeUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
                CoroutineScope(Dispatchers.IO).launch { copy.delete() }
            }, lifetime)
            return Intent.createChooser(send, null)
        } catch (e: Exception) {
            copy.delete()
            throw e
        }
    }
}

internal data class TextExcerpt(val body: String, val truncated: Boolean)

// Match the attachment tool's first UTF-8 page. Never interpret markup or follow links.
private fun textExcerpt(file: File): TextExcerpt {
    val bytes = ByteArray(minOf(file.length(), 8193L).toInt())
    java.io.RandomAccessFile(file, "r").use { it.readFully(bytes) }
    val end = utf8PageEnd(bytes)
    require(end > 0 || bytes.isEmpty())
    val text = bytes.decodeToString(0, end, throwOnInvalidSequence = true).removePrefix("\uFEFF")
    require('\u0000' !in text)
    return TextExcerpt(text, end < bytes.size)
}
