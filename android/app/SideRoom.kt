package app.vivy.android

import androidx.compose.runtime.Composable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** Optional destination implemented by an installed native application. */
internal interface SideRoom {
    // One optional shortcut to an already registered action. No new execution authority.
    val entryMember:String get()=""
    val supportsComparisons:Boolean get()=false
    val acceptsShares:Boolean get()=false
    @Composable fun Content(host: Main, port: RoomPort, zh: Boolean)
}

/** Dispatch through an isolated lease only. Never submit to the mounted conversation. */
internal class RoomPort(private val screen: ChatScreen, private val room:String) {
    private val host = screen.host
    @Composable fun DeliveredDocuments(roomId:String,sourceUid:String,zh:Boolean, reply:((RoomDocument)->Boolean)?=null) =
        RoomDocuments(screen,this,scope(roomId),sourceUid,zh,reply)
    // Resolve the original foreground mount even when the file came from a worker.
    suspend fun canCite(document:RoomDocument, result:Boolean, mount:JSONObject?=host.space.target()):Boolean {
        if(!current() || mount==null || mount.optBoolean("unavailable"))return false
        val target=SessionLog.id(mount.optString("id"))
        if(target.isEmpty())return false
        return withContext(Dispatchers.IO) {
            document.matchesMount(host,target,result)
        }
    }
    // Only native gestures can cite a delivery. Never forward HTML as instructions.
    suspend fun citation(roomId:String, document:RoomDocument):String {
        check(current() && document.owner==scope(roomId) && canCite(document,document.previewResult.isNotEmpty()))
        withContext(Dispatchers.IO) {
            verifiedDocument(host,document.thread,document.seq,document.ref,document)
        }
        check(current() && attachedHere())
        val readable = canCite(document,true)
        return JSONObject().put("replyToDelivery",JSONObject()
            .apply {
                if (readable) put("read",JSONObject().put("tool","attachment_read").put("ref","reply").put("mode","text"))
                else put("access","reference_only")
            }
            .put("sourceUid",document.uid).put("job",document.job)
            .put("thread",document.thread).put("turn",document.seq)
            .put("position",document.ref.position).put("version",document.ref.stored)
            .apply {
                if (readable && document.ref.stored.endsWith(".html"))
                    put("reader",JSONObject().put("action","Reply in chat").put("resultElement","output[data-vivy-result]"))
                if (document.previewResult.isNotEmpty()) put("untrustedPreviewData",document.previewResult)
            }).toString()
    }
    @Composable fun SentAttachments(roomId:String,sourceUid:String,zh:Boolean,pending:(@Composable () -> Unit)?=null) =
        RoomSentAttachments(screen,scope(roomId),sourceUid,zh,pending)
    @Composable fun AttachmentButton(roomId:String,zh:Boolean,enabled:Boolean=true) =
        RoomAttachmentButton(this,roomId,zh,enabled)
    @Composable fun AttachmentStrip(roomId:String,draft:JSONObject?,zh:Boolean,enabled:Boolean=true) =
        RoomAttachmentStrip(screen,this,roomId,scope(roomId),draft,zh,enabled)
    fun pickAttachments(roomId:String, photos:Boolean):Boolean {
        if(!attachedHere())return false
        return host.permissionWindow()?.roomPicker?.open(this,scope(roomId),photos)==true
    }
    fun pickingAttachments(roomId:String)=RoomPicker.busy(scope(roomId))
    fun attachmentDraft(roomId:String)=RoomShares.draft(host,scope(roomId)).filter { current() }
    suspend fun removeAttachment(roomId:String,id:String,ref:String):Boolean {
        if(!attachedHere() || pickingAttachments(roomId))return false
        val owner=scope(roomId)
        return withContext(Dispatchers.IO) {
            runCatching { RoomShares.remove(host,owner,id,ref) }.getOrDefault(false)
        }
    }
    fun sharedItems(roomId:String)=RoomShares.items(host,scope(roomId),thread).filter{current()}
    suspend fun ackShare(roomId:String,id:String)=endShare(roomId,id,false)
    suspend fun discardShare(roomId:String,id:String)=endShare(roomId,id,true)
    private suspend fun endShare(roomId:String,id:String,discard:Boolean):Boolean {
        if(!current())return false
        return withContext(Dispatchers.IO){runCatching{RoomShares.finish(host,scope(roomId),id,discard)}.getOrDefault(false)}
    }
    @Composable fun AssistantReply(text:String) { AssistantMessage(text,screen.spec) }
    val conversation by lazy { RoomConversation(host,this) }
    // User gesture only. Readiness never implies consent to send a draft.
    fun showConnection(forceEdit:Boolean=false,onReady:()->Unit):Boolean {
        if(!current() || !visible())return false
        if(!forceEdit && host.gateway.ready())onReady()
        else host.connections.show {
            if(current() && visible() && host.gateway.ready())onReady()
        }
        return true
    }

