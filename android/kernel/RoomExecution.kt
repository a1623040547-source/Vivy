package app.vivy.android

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.content.ComponentName
import android.os.PersistableBundle
import org.json.JSONObject

/** A private, serialized lease on the existing worker. Never switch an open window. */
internal object RoomExecution {
    const val KEY="room.job"

    // An order alone is not consent to dispatch. Retain the original lease
    // until the same transaction accepts or cancels that order.
    fun enqueue(a:Main,o:RoomOrders.Order) {
        check(a.access.full() && a.gateway.ready() && a.gateway.canSchedule())
        seal(a,o,a.access.epoch(),Schedules.sealedDestination(a.gateway))
        restore(a,o.job)
    }

    fun seal(a:Main,o:RoomOrders.Order,epoch:Long,profile:String) {
        val db=a.versions.db
        db.execSQL("INSERT OR IGNORE INTO room_leases SELECT job,?,? FROM room_orders WHERE job=? AND state='pending'",
            arrayOf(epoch,profile,o.job))
    }

    fun restore(a:Main) = restore(a,null)

    fun restore(a:Main,only:String?) {
        if((only==null && a.recoveryThread!=null) || a.gateway==null)return
        val db=a.versions.db
        val orders=RoomOrders(db)
        db.rawQuery("SELECT l.job,l.epoch,l.profile FROM room_leases l JOIN room_orders o ON o.job=l.job WHERE o.state='pending'",null).use { rows ->
            while(rows.moveToNext()) {
                if(only!=null && only!=rows.getString(0))continue
                val order=orders.byJob(rows.getString(0)) ?: continue
                val epoch=rows.getLong(1)
                val profile=rows.getString(2)
                if(!a.access.full() || a.access.epoch()!=epoch) {
                    if(orders.cancel(order.room,order.origin,order.job))RoomThreads.changed()
                    continue
                }
                if(a.gateway.ready() && a.gateway.canSchedule() && Schedules.matchesDestination(a.gateway,profile))
                    schedule(a,order,epoch,profile)
            }
        }
    }

