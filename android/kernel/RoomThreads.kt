package app.vivy.android

import android.database.sqlite.SQLiteDatabase
import org.json.JSONObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*

internal class RoomThreads(private val db:SQLiteDatabase) {
    fun hostShelfThreads():List<String> {
        return db.rawQuery(
            "SELECT id FROM chats LEFT JOIN space_context ON thread=id WHERE coalesce(project,'')='' " +
            "AND NOT EXISTS (SELECT 1 FROM room_agents a WHERE a.thread=chats.id)", null
        ).use { rows -> buildList { while (rows.moveToNext()) add(rows.getString(0)) } }
    }
    fun ownerOf(thread:String):String? = db.rawQuery("SELECT scope FROM room_agents WHERE thread=?",arrayOf(thread)).use {
        if(it.moveToFirst())it.getString(0).removeSuffix("/concurrent") else null
    }
    fun scheduled(owner:String):org.json.JSONArray {
        val out=org.json.JSONArray()
        db.rawQuery("SELECT d.rule,d.job,r.status,f.body FROM room_due d " +
            "JOIN room_agents a ON a.thread=d.thread JOIN turn_runs r ON r.thread=d.thread AND r.job=d.job " +
            "JOIN turns f ON f.thread=r.thread AND f.seq=r.seq+1 AND f.role='assistant' " +
            "WHERE a.scope IN (?,?) AND r.status IN ('Answered','Completed','Exported','Activated','Draft saved','Failed','Provider failed') " +
            "AND length(trim(f.body))>0 ORDER BY d.rowid LIMIT 12",arrayOf(owner,"$owner/concurrent")).use {
            while(it.moveToNext())out.put(JSONObject().put("scheduleId",it.getInt(0)).put("job",it.getString(1))
                .put("status",it.getString(2)).put("text",it.getString(3)))
        }
        return out
    }
    fun ackScheduled(owner:String,job:String):Boolean =
        db.delete("room_due","job=? AND thread IN (SELECT thread FROM room_agents WHERE scope IN (?,?))",
            arrayOf(job,owner,"$owner/concurrent"))==1

    // Persist only the event identity. A crash after dispatch is not authority
    // to spend again, nor evidence that the role has saved an assistant line.
    fun claimOpening(owner:String,evidence:String,uid:String):Boolean =
        db.compileStatement("""INSERT OR IGNORE INTO room_openings(scope,evidence,uid)
            SELECT ?1,?2,?3 WHERE NOT EXISTS (
              SELECT 1 FROM room_turns t LEFT JOIN turn_runs r
                ON r.thread=t.thread AND r.seq=t.seq AND r.job=t.job
              WHERE t.scope=?1 AND (?2='' OR r.status IS NULL OR r.status='Running'))
            AND (?2<>'' OR NOT EXISTS (SELECT 1 FROM room_openings WHERE scope=?1))""").use {
            it.bindString(1,owner)
            it.bindString(2,evidence)
            it.bindString(3,uid)
            it.executeInsert()!=-1L
        }

    // Release only failures observed before publishing. A missing confirmation on
    // its own is ambiguous (the role may already have saved the message).
    fun abandonGeneration(owner:String,evidence:String,uid:String) {
        db.delete("room_openings","scope=? AND evidence=? AND uid=? AND published=0",arrayOf(owner,evidence,uid))
    }

    fun confirmOpening(owner:String,evidence:String,uid:String):Boolean =
        db.compileStatement("UPDATE room_openings SET published=1 WHERE scope=? AND evidence=? AND uid=?").use {
            it.bindString(1,owner)
            it.bindString(2,evidence)
            it.bindString(3,uid)
            it.executeUpdateDelete()==1
        }

