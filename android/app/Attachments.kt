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

/** User-selected content stays private to the originating conversation. */
internal class Attachments(private val host: Main) {
    companion object { const val REQUEST_CODE = 30602 }
    private class Picker(val thread: String, val generation: Int, val photos: Boolean, val source: String)
    private class Approval(
        val items: List<AttachmentFiles.Item>, val thread: String, val generation: Int,
        val revision: String, val text: String
    )
    class Card(val name: String, val kind: String, val thumbnail: Bitmap?)

    private val pending = mutableStateMapOf<String, List<AttachmentFiles.Item>>()
    private var approved: Approval? = null
    private var owner by mutableStateOf<Any?>(null)
    private var picker: Picker? = null
    private var loading: CancellationSignal? = null
    private val zh get() = host.resources.configuration.locales[0].language == "zh"
    private val db get() = host.versions.db

    fun open() {
        db.execSQL("CREATE TABLE IF NOT EXISTS chat_attachments(" +
            "thread TEXT,seq INTEGER,position INTEGER,name TEXT,kind TEXT,thumb BLOB," +
            "PRIMARY KEY(thread,seq,position))")
    }

    fun items() = pending[host.thread].orEmpty()
    fun hasPending() = items().isNotEmpty()
    fun preview() = items().firstOrNull()?.thumbnail
    fun awaitingRequest() = approved != null
    fun endTurn() { approved = null }

    fun defaultPrompt(): String = if (zh) "请查看随附的内容。" else "Please review the attachments."

    fun selecting() = owner != null

    private fun release(token: Any): Boolean {
        if (owner !== token) return false
        owner = null
        return true
    }

    /** Revoke in-flight grants without dropping another chat's unsent selection. */
    fun detach() {
        owner?.let { release(it) }
        loading?.cancel()
        loading = null
        approved = null
        // Leave the original picker slot occupied until the OS returns its result.
    }

    fun clear() {
        detach()
        pending.remove(host.thread)
    }

    fun remove(item: AttachmentFiles.Item) {
        if (selecting()) return
        val rest = items().filterNot { it === item }
        if (rest.isEmpty()) pending.remove(host.thread) else pending[host.thread] = rest
    }

    fun erase(id: String) {
        pending.remove(id)
        trim()
        db.delete("chat_attachments", "thread=?", arrayOf(id))
    }

    // Only display cards join the message transaction. No URIs, raw files,
    // permissions or attachment content are written to the model transcript.
    private fun consent() = approved?.takeIf {
        it.generation==host.generation && it.thread==host.thread && host.running && host.task.optString("thread")==host.thread
    }
    fun sending():List<Ref> = consent()?.items?.mapIndexed { i,item -> Ref(i,item.name,item.label) }.orEmpty()

    fun record(seq: Int) {
        val consent = consent() ?: return
        consent.items.forEachIndexed { index, item ->
            db.execSQL("INSERT INTO chat_attachments VALUES(?,?,?,?,?,?)",
                arrayOf(consent.thread, seq, index, item.name, item.label, item.encodedThumb))
        }
    }

