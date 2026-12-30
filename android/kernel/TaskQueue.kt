package app.vivy.android

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.UUID

/** Waiting messages belong to a chat and its predecessor turn, not to the visible composer. */
internal class TaskQueue(private val host: Main) {
    data class Entry(val id: String, val text: String, val files: List<String>,
                     val kinds: List<String>, val target: String, val after: String, val plan: Boolean,
                     val effort: String, val profile: String)

    private val db get() = host.versions.db
    private val waiting = mutableStateMapOf<String,List<Entry>>()
    var saving by mutableStateOf(false)
        private set
    private var launching: Entry? = null
    private var editingQueue = false

    fun editingQueue(open: Boolean) {
        editingQueue=open
        if(!open && !host.isDestroyed && !host.isFinishing) host.frame.post {
            if(!host.isDestroyed && !host.isFinishing) ready()
        }
    }

    fun entries(): List<Entry> = waiting[host.thread].orEmpty()

    // Called on the workspace executor before the attachment sweep.
    fun open() {
        db.execSQL("CREATE TABLE IF NOT EXISTS task_queue(id TEXT PRIMARY KEY,thread TEXT,rank INTEGER,body TEXT,target TEXT,predecessor TEXT,plan INTEGER,effort TEXT,profile TEXT)")
        db.execSQL("CREATE INDEX IF NOT EXISTS queue_order ON task_queue(thread,rank)")
        db.execSQL("CREATE TABLE IF NOT EXISTS queue_files(id TEXT,thread TEXT,position INTEGER,sha TEXT,info TEXT,name TEXT,kind TEXT,thumb BLOB,PRIMARY KEY(id,position))")
        db.execSQL("CREATE TRIGGER IF NOT EXISTS queue_cleanup AFTER DELETE ON task_queue BEGIN DELETE FROM queue_files WHERE id=OLD.id; END")
        val names=mutableMapOf<String,MutableList<String>>()
        val kinds=mutableMapOf<String,MutableList<String>>()
        db.rawQuery("SELECT id,name,kind FROM queue_files ORDER BY position",null).use { c ->
            while(c.moveToNext()) {
                names.getOrPut(c.getString(0)){mutableListOf()}.add(c.getString(1))
                kinds.getOrPut(c.getString(0)){mutableListOf()}.add(c.getString(2))
            }
        }
        val rows=mutableMapOf<String,MutableList<Entry>>()
        db.rawQuery("SELECT id,thread,body,target,predecessor,plan,effort,profile FROM task_queue ORDER BY thread,rank",null).use { c ->
            while(c.moveToNext()) rows.getOrPut(c.getString(1)){mutableListOf()}.add(
                Entry(c.getString(0),c.getString(2),names[c.getString(0)].orEmpty(),kinds[c.getString(0)].orEmpty(),
                    c.getString(3),c.getString(4),c.getInt(5)!=0,c.getString(6),c.getString(7)))
        }
        waiting.putAll(rows)
    }

    fun erase(thread: String) {
        db.delete("task_queue","thread=?",arrayOf(thread))
        waiting.remove(thread)
        Schedules.remove(host,thread)
    }

    private fun notice(zh: String,en: String) = host.message(if(host.outcomes.chinese()) zh else en)

    private fun save(next: List<Entry>, added: Entry? = null,
                     files: List<AttachmentFiles.Item> = emptyList(), removed: String? = null): Boolean {
        if(saving || host.isDestroyed || host.isFinishing) return false
        val thread=host.thread
        val old=entries()
        waiting[thread]=next
        saving=true
        host.workspace.execute {
            val ok=runCatching {
                db.beginTransactionNonExclusive()
                try {
                    check(host.sessions.exists(thread))
                    if(removed!=null) db.delete("task_queue","thread=? AND id=?",arrayOf(thread,removed))
                    next.forEachIndexed { rank,row ->
                        if(row===added) {
                            db.execSQL("INSERT INTO task_queue VALUES(?,?,?,?,?,?,?,?,?)",
                                arrayOf(row.id,thread,rank,row.text,row.target,row.after,if(row.plan)1 else 0,row.effort,row.profile))
                            files.forEachIndexed { i,item ->
                                db.execSQL("INSERT INTO queue_files VALUES(?,?,?,?,?,?,?,?)",
                                    arrayOf(row.id,thread,i,item.sha,item.metadata().toString(),item.name,item.label,item.encodedThumb))
                            }
                            if(files.isNotEmpty()) host.attachments.discardDraft(thread)
                            if(thread==host.versions.get("context.id","initial"))
                                db.delete("kv","k='composer'",null)
                        } else if(old.getOrNull(rank)!=row) {
                            db.execSQL("UPDATE task_queue SET rank=?,body=? WHERE id=? AND thread=?",
                                arrayOf(rank,row.text,row.id,thread))
                        }
                    }
                    db.setTransactionSuccessful()
                } finally { db.endTransaction() }
            }.isSuccess
            host.runOnUiThread {
                saving=false
                if(host.isDestroyed || host.isFinishing) return@runOnUiThread
                if(added!=null) host.attachments.queueSaved(thread,ok)
                if(waiting[thread]==next) {
                    if(!ok) {
                        waiting[thread]=old
                        if(added!=null) {
                            if(thread==host.thread && host.live.draft.isEmpty()) host.live.draft=added.text
                        }
                        notice("未能保存排队消息","Couldn't save the queue")
                        return@runOnUiThread
                    }
                    if(removed!=null) host.attachments.reclaim(thread)
                }
                ready()
            }
        }
        return true
    }

