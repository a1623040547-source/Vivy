package app.vivy.android

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.CancellationSignal
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import android.util.LruCache
import java.io.IOException
import java.io.File
import org.json.JSONObject

/** User-selected content stays private to the originating conversation. */
internal class Attachments(private val host: Main) {
    companion object {
        const val REQUEST_CODE = 30602
        fun pickerIntent(photos: Boolean): Intent {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType(if (photos) "image/*" else "*/*")
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            if (photos) intent.putExtra(Intent.EXTRA_MIME_TYPES,
                arrayOf("image/jpeg", "image/png", "image/webp"))
            return intent
        }
        fun selectedUris(intent: Intent): Set<Uri> {
            val uris = linkedSetOf<Uri>()
            intent.data?.let { uris.add(it) }
            intent.clipData?.let { clips ->
                AttachmentFiles.checkCount(clips.itemCount)
                for (i in 0 until clips.itemCount) uris.add(clips.getItemAt(i).uri ?: throw IOException())
            }
            if (uris.isEmpty()) throw IOException()
            return uris
        }
        private val copies=java.util.concurrent.Executors.newSingleThreadExecutor { Thread(it,"Vivy imports") }
        private val firstOpen=java.util.concurrent.atomic.AtomicBoolean(true)
    }
    private class Picker(val thread: String, val generation: Int, val photos: Boolean, val source: String,
                         val camera: ShellActivity? = null)
    private class Approval(
        val items: List<AttachmentFiles.Item>, val thread: String, val generation: Int,
        val text: String
    )
    class Card(val name: String, val kind: String, val thumbnail: Bitmap?)

    private val pending = mutableStateMapOf<String, List<AttachmentFiles.Item>>()
    private var approved: Approval? = null
    private var owner by mutableStateOf<Any?>(null)
    private var picker: Picker? = null
    private var shot: CameraDraft? = null
    private var loading: CancellationSignal? = null
    private val zh get() = host.resources.configuration.locales[0].language == "zh"
    var progress by mutableStateOf("")
        private set
    fun cancelImport(){ if(loading!=null || picker?.camera != null)detach() }
    private val db get() = host.versions.db

    fun open() {
        host.tasks.queue.open()
        db.execSQL("CREATE TABLE IF NOT EXISTS imports(thread TEXT,seq INTEGER,position INTEGER,sha TEXT,info TEXT,PRIMARY KEY(thread,seq,position))")
        db.execSQL("CREATE INDEX IF NOT EXISTS imports_lookup ON imports(thread,sha)")
        db.execSQL("CREATE TABLE IF NOT EXISTS chat_attachments(" +
            "thread TEXT,seq INTEGER,position INTEGER,name TEXT,kind TEXT,thumb BLOB," +
            "PRIMARY KEY(thread,seq,position))")
        db.execSQL("CREATE TABLE IF NOT EXISTS draft_files(thread TEXT,position INTEGER,sha TEXT,info TEXT,pages INTEGER,thumb BLOB,PRIMARY KEY(thread,position))")
        // Only the foreground composer owns drafts. Recovery workers must never adopt them.
        if(host.recoveryThread==null) restoreDrafts()
        if(firstOpen.getAndSet(false))copies.execute{
            runCatching{CameraDraft.prune(host.applicationContext)}
            runCatching{MediaShare.prune(host.cacheDir)}
            runCatching{AttachmentFiles(host).sweep()}
        }
    }

    // Open runs on the workspace executor. Restore bounded display metadata, never grants
    // or file contents. Resolve the private root again rather than trusting a saved path.
    private fun restoreDrafts() {
        val files=AttachmentFiles(host)
        val rows=mutableMapOf<String,MutableList<AttachmentFiles.Item>>()
        var bytes=0
        var missing=false
        db.rawQuery("SELECT thread,sha,info,pages,thumb FROM draft_files ORDER BY thread,position",null).use { c ->
            while(c.moveToNext()) {
                val thread=c.getString(0)
                try {
                    val sha=c.getString(1)
                    val info=JSONObject(c.getString(2))
                    require(sha.matches(Regex("[a-f0-9]{64}")) && sha==info.getString("sha256"))
                    val file=File(files.root(thread),sha)
                    require(file==file.canonicalFile && file.isFile && file.length()==info.getLong("bytes"))
                    val data=if(c.isNull(4)) null else c.getBlob(4)
                    val image=if(bytes<12_000_000 && data!=null) decodeThumbnail(data) else null
                    val item=AttachmentFiles.Item(info.getString("name"),info.getString("format"),file,
                        info.getString("type"),sha,info.getLong("bytes"),image,c.getInt(3),data)
                    bytes+=item.bytes
                    rows.getOrPut(thread){mutableListOf()}.add(item)
                } catch (_:Exception) { missing=true }
            }
        }
        pending.putAll(rows)
        if(missing) host.runOnUiThread {
            if(!host.isDestroyed) host.message(if(zh)"部分草稿附件不可用，请在发送前检查。" else "Some draft attachments are unavailable. Check before sending.")
        }
    }