    fun agentId(owner:String,create:Boolean):String? {
        if(create)db.execSQL("INSERT OR IGNORE INTO room_agents VALUES(?,?)",
            arrayOf(owner,java.util.UUID.randomUUID().toString()))
        return db.rawQuery("SELECT thread FROM room_agents WHERE scope=?",arrayOf(owner)).use{
            if(it.moveToFirst())it.getString(0) else null
        }
    }
    // Only published commentary for this exact originating job. Internal
    // activities, private model reasoning and tool output never enter parts.
    private fun parts(thread:String,seq:Int,job:String):org.json.JSONArray {
        val out=org.json.JSONArray()
        db.rawQuery("SELECT item,body FROM turn_public WHERE thread=? AND seq=? AND job=? " +
            "AND item LIKE 'comment:%' ORDER BY rowid",arrayOf(thread,seq.toString(),job)).use { rows ->
            while(rows.moveToNext())out.put(JSONObject().put("id",job+"/"+rows.getString(0)).put("text",rows.getString(1)))
        }
        return out
    }
    // Only completed exchanges from this role, room and project. Never substitute
    // an adjacent reply or include commentary, progress, files or tool output.
    fun sourceGoal(owner:String,origin:String,sourceThread:String):String? = db.rawQuery(
        """SELECT u.body FROM room_turns b
            JOIN room_agents a ON a.thread=b.thread AND a.scope IN (b.scope,b.scope||'/concurrent')
            JOIN turns u ON u.thread=b.thread AND u.seq=b.seq AND u.role='user' AND u.startJob=b.job
            WHERE b.scope=? AND b.origin=? AND b.thread=?""",arrayOf(owner,origin,sourceThread)
    ).use { if(it.moveToFirst()) it.getString(0) else null }

    // A detached worker can run in Vivy for several foreground workspaces.
    // Only the recorded sending mount identifies the authorized reading scope.
    fun writingEvidence(owner:String,mount:String,limit:Int):org.json.JSONArray {
        val out=org.json.JSONArray()
        db.rawQuery("""SELECT b.origin,b.job,u.body,f.body FROM room_turns b
            JOIN room_agents a ON a.thread=b.thread AND a.scope IN (b.scope,b.scope||'/concurrent')
            JOIN turns u ON u.thread=b.thread AND u.seq=b.seq AND u.role='user' AND u.startJob=b.job
            JOIN turn_runs r ON r.thread=b.thread AND r.seq=b.seq AND r.job=b.job
            JOIN turns f ON f.thread=b.thread AND f.replyJob=b.job AND f.role='assistant' AND f.seq>b.seq
            WHERE b.scope=? AND u.startMount=?
            AND NOT (substr(b.origin,15,1)='3' AND u.body LIKE '[Background receipt] job %')
            AND r.status IN ('Answered','Completed')
            AND f.seq=(SELECT max(t.seq) FROM turns t WHERE t.thread=b.thread AND t.replyJob=b.job)
            AND length(trim(f.body))>0 AND length(trim(u.body))>0
            ORDER BY b.rowid DESC LIMIT ?""",arrayOf(owner,mount,limit.coerceIn(1,6).toString())).use {
            while(it.moveToNext())out.put(JSONObject().put("sourceUid",it.getString(0))
                .put("job",it.getString(1)).put("goal",it.getString(2)).put("text",it.getString(3)))
        }
        return out
    }

