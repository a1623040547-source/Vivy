package app.vivy.android

import android.app.job.*
import android.content.*
import android.os.*

/** Keep the JobScheduler execution lease through the turn. Never bring a window forward. */
class AgentJob : JobService() {
    private val ui=Handler(Looper.getMainLooper())
    private val active=mutableMapOf<Int,Lease>()
    override fun onStartJob(p:JobParameters):Boolean {
        val lease=Lease(p,Main.acquire(this))
        active[p.jobId]=lease
        ui.post(lease)
        return true
    }
    override fun onStopJob(p:JobParameters):Boolean {
        val lease=active.remove(p.jobId) ?: return false
        ui.removeCallbacks(lease)
        lease.release()
        if(lease.claimed) ui.post { if(!lease.a.isDestroyed) Schedules.restore(lease.a) }
        return !lease.claimed
    }
    private inner class Lease(val p:JobParameters,val a:Main):Runnable {
        var claimed=false
        var waits=0
        private var mountWaits=0
        private var peerWaits=0
        private var worker:Main?=null
        private var scheduledRoom:Main?=null
        fun release(){ a.releaseRoom(worker) }
        private val peers=p.jobId==Schedules.PEERS
        private val watch=peers || Schedules.check(p.jobId)
        private val attempted=mutableSetOf<String>()
        private fun finish(retry:Boolean) {
            release()
            active.remove(p.jobId)
            jobFinished(p,retry)
            if(!a.isDestroyed){
                if(!retry && claimed && !watch)runCatching{Schedules.restore(a)}
                if(active.isEmpty()){
                    if(a.gateway!=null && !a.running && !a.busy)a.sessions.restoreVisit()
                    a.releaseIdle()
                }
            }
        }
        private fun later()=ui.postDelayed(this,1000)
        override fun run() {
            if(active[p.jobId]!==this)return
            try {
                if(a.isDestroyed)return finish(!claimed)
                a.runDetached()
                if(a.live?.checked!=true || a.agent?.checked()!=true){
                    if(++waits>45)return finish(!claimed)
                    later();return
                }
                if(p.extras.containsKey(RoomExecution.KEY)){
                    if(!claimed) {
                        val o=RoomExecution.pending(a,p) ?: return finish(false)
                        if(worker==null) {
                            // A previous turn can be finishing normally. Keep this lease briefly
                            // instead of counting ordinary contention as a failed Android job.
                            // pending() rechecks the target, access and cancellation on each wake.
                            if(!a.canMountRoom(o)){
                                // A live, claimed room job is still making use of its lease.
                                // Only count unowned contention towards scheduler backoff.
                                if(active.values.any { it !== this && it.a === a && it.claimed && it.worker?.running == true })
                                    peerWaits=0
                                else if(++peerWaits>45)return finish(true)
                                later();return
                            }
                            if(!a.mountRoom(o))return finish(true)
                            worker=a.roomWorker(o.thread,o.job) ?: return finish(false)
                            later();return
                        }
                        val w=worker!!
                        if(w.isDestroyed || a.roomWorker(o.thread,o.job)!==w)return finish(true)
                        if(!w.readyForRoom()){
                            if(++mountWaits>45)return finish(true)
                            later();return
                        }
                        claimed=w.tasks.beginRoom(o,p)
                        if(!claimed)return finish(false)
                    }
                    val w=worker!!
                    if(!w.isDestroyed && (w.running || w.busy || w.requests.hasWork() || w.tasks.queue.dispatchPending)){later();return}
                    return finish(false)
                }
                if(peers) {
                    // Recovery owns its chat even when the window stays open.
                    // Live parked builds still need their original worker below.
                    if(a.peerActive() || Schedules.startPeer(a,attempted)){later();return}
                    if(a.visible())return finish(false)
                    if(a.requests.waitingForUser())
                        return finish(Schedules.nextPeer(a.versions.db)!=null)
                    if(a.running || a.busy){later();return}
                    if(a.sessions.restoreVisit()){later();return}
                    val next=Schedules.nextPeer(a.versions.db) ?: return finish(false)
                    if(a.requests.hasWork() && !a.requests.buildReady(next)){later();return}
                    if(!a.visitScheduled(next)) {
                        // onPause clears visible before the window reaches onStop.
                        if(++mountWaits>4)return finish(true)
                        ui.postDelayed(this,250)
                        return
                    }
                    mountWaits=0
                    later();return
                }
                if(!watch && !claimed){
                    val row=Schedules.row(a,p) ?: return finish(false)
                    if(Schedules.blocked(a,row).isNotEmpty())return finish(false)
                    Schedules.observe(a,row)?.let { matched ->
                        finish(!matched)
                        if(matched && !a.isDestroyed)Schedules.restore(a)
                        return
                    }
                    if(!Schedules.satisfied(a,row))return finish(true)
                    val id=row.getString("thread")
                    val owner=RoomThreads(a.versions.db).ownerOf(id)
                    if(owner!=null){
                        // Private room threads are deliberately excluded from chat navigation.
                        val target=a.agentSession(owner,id,true) ?: return finish(true)
                        if(!target.agentReady() || target.running || target.busy ||
                            a.roomAdmissions.containsValue(id)){
                            if(++mountWaits>45)return finish(true)
                            later();return
                        }
                        scheduledRoom=target
                    } else if(id!=a.thread) {
                        // Never navigate away from an open window to fulfil a job.
                        if(waits++>10 || !a.visitScheduled(row.getString("thread")))return finish(true)
                        later();return
                    }
                    // An event often arrives from the still-running turn itself.
                    // Retain the Android lease briefly; rescheduling loses its deadline.
                    if (scheduledRoom==null && (a.running || a.busy) && waits++ < 10) {
                        later()
                        return
                    }
                    val runner=scheduledRoom ?: a
                    claimed=Schedules.start(runner,row)
                    if(claimed) SessionLog.of(runner).scheduled("start","schedule_triggered",row.getInt("id"))
                    if(!claimed)return finish(true)
                }
                val target=scheduledRoom ?: a
                if(target.requests.waitingForUser())return finish(false)
                if(target.running || target.busy || target.requests.hasWork()){later();return}
                finish(false)
            } catch(failure:Exception){
                android.util.Log.w("VivyJob","Deferred "+failure.javaClass.simpleName)
                finish(!claimed)
            }
        }
    }
}
class ResumeJobs: BroadcastReceiver() {
    override fun onReceive(context:Context,intent:Intent) {
        if(intent.action in listOf(Intent.ACTION_MY_PACKAGE_REPLACED,Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_TIME_CHANGED)) Schedules.watch(context,0)
    }
}