    private fun schedule(a:Main,o:RoomOrders.Order,epoch:Long,profile:String) {
        check(a.access.full() && a.gateway.ready() && a.gateway.canSchedule())
        val scheduler=a.getSystemService(JobScheduler::class.java)!!
        // Normal schedules use positive IDs. Resolve any hash collision without
        // replacing a pending Android lease. Only opaque handles leave the app.
        var id=o.job.hashCode() or Int.MIN_VALUE
        while(true) {
            val pending=scheduler.getPendingJob(id) ?: break
            if(pending.extras.getString(KEY)==o.job)return
            id=if(id == -1)Int.MIN_VALUE else id+1
        }
        val extra=PersistableBundle().apply {
            putString(KEY,o.job)
            putString("profile",profile)
            putLong("access",epoch)
        }
        val lease=JobInfo.Builder(id,ComponentName(a,AgentJob::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setBackoffCriteria(30000,JobInfo.BACKOFF_POLICY_EXPONENTIAL)
            .setPersisted(true).setExtras(extra).build()
        check(scheduler.schedule(lease)==JobScheduler.RESULT_SUCCESS)
    }

    private fun authorized(a:Main,p:JobParameters):Boolean {
        if(!a.access.full() || a.access.epoch()!=p.extras.getLong("access",-1))return false
        val profile=p.extras.getString("profile") ?: return false
        return runCatching {
            Schedules.matchesDestination(a.gateway,profile) &&
                Schedules.matchesDestination(Gateway(a),profile)
        }.getOrDefault(false)
    }

    // Keep the lease with the accepted turn. JobScheduler may lose its
    // callback on process death. Only the original native wait may continue.
    fun remember(a:Main,p:JobParameters,o:RoomOrders.Order) {
        a.task.put("roomEpoch",p.extras.getLong("access",-1))
            .put("roomProfile",p.extras.getString("profile"))
        a.versions.db.execSQL("INSERT OR REPLACE INTO chat_state VALUES(?,'update.visit',?)",
            arrayOf(o.thread,o.job))
    }

    fun matchesRetry(w:Main,id:String,resumeJob:String,seq:Int):Boolean =
        w.versions.db.rawQuery("SELECT context FROM turn_runs WHERE thread=? AND job=? AND seq=?",
            arrayOf(id,resumeJob,seq.toString())).use { cursor ->
            if(!cursor.moveToFirst() || cursor.isNull(0))false
            else runCatching { Schedules.matchesForeground(w.gateway,JSONObject(cursor.getString(0)).getString("roomProfile")) }.getOrDefault(false)
        }

    fun resumable(a:Main,t:JSONObject):Boolean=runCatching {
        val job=t.getString("taskId")
        if(t.optBoolean("roomForeground"))return a.agentScope==t.getString("roomOwner") &&
            a.recoveryThread==t.getString("thread") && a.thread==a.recoveryThread &&
            a.access.epoch()==t.getLong("roomEpoch") && Schedules.matchesForeground(a.gateway,t.getString("roomProfile")) &&
            a.versions.db.rawQuery("SELECT 1 FROM room_turns WHERE scope=? AND origin=? AND thread=? AND job=?",
                arrayOf(a.agentScope,t.getString("roomOrigin"),a.thread,job)).use{it.moveToFirst()}
        val orders=RoomOrders(a.versions.db)
        if(orders.successor(job)!=null)return false
        val order=orders.byJob(job) ?: return false
        val source=JSONObject(order.source)
        if(source.has("reviewOf") && source.getString("reviewPath")!=t.optString("reviewPath"))return false
        RoomReview.eligible(orders,order) && RoomOrders.research(order)==t.optBoolean("readOnly") &&
            (!RoomOrders.research(order) || (!t.optBoolean("planMode") && a.space.resolveRoomTarget(JSONObject(order.target).getString("path"))?.toString()==order.target)) &&
            order.state=="accepted" && order.thread==t.getString("thread") &&
            order.origin==t.getString("roomOrigin") && order.room==t.getString("roomOwner") &&
            JSONObject(order.target).getString("id")==t.getString("targetId") &&
            a.access.full() && a.access.epoch()==t.getLong("roomEpoch") &&
            Schedules.matchesDestination(a.gateway,t.getString("roomProfile"))
    }.getOrDefault(false)

    fun pending(a:Main,p:JobParameters):RoomOrders.Order? {
        val orders=RoomOrders(a.versions.db)
        val o=orders.byJob(p.extras.getString(KEY)) ?: return null
        if(o.state!="pending")return null
        if(!authorized(a,p)){
            if(orders.reviewer(o.job) && orders.cancel(o.room,o.origin,o.job))RoomThreads.changed()
            return null
        }
        val path=JSONObject(o.target).getString("path")
        val actual=try { a.space.resolveRoomTarget(path)?.toString() }
            catch(e:Exception){ if(!orders.reviewer(o.job))throw e else null }
        if(!RoomReview.eligible(orders,o) || actual!=o.target) {
            if(orders.cancel(o.room,o.origin,o.job))RoomThreads.changed()
            return null
        }
        return o
    }

    fun owns(a:Main,o:RoomOrders.Order,p:JobParameters):Boolean = runCatching {
        val target=JSONObject(o.target)
        val mount=a.space.target()
        !a.visible() && !a.isDestroyed && o.thread==a.thread && o.job==p.extras.getString(KEY) &&
            a.recoveryThread==o.thread && a.readyForRoom() && !mount.optBoolean("unavailable") &&
            listOf("id","path","revision").all { mount.getString(it)==target.getString(it) } &&
            RoomReview.eligible(RoomOrders(a.versions.db),o) && authorized(a,p)
    }.getOrDefault(false)
}