    private fun valid(text: String): Boolean {
        if(text.isBlank() || text.length>4000) return false
        if(text.startsWith("/local ") || Distribution.requested(text) || PlatformExecutor.requested(text)) {
            notice("本地命令请单独执行","Run local commands separately")
            return false
        }
        return true
    }

    fun add(text: String): Boolean {
        val task=host.task
        if(!host.running || host.attachments.selecting() || host.thread!=task.optString("thread")) return false
        val files=host.attachments.items()
        val body=if(text.isBlank() && files.isNotEmpty()) host.attachments.defaultPrompt() else text.trim()
        if(!valid(body)) return false
        val id=task.optString("taskId")
        val target=task.optString("targetId")
        if(id.isEmpty() || target.isEmpty()) return false
        val row=Entry(UUID.randomUUID().toString(),body,files.map{it.name},files.map{it.label},target,id,
            host.sessions.planning(),host.sessions.effort(),Schedules.foregroundProfile(host.gateway))
        if(!save(entries()+row,row,files)) return false
        host.attachments.takeQueued()
        return true
    }

    fun move(id: String, delta: Int): Boolean {
        val list=entries().toMutableList()
        val index=list.indexOfFirst{it.id==id}
        if(index<0 || index+delta !in list.indices) return false
        list.add(index+delta,list.removeAt(index))
        return save(list)
    }

    fun edit(id: String, text: String): Boolean {
        val item=entries().find{it.id==id} ?: return false
        val body=if(text.isBlank() && item.files.isNotEmpty()) host.attachments.defaultPrompt() else text.trim()
        if(!valid(body)) return false
        return save(entries().map { if(it.id==id) it.copy(text=body) else it })
    }

    fun remove(id: String): Boolean {
        if(entries().none{it.id==id}) return false
        return save(entries().filterNot{it.id==id},removed=id)
    }

    companion object {
        @JvmStatic fun canContinue(task:org.json.JSONObject):Boolean {
            val status=task.optString("status")
            return !(task.has("updateCall") && status=="Activated") &&
                status in setOf("Completed","Answered","Draft saved","Activated","Exported")
        }
    }

    // Only the detached owner could mutate this thread. Its snapshot reflects
    // committed claims, including the last claim leaving an empty queue.
    fun takeBack(thread:String, owner:TaskQueue) {
        check(owner.host.thread==thread && owner.host.recoveryThread==thread)
        val remaining=owner.entries()
        if(remaining.isEmpty()) waiting.remove(thread) else waiting[thread]=remaining
    }

    var dispatchPending=false
        private set
    fun afterTurn() {
        if(entries().isEmpty()) return
        val owner=host.thread
        dispatchPending=true
        if(!host.frame.post {
            dispatchPending=false
            if(owner==host.thread && !host.isDestroyed && !host.isFinishing) ready()
        }) dispatchPending=false
    }

    fun ready() {
        if(!editingQueue && canContinue(host.task) &&
            entries().firstOrNull()?.after==host.task.optString("taskId")) start()
    }

    // A saved account can be resealed when selected again. Legacy queue
    // rows have only the revision key and still require an exact match.
    fun matchesConnection(row:Entry):Boolean =
        runCatching { Schedules.matchesForeground(host.gateway,row.profile) }.getOrDefault(false)

    fun start() {
        val row=entries().firstOrNull() ?: return
        if(saving || launching!=null || host.isDestroyed || host.isFinishing || host.tasks.busyForMessage() ||
            host.live?.checked!=true || host.agent?.checked()!=true || host.agent.fault().isNotEmpty()) return
        if(!matchesConnection(row)) {
            notice("请恢复原模型连接后继续队列","Restore the original connection to run this queue")
            return
        }
        val target=runCatching{host.space.target()}.getOrNull()
        if(target==null || target.optBoolean("unavailable") || target.optString("id")!=row.target) {
            notice("请先恢复原工作目录","Restore the original workspace first")
            return
        }
        launching=row
        try { host.tasks.launchQueued(row) } finally { launching=null }
    }

    private var trigger: org.json.JSONObject?=null
    fun runScheduled(entry:Entry,rule:org.json.JSONObject) {
        check(!saving && launching==null && entries().isEmpty())
        launching=entry
        trigger=rule
        try { host.tasks.launchQueued(entry) } finally { launching=null; trigger=null }
    }
    fun sending() = launching!=null
    fun refs() = launching?.let { row ->
        row.files.mapIndexed { index,name -> Attachments.Ref(index,name,row.kinds[index]) }
    }

    // Session append owns this transaction. A crash either leaves the entry waiting
    // or leaves a single resumable user turn with all its original attachment refs.
    fun claim(seq: Int) {
        val row=launching ?: return
        val thread=host.thread
        check(host.task.optString("taskId")==row.id && host.task.optString("targetId")==row.target)
        trigger?.let {
            Schedules.claim(host,it)
            host.versions.put("composer",host.live.draft)
            return
        }
        db.execSQL("INSERT INTO imports SELECT thread,?,position,sha,info FROM queue_files WHERE id=? AND thread=?",
            arrayOf(seq,row.id,thread))
        db.execSQL("INSERT INTO chat_attachments SELECT thread,?,position,name,kind,thumb FROM queue_files WHERE id=? AND thread=?",
            arrayOf(seq,row.id,thread))
        check(db.delete("task_queue","id=? AND thread=?",arrayOf(row.id,thread))==1)
        db.execSQL("UPDATE task_queue SET predecessor=? WHERE thread=?",arrayOf(row.id,thread))
        host.versions.put("composer",host.live.draft)
    }

    fun committed() {
        val row=launching ?: return
        waiting[host.thread]=entries().drop(1).map { it.copy(after=row.id) }
    }
}
