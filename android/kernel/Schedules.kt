package app.vivy.android

import android.app.job.*
import android.content.*
import android.database.sqlite.SQLiteDatabase
import android.os.*
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Android owns wakeups and constraints. Only the queue's transaction may consume an occurrence. */
internal object Schedules {
    private const val WATCH = 47000
    private const val OFFSET = 48000
    private const val TABLE = "agent_schedule"
    fun open(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS $TABLE(id INTEGER PRIMARY KEY AUTOINCREMENT,thread TEXT NOT NULL,target TEXT,profile TEXT,body TEXT,due INTEGER,period INTEGER,network INTEGER,charging INTEGER,event TEXT,state TEXT,job TEXT,last TEXT,revision INTEGER DEFAULT 1)")
    }
    private fun scheduler(c:Context) = c.getSystemService(JobScheduler::class.java)!!
    private fun base(c:Context,id:Int) = JobInfo.Builder(id,ComponentName(c,AgentJob::class.java))
        .setPersisted(true).setBackoffCriteria(30000,JobInfo.BACKOFF_POLICY_EXPONENTIAL)

    fun watch(c:Context,delay:Long=90000) {
        runCatching {
            val current=scheduler(c).getPendingJob(WATCH)
            if(current==null || delay==0L) scheduler(c).schedule(base(c,WATCH).setMinimumLatency(delay).build())
        }
    }
    fun done(c:Context){scheduler(c).cancel(WATCH)}
    fun check(id:Int)=id==WATCH
    fun rows(db:SQLiteDatabase,thread:String?=null):List<JSONObject> {
        val where=if(thread==null) "" else " WHERE thread=?"
        return db.rawQuery("SELECT * FROM $TABLE$where ORDER BY id",thread?.let{arrayOf(it)}).use { cur ->
            buildList {
                while(cur.moveToNext())add(JSONObject().apply {
                    for(i in 0 until cur.columnCount)put(cur.getColumnName(i),
                        if(cur.getType(i)==android.database.Cursor.FIELD_TYPE_INTEGER)cur.getLong(i) else cur.getString(i))
                })
            }
        }
    }
    private fun arm(c:Context,r:JSONObject) {
        val id=OFFSET+r.getInt("id")
        if(r.getString("state")!="armed") {
            scheduler(c).cancel(id)
            return
        }
        val job=base(c,id).setExtras(PersistableBundle().apply{ putInt("revision",r.getInt("revision")) })
            .setMinimumLatency((r.getLong("due")-System.currentTimeMillis()).coerceAtLeast(0))
            .setRequiresCharging(r.getInt("charging")==1)
            .setRequiredNetworkType(if(r.getInt("network")==1)JobInfo.NETWORK_TYPE_ANY else JobInfo.NETWORK_TYPE_NONE)
            .build()
        check(scheduler(c).schedule(job)==JobScheduler.RESULT_SUCCESS){"Android could not schedule task"}
    }
    fun restore(a:Main) {
        rows(a.versions.db).filter{it.getString("state")=="armed"}.forEach {
            if(scheduler(a).getPendingJob(it.getInt("id")+OFFSET)==null)runCatching{ arm(a,it) }
        }
    }
    fun remove(a:Main,thread:String) {
        rows(a.versions.db,thread).forEach {scheduler(a).cancel(OFFSET+it.getInt("id"))}
        a.versions.db.delete(TABLE,"thread=?", arrayOf(thread))
    }
    fun change(a:Main,thread:String,task:String,input:JSONObject):JSONObject {
        check(Looper.myLooper()==Looper.getMainLooper())
        require(thread==a.thread && task==a.task.optString("taskId") && a.access.automatic() &&
            !a.task.optBoolean("planMode")){"Inactive task"}
        return manage(a,thread,input)
    }
    fun manage(a:Main,thread:String,input:JSONObject):JSONObject {
        require(thread==a.thread)
        val db=a.versions.db
        val op=input.getString("action")
        val list=rows(db,thread)
        fun summary()=JSONObject().put("schedules",JSONArray(rows(db,thread).map { row ->
            row.remove("profile");row.remove("thread");row.remove("revision");row
        }))
        if(op=="list")return summary()
        var id=input.optInt("id",-1)
        val prior=list.find{it.getInt("id")==id}
        if(op!="create" && op!="signal")require(prior!=null){"Unknown task in this chat"}
        when(op){
            "delete"->{
                db.delete(TABLE,"id=?", arrayOf(id.toString()))
                scheduler(a).cancel(id+OFFSET)
            }
            "pause","resume"->{
                require(prior!!.getString("state") in listOf("armed","waiting","paused"))
                val state=if(op=="pause")"paused" else if(prior.optString("event").isEmpty())"armed" else "waiting"
                db.execSQL("UPDATE $TABLE SET state=?,revision=revision+1 WHERE id=?", arrayOf<Any>(state,id))
            }
            "create","update"->{
                val body=input.optString("prompt",prior?.optString("body").orEmpty()).trim()
                require(body.length in 1..4000 && !body.startsWith("/")){"Provide a natural-language prompt"}
                val now=System.currentTimeMillis()
                val due=input.optLong("atMs",prior?.optLong("due")?:now)
                val interval=input.optLong("everyMinutes",prior?.optLong("period")?.div(60000)?:0)
                val event=input.optString("event",prior?.optString("event").orEmpty())
                require(interval==0L || interval in 15L..525600L){"Repeat interval must be 15 minutes to one year"}
                require(event.isEmpty() || (interval==0L && event.matches(Regex("[A-Za-z0-9_.-]{1,80}"))))
                val target=a.space.target()
                require(!target.optBoolean("unavailable"))
                val data=ContentValues().apply{
                    put("thread",thread)
                    if(op=="create"){
                        put("target",target.getString("id"))
                        put("profile",a.gateway.profileKey())
                    }
                    put("body",body);put("due",due.coerceAtLeast(now));put("period",interval*60000)
                    put("network",input.optBoolean("network",prior?.optInt("network")==1))
                    put("charging",input.optBoolean("charging",prior?.optInt("charging")==1))
                    put("event",event);put("state",if(event.isEmpty())"armed" else "waiting")
                    put("revision",(prior?.optInt("revision")?:0)+1)
                }
                if(op=="create"){
                    require(!input.has("id") && !a.task.has("scheduledBy")){"Use update for existing schedules"}
                    id=db.insertOrThrow(TABLE,null,data).toInt()
                } else db.update(TABLE,data,"id=?",arrayOf(id.toString()))
            }
            "signal"->{
                val event=input.getString("event")
                require(event.isNotEmpty())
                db.execSQL("UPDATE $TABLE SET state='armed',revision=revision+1 WHERE thread=? AND state='waiting' AND event=?",arrayOf(thread,event))
                rows(db,thread).filter { it.optString("event")==event && it.optString("state")=="armed" }.forEach {
                    if(scheduler(a).getPendingJob(OFFSET+it.getInt("id"))==null)arm(a,it)
                }
                return summary()
            }
            else->error("Unknown action")
        }
        rows(db,thread).find{it.getInt("id")==id}?.let{arm(a,it)}
        return summary()
    }
    fun row(a:Main,p:JobParameters)=rows(a.versions.db).find {
        it.getInt("id")+OFFSET==p.jobId && it.getInt("revision")==p.extras.getInt("revision") && it.getString("state")=="armed"
    }
    fun start(a:Main,row:JSONObject):Boolean {
        val target=row.getString("target")
        if(a.thread!=row.getString("thread") || a.tasks.busyForMessage() || a.tasks.queue.entries().isNotEmpty() ||
            a.attachments.hasPending() || a.workspaces.editing()!=null || a.live.pending() ||
            a.task.optString("status") in setOf("Installing","Checking update","Waiting","Review required","Interrupted") ||
            !a.gateway.ready() || !a.access.full() || a.gateway.profileKey()!=row.getString("profile") ||
            a.space.target().let{it.optBoolean("unavailable")||it.getString("id")!=target}) return false
        val entry=TaskQueue.Entry(UUID.randomUUID().toString(),row.getString("body"),emptyList(),emptyList(),
            target,"",false,a.sessions.effort(),a.gateway.profileKey())
        a.tasks.queue.runScheduled(entry,row)
        return a.task.optString("taskId")==entry.id && a.running
    }
    fun claim(a:Main,row:JSONObject) {
        val step=row.getLong("period")
        val due=row.getLong("due")
        val now=System.currentTimeMillis()
        val next=if(step==0L)due else due+step*(1+(now-due).coerceAtLeast(0)/step)
        val state=when{step>0->"armed";row.optString("event").isNotEmpty()->"waiting";else->"done"}
        val id=row.getInt("id")
        val values=ContentValues().apply {
            put("due",next);put("state",state);put("job",a.task.getString("taskId"))
            put("last","Running");put("revision",row.getInt("revision")+1)
        }
        check(a.versions.db.update(TABLE,values,"id=? AND state='armed' AND revision=?",arrayOf(id.toString(),row.getString("revision")))==1)
        a.task.put("scheduledBy",id)
    }
    fun result(db:SQLiteDatabase,task:JSONObject,status:String) {
        if(task.has("scheduledBy"))db.execSQL("UPDATE $TABLE SET last=? WHERE job=?",arrayOf(status,task.getString("taskId")))
    }
}
