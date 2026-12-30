package app.vivy.android

import org.json.JSONObject
import android.database.sqlite.SQLiteDatabase
import java.util.UUID

/** Opaque handle. No path or raw document crosses the room boundary before authorization. */
internal class RoomOutput internal constructor(internal val key:String,internal val job:String,
    internal val start:Int,internal val tick:Int,internal val epoch:Long,internal val owner:RoomPort,internal val room:String,internal val generation:Long)

internal object RoomReceipts {
    // A receipt failure cannot undo a turn already accepted by Core.
    fun afterAcceptance(start:Int,register:(Int)->Unit):Int {
        if(start>=0)try { register(start) }
        catch(e:kotlinx.coroutines.CancellationException){ throw e }
        catch(_:Exception){ /* No matching receipt: output remains unavailable. */ }
        return start
    }
    private fun init(db:SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS room_receipt(thread TEXT PRIMARY KEY,job TEXT,seq INTEGER,goal TEXT,project TEXT,epoch INTEGER,base TEXT,revision TEXT,token TEXT)")
        db.execSQL("CREATE TRIGGER IF NOT EXISTS drop_room_receipt AFTER DELETE ON chats BEGIN DELETE FROM room_receipt WHERE thread=OLD.id; END")
    }
    fun arm(a:Main,start:Int,job:String,brief:String,room:String) {
        val target=a.space.currentProject()
        if(!target.startsWith("/local/") || WorkspacePath.resolve(target).root.isNotEmpty())return
        val db=a.versions.db
        init(db)
        val project=a.task.optString("projectId")
        if(project.isEmpty() || job.isEmpty() || a.task.optString("taskId")!=job || !a.access.full())return
        db.execSQL("INSERT OR REPLACE INTO room_receipt VALUES (?,?,?,?,?,?,NULL,NULL,?)",
          arrayOf(a.thread,job,start+1,EnvironmentStore.hash(room+"\u0000"+brief),project,a.access.epoch(),UUID.randomUUID().toString()))
    }
    @JvmStatic fun saved(a:Main,h:SpaceHistory,path:WorkspacePath,prior:String,revision:String) {
        // The authenticated project command supplies the current task. Direct edits cannot issue receipts.
        val task=a.task
        if(task.optString("roomOwner").isEmpty() || task.optString("roomOrigin").isEmpty() || task.optString("taskId").isEmpty() || !a.access.automatic() || !task.has("projectId"))return
        val db=a.versions.db
        init(db)
        db.execSQL("""UPDATE room_receipt SET base=coalesce(base,?),revision=?,
            token=CASE WHEN base IS NULL OR coalesce(revision,base)=? THEN token ELSE NULL END
            WHERE thread=? AND job=? AND seq=? AND project=? AND epoch=?""",
            arrayOf(prior,revision,prior,a.thread,task.optString("taskId"),TurnStore.seq(task),
                h.scope+"/"+path.project,a.access.epoch()))
    }
    // A read can justify inspecting a remaining assignment, never a saved output.
    @JvmStatic fun inspected(a:Main,h:SpaceHistory,path:WorkspacePath,revision:String) {
        val task=a.task
        if(task.optString("roomOwner").isEmpty() || !a.access.automatic() || task.optBoolean("readOnly"))return
        val db=a.versions.db
        init(db)
        db.execSQL("""UPDATE room_receipt SET base=? WHERE thread=? AND job=? AND seq=?
            AND project=? AND epoch=? AND base IS NULL AND revision IS NULL""",
            arrayOf(revision,a.thread,task.optString("taskId"),TurnStore.seq(task),h.scope+"/"+path.project,a.access.epoch()))
    }
    fun resolve(a:Main,thread:String,start:Int,job:String,room:String) =
        evidence(a,thread,start,job,room,false)
    fun evidence(a:Main,thread:String,start:Int,job:String,room:String,allowInspection:Boolean):List<String>? {
        val db=a.versions.db
        init(db)
        return db.rawQuery("""SELECT r.token,r.project,r.base,r.revision,r.goal,t.body
          FROM room_receipt r JOIN turn_runs u ON u.thread=r.thread AND u.seq=r.seq AND u.job=r.job
          JOIN turns t ON t.thread=r.thread AND t.seq=r.seq AND t.role='user'
          WHERE r.thread=? AND r.seq=? AND r.job=? AND r.epoch=? AND r.token IS NOT NULL
          AND u.status IN ('Answered','Completed','Draft saved')""",
          arrayOf(thread,(start+1).toString(),job,a.access.epoch().toString())).use { c ->
            if(!c.moveToFirst() || c.getString(4)!=EnvironmentStore.hash(room+"\u0000"+c.getString(5))) null
            else if(c.isNull(3)) {
                if(allowInspection) List(if(c.isNull(2)) 2 else 3){c.getString(it)} else null
            } else if(c.isNull(2)) null else List(4){c.getString(it)}
        }
    }
    private class Target(val revision:String,val file:String,val doc:String,val instructions:String,val mount:String,val project:String,val scope:String,val priorInstructions:String)
    private fun target(a:Main,ref:RoomOutput):Target {
        val row=checkNotNull(resolve(a,ref.owner.thread,ref.start,ref.job,ref.room))
        check(row[0]==ref.key)
        return document(a,row,WorkspacePath.resolve(a.space.project(ref.owner.thread)))
    }

