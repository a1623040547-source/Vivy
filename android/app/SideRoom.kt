package app.vivy.android

import androidx.compose.runtime.Composable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Optional destination implemented by an installed native application. */
internal interface SideRoom {
    @Composable fun Content(host: Main, port: RoomPort, zh: Boolean)
}

/** Dispatch through an isolated lease only. Never submit to the mounted conversation. */
internal class RoomPort(private val screen: ChatScreen, private val room:String) {
    private val host = screen.host
    val conversation by lazy { RoomConversation(host,this) }
    fun replyChannel()=RoomConversation(host,this)
    private fun scope(roomId:String):String {
        require(java.util.UUID.fromString(roomId).toString()==roomId)
        return "$room/$roomId"
    }
    private fun view(order:RoomOrders.Order):JSONObject = JSONObject()
        .put("sourceUid",order.origin).put("goal",order.goal)
        .put("target",order.target?.let { JSONObject(it) })
        .put("thread",order.thread).put("job",order.job).put("status",order.state)

    // Request an Android execution lease. A wakeup is not acceptance or success.
    suspend fun dispatch(roomId:String,sourceUid:String,job:String):JSONObject {
        check(current() && visible())
        val orders=RoomOrders(host.versions.db)
        val o=checkNotNull(orders.find(scope(roomId),sourceUid))
        require(job.isNotBlank() && o.job==job)
        if(o.state=="pending") RoomExecution.enqueue(host,o)
        return checkNotNull(lookup(roomId,sourceUid))
    }

    suspend fun resolveTarget(path:String):JSONObject? {
        if(!visible() || !current()) return null
        val epoch=host.access.epoch()
        val result=withContext(Dispatchers.IO) {
            runCatching {host.space.resolveRoomTarget(path)}.getOrNull()
        }
        return result?.takeIf {visible() && current() && host.access.epoch()==epoch}
    }

    // Only an explicit, unambiguous display name can select a device project.
    suspend fun resolveProjectName(name:String,body:String=""):JSONObject? {
        if(!current() || !visible() || !host.access.full())return null
        val query=name.trim()
        if(query.isEmpty() || query.equals("Vivy",true))return null
        val epoch=host.access.epoch()
        val target=withContext(Dispatchers.IO){
            runCatching {
                val local=host.space.localProjects()
                val projects=local+host.space.rows(null,false)
                if(body.isNotEmpty() && (!body.contains(query,true) || projects.any {
                    val label=it.title.trim()
                    it.item.startsWith("app/") && label.isNotEmpty() &&
                        !label.equals(query,true) && body.contains(label,true)
                }))return@runCatching null
                val row=projects.singleOrNull {
                    it.item.startsWith("app/") && it.title.trim().equals(query,true)
                } ?: return@runCatching null
                if(local.none { it===row })return@runCatching null
                host.space.resolveRoomTarget("/local/"+row.item.substringAfter('/'))
                    ?.takeIf { it.getString("revision")==row.rev }?.put("name",row.title)
            }.getOrNull()
        }
        return target?.takeIf {current() && visible() && host.access.full() && epoch==host.access.epoch()}
    }

    suspend fun readResult(roomId:String,sourceUid:String,job:String):JSONObject? {
        if(!current() || !visible() || !host.access.full() || job.isEmpty())return null
        val epoch=host.access.epoch()
        val generation=host.pages.generation
        val result=withContext(Dispatchers.IO){
            runCatching {
                val o=RoomOrders(host.versions.db).find(scope(roomId),sourceUid)
                if(o==null || o.job!=job || o.state!="accepted")null
                else RoomReceipts.detached(host,o)
            }.getOrNull()
        }
        return result?.takeIf {current() && visible() && generation==host.pages.generation &&
            host.access.full() && epoch==host.access.epoch()}
    }

    suspend fun lookup(roomId:String,sourceUid:String):JSONObject? {
        check(current() && visible())
        val result=withContext(Dispatchers.IO) {
            val orders=RoomOrders(host.versions.db)
            orders.find(scope(roomId),sourceUid)?.let {
                view(it).put("runStatus",orders.result(it))
            }
        }
        check(current() && visible())
        return result
    }

    suspend fun reserve(roomId:String,sourceUid:String,goal:String,target:JSONObject,
                        assignment:String,correctionUid:String="",correction:String="",note:Boolean=false):JSONObject {
        check(current() && visible())
        val epoch=host.access.epoch()
        require(goal.length<=4000 && assignment.length<=4000 && correction.length<=4000)
        require(sourceUid.length in 1..128 && correctionUid.length<=128 && correctionUid!=sourceUid)
        require(correctionUid.isBlank()==correction.isBlank())
        val path=target.getString("path")
        val id=target.getString("id")
        val revision=target.getString("revision")
        check(host.access.full())
        val source=JSONObject().put("assignment",assignment).put("correctionUid",correctionUid)
            .put("correction",correction).put("note",note).toString()
        val result=withContext(Dispatchers.IO) {
            val actual=checkNotNull(host.space.resolveRoomTarget(path))
            check(actual.getString("id")==id && actual.getString("revision")==revision)
            view(RoomOrders(host.versions.db).reserve(scope(roomId),sourceUid,source,actual.toString(),goal) {
                host.access.epoch()==epoch
            })
        }
        // Reservation has committed. Reconcile lost receipts via lookup, never re-key.
        return result
    }