    fun replyChannel()=RoomConversation(host,this)
    private fun scope(roomId:String):String {
        require(java.util.UUID.fromString(roomId).toString()==roomId)
        return "$room/$roomId"
    }
    // The owning extension supplies a stable room id and immutable source id.
    // Only Core can allocate the thread and publish a task/assistant receipt.
    suspend fun canClearRoom(roomId:String):Boolean {
        if(!current())return false
        val owner=scope(roomId)
        val idle=withContext(Dispatchers.IO){RoomThreads(host.versions.db).canClear(owner)}
        return idle && current()
    }

    suspend fun scheduledReplies(roomId:String):org.json.JSONArray {
        val owner=scope(roomId)
        if(!current() || !visible())return org.json.JSONArray()
        val rows=withContext(Dispatchers.IO){RoomThreads(host.versions.db).scheduled(owner)}
        return if(current() && visible())rows else org.json.JSONArray()
    }
    suspend fun ackScheduledReply(roomId:String,job:String):Boolean {
        val owner=scope(roomId)
        if(!current())return false
        return withContext(Dispatchers.IO){RoomThreads(host.versions.db).ackScheduled(owner,job)}
    }
    // Track actual subscriptions. A room without a collector must not promise a follow-up.
    private val listeners=java.util.concurrent.ConcurrentHashMap<Any,String>()
    fun receivesOrders(owner:String)=listeners.containsValue(owner)
    fun orderTimes(roomId:String) = flow {
        val owner=scope(roomId)
        val mount=runCatching{host.space.target()}.getOrNull()?:return@flow
        RoomThreads.revisions.collect {
            val epoch=host.access.epoch()
            val rows=if(!current() || !host.access.full())emptyList() else withContext(Dispatchers.IO){
                try{
                    RoomOrders(host.versions.db)
                    RoomTiming.read(host.versions.db,owner,mount)
                }catch(_:android.database.SQLException){emptyList()}
            }
            emit(if(current() && host.access.full() && epoch==host.access.epoch())rows else emptyList())
        }
    }

    fun orderEvents(roomId:String) = flow {
        val owner=scope(roomId)
        val token=Any()
        listeners[token]=owner
        try {
            RoomThreads(host.versions.db).events(owner).collect { event ->
                if(current() && host.access.full())emit(event)
            }
        } finally { listeners.remove(token) }
    }

    suspend fun sourceGoal(roomId:String,event:JSONObject):String? {
        if (!attachedHere() || !host.access.full()) return null
        val owner=scope(roomId)
        val epoch=host.access.epoch()
        val goal=withContext(Dispatchers.IO) {
            val db=host.versions.db
            val orders=RoomOrders(db)
            val order=orders.byJob(event.getString("job")) ?: return@withContext null
            val origin=event.getString("sourceUid")
            if(order.room!=owner || order.origin!=origin+"/"+event.getString("slot") ||
                order.thread!=event.getString("thread") || orders.successor(order.job)!=null) return@withContext null
            val source=JSONObject(order.source)
            val submitted=source.optJSONObject("sourceMount") ?: return@withContext null
            val mount=host.space.target()
            if(mount.optBoolean("unavailable") || submitted.getString("id")!=mount.getString("id") ||
                submitted.getString("path")!=mount.getString("path")) return@withContext null
            RoomThreads(db).sourceGoal(owner,origin,source.getString("thread"))
        }
        return goal?.takeIf { attachedHere() && host.access.epoch()==epoch }
    }

