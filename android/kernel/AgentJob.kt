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
        if(lease.claimed) ui.post { if(!lease.a.isDestroyed) Schedules.restore(lease.a) }
        return !lease.claimed
    }
    private inner class Lease(val p:JobParameters,val a:Main):Runnable {
        var claimed=false
        var waits=0
        private var mountWaits=0
        private val peers=p.jobId==Schedules.PEERS
        private val watch=peers || Schedules.check(p.jobId)
        private fun finish(retry:Boolean) {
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
                if(peers) {
                    // Only borrow the existing host while hidden. The mount
                    // transaction consumes the visit, never the queued message.
                    // A visible chat is not a failed job. Main.onStop re-arms
                    // unconsumed visits with a deadline. Android drops that
                    // deadline on jobFinished(true) and starts failure backoff.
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
                    if(!Schedules.satisfied(a,row))return finish(true)
                    if(row.getString("thread")!=a.thread) {
                        // Never navigate away from an open window to fulfil a job.
                        if(waits++>10 || !a.visitScheduled(row.getString("thread")))return finish(true)
                        later();return
                    }
                    // An event often arrives from the still-running turn itself.
                    // Retain the Android lease briefly; rescheduling loses its deadline.
                    if ((a.running || a.busy) && waits++ < 10) {
                        later()
                        return
                    }
                    claimed=Schedules.start(a,row)
                    if(!claimed)return finish(true)
                }
                if(a.requests.waitingForUser())return finish(false)
                if(a.running || a.busy || a.requests.hasWork()){later();return}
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