    fun detached(a:Main,o:RoomOrders.Order):JSONObject? {
        val row=resolve(a,o.thread,0,o.job,o.room) ?: return null
        val target=JSONObject(o.target)
        if(row[1]!=target.getString("id") || row[2]!=target.getString("revision"))return null
        val doc=document(a,row,WorkspacePath.resolve(target.getString("path")))
        if(doc.instructions!=doc.priorInstructions)return null
        return JSONObject().put("content",doc.doc).put("sha256",EnvironmentStore.hash(doc.doc))
            .put("revision",doc.revision).put("path",doc.file).put("project",doc.project)
    }

    private fun document(a:Main,row:List<String>,path:WorkspacePath):Target {
        val db=a.versions.db
        val scope=row[1].removeSuffix("/"+path.project)
        check(path.local() && path.root.isEmpty() && scope==WorkspacePath.DEVICE && path.project.isNotBlank() && row[1]==scope+"/"+path.project)
        val h=SpaceHistory(db,scope)
        val head=h.one("app/"+path.project)
        check(head.rev==row[3])
        val before=h.data(h.find(row[2]))
        val files=h.data(head)
        val key=NoteScope.added(before,files)
        check(ProjectFiles.safe(key))
        val doc=files.getString(key)
        path.check(key)
        check(doc.isNotBlank() && doc.length in 1..12000 && doc.indexOf(0.toChar())<0)
        return Target(head.rev,key,doc,files.optString("AGENTS.md"),path.mount,row[1],scope,
            before.optString("AGENTS.md"))
    }

    private fun version(now:Target):String {
        // Project instructions are mutable. Never let this note-writing task supply its own evidence.
        check(now.instructions==now.priorInstructions)
        return EnvironmentStore.hash(now.project+"/"+now.revision)
    }

    fun rules(a:Main,ref:RoomOutput):RoomRules {
        val now=target(a,ref)
        val digest=EnvironmentStore.hash(now.doc)
        check(ref.owner.current(ref,digest))
        return RoomRules(version(now),now.instructions) { ref.owner.current(ref,digest) }
    }
    fun amend(a:Main,ref:RoomOutput,expected:String,body:String,version:String):Boolean {
        require(body.isNotBlank() && body.length<=12000 && body.indexOf(0.toChar())<0 && body.toByteArray().decodeToString()==body)
        val db=a.versions.db
        db.beginTransaction()
        try{
            val old=target(a,ref)
            check(ref.owner.current(ref,expected) && version(old)==version)
            check(a.thread==ref.owner.thread && a.space.currentProject()==old.mount)
            check(EnvironmentStore.hash(old.doc)==expected && old.doc!=body)
            val change=JSONObject().put("op","write").put("path",old.file).put("body",body)
            val result=a.space.projectTool(JSONObject().put("action","edit").put("revision",old.revision)
                .put("changes",org.json.JSONArray().put(change)))
            check(result.getBoolean("saved"))
            val token=UUID.randomUUID().toString()
            db.compileStatement("UPDATE room_receipt SET revision=?,token=? WHERE thread=? AND token=? AND revision=? AND epoch=?").use { update ->
                update.bindString(1,result.getString("revision"))
                update.bindString(2,token)
                update.bindString(3,ref.owner.thread)
                update.bindString(4,ref.key)
                update.bindString(5,old.revision)
                update.bindLong(6,ref.epoch)
                check(update.executeUpdateDelete()==1)
            }
            val fresh=RoomOutput(token,ref.job,ref.start,a.space.observe(),ref.epoch,ref.owner,ref.room,ref.generation)
            val updated=target(a,fresh)
            check(updated.file==old.file && updated.doc==body && updated.instructions==old.instructions)
            check(a.access.full() && a.access.epoch()==ref.epoch && a.thread==ref.owner.thread)
            db.setTransactionSuccessful()
            return true
        }finally{db.endTransaction()}
    }
    fun page(a:Main,ref:RoomOutput,offset:Int):JSONObject {
        val now=target(a,ref)
        val doc=now.doc
        val rev=EnvironmentStore.hash(now.scope+"/"+now.revision)
        val request=JSONObject().put("path",now.mount).put("file",now.file).put("revision",rev).put("offset",offset)
        val out=a.space.reference(request)
        return JSONObject().put("content",out.getString("content")).put("length",doc.length)
            .put("next",out.opt("next")).put("sha256",EnvironmentStore.hash(doc))
    }
}