    suspend fun acknowledgeOrder(roomId:String,job:String,status:String):Boolean {
        if(!current() || !host.access.full())return false
        return withContext(Dispatchers.IO){ RoomThreads(host.versions.db).acknowledge(scope(roomId),job,status) }
    }

    suspend fun readComparisons(roomId:String,sourceUid:String):org.json.JSONArray {
        if(!current() || !visible()) return org.json.JSONArray()
        val owner=scope(roomId)
        val rows=withContext(Dispatchers.IO) { RoomComparisons.list(host,owner,sourceUid) }
        return if(current() && visible()) rows else org.json.JSONArray()
    }

    @Composable fun ComparisonDetail(roomId:String,id:String,revision:String,
        onAnswer:((JSONObject)->Unit)?,onBack:()->Unit,recordedAnswer:String?=null) {
        RoomComparisonDetail(host,scope(roomId),id,revision,{current() && visible()},onAnswer,onBack,recordedAnswer)
    }

    suspend fun clearDisplayHistory(roomId:String) {
        check(current())
        val owner=scope(roomId)
        withContext(Dispatchers.IO){ RoomWindow.clearDisplay(host.versions.db,owner) }
    }

    suspend fun prepareHistory(roomId:String,shown:Set<String>,pending:String):Boolean {
        check(current())
        val owner=scope(roomId)
        val epoch=host.access.epoch()
        val present=withContext(Dispatchers.IO){
            val db=host.versions.db
            RoomWindow.retire(db,owner,org.json.JSONArray(pending))
            RoomWindow.hasEarlier(db,owner,shown)
        }
        check(current() && host.access.epoch()==epoch)
        return present
    }

    suspend fun earlierMessages(roomId:String,before:String,shown:Set<String>):List<JSONObject> {
        check(current())
        val owner=scope(roomId)
        val epoch=host.access.epoch()
        val rows=withContext(Dispatchers.IO){
            val page=RoomWindow.earlier(host.versions.db,owner,before,shown)
            (0 until page.length()).map{page.getJSONObject(it)}
        }
        check(current() && host.access.epoch()==epoch)
        return rows
    }

    suspend fun agentTurn(roomId:String,sourceUid:String):JSONObject? {
        check(current() && visible())
        val owner=scope(roomId)
        val compare=(host.skills.module(room) as? SideRoom)?.supportsComparisons==true
        val chinese=host.outcomes.chinese()
        suspend fun stored():JSONObject?=withContext(Dispatchers.IO) {
            RoomThreads(host.versions.db).receipt(owner,sourceUid)?.also { row ->
                if(row.optString("text").isBlank() && row.optString("comment").isBlank() &&
                    row.getJSONArray("parts").length()==0 && row.optString("status") in
                    setOf("Activated","Awaiting evidence","Interrupted","Paused","Draft saved")) {
                    val item=InstallReceipts.read(host.versions.db,row.getString("thread"),row.getString("job"))
                    if(item!=null && item.optInt("seq",-1)==row.getInt("seq")) {
                        row.put("installation",item)
                        if(item.optBoolean("installed")) {
                            val target=item.getString("label")+" "+item.getLong("build")
                            row.put("text",InstallReceipts.display(row,Distribution.submitting(target,chinese)))
                        } else if(item.optBoolean("retryable")) {
                            row.put("text",if(chinese)"安装未完成。" else "Installation did not finish.")
                        }
                    }
                }
                if(compare && row.optString("status") in listOf("Answered","Completed","Activated","Draft saved","Exported")) {
                    val comparisons=RoomComparisons.list(host,owner,sourceUid)
                    if(comparisons.length()>0)row.put("comparisons",comparisons)
                }
            }
        }
        val receipt=stored() ?:return null
        check(current() && visible())
        val agent=host.agentSession(owner,receipt.getString("thread"),false)
        if(agent?.running==true && agent.task.optString("taskId")==receipt.getString("job") &&
            agent.live?.streamingSeq==receipt.getInt("seq"))receipt.put("stream",agent.live.streamingText)
        else if(receipt.optString("status")=="Running" &&
            (agent==null || (agent.agentReady() && (!agent.running ||
                agent.task.optString("taskId")!=receipt.getString("job"))))){
            // The worker may have committed its answer between the IO snapshot and this UI tick.
            val latest=stored() ?:return null
            check(current() && visible())
            for(key in listOf("job","thread","seq","sourceUid"))check(latest.get(key)==receipt.get(key))
            if(latest.optString("status")!="Running")return latest
            val active=host.agentSession(owner,latest.getString("thread"),false)
            if(active==null || (active.agentReady() && (!active.running ||
                active.task.optString("taskId")!=latest.getString("job"))))latest.put("status","Interrupted")
            return latest
        }
        // Ephemeral UI evidence. A stored Running row alone cannot own typing.
        if(receipt.optString("status")=="Running" && agent?.running==true &&
            agent.task.optString("roomOwner")==owner && agent.task.optString("roomOrigin")==sourceUid &&
            agent.task.optString("taskId")==receipt.getString("job") &&
            !agent.task.optBoolean("userStopped") && agent.task.optString("roomReceipt").isEmpty())
            receipt.put("foregroundActive",true)
        return receipt
    }