    suspend fun cancelPending(roomId:String,sourceUid:String,job:String):Boolean {
        check(visible() && current())
        return withContext(Dispatchers.IO){
            val orders=RoomOrders(host.versions.db)
            require(sourceUid.length in 1..128)
            orders.cancel(scope(roomId),sourceUid,job)
        }
    }

    fun stopRunning(roomId:String,sourceUid:String,job:String):Boolean {
        check(android.os.Looper.myLooper()==android.os.Looper.getMainLooper())
        if(!visible() || !current() || job.isBlank())return false
        val o=RoomOrders(host.versions.db).find(scope(roomId),sourceUid) ?: return false
        val worker=host.roomWorker(o.thread,job) ?: return false
        if(!worker.running || o.state!="accepted" || o.job!=job || o.thread!=worker.thread ||
            worker.task.optString("taskId")!=job || worker.task.optString("thread")!=o.thread ||
            worker.task.optString("roomOwner")!=o.room || worker.task.optString("roomOrigin")!=sourceUid)return false
        worker.tasks.cancel()
        return !worker.running
    }

    fun stop(job:String):Boolean{
        if(!visible() || !active(job))return false
        host.tasks.cancel()
        return !active(job)
    }
    val inspection by lazy { RoomConversation(host,this, true) }
    val thread = host.thread
    private val target = host.space.currentProject()
    private var attached:AppPage?=null
    fun attach(page:AppPage){ if(attached==null)attached=page }
    private fun visible()=host.visible() && attached?.isShowing==true && attached?.active==true
    private var reading:RoomOutput?=null
    private var digest=""
    suspend fun output(start:Int,job:String):RoomOutput? {
        if(!current() || !host.pages.active || !host.access.full() || host.running || job!=job())return null
        if(!visible() || !target.startsWith("/local/"))return null
        val session=host.pages.generation
        val key=kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO){
            RoomReceipts.resolve(host,thread,start,job,room)?.first()
        }?:return null
        if(session!=host.pages.generation || !visible())return null
        digest=""
        val ref=RoomOutput(key,job,start,host.space.observe(),host.access.epoch(),this,room,host.pages.generation)
        reading=ref
        return try {
            readOutput(ref,0)
            ref
        } catch(e:kotlinx.coroutines.CancellationException){throw e}
          catch(_:Exception){if(reading===ref)reading=null;null}
    }
    private fun allowed(ref:RoomOutput)=reading===ref && ref.owner===this && current() &&
        visible() && host.pages.generation==ref.generation && !host.running && host.access.full() && ref.epoch==host.access.epoch() &&
        ref.tick==host.space.observe() && job()==ref.job
    fun current(ref:RoomOutput,sha256:String)=allowed(ref) && digest.isNotEmpty() && digest==sha256
    suspend fun readOutput(ref:RoomOutput,offset:Int):org.json.JSONObject {
        check(allowed(ref))
        val page=kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO){RoomReceipts.page(host,ref,offset)}
        check(allowed(ref))
        val hash=page.getString("sha256")
        check(digest.isEmpty() || digest==hash)
        digest=hash
        return page
    }

    fun noteRules(ref:RoomOutput):RoomRules? {
        if(!allowed(ref) || android.os.Looper.myLooper()!=android.os.Looper.getMainLooper())return null
        return runCatching{RoomReceipts.rules(host,ref)}.getOrNull()
    }
    // Direct user gesture on a fully displayed replacement. Never schedule or retry a write.
    fun replaceNote(ref:RoomOutput,expected:String,version:String,body:String):Boolean {
        if(android.os.Looper.myLooper()!=android.os.Looper.getMainLooper() || host.busy ||
            !current(ref,expected) || host.tasks.queue.saving || host.tasks.queue.entries().isNotEmpty())return false
        return try{RoomReceipts.amend(host,ref,expected,body,version)}
            catch(_:Exception){false}
            finally{reading=null;digest=""}
    }

    fun current() = screen.current() && !screen.trial &&
        thread == host.thread && target == host.space.currentProject()

    // Mounted-output actions can only address the actual execution chat. Background
    // orders use lookup/readResult/stopRunning with the complete room and source IDs.
    fun job(): String {
        if (!current()) return ""
        val t=host.task
        val owner=t.optString("roomOwner")
        val origin=t.optString("roomOrigin")
        val job=t.optString("taskId")
        if (origin.isBlank() || job.isBlank() || t.optString("thread")!=thread ||
            runCatching { scope(owner.substringAfter('/')) }.getOrNull()!=owner) return ""
        return job
    }

    fun active(job: String) = job.isNotBlank() && host.running && job == this.job()
}