    fun receipt(owner:String,sourceUid:String):JSONObject? =
            db.rawQuery("""SELECT b.thread,b.job,b.seq,u.body,r.status,f.body,
                (SELECT body FROM turn_public p WHERE p.thread=b.thread AND p.seq=b.seq AND p.job=b.job
                     AND p.item LIKE 'comment:%' ORDER BY rowid DESC LIMIT 1),
                CASE WHEN r.status IN ('Interrupted','Provider failed','Failed') THEN r.activity END,u.deliveryReply
                FROM room_turns b JOIN room_agents a ON (a.scope=b.scope OR a.scope=b.scope||'/concurrent') AND a.thread=b.thread
                JOIN turns u ON u.thread=b.thread AND u.seq=b.seq AND u.role='user'
                JOIN turn_runs r ON r.thread=b.thread AND r.seq=b.seq AND r.job=b.job
                LEFT JOIN turns f ON f.thread=b.thread AND f.seq=COALESCE(
                    (SELECT MAX(t.seq) FROM turns t WHERE t.thread=b.thread AND t.replyJob=b.job), b.seq+1)
                    AND f.role='assistant' AND (f.replyJob=b.job OR f.replyJob IS NULL)
                WHERE b.scope=? AND b.origin=?""",arrayOf(owner,sourceUid)).use { row ->
                if(!row.moveToFirst())null else JSONObject().put("sourceUid",sourceUid)
                    .put("thread",row.getString(0)).put("job",row.getString(1)).put("seq",row.getInt(2))
                    .put("goal",row.getString(3)).put("status",row.getString(4))
                    // A handoff can finalize an already published paragraph. Keep its original ID.
                    .put("text",row.getString(5)?.takeUnless{it==row.getString(6)}.orEmpty())
                    .put("comment",row.getString(6).orEmpty())
                    .put("parts",parts(row.getString(0),row.getInt(2),row.getString(1)))
                    .put("connectionIssue",connectionIssue(row.getString(7)))
                    .put("deliveryReply",row.getString(8).orEmpty())
            }

    // A wake-up carries no content. Only a room-bound query can read persisted receipts.
    companion object {
        private fun connectionIssue(activity:String?):String? {
            if(activity.isNullOrEmpty())return null
            val code=runCatching {
                val rows=org.json.JSONArray(activity)
                rows.optJSONObject(rows.length()-1)?.optJSONObject("failure")?.optString("code")
            }.getOrNull()
            return when(code){
                "auth","network","timeout","model_unavailable","core_timeout" -> code
                else -> null
            }
        }
        private val ticks=MutableStateFlow(0L)
        val revisions: StateFlow<Long> = ticks.asStateFlow()
        @JvmStatic fun changed(){ ticks.update { it+1 } }
    }

    fun canClear(owner:String):Boolean {
        RoomOrders(db)
        return db.rawQuery("""SELECT 1 FROM room_orders o
            LEFT JOIN turn_runs r ON r.thread=o.thread AND r.seq=1 AND r.job=o.job
            WHERE o.room=? AND (o.state='pending' OR
                (o.state='accepted' AND (r.status='Running' OR
                 (r.status IS NULL AND (EXISTS(SELECT 1 FROM chats WHERE id=o.thread)
                 OR EXISTS(SELECT 1 FROM turns WHERE thread=o.thread))))))
            UNION ALL SELECT 1 FROM room_turns b JOIN turn_runs r
                ON r.thread=b.thread AND r.seq=b.seq AND r.job=b.job
                WHERE b.scope=? AND r.status='Running'
            UNION ALL SELECT 1 FROM room_agents a WHERE a.scope IN (?,?) AND (
                EXISTS(SELECT 1 FROM agent_schedule s WHERE s.thread=a.thread AND s.state IN ('armed','waiting','paused'))
                OR EXISTS(SELECT 1 FROM room_due d LEFT JOIN turn_runs r ON r.thread=d.thread AND r.job=d.job
                    WHERE d.thread=a.thread AND (r.status IS NULL OR r.status='Running')))
            LIMIT 1""",arrayOf(owner,owner,owner,"$owner/concurrent")).use { !it.moveToFirst() } && scheduled(owner).length()==0
    }

