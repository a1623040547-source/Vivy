package app.vivy.android

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.system.Os
import android.system.OsConstants
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.OutputStream
import java.security.DigestOutputStream
import java.security.MessageDigest

/** Local, message-bound snapshots. Neither their paths nor pixels are prompt history. */
internal class ChatArtifacts(private val host: Main, private val thread: String,
                             private val seq: Int, private val job: String) {
    companion object {
        private const val MAX = 64L * 1024 * 1024
        val eventName = Regex("""delivery\.[a-f0-9]{64}\.(md|html)|(frame|sheet|clip|audio|view_image|attachment_read|render|delivery)\.[a-f0-9]{64}\.(jpg|png|webp|gif|mp4|m4a|wav|mp3|ogg|flac|webm)""")

        private fun <T> metadata(file: File, block: (MediaMetadataRetriever) -> T): T {
            val reader = MediaMetadataRetriever()
            try {
                return FileInputStream(file).use {
                    reader.setDataSource(it.fd,0,file.length())
                    block(reader)
                }
            } finally { reader.release() }
        }
        fun poster(file: File): Bitmap? = runCatching {
            metadata(file) { reader ->
                val w = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toInt() ?: 0
                val h = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toInt() ?: 0
                require(w > 0 && h > 0 && w.toLong()*h <= 16_777_216)
                reader.getScaledFrameAtTime(0,MediaMetadataRetriever.OPTION_CLOSEST_SYNC,256,256)
            }
        }.getOrNull()

        fun observed(host: Main, thread: String, seq: Int, job: String, pixels: Bitmap) {
            runCatching {
                ChatArtifacts(host,thread,seq,job).store("attachment_read") {
                    check(pixels.compress(Bitmap.CompressFormat.JPEG,88,it))
                }
            }
        }
    }

    private val files = AttachmentFiles(host)
    private fun live() = seq > 0 && job.isNotBlank() && host.thread == thread &&
        host.task.optString("taskId") == job && TurnStore.seq(host.task) == seq &&
        !host.task.optBoolean("userStopped") && !host.isDestroyed

    private fun scoped(raw: String, cwd: CheckoutDirectory?, media: File): File {
        require(raw.isNotBlank() && raw.length < 4096 && !raw.contains("://"))
        val path = if (File(raw).isAbsolute) File(raw) else File(requireNotNull(cwd).path,raw)
        val file = path.canonicalFile
        val local = cwd != null && cwd.unchanged() && file.toPath().startsWith(cwd.path.toPath()) &&
            ".git" !in file.path.split('/')
        val output = file.parentFile == File(media,"video") && file.name.matches(Regex("[a-f0-9-]{36}\\.(jpg|mp4|m4a|wav)"))
        val generated = file.parentFile == media && ImageGeneration.generated(file.name)
        val upload = file.parentFile == files.root(thread) && file.name.matches(Regex("[a-f0-9]{64}")) &&
            host.versions.db.rawQuery("SELECT 1 FROM imports WHERE thread=? AND sha=?", arrayOf(thread,file.name)).use { it.moveToFirst() }
        require(local || output || generated || upload)
        return file
    }

    fun document(name: String, content: String, active: () -> Boolean): JSONObject {
        val bytes = DeliveredDocument.inline(name, content)
        return store("delivery", active, DeliveredDocument.extension("delivery", name), name) { it.write(bytes) }
    }

    fun file(source: String, raw: String, cwd: CheckoutDirectory?, media: File, active: () -> Boolean): JSONObject {
        val file = scoped(raw,cwd,media)
        val doc = DeliveredDocument.extension(source,file.name)
        return store(source,active,doc,file.name) { out ->
            val fd = Os.open(file.path, OsConstants.O_RDONLY or OsConstants.O_NOFOLLOW or OsConstants.O_NONBLOCK,0)
            try {
                val stat = Os.fstat(fd)
                val named = Os.lstat(file.path)
                if (doc.isNotEmpty()) require(stat.st_size <= DeliveredDocument.MAX)
                require(OsConstants.S_ISREG(stat.st_mode) && stat.st_size in 1..MAX && stat.st_nlink == 1L)
                require(stat.st_dev == named.st_dev && stat.st_ino == named.st_ino && file == file.canonicalFile)
                require(scoped(raw,cwd,media) == file)
                val buf = ByteArray(65536)
                var remaining = stat.st_size
                while (remaining > 0) {
                    check(active() && live())
                    val n = Os.read(fd,buf,0,minOf(remaining,buf.size.toLong()).toInt())
                    check(n>0)
                    out.write(buf,0,n)
                    remaining -= n
                }
            } finally { Os.close(fd) }
        }
    }

    // Snapshot what Core actually returned, never re-read a possibly changed source.
    fun view(path: String, url: String, cwd: CheckoutDirectory?, workspace: String) {
        scoped(path,cwd,File(files.mediaRoot(thread),EnvironmentStore.hash(workspace)))
        val header = url.substringBefore(',')
        require(header in setOf("data:image/jpeg;base64","data:image/png;base64","data:image/webp;base64","data:image/gif;base64"))
        store("view_image",{ host.access.full() }) {
            it.write(java.util.Base64.getDecoder().decode(url.substringAfter(',')))
        }
    }

    // Only an owned preview invocation can promote this fixed frame, never a caller path.
    fun render(token: String, active: () -> Boolean): Boolean = runCatching {
        require(java.util.UUID.fromString(token).toString()==token)
        val frame = File(host.cacheDir.canonicalFile,"ui-preview/$token/frame.png")
        check(frame==frame.canonicalFile && frame.length() in 1..MAX)
        store("render",active) { out -> frame.inputStream().use { it.copyTo(out) } }
    }.isSuccess

    private fun format(file: File): Pair<String,String> {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path,o)
        if (o.outWidth > 0 && o.outHeight > 0) {
            require(o.outWidth.toLong()*o.outHeight <= 64_000_000)
            return "IMAGE" to when(o.outMimeType) {
                "image/jpeg" -> "jpg"
                "image/png" -> "png"
                "image/webp" -> "webp"
                "image/gif" -> "gif"
                else -> error("format")
            }
        }
        return metadata(file) { reader ->
            val mime = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)
            val video = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes"
            if (video) {
                require(mime == "video/mp4" || mime == "video/webm")
                "VIDEO" to if (mime == "video/webm") "webm" else "mp4"
            } else {
                val audio = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes"
                "AUDIO" to requireNotNull(AudioContainer.identify(mime, audio, video)).extension
            }
        }
    }

    private fun store(source: String, active: () -> Boolean = { true },
                      document: String = "", label: String = "", write: (OutputStream) -> Unit): JSONObject {
        check(live() && active())
        val dir = File(files.mediaRoot(thread),"events")
        check(dir == dir.canonicalFile && (dir.isDirectory || dir.mkdirs()) && dir.usableSpace > MAX*2)
        val temp = File.createTempFile("event-", ".part",dir)
        try {
            val hash = MessageDigest.getInstance("SHA-256")
            if (document.isEmpty()) hash.update("$job/$seq/".toByteArray())
            else DeliveredDocument.bind(hash,thread,seq,document)
            DigestOutputStream(temp.outputStream().buffered(),hash).use(write)
            require(temp.length() in 1..MAX)
            var replyHint = ""
            val (kind,ext) = if (document.isEmpty()) format(temp) else {
                val text = DeliveredDocument.text(temp.readBytes())
                if (document=="html") replyHint = DeliveredDocument.replyHint(text)
                DeliveredDocument.label(document,label) to document
            }
            if (source in setOf("view_image","attachment_read","frame","sheet","render")) require(kind=="IMAGE")
            val id = hash.digest().joinToString("") { "%02x".format(it) }
            val name = "$source.$id.$ext"
            require(eventName.matches(name))
            val image = when(kind) {
                "IMAGE" -> files.decode(temp,256)
                "VIDEO" -> poster(temp)
                else -> null
            }
            val thumb = image?.let {
                try { ByteArrayOutputStream().apply { check(it.compress(Bitmap.CompressFormat.JPEG,83,this)) }.toByteArray() }
                finally { it.recycle() }
            }
            val dest = File(dir,name)
            val db = host.versions.db
            db.beginTransactionNonExclusive()
            val ref: Attachments.Ref
            try {
                check(live() && active())
                val keys = arrayOf(thread,seq.toString())
                db.rawQuery("SELECT 1 FROM turns WHERE thread=? AND seq=? AND role='user'",keys).use { check(it.moveToFirst()) }
                var next = 6
                var existing = -1
                var storedKind = kind
                var count = 0
                db.rawQuery("SELECT position,name,kind FROM chat_attachments WHERE thread=? AND seq=? AND position>=6",keys).use {
                    while (it.moveToNext()) {
                        val pos = it.getInt(0)
                        val stored = it.getString(1)
                        next = maxOf(next,pos+1)
                        if (name == stored) {
                            existing = pos
                            storedKind = it.getString(2)
                        }
                        if (stored.startsWith("$source.")) count++
                    }
                }
                check(existing >= 0 || count < (if(kind=="IMAGE") 16 else 4))
                check(dest == dest.canonicalFile && temp.setReadOnly() && temp.renameTo(dest))
                if (existing < 0) db.execSQL("INSERT INTO chat_attachments VALUES(?,?,?,?,?,?)",
                    arrayOf(thread,seq,next,name,kind,thumb))
                ref = Attachments.Ref(if(existing<0) next else existing,name,storedKind)
                db.setTransactionSuccessful()
            } finally { db.endTransaction() }
            host.runOnUiThread {
                if (!host.isDestroyed && host.thread==thread) host.live?.takeIf { it.current() }?.media?.let { items ->
                    items[seq]=(items[seq].orEmpty().filter { it.position!=ref.position }+ref).sortedBy { it.position }
                }
            }
            return JSONObject().put("status","ok").put("kind",ref.kind).put("bytes",dest.length()).apply {
                if(document.isNotEmpty()) put("delivery",JSONObject().put("id",id).put("format",document)
                    .put("state","attached").put("verifiedByUser",false).apply {
                        if (replyHint.isNotEmpty()) put("interactionWarning",replyHint)
                    })
            }
        } finally { temp.delete() }
    }
}