    private val editing=mutableStateMapOf<String,List<AttachmentFiles.Item>>()
    fun hasDraft() = (editing[host.thread] ?: items()).isNotEmpty()

    // Serialize with copy and cleanup. A completed picker result is shown only once durable.
    private fun saveDraft(next:List<AttachmentFiles.Item>, saved:()->Unit = {}) {
        val thread=host.thread
        editing[thread]=next
        copies.execute {
            val result=runCatching {
                db.beginTransactionNonExclusive()
                try {
                    check(next.isEmpty() || host.versions.get("context.id","initial")==thread || host.sessions.exists(thread))
                    discardDraft(thread)
                    if(next.isNotEmpty()) {
                        db.execSQL("INSERT OR IGNORE INTO chats(id,title,updated,n) VALUES(?,?,?,0)",
                            arrayOf(thread,if(zh)"附件草稿" else "Attachment draft",System.currentTimeMillis()))
                        next.forEachIndexed { i,item ->
                            db.execSQL("INSERT INTO draft_files VALUES(?,?,?,?,?,?)",
                                arrayOf(thread,i,item.sha,item.metadata().toString(),item.pages,item.encodedThumb))
                        }
                    }
                    db.setTransactionSuccessful()
                } finally { db.endTransaction() }
            }
            host.runOnUiThread {
                if(editing.remove(thread)!==next || host.isDestroyed) return@runOnUiThread
                if(result.isSuccess) {
                    if(next.isEmpty()) pending.remove(thread) else pending[thread]=next
                    if(host.thread==thread && host.live!=null) {
                        host.sessions.queueInput()
                        saved()
                    }
                } else host.message(if(zh)"未能保存附件更改" else "Couldn't save attachment changes.")
                reclaim(thread)
                host.tasks.queue.ready()
            }
        }
    }

    fun discardDraft(thread:String) {
        check(db.inTransaction())
        db.execSQL("DELETE FROM draft_files WHERE thread=?",arrayOf(thread))
    }

    fun items() = pending[host.thread].orEmpty()
    fun hasPending() = items().isNotEmpty()
    fun preview() = items().firstOrNull()?.thumbnail
    fun awaitingRequest() = approved != null
    fun endTurn() { approved = null }
    fun committed() {
        approved?.let { if(pending[it.thread]===it.items) pending.remove(it.thread) }
        approved = null
    }

    fun defaultPrompt(): String = if (zh) "请查看随附的内容。" else "Please review the attachments."

    fun selecting() = owner != null || editing.containsKey(host.thread) || savingFiles.containsKey(host.thread)

    private fun release(token: Any): Boolean {
        if (owner !== token) return false
        progress=""
        owner = null
        if(!host.isDestroyed && !host.isFinishing) host.frame.post {
            if(!host.isDestroyed && !host.isFinishing) host.tasks.queue.ready()
        }
        return true
    }

    // Queue cleanup behind any in-flight copy, before another picker can publish.
    private val savingFiles = mutableStateMapOf<String,List<AttachmentFiles.Item>>()
    fun takeQueued() {
        val thread=host.thread
        pending.remove(thread)?.let { savingFiles[thread]=it }
    }
    fun queueSaved(thread:String, success:Boolean) {
        val files=savingFiles.remove(thread) ?: return
        if(!success) pending[thread]=files + pending[thread].orEmpty()
    }
    fun reclaim(thread:String) {
        // A copy may have landed on disk but not yet reached the UI callback.
        if((loading!=null && thread==host.thread) || editing.containsKey(thread)) return
        val keep=(pending[thread].orEmpty()+savingFiles[thread].orEmpty()).map{it.sha}.toSet()
        copies.execute{runCatching{AttachmentFiles(host).reclaim(thread,keep)}}
    }