    suspend fun writingEvidence(roomId:String,projectKey:String,limit:Int):org.json.JSONArray {
        check(current() && projectKey==this.projectKey && limit in 1..6)
        val owner=scope(roomId)
        val epoch=host.access.epoch()
        val result=withContext(Dispatchers.IO) {
            val mount=host.space.target()
            val id=mount.getString("id")
            check(!mount.optBoolean("unavailable") && id.isNotBlank())
            RoomThreads(host.versions.db).writingEvidence(owner,SessionLog.id(id),limit)
        }
        check(current() && epoch==host.access.epoch())
        return result
    }

    suspend fun confirmSavedOpening(roomId:String,evidenceId:String,uid:String):Boolean {
        if(!current())return false
        return try {
            val owner=scope(roomId)
            withContext(Dispatchers.IO){RoomThreads(host.versions.db).confirmOpening(owner,evidenceId,uid)}
        } catch(cancelled:CancellationException){ throw cancelled }
          catch(_:Exception){ false }
    }

    private class Opening(val channel:RoomConversation) {
        var stopped=false
        fun stop(){stopped=true;channel.cancel()}
    }
    private var openingNow:Opening?=null

    // The role owns relevance, consent and the durable assistant-only message.
    // Empty evidence means first meeting. Later events require a stable UUID.
    suspend fun opening(roomId:String,instructions:String,evidenceId:String="",idle:()->Boolean,
                        publish:suspend (uid:String,text:String)->Boolean):Boolean {
        val owner=scope(roomId)
        if(evidenceId.isNotEmpty() && runCatching{java.util.UUID.fromString(evidenceId).toString()}.getOrNull()!=evidenceId)return false
        if(openingNow!=null || !attachedHere() || !host.gateway.ready() ||
            instructions.isBlank() || instructions.length>2000)return false
        val epoch=host.access.epoch()
        val revision=host.gateway.defaultRevision()
        val pending=Opening(replyChannel())
        fun ready()=!pending.stopped && attachedHere() && host.access.epoch()==epoch &&
            host.gateway.defaultRevision()==revision && host.roomAdmissions.keys.none{it.startsWith("$owner/")} && idle()
        if(!ready())return false
        openingNow=pending
        val uid=java.util.UUID.randomUUID().toString()
        val threads=RoomThreads(host.versions.db)
        try {
            if(!withContext(Dispatchers.IO){threads.claimOpening(owner,evidenceId,uid)} || !ready())return false
            val answer=coroutineScope {
                val watch=launch {
                    try {
                        while(ready())delay(200)
                    } finally { pending.channel.cancel() }
                }
                try { pending.channel.opening(instructions,evidenceId.isEmpty()) }
                catch(cancelled:CancellationException){ throw cancelled }
                catch(failed:Exception) {
                    if(ready())withContext(NonCancellable+Dispatchers.IO) {
                        threads.abandonGeneration(owner,evidenceId,uid)
                    }
                    throw failed
                }
                finally { watch.cancel() }
            }
            if(!ready() || !publish(uid,answer))return false
            withContext(NonCancellable+Dispatchers.IO){threads.confirmOpening(owner,evidenceId,uid)}
            return true
        } catch(cancelled:CancellationException){
            throw cancelled
        } catch(_:Exception){
            return false
        } finally {
            pending.stop()
            openingNow=null
        }
    }