    fun events(owner:String):Flow<JSONObject> = flow {
        RoomOrders(db)
        ticks.collect {
            val batch=mutableListOf<JSONObject>()
            db.rawQuery("""SELECT o.job,o.thread,o.source,r.status,v.previous,v.root,v.version,x.job FROM room_orders o
                LEFT JOIN room_reviews x ON x.parent=o.job
                LEFT JOIN room_orders reviewer ON reviewer.job=x.job
                LEFT JOIN turn_runs rr ON rr.thread=reviewer.thread AND rr.seq=1 AND rr.job=x.job
                LEFT JOIN room_revisions v ON v.job=o.job
                JOIN turns t ON t.thread=o.thread AND t.seq=1 AND t.role='user' AND t.body=o.goal
                JOIN turn_runs r ON r.thread=o.thread AND r.seq=1 AND r.job=o.job
                LEFT JOIN room_seen s ON s.job=o.job
                WHERE o.room=? AND o.state='accepted' AND NOT EXISTS(SELECT 1 FROM room_revisions child WHERE child.previous=o.job) AND r.status IN
                ('Completed','Answered','Activated','Draft saved','Exported','Failed','Provider failed','Cancelled','Declined')
                AND NOT EXISTS (SELECT 1 FROM room_reviews child WHERE child.job=o.job)
                AND (x.job IS NULL OR reviewer.state IN ('cancelled','forgotten')
                     OR (reviewer.state='accepted' AND rr.status<>'Running' AND
                       (rr.status NOT IN ('Paused','Interrupted') OR NOT EXISTS
                           (SELECT 1 FROM chat_state m WHERE m.thread=reviewer.thread AND m.k='update.visit' AND m.v=x.job))))
                AND coalesce(s.status,'')<>r.status ORDER BY o.rowid""",arrayOf(owner)).use { c ->
                while(c.moveToNext()){
                    val job=c.getString(0)
                    val status=c.getString(3)
                    val source=JSONObject(c.getString(2))
                    if(!source.has("slot") || !source.has("sourceUid"))continue
                    batch.add(JSONObject().put("job",job).put("thread",c.getString(1))
                        .put("sourceUid",source.getString("sourceUid")).put("slot",source.getString("slot"))
                        .put("status",status).apply {
                            if(!c.isNull(7)) put("reviewRequested",true).put("reviewJob",c.getString(7))
                            if(!c.isNull(4)) put("revises",c.getString(4))
                                .put("taskRoot",c.getString(5)).put("taskVersion",c.getInt(6))
                        })
                }
            }
            for(event in batch) emit(event)
        }
    }.flowOn(Dispatchers.IO)

    // Revalidate the original lease after process death, model changes and revocation.
    fun notification(owner:String,event:JSONObject,agent:Main):Boolean {
        val job=event.getString("job")
        val orders=RoomOrders(db)
        val order=orders.byJob(job)?:return false
        if(order.room!=owner || orders.successor(job)!=null || order.state!="accepted" || order.thread!=event.getString("thread")
            || order.origin!=event.getString("sourceUid")+"/"+event.getString("slot")
            || orders.result(order)!=event.getString("status"))return false
        return db.rawQuery("SELECT v FROM chat_state WHERE thread=? AND k='task'",arrayOf(order.thread)).use { c ->
            if(!c.moveToFirst())return@use false
            val task=JSONObject(c.getString(0))
            task.getString("taskId")==job && RoomExecution.resumable(agent,task)
        }
    }

    fun acknowledge(owner:String,job:String,status:String):Boolean {
        val orders=RoomOrders(db)
        val o=orders.byJob(job) ?: return false
        if(o.room!=owner || orders.result(o)!=status || !JSONObject(o.source).has("slot"))return false
        val review=orders.review(job)?.let { orders.byJob(it) }
        if(review!=null) {
            val state=orders.result(review)
            if(state=="pending" || state=="Running")return false
            if(state in setOf("Paused","Interrupted") && db.rawQuery(
                "SELECT 1 FROM chat_state WHERE thread=? AND k='update.visit' AND v=?",arrayOf(review.thread,review.job)
            ).use { it.moveToFirst() })return false
        }
        db.execSQL("INSERT OR REPLACE INTO room_seen VALUES(?,?)",arrayOf(job,status))
        return true
    }
}