    /** Revoke in-flight grants without dropping another chat's unsent selection. */
    fun detach() {
        picker?.camera?.let { closeCamera(it) }
        owner?.let { release(it) }
        val signal=loading
        loading = null
        signal?.let{it.cancel();reclaim(host.thread)}
        approved = null
        // Leave the original picker slot occupied until the OS returns its result.
    }

    fun clear() {
        detach()
        if(!selecting() && hasPending()) saveDraft(emptyList())
    }

    fun remove(item: AttachmentFiles.Item) {
        if (selecting()) return
        val rest = items().filterNot { it === item }
        if(rest.size!=items().size) saveDraft(rest)
    }

    fun erase(id: String) {
        editing.remove(id)
        discardDraft(id)
        savingFiles.remove(id)
        pending.remove(id)
        trim()
        db.delete("imports","thread=?",arrayOf(id))
        db.delete("chat_attachments", "thread=?", arrayOf(id))
    }

    // Only display cards join the message transaction. No URIs, raw files,
    // permissions or attachment content are written to the model transcript.
    private fun consent() = approved?.takeIf {
        it.generation==host.generation && it.thread==host.thread && host.running && host.task.optString("thread")==host.thread
    }
    fun share(items:List<AttachmentFiles.Item>, launch:()->Unit){
        check(approved==null && host.agentOrigin!=null && !host.running && !hasPending())
        val grant=Approval(items,host.thread,host.generation+1,"")
        approved=grant
        try{launch()}finally{if(approved===grant && !host.running)approved=null}
    }
    fun sending():List<Ref> = consent()?.items?.mapIndexed { i,item -> Ref(i,item.name,item.label) }.orEmpty()

    fun record(seq: Int) {
        val consent = consent() ?: return
        if(pending[consent.thread]===consent.items) discardDraft(consent.thread)
        consent.items.forEachIndexed { index, item ->
            db.execSQL("INSERT INTO imports VALUES(?,?,?,?,?)",arrayOf(consent.thread,seq,index,item.sha,item.metadata().toString()))
            db.execSQL("INSERT INTO chat_attachments VALUES(?,?,?,?,?,?)",
                arrayOf<Any?>(consent.thread, seq, index, item.name, item.label, item.encodedThumb))
        }
    }

    // Display metadata travels with the transcript page, pixels only with visible cards.
    class Ref(val position:Int, internal val stored:String, rawKind:String) {
        val kind = if(position>=6) rawKind else when(rawKind.substringBefore(" · ")) {
            "MP4","MOV","WEBM","MKV","M4V","3GP","VIDEO" -> "VIDEO"
            "M4A","MP3","WAV","OGG","FLAC","AAC","OPUS","AUDIO" -> "AUDIO"
            else -> rawKind
        }
        val source = when {
            position<6 -> "upload"
            ChatArtifacts.eventName.matches(stored) -> stored.substringBefore('.')
            else -> "generated"
        }
        val observation = source !in setOf("upload","generated","delivery")
        val name = if(position<6 || source=="generated") stored else source+"."+stored.substringAfterLast('.')
    }
    fun generated(thread:String,seq:Int,name:String,jpeg:ByteArray):Ref {
        // Leave the user-selected slots untouched.
        db.beginTransactionNonExclusive()
        try {
            val position=db.rawQuery("SELECT coalesce(max(position),5)+1 FROM chat_attachments WHERE thread=? AND seq=?",
                arrayOf(thread,seq.toString())).use { it.moveToFirst(); maxOf(6,it.getInt(0)) }
            db.execSQL("INSERT INTO chat_attachments VALUES(?,?,?,?,?,?)",
                arrayOf(thread,seq,position,name,"IMAGE",jpeg))
            db.setTransactionSuccessful()
            return Ref(position,name,"IMAGE")
        } finally { db.endTransaction() }
    }
    fun refs(thread:String, from:Int, to:Int):Map<Int,List<Ref>> {
        val rows=mutableMapOf<Int,MutableList<Ref>>()
        db.rawQuery("SELECT seq,position,name,kind FROM chat_attachments WHERE thread=? AND seq BETWEEN ? AND ? ORDER BY seq,position",
            arrayOf(thread,from.toString(),to.toString())).use { cursor ->
            while(cursor.moveToNext()) rows.getOrPut(cursor.getInt(0)){ mutableListOf() }
                .add(Ref(cursor.getInt(1),cursor.getString(2),cursor.getString(3)))
        }
        return rows
    }
    private val pixels=object:LruCache<String,Bitmap>(minOf(8*1024*1024,(Runtime.getRuntime().maxMemory()/24).toInt())) {
        override fun sizeOf(key:String,value:Bitmap)=value.allocationByteCount
    }
    private val epoch=java.util.concurrent.atomic.AtomicLong()
    fun trim() { epoch.incrementAndGet(); pixels.evictAll() }
    fun thumbnail(thread:String,seq:Int,ref:Ref):Bitmap? {
        val stamp=epoch.get()
        val key="$stamp/$thread/$seq/${ref.position}"
        pixels.get(key)?.let { return it }
        val data=db.rawQuery("SELECT thumb FROM chat_attachments WHERE thread=? AND seq=? AND position=?",
            arrayOf(thread,seq.toString(),ref.position.toString())).use {
            if (!it.moveToFirst() || it.isNull(0)) return null
            it.getBlob(0)
        }
        val decoded=decodeThumbnail(data) ?: return null
        if(epoch.get()==stamp) pixels.put(key,decoded)
        return decoded
    }