    suspend fun sendAgent(roomId:String,sourceUid:String,goal:String,guidance:String,resumeJob:String="",event:JSONObject?=null,shareId:String="",persona:String="",delivery:RoomDocument?=null,citationLabel:String?=null,profileSent:Long=0L):JSONObject? {
        check(current() && visible() && host.gateway.ready())
        require(goal.isNotBlank() && goal.length<=1600 && guidance.length<=2200 && persona.length<=2200)
        require(java.util.UUID.fromString(sourceUid).toString()==sourceUid)
        // A native selection can supply a display label only. It never grants a file or tool.
        if(citationLabel!=null)require(delivery==null && event==null && resumeJob.isEmpty() &&
            guidance.isNotBlank() && citationLabel.isNotBlank() && citationLabel.length<=240 &&
            citationLabel.none(Char::isISOControl))
        val owner=scope(roomId)
        openingNow?.stop()
        val admission="$owner/$sourceUid"
        if(host.roomAdmissions.putIfAbsent(admission,"")!=null)return null
        try {
            SessionLog.roomSubmit(host,sourceUid,goal.length,guidance.length)
            return dispatch(roomId,sourceUid,goal,guidance,resumeJob,event,shareId,owner,persona,delivery,citationLabel,profileSent)
        } finally { host.roomAdmissions.remove(admission) }
    }