    // Display metadata travels with the transcript page, pixels only with visible cards.
    class Ref(val position:Int, val name:String, val kind:String)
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
        val size=BitmapFactory.Options().apply { inJustDecodeBounds=true }
        BitmapFactory.decodeByteArray(data,0,data.size,size)
        if (size.outWidth !in 1..320 || size.outHeight !in 1..320) return null
        val decoded=BitmapFactory.decodeByteArray(data,0,data.size) ?: return null
        if(epoch.get()==stamp) pixels.put(key,decoded)
        return decoded
    }

    fun pick(source: String) = launchPicker(true, source)
    @JvmOverloads fun pickFile(source: String = "file") = launchPicker(false, source)

    private fun launchPicker(photos: Boolean, source: String) {
        if (selecting() || host.isFinishing || host.isDestroyed ||
            picker != null || approved != null || host.live == null || !host.live.current()) return
        if (items().size >= AttachmentFiles.MAX_ITEMS) {
            host.message(if (zh) "一条消息最多添加 6 项。" else "Add up to 6 attachments per message.")
            return
        }
        val token = Picker(host.thread, host.generation, photos, source)
        picker = token
        owner = token
        try {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType(if (photos) "image/*" else "*/*")
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            if (photos) intent.putExtra(Intent.EXTRA_MIME_TYPES,
                arrayOf("image/jpeg", "image/png", "image/webp"))
            host.startActivityForResult(intent, REQUEST_CODE)
        } catch (_: Exception) {
            picker = null
            release(token)
            host.message(if (zh) "系统文件选择器不可用。" else "Document picker unavailable.")
        }
    }

    fun result(code: Int, intent: Intent?) {
        val token = picker ?: return
        picker = null
        if (!current(token)) { release(token); return }
        if (code != Activity.RESULT_OK || intent == null) { release(token); return }
        val uris = linkedSetOf<Uri>()
        try {
            intent.data?.let { uris.add(it) }
            intent.clipData?.let { clips ->
                AttachmentFiles.checkCount(clips.itemCount)
                for (i in 0 until clips.itemCount) uris.add(clips.getItemAt(i).uri ?: throw IOException())
            }
            if (uris.isEmpty()) throw IOException()
            AttachmentFiles.checkCount(uris.size + items().size)
        } catch (problem: Exception) {
            release(token)
            report(problem)
            return
        }
        val prior = items()
        val signal = CancellationSignal()
        loading = signal
        host.frame.postDelayed({
            if (loading === signal && release(token)) {
                loading = null
                signal.cancel()
                host.message(if (zh) "读取附件超时。" else "Loading the attachments timed out.")
            }
        }, 45000)
        Thread({
            try {
                val files = AttachmentFiles(host)
                val staged = prior.toMutableList()
                for (uri in uris) {
                    signal.throwIfCanceled()
                    val item = files.read(uri, token.photos, signal)
                    item.pictures.forEach { it.source = token.source }
                    staged.add(item)
                    AttachmentFiles.check(staged)
                }
                host.runOnUiThread {
                    if (loading !== signal) return@runOnUiThread
                    if (!current(token)) {
                        loading = null
                        release(token)
                        return@runOnUiThread
                    }
                    loading = null
                    release(token)
                    val others = pending.filterKeys { it != token.thread }.values.flatten()
                    if ((others + staged).sumOf { it.bytes } > 12_000_000 || others.size + staged.size > 30) {
                        host.message(if (zh) "待发送附件过多，请先移除其他会话中的部分附件。"
                            else "Remove some pending attachments in other chats first.")
                        return@runOnUiThread
                    }
                    pending[token.thread] = staged
                    val operation = if (token.photos) "attachment.pick" else "attachment.file"
                    host.outcomes.observed(operation, token.source)
                }
            } catch (error: Throwable) {
                if (error !is Exception && error !is OutOfMemoryError) throw error
                host.runOnUiThread {
                    if (loading === signal && release(token)) {
                        loading = null
                        report(error)
                    }
                }
            }
        }, "Vivy attachment reader").start()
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
        val grant = Approval(list, host.thread, host.generation + 1, host.gateway.modelRevision(), text)
        approved = grant
        launch.run()
        if (host.running && host.generation == grant.generation) pending.remove(grant.thread)
        else if (approved === grant) approved = null
    }

    @Throws(IOException::class)
    fun take(generation: Int): Images.Attachment? {
        val grant = approved ?: return null
        approved = null
        fun current() = host.running && host.generation == generation && host.thread == grant.thread &&
            host.gateway.modelRevision() == grant.revision
        if (generation != grant.generation || !current() || host.steps != 0 ||
            host.task.optString("thread") != grant.thread || host.task.optString("requirement") != grant.text ||
            host.task.optBoolean("manual")) throw IOException("Attachments no longer belong to this turn")
        return AttachmentFiles.bundle(grant.items).restrictTo { current() }
    }
}
