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
    const val PEERS = 47001
    fun nextPeer(db:SQLiteDatabase):String? =
        db.rawQuery("SELECT m.thread FROM chat_state m JOIN chats c ON c.id=m.thread WHERE m.k='update.visit' ORDER BY m.rowid LIMIT 1",null)
            .use { if(it.moveToFirst())it.getString(0) else null }

    // The first visit can still belong to a live worker. Do not let it
    // hide an unrelated, independently recoverable conversation.
    fun startPeer(host:Main,attempted:MutableSet<String>):Boolean =
        host.versions.db.rawQuery("SELECT m.thread FROM chat_state m JOIN chats c ON c.id=m.thread WHERE m.k='update.visit' ORDER BY m.rowid",null)
            .use { rows ->
                while(rows.moveToNext()) {
                    val id=rows.getString(0)
                    if(id !in attempted && host.recoverPeer(id)) {
                        attempted.add(id)
                        return true
                    }
                }
                false
            }

    // Separate lease so normal end-of-turn cleanup cannot cancel other chats.
    fun resumePeers(a:Main) {
        runCatching {
            if(nextPeer(a.versions.db)!=null && scheduler(a).getPendingJob(PEERS)==null)
                scheduler(a).schedule(base(a,PEERS).setMinimumLatency(0).setOverrideDeadline(5000).build())
        }
    }
    private const val OFFSET = 48000
    private const val TABLE = "agent_schedule"
    fun open(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS room_due(job TEXT PRIMARY KEY,thread TEXT NOT NULL,rule INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE IF NOT EXISTS $TABLE(id INTEGER PRIMARY KEY AUTOINCREMENT,thread TEXT NOT NULL,target TEXT,profile TEXT,body TEXT,due INTEGER,period INTEGER,network INTEGER,charging INTEGER,event TEXT,state TEXT,job TEXT,last TEXT,revision INTEGER DEFAULT 1,pausedEvent INTEGER NOT NULL DEFAULT 0)")
        fun missing(key:String)=db.rawQuery("SELECT * FROM $TABLE LIMIT 0",null).use { it.getColumnIndex(key)<0 }
        if(!missing("pausedEvent") && !missing("routineRef"))return
        db.beginTransaction()
        try {
            if(missing("pausedEvent"))db.execSQL("ALTER TABLE $TABLE ADD COLUMN pausedEvent INTEGER NOT NULL DEFAULT 0")
            if(missing("routineRef"))db.execSQL("ALTER TABLE $TABLE ADD COLUMN routineRef TEXT")
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }
    private fun scheduler(c:Context) = c.getSystemService(JobScheduler::class.java)!!
    private fun base(c:Context,id:Int) = JobInfo.Builder(id,ComponentName(c,AgentJob::class.java))
        .setPersisted(true).setBackoffCriteria(30000,JobInfo.BACKOFF_POLICY_EXPONENTIAL)

    fun watch(c:Context,delay:Long=90000) {
        runCatching {
            val current=scheduler(c).getPendingJob(WATCH)
            if(current==null || delay==0L) scheduler(c).schedule(base(c,WATCH)
                .setMinimumLatency(delay).setOverrideDeadline(delay+10000).build())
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
    // The vault re-encrypts a record on selection. Bind to its durable book ID
    // and immutable destination, never a display name or the randomized ciphertext.
    // Only a Keystore-sealed digest lives in the local scheduler database.
    fun sealedDestination(g:Gateway):String =
        g.seal(JSONObject().put("destination",destination(g)))
    private fun sameProfile(g:Gateway,profile:String):Boolean =
        g.ready() && g.open(profile).getString("destination")==destination(g)
    fun matchesDestination(g:Gateway,profile:String):Boolean =
        sameProfile(g,profile) && g.canSchedule()

    // The foreground uses the same profile identity, without acquiring background rights.
    // Old checkpoints carry only a revision key. Never broaden them to a different profile.
    fun foregroundProfile(g:Gateway):String {
        val revision=g.modelRevision()
        if(revision.isEmpty() || revision!=g.defaultRevision())return Gateway.profileKey(revision)
        return runCatching { sealedDestination(g).also { check(revision==g.defaultRevision()) } }
            .getOrElse { Gateway.profileKey(revision) }
    }
    fun matchesForeground(g:Gateway,profile:String):Boolean =
        g.ready() && (profile==g.profileKey() ||
            (g.modelRevision()==g.defaultRevision() && sameProfile(g,profile)))
    private fun destination(g:Gateway):String {
        val selected=g.context.getSharedPreferences("vault",0).getString("activeProfile","").orEmpty()
        require(selected.isNotEmpty()){"Reconnect before scheduling"}
        val cfg=g.config()
        val fields=JSONArray().put(selected).put(cfg.optBoolean("chatgpt"))
        for(key in listOf("url","pin","token","model"))fields.put(cfg.optString(key))
        return Gateway.hash(fields.toString().toByteArray())
    }
    fun blocked(a:Main,row:JSONObject):String {
        if(row.optString("state") !in listOf("armed","waiting","paused"))return ""
        return try {
            val selected=Gateway(a)
            val identity=selected.open(row.getString("profile")).getString("destination")
            when {
                !selected.ready() || identity!=destination(selected)->"connection"
                !selected.canSchedule()->"background"
                else->""
            }
        } catch(_:Exception){"connection"}
    }
    // A colon is outside the named signal grammar, including in earlier releases.
    private const val POWER="system:charging"
    private const val ONLINE="system:online"
    private fun system(event:String)=event==POWER || event==ONLINE
    private fun watching(r:JSONObject)=r.optString("state")=="waiting" && system(r.optString("event"))
    private fun online(c:Context):Boolean {
        val net=c.getSystemService(android.net.ConnectivityManager::class.java)!!
        val active=net.activeNetwork ?: return false
        val caps=checkNotNull(net.getNetworkCapabilities(active)){"Network status unavailable"}
        return caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }
    private fun present(c:Context,event:String)=when(event){
        POWER->c.getSystemService(BatteryManager::class.java)!!.isCharging
        ONLINE->online(c)
        else->error("Unknown system event")
    }

    // Record an observed edge before normal queue admission. A busy host or a
    // subsequent disconnect must not turn it back into a level constraint.
    private fun match(a:Main,r:JSONObject):Boolean {
        if(!watching(r) || !present(a,r.getString("event")))return false
        val values=ContentValues().apply{
            put("state","armed");put("revision",r.getInt("revision")+1)
            put("due",System.currentTimeMillis())
        }
        return a.versions.db.update(TABLE,values,"id=? AND thread=? AND state='waiting' AND revision=? AND event=?",
            arrayOf(r.getString("id"),r.getString("thread"),r.getString("revision"),r.getString("event")))==1
    }
    private fun arm(c:Main,r:JSONObject) {
        val id=OFFSET+r.getInt("id")
        PowerWait.forget(c,id)
        if((r.getString("state")!="armed" && !watching(r)) || blocked(c,r).isNotEmpty()) {
            scheduler(c).cancel(id)
            return
        }
        if(watching(r)){
            val job=base(c,id).setExtras(PersistableBundle().apply{putInt("revision",r.getInt("revision"))})
            // A deadline can bypass constraints. Only use one after the event is observed.
            if(r.getString("event")==POWER)job.setRequiresCharging(true)
            else job.setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            check(scheduler(c).schedule(job.build())==JobScheduler.RESULT_SUCCESS){"Android could not watch event"}
            return
        }
        val delay=if(system(r.optString("event")))0L else (r.getLong("due")-System.currentTimeMillis()).coerceAtLeast(0)
        register(c,id,r.getInt("revision"),delay,r.getInt("charging")==1,r.getInt("network")==1)
    }
    private fun register(c:Context,id:Int,revision:Int,delay:Long,charging:Boolean,network:Boolean) {
        val job=base(c,id).setExtras(PersistableBundle().apply{ putInt("revision",revision) })
            .setMinimumLatency(delay)
            .setOverrideDeadline(delay)
            .setRequiresCharging(charging)
            .setRequiredNetworkType(if(network)JobInfo.NETWORK_TYPE_ANY else JobInfo.NETWORK_TYPE_NONE)
            .build()
        check(scheduler(c).schedule(job)==JobScheduler.RESULT_SUCCESS){"Android could not schedule task"}
    }
    // A retried job loses its deadline and can stay batched after power returns.
    // The process listener owns no Activity, database or user content. The OS job
    // remains authoritative and survives process death even without this fast path.
    private object PowerWait:BroadcastReceiver() {
        private val pending=mutableMapOf<Int,Int>()
        @Synchronized fun forget(c:Context,id:Int){
            if(pending.remove(id)!=null && pending.isEmpty())c.applicationContext.unregisterReceiver(this)
        }
        @Synchronized fun observe(c:Context,id:Int,revision:Int){
            val app=c.applicationContext
            if(pending.isEmpty()){
                val filter=IntentFilter(BatteryManager.ACTION_CHARGING)
                if(Build.VERSION.SDK_INT>=33)app.registerReceiver(this,filter,Context.RECEIVER_NOT_EXPORTED)
                else app.registerReceiver(this,filter)
            }
            pending[id]=revision
            // Recheck after registration and after JobService has released its lease.
            Handler(Looper.getMainLooper()).post { refresh(app) }
        }
        override fun onReceive(context:Context,intent:Intent){
            if(intent.action==BatteryManager.ACTION_CHARGING)refresh(context.applicationContext)
        }
        @Synchronized private fun refresh(c:Context){
            if(pending.isEmpty() || !c.getSystemService(BatteryManager::class.java)!!.isCharging)return
            for((id,rev) in pending.toMap()){
                forget(c,id)
                runCatching {
                    val job=scheduler(c).getPendingJob(id) ?: return@runCatching
                    if(job.isRequireCharging && job.extras.getInt("revision")==rev)
                        register(c,id,rev,0,true,job.requiredNetwork!=null)
                }
            }
        }
    }
    private fun waitForPower(c:Context,row:JSONObject):Boolean {
        if(row.optInt("charging")==1 && System.currentTimeMillis()>=row.getLong("due") &&
            !c.getSystemService(BatteryManager::class.java)!!.isCharging){
            PowerWait.observe(c,OFFSET+row.getInt("id"),row.getInt("revision"))
            return true
        }
        return false
    }
    fun satisfied(c:Context,r:JSONObject):Boolean {
        if(waitForPower(c,r))return false
        if(r.getInt("network")==1 && !online(c))return false
        return system(r.optString("event")) || System.currentTimeMillis()>=r.getLong("due")
    }
    // Called inside the mount-retirement transaction. Recreating a package must never
    // transfer an old authorization, even if the display name and path are unchanged.
    fun retire(db:SQLiteDatabase,scope:String){
        db.execSQL("UPDATE $TABLE SET state='retired',revision=revision+1 WHERE state IN ('armed','waiting','paused') AND thread IN (SELECT thread FROM space_context WHERE scope=?)",arrayOf(scope))
    }
    private fun cancelRule(a:Main,id:Int){
        PowerWait.forget(a,id)
        scheduler(a).cancel(id)
    }
    fun prune(a:Main) {
        rows(a.versions.db).filter{it.optString("state")=="retired"}.forEach {
            cancelRule(a,it.getInt("id")+OFFSET)
        }
    }
    fun restore(a:Main) {
        prune(a)
        rows(a.versions.db).filter{it.getString("state")=="armed" || watching(it)}.forEach {
            runCatching {
                val id=it.getInt("id")+OFFSET
                val pending=scheduler(a).getPendingJob(id)
                if(blocked(a,it).isNotEmpty()){
                    cancelRule(a,id)
                } else if(match(a,it)){
                    arm(a,it.put("state","armed").put("revision",it.getInt("revision")+1))
                } else if(pending?.extras?.getInt("revision")!=it.getInt("revision"))arm(a,it)
                else waitForPower(a,it)
            }
        }
    }
    fun remove(a:Main,thread:String) {
        rows(a.versions.db,thread).forEach {cancelRule(a,OFFSET+it.getInt("id"))}
        a.versions.db.delete(TABLE,"thread=?", arrayOf(thread))
    }
    fun change(a:Main,thread:String,task:String,input:JSONObject):JSONObject {
        check(Looper.myLooper()==Looper.getMainLooper())
        require(thread==a.thread && task==a.task.optString("taskId") && a.access.automatic() &&
            !a.task.optBoolean("planMode") && !a.task.optBoolean("readOnly")){"Inactive task"}
        return manage(a,thread,input)
    }
    fun manage(a:Main,thread:String,input:JSONObject):JSONObject {
        require(thread==a.thread)
        val db=a.versions.db
        val op=input.getString("action")
        val list=rows(db,thread)
        fun summary():JSONObject {
            val access=runCatching { TaskNotifications.status(a) }.getOrElse { JSONObject().put("status","unknown") }
            return JSONObject().put("notificationAccess",access).put("schedules",JSONArray(rows(db,thread).map { row ->
            val job=row.optString("job")
            if(job.isNotBlank())row.put("notification",TaskNotifications.receipt(a,thread,job,row.getInt("id")))
            if(row.optString("state")=="armed" || watching(row)){
                val pending=scheduler(a).getPendingJob(OFFSET+row.getInt("id"))
                row.put("registered",pending!=null && pending.extras.getInt("revision")==row.getInt("revision"))
            }
            blocked(a,row).takeIf{it.isNotEmpty()}?.let{row.put("blocked",it)}
            if(system(row.optString("event"))){
                if(row.optString("state") in listOf("done","armed") || row.optInt("pausedEvent")==1)
                    row.put("matchedAtMs",row.getLong("due"))
                row.remove("due")
            }
            if(row.has("routineRef"))row.put("routineRef",JSONObject(row.getString("routineRef")))
            row.remove("pausedEvent")
            row.remove("profile");row.remove("thread");row.remove("revision");row
        }))
        }
        if(op=="list")return summary()
        var id=input.optInt("id",-1)
        val prior=list.find{it.getInt("id")==id}
        if(op!="create" && op!="signal")require(prior!=null){"Unknown task in this chat"}
        // Keep rule writes provisional until Android accepts the corresponding
        // wakeup. A rejected job must not become runnable on the next restore.
        db.beginTransaction()
        try {
            when(op){
                "delete"->{
                    db.delete(TABLE,"id=?", arrayOf(id.toString()))
                    cancelRule(a,id+OFFSET)
                }
                "pause","resume"->{
                    val previous=prior!!.getString("state")
                    if(op=="resume")require(previous=="paused"){"Only paused tasks can resume"}
                    else require(previous in listOf("armed","waiting")){"Only pending tasks can pause"}
                    // Suspend the accepted occurrence, not just its subscription.
                    val event=prior.optString("event").isNotEmpty()
                    val pending=op=="pause" && event && previous=="armed"
                    if(op=="resume" && system(prior.optString("event")) && prior.optInt("pausedEvent")==0)
                        require(!present(a,prior.getString("event"))){"Disconnect before resuming this subscription"}
                    val state=when {
                        op=="pause" -> "paused"
                        event && prior.optInt("pausedEvent")==0 -> "waiting"
                        else -> "armed"
                    }
                    val change=ContentValues().apply {
                        put("state",state);put("pausedEvent",pending)
                        put("revision",prior.getInt("revision")+1)
                    }
                    check(db.update(TABLE,change,"id=? AND thread=? AND revision=?",
                        arrayOf(id.toString(),thread,prior.getString("revision")))==1){"Schedule changed"}
                }
                "create","update"->{
                    val previous=prior?.getString("state")
                    if(op=="update")require(previous in listOf("armed","waiting","paused")){"Create a new task for a finished run"}
                    val event=input.optString("event",prior?.optString("event").orEmpty())
                    val edge=system(event)
                    require(!input.has("routine") && !input.has("digest") || edge){"Routine requires a system event"}
                    if(op=="update")require(!edge && !system(prior!!.optString("event"))){"Replace system subscriptions explicitly"}
                    val ref=if(edge && (input.has("routine") || input.has("digest"))){
                        val name=input.opt("routine") as? String ?: ""
                        val digest=input.opt("digest") as? String ?: ""
                        require(name.matches(Regex(RoutineFiles.NAME)) && digest.matches(Regex("[0-9a-f]{64}")) && !input.has("prompt")){
                            "Use only the reviewed current Routine name and digest"}
                        JSONObject().put("name",name).put("digest",digest).put("owner","current")
                    }else null
                    val body=if(ref!=null)"Run Routine "+ref.getString("name")
                        else input.optString("prompt",prior?.optString("body").orEmpty()).trim()
                    require(body.length in 1..4000 && !body.startsWith("/")){"Provide a natural-language prompt"}
                    val now=System.currentTimeMillis()
                    val due=input.optLong("atMs",prior?.optLong("due")?:now)
                    require(due in 0..253402300799999L){"Invalid Unix time in milliseconds"}
                    val interval=input.optLong("everyMinutes",prior?.optLong("period")?.div(60000)?:0)
                    if(edge){
                        require(!input.has("atMs") && interval==0L && !input.optBoolean("network") && !input.optBoolean("charging")){
                            "Use a system event without time, repeat or constraints"}
                        require(!present(a,event)){"Already active. Subscribe while disconnected."}
                    }
                    require(interval==0L || interval in 15L..525600L){"Repeat interval must be 15 minutes to one year"}
                    require(edge || event.isEmpty() || (interval==0L && event.matches(Regex("[A-Za-z0-9_.-]{1,80}"))))
                    val target=a.space.target()
                    require(!target.optBoolean("unavailable"))
                    val data=ContentValues().apply{
                        put("thread",thread)
                        if(op=="create"){
                            put("target",target.getString("id"))
                            require(a.gateway.ready() && a.gateway.modelRevision()==a.gateway.defaultRevision()){"Connection changed. Retry in the original account."}
                            require(a.gateway.canSchedule()){"Background use is off. Only the user can authorize background and scheduled tasks in Connection."}
                            put("profile",sealedDestination(a.gateway))
                        }
                        put("body",body);put("due",due.coerceAtLeast(now));put("period",interval*60000)
                        put("network",input.optBoolean("network",prior?.optInt("network")==1))
                        put("charging",input.optBoolean("charging",prior?.optInt("charging")==1))
                        put("event",event)
                        if(ref!=null)put("routineRef",ref.toString())
                        if(event!=prior?.optString("event"))put("pausedEvent",0)
                        put("state",when {
                            previous=="paused"->"paused"
                            event.isEmpty() || previous=="armed" && event==prior?.optString("event")->"armed"
                            else->"waiting"
                        })
                        put("revision",(prior?.optInt("revision")?:0)+1)
                    }
                    if(op=="create"){
                        require(!input.has("id") && !a.task.has("scheduledBy")){"Use update for existing schedules"}
                        id=db.insertOrThrow(TABLE,null,data).toInt()
                    } else {
                        val expected=input.optInt("expectedRevision",prior!!.getInt("revision"))
                        check(db.update(TABLE,data,"id=? AND thread=? AND revision=?",
                            arrayOf(id.toString(),thread,expected.toString()))==1){"Schedule changed. Read the current task before editing."}
                    }
                }
                "signal"->{
                    val event=input.getString("event")
                    require(event.isNotEmpty() && !system(event)){"Only named events can be signalled"}
                    db.execSQL("UPDATE $TABLE SET state='armed',revision=revision+1 WHERE thread=? AND state='waiting' AND event=?",arrayOf(thread,event))
                    rows(db,thread).filter { it.optString("event")==event && it.optString("state")=="armed" }.forEach {
                        if(scheduler(a).getPendingJob(OFFSET+it.getInt("id"))?.extras?.getInt("revision")!=it.getInt("revision"))arm(a,it)
                    }
                    db.setTransactionSuccessful()
                    return summary()
                }
                else->error("Unknown action")
            }
            rows(db,thread).find{it.getInt("id")==id}?.let{arm(a,it)}
            val receipt=summary().put("scheduleId",id)
            db.setTransactionSuccessful()
            return receipt
        } finally {
            db.endTransaction()
        }
    }
    fun row(a:Main,p:JobParameters)=rows(a.versions.db).find {
        it.getInt("id")+OFFSET==p.jobId && it.getInt("revision")==p.extras.getInt("revision") &&
            (it.getString("state")=="armed" || watching(it))
    }
    fun observe(a:Main,r:JSONObject):Boolean? {
        if(!watching(r))return null
        return match(a,r)
    }
    fun start(a:Main,row:JSONObject):Boolean {
        val target=row.getString("target")
        if(a.thread!=row.getString("thread") || a.tasks.queue.saving || a.sessions.planning() || a.tasks.busyForMessage() || a.tasks.queue.entries().isNotEmpty() ||
            a.attachments.hasPending() || a.workspaces.editing()!=null || a.live.pending() ||
            a.task.optString("status") in setOf("Installing","Checking update","Waiting","Review required","Interrupted") ||
            !a.gateway.ready() || a.gateway.modelRevision()!=a.gateway.defaultRevision() || !a.access.full() || blocked(a,row).isNotEmpty() ||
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
        val state=when{system(row.optString("event"))->"done";step>0->"armed";row.optString("event").isNotEmpty()->"waiting";else->"done"}
        val id=row.getInt("id")
        val values=ContentValues().apply {
            put("due",next);put("state",state);put("job",a.task.getString("taskId"))
            put("last","Running");put("revision",row.getInt("revision")+1)
        }
        check(a.versions.db.update(TABLE,values,"id=? AND state='armed' AND revision=?",arrayOf(id.toString(),row.getString("revision")))==1)
        if(a.agentScope!=null) {
            check(a.agentScope==RoomThreads(a.versions.db).ownerOf(a.thread))
            a.versions.db.execSQL("INSERT INTO room_due(job,thread,rule) VALUES(?,?,?)",
                arrayOf(a.task.getString("taskId"),a.thread,id))
        }
        a.task.put("scheduledBy",id)
        if(row.has("routineRef"))a.task.put("scheduledRoutine",JSONObject(row.getString("routineRef")))
    }
    fun result(db:SQLiteDatabase,task:JSONObject,status:String) {
        if(task.has("scheduledBy"))db.execSQL("UPDATE $TABLE SET last=? WHERE job=?",arrayOf(status,task.getString("taskId")))
    }
}