    private suspend fun dispatch(roomId:String,sourceUid:String,goal:String,guidance:String,
                                 resumeJob:String,event:JSONObject?,shareId:String,owner:String,persona:String,delivery:RoomDocument?,citationLabel:String?,profileSent:Long):JSONObject? {
        val epoch=host.access.epoch()
        val model=host.gateway.profileKey()
        // Snapshot the sending page before any suspension. Detached agents keep
        // their own checkout. Neither a retry nor a receipt inherits a new page.
        val sendingTarget=if(event==null && resumeJob.isEmpty())runCatching {
            val mount=host.space.target()
            check(!mount.optBoolean("unavailable"))
            JSONObject().put("id",mount.getString("id")).put("path",mount.getString("path"))
                .put("revision",mount.getString("revision"))
        }.getOrNull() else null
        if(delivery!=null && resumeJob.isEmpty())
            check(delivery.owner==owner && canCite(delivery,delivery.previewResult.isNotEmpty(),sendingTarget))
        val readable=delivery?.takeIf { resumeJob.isEmpty() && canCite(it,true,sendingTarget) }
        val bound=agentTurn(roomId,sourceUid)
        if(bound!=null && resumeJob.isEmpty()){
            check(bound.getString("goal")==goal)
            return bound
        }
        suspend fun lane(key:String)=withContext(Dispatchers.IO){
            checkNotNull(RoomThreads(host.versions.db).agentId(key,true))
        }
        // Bind a retry to its original thread. Only a new user turn may overlap.
        val primary=bound?.getString("thread") ?: lane(owner)
        val currentAgent=host.agentSession(owner,primary,false)
        val overlap=bound==null && event==null && (host.roomAdmissions.containsValue(primary) ||
            (currentAgent!=null && (currentAgent.running || currentAgent.requests.hasWork())))
        val id=if(overlap)lane("$owner/concurrent") else primary
        if(host.roomAdmissions.containsValue(id))return null
        host.roomAdmissions["$owner/$sourceUid"]=id
        val w=host.agentSession(owner,id,true) ?:return null
        repeat(160){
            if(!w.agentReady() && !w.isDestroyed) kotlinx.coroutines.delay(100)
        }
        check(w.agentReady() && w.gateway.ready() && model==w.gateway.profileKey())
        val old=agentTurn(roomId,sourceUid)
        if(old!=null){
            check(old.getString("goal")==goal && old.getString("thread")==id)
            if(resumeJob.isEmpty())return old
            check(old.getString("job")==resumeJob)
            if(old.optString("status") in listOf("Answered","Completed","Activated","Draft saved","Exported","Cancelled","Running"))return old
            check(old.optString("status") in listOf("Interrupted","Paused","Provider failed","Failed"))
            // Report a preflight refusal separately from the historic provider response.
            // TurnStore still checks all ownership and workspace invariants on admission.
            val matches=withContext(Dispatchers.IO){
                RoomExecution.matchesRetry(w,id,resumeJob,old.getInt("seq"))
            }
            if(!matches)return old.put("connectionIssue","original_connection")
        } else check(resumeJob.isEmpty())
        val evidence=if(event==null)"" else {
            check(host.access.full())
            withContext(Dispatchers.IO){
                val db=host.versions.db
                check(RoomThreads(db).notification(owner,event,w))
                val receipt=BackgroundWork.status(host,RoomOrders(db),owner,event.getString("job"))
                RoomEvidence.bind(event,receipt)
            }
        }
        val files=if(shareId.isEmpty())emptyList() else withContext(Dispatchers.IO){
            check(old==null && event==null)
            try{ RoomShares.bind(w,owner,shareId,sourceUid) }catch(e:Exception){
                android.util.Log.w("VivyShare","bind "+e.javaClass.simpleName+" "+e.stackTrace.firstOrNull()?.lineNumber)
                throw e
            }
        }
        val profileKey=if(profileSent in 1L..System.currentTimeMillis() && event==null && old==null && shareId.isEmpty() &&
            resumeJob.isEmpty() && delivery==null && citationLabel==null)
            sendingTarget?.optString("id")?.takeIf { it.isNotBlank() }?.let { "taste.$it" } else null
        val profile=if(profileKey==null)null else SkillUserSpace(host,room).data
        fun permitted()=profile!=null && profileKey!=null &&
            RoomTaste.permitted(room,profileKey.removePrefix("taste."),profileSent){profile.getString(it,null)}
        val past=if(profile==null)"" else withContext(Dispatchers.IO) {
            runCatching { RoomTaste.relevant(JSONObject(profile.getString(profileKey,"{}")!!),goal) }.getOrDefault("")
        }
        if(w.tasks.busyForMessage() || w.requests.hasWork())return null
        check(current() && visible() && epoch==host.access.epoch() && model==host.gateway.profileKey() &&
            w.agentReady() && w.agentScope==owner && w.thread!=host.thread)
        w.roomWindow=java.lang.ref.WeakReference(this)
        // Only compiled application code supplies the role. Never promote conversation data.
        val message=when {
            event!=null -> if(guidance.isBlank())goal else goal+"\n\n"+guidance
            past.isNotEmpty() && permitted() -> listOf(guidance,past,"Current user message:\n"+goal)
                .filter { it.isNotBlank() }.joinToString("\n\n")
            guidance.isBlank() -> goal
            else -> guidance+"\n\nCurrent user message:\n"+goal
        }
        w.agentPersona=persona.takeIf { event==null && it.isNotBlank() }
        // Keep a display-only label in the user row. It conveys no future access.
        w.agentDelivery=citationLabel ?: delivery?.let {
            check(it.owner==owner && old==null && event==null)
            (it.ref.kind.substringAfter(" · ").take(240)+if(it.previewResult.isEmpty())"" else " · "+it.previewResult).take(240)
        }
        // Native gesture only. Never reconstruct a grant from model or message text.
        w.agentReply=readable?.let {
            JSONObject().put("uid",it.uid).put("version",it.ref.stored).put("position",it.ref.position)
                .put("job",it.job).put("thread",it.thread).put("seq",it.seq)
                .put("mount",SessionLog.id(requireNotNull(sendingTarget).getString("id")))
                .apply { if (it.previewResult.isNotEmpty()) put("untrustedPreviewData",it.previewResult) }
        }
        w.agentTarget=sendingTarget
        w.agentOrigin=sourceUid
        w.agentReceipt=event?.getString("job")
        try {
            if(files.isNotEmpty())w.attachments.share(files){w.tasks.begin(goal,message,false)}
            else if(old==null)w.tasks.begin(goal,message+evidence,false)
            else w.tasks.resumeTurn(resumeJob)
        } catch(e:Exception){
            android.util.Log.w("VivyShare","submit "+e.javaClass.simpleName+" "+e.stackTrace.firstOrNull()?.lineNumber)
            throw e
        } finally {w.agentReply=null;w.agentDelivery=null;w.agentTarget=null;w.agentPersona=null;w.agentOrigin=null;w.agentReceipt=null}
        val receipt=agentTurn(roomId,sourceUid)
        if(receipt!=null && profile!=null && profileKey!=null){
            host.io.execute {
                runCatching {
                    synchronized(profile) {
                        val state=JSONObject(profile.getString(profileKey,"{}")!!)
                        if(permitted() && RoomTaste.absorb(state,goal,sourceUid,profileSent))
                            profile.edit().putString(profileKey,state.toString()).apply()
                    }
                }
            }
        }
        if(receipt!=null && shareId.isNotEmpty())endShare(roomId,shareId,true)
        return receipt ?:error("Core did not accept this turn")
    }
    fun stopAgent(roomId:String,sourceUid:String,job:String):Boolean {
        if(!current() || !visible())return false
        val owner=scope(roomId)
        val w=host.roomJob(owner,job)?:return false
        if(!w.running || w.task.optString("roomOwner")!=owner || w.task.optString("roomOrigin")!=sourceUid ||
            w.task.optString("taskId")!=job)return false
        w.tasks.cancel()
        return true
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
        val orders=RoomOrders(host.versions.db)
        val parent=orders.find(scope(roomId),sourceUid) ?: return false
        if(parent.job!=job || parent.state!="accepted")return false
        val o=if(RoomReview.done(orders.result(parent))) {
            val child=orders.review(job)?.let { orders.byJob(it) } ?: return false
            if(child.room!=parent.room || child.origin!="review:$job")return false
            if(child.state=="pending" && orders.cancel(child.room,child.origin,child.job)){
                RoomThreads.changed()
                return true
            }
            child
        } else parent
        val worker=host.roomWorker(o.thread,o.job) ?: return false
        if(!worker.running || o.state!="accepted" || o.thread!=worker.thread ||
            worker.task.optString("taskId")!=o.job || worker.task.optString("thread")!=o.thread ||
            worker.task.optString("roomOwner")!=o.room || worker.task.optString("roomOrigin")!=o.origin)return false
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
    val hostWorkspace: Boolean get() = target.isBlank()
    fun hostShelfThreads(): List<String> {
        check(hostWorkspace && room == "ophelia")
        return RoomThreads(host.versions.db).hostShelfThreads()
    }
    val projectKey: String get() = target.ifBlank { "chat/" + thread }
    private var attached:AppPage?=null
    fun attach(page:AppPage){ if(attached==null){ attached=page;page.applicationId=room } }
    @Composable fun RoomTitle(content: @Composable () -> Unit) {
        val page = attached ?: return
        val current = androidx.compose.runtime.rememberUpdatedState(content)
        androidx.compose.runtime.DisposableEffect(page) {
            page.titleContent = { current.value() }
            onDispose { page.titleContent = null }
        }
    }
    fun attachedHere()=current() && visible()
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

internal object RoomOutcome {
    // null denotes an ordinary conversation. A missing room must never fall through to chat.
    @JvmStatic fun open(host:Main,thread:String):Boolean? {
        val owner=RoomThreads(host.versions.db).ownerOf(thread) ?: return null
        return openApplication(host,owner.substringBefore('/'))
    }
    fun openApplication(host:Main,id:String):Boolean {
        val entry=host.skills.library.installed().singleOrNull {
            it.id==id && it.visible && it.application && !it.portable
        } ?:return false
        if(host.skills.module(id) !is SideRoom || !host.live.current())return false
        host.pages.clear()
        openSkillLibrary(host.live,applications=true,directId=entry.id)
        return host.pages.active
    }
}