    private fun decodeThumbnail(data:ByteArray):Bitmap? {
        val size=BitmapFactory.Options().apply { inJustDecodeBounds=true }
        BitmapFactory.decodeByteArray(data,0,data.size,size)
        if (size.outWidth !in 1..320 || size.outHeight !in 1..320) return null
        return BitmapFactory.decodeByteArray(data,0,data.size)
    }

    fun pick(source: String) = launchPicker(true, source)
    @JvmOverloads fun pickFile(source: String = "file") = launchPicker(false, source)

    fun takePhoto() {
        val screen = host.permissionWindow() ?: return
        launchPicker(true, "camera", screen)
    }

    fun saveCamera(screen: ShellActivity, state: android.os.Bundle) {
        val token = picker ?: return
        if (token.camera === screen && current(token)) shot?.let {
            state.putString("capture.key", it.key)
            state.putString("capture.thread", token.thread)
        }
    }

    fun restoreCamera(screen: ShellActivity, thread: String, key: String) {
        if (host.thread != thread || selecting() || picker != null || approved != null) return
        val token = Picker(thread, host.generation, true, "camera", screen)
        picker = token
        owner = token
        progress = host.getString(R.string.vi_chat_camera_wait)
        copies.execute {
            val draft = runCatching { CameraDraft.restore(screen.applicationContext, key) }.getOrNull()
            host.runOnUiThread {
                if (picker !== token || !current(token)) {
                    finishCamera(token, false)
                    return@runOnUiThread
                }
                shot = draft
                try {
                    checkNotNull(draft).register(screen) { finishCamera(token, it) }
                } catch (_: Exception) {
                    finishCamera(token, false)
                }
            }
        }
    }

    fun closeCamera(screen: ShellActivity) {
        val token = picker ?: return
        if (token.camera === screen) finishCamera(token, false)
    }

    private fun finishCamera(token: Picker, success: Boolean) {
        if (picker !== token) return
        val draft = shot
        shot = null
        draft?.revoke(host)
        try {
            // Queue deletion behind the normal attachment copy, including cancellation and stale results.
            accept(token, if (success && draft != null) Intent().setData(draft.uri) else null)
        } finally {
            if (draft != null) copies.execute { draft.discard() }
        }
    }

    private fun launchPicker(photos: Boolean, source: String, camera: ShellActivity? = null) {
        if (selecting() || host.isFinishing || host.isDestroyed ||
            picker != null || approved != null || host.live == null || !host.live.current()) return
        if (items().size >= AttachmentFiles.MAX_ITEMS) {
            host.message(if (zh) "一条消息最多添加 6 项。" else "Add up to 6 attachments per message.")
            return
        }
        val token = Picker(host.thread, host.generation, photos, source, camera)
        picker = token
        owner = token
        if (camera != null) {
            copies.execute {
                val draft = runCatching { CameraDraft.prepare(camera.applicationContext) }.getOrNull()
                host.runOnUiThread {
                    if (picker !== token || !current(token) || host.permissionWindow() !== camera) {
                        if (draft != null) copies.execute { draft.discard() }
                        finishCamera(token, false)
                        return@runOnUiThread
                    }
                    shot = draft
                    try {
                        checkNotNull(draft).launch(camera) { finishCamera(token, it) }
                    } catch (_: Exception) {
                        finishCamera(token, false)
                        host.message(if (zh) "无法打开相机。" else "Couldn't open the camera.")
                    }
                }
            }
            return
        }
        try {
            val intent = pickerIntent(photos)
            host.startActivityForResult(intent, REQUEST_CODE)
        } catch (_: Exception) {
            picker = null
            release(token)
            host.message(if (zh) "系统文件选择器不可用。" else "Document picker unavailable.")
        }
    }

    fun result(code: Int, intent: Intent?) {
        val token = picker ?: return
        if (token.camera == null) accept(token, intent.takeIf { code == Activity.RESULT_OK })
    }

    private fun accept(token: Picker, intent: Intent?) {
        picker = null
        if (!current(token) || intent == null) { release(token); return }
        val uris: Set<Uri>
        try {
            uris = selectedUris(intent)
            AttachmentFiles.checkCount(uris.size + items().size)
        } catch (problem: Exception) {
            release(token)
            report(problem)
            return
        }
        val prior = items()
        val signal = CancellationSignal()
        loading = signal
        progress=if(zh)"正在导入" else "Importing"
        copies.execute {
            try {
                val files = AttachmentFiles(host)
                val staged = prior.toMutableList()
                for ((index,uri) in uris.withIndex()) {
                    signal.throwIfCanceled()
                    val item = files.read(token.thread,uri,token.photos,signal,camera=token.camera!=null){done,total->
                        val part=if(total>0)"${done*100/total}%" else "${done/1024} KB"
                        host.runOnUiThread{if(loading===signal)progress="${index+1}/${uris.size} · $part"}
                    }
                    if(staged.none{it.sha==item.sha && it.name==item.name})staged.add(item)
                }
                host.runOnUiThread {
                    if (loading !== signal) return@runOnUiThread
                    if (!current(token)) {
                        loading = null
                        reclaim(token.thread)
                        release(token)
                        return@runOnUiThread
                    }
                    loading = null
                    release(token)
                    val others = (pending + editing + savingFiles).filterKeys { it != token.thread }.values.flatten()
                    if ((others + staged).sumOf { it.bytes } > 12_000_000 || others.size + staged.size > 30) {
                        reclaim(token.thread)
                        host.message(if (zh) "待发送附件过多，请先移除其他会话中的部分附件。"
                            else "Remove some pending attachments in other chats first.")
                        return@runOnUiThread
                    }
                    saveDraft(staged) {
                        if (token.camera == null) {
                            val operation = if (token.photos) "attachment.pick" else "attachment.file"
                            host.outcomes.observed(operation, token.source)
                        }
                    }
                }
            } catch (error: Throwable) {
                if (error !is Exception && error !is OutOfMemoryError) throw error
                host.runOnUiThread {
                    if (loading === signal && release(token)) {
                        loading = null
                        reclaim(token.thread)
                        report(error)
                    }
                }
            }
        }
    }

    private fun current(token: Picker) = owner === token && token.generation == host.generation &&
        token.thread == host.thread && !host.isDestroyed && !host.isFinishing

    private fun report(error: Throwable) {
        host.message(when {
            error is AttachmentFiles.Issue -> if (zh) error.zh else error.en
            zh -> "无法读取附件。请确认文件完整，或换用较小的文件。"
            else -> "Couldn't read the attachment. Check the file or try a smaller one."
        })
    }

    private fun matchesDraft(text: String) = host.live.draft.trim().ifBlank { defaultPrompt() } == text

    fun confirmSend(text: String, launch: Runnable) {
        val list = pending[host.thread] ?: return launch.run()
        if (host.running || host.busy || host.hasCandidate() || host.isFinishing || host.isDestroyed ||
            !matchesDraft(text)) return
        val grant = Approval(list, host.thread, host.generation + 1, text)
        approved = grant
        launch.run()
        if (approved === grant && !host.running) approved = null
    }

}
