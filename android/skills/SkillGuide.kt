package app.vivy.android

import org.json.JSONObject

/** A step belongs to a single live worker. A switched, cancelled or superseded turn cannot act. */
internal class SkillGuide(val host: Main, private val page: (() -> Boolean)? = null, private val source:SkillModule?=null, private val completed: (JSONObject) -> Unit) {
    private val thread = host.thread
    private val worker = host.agent
    // Only an active room can reference its own foreground message.
    // No transcript, other room identity, worker event or schedule is exposed.
    fun roomMessageId():String? {
        if(!current() || page!=null || source==null)return null
        val task=host.task
        if(!task.optBoolean("roomForeground") || task.has("roomReceipt") || task.has("scheduledBy") ||
            task.optString("roomOwner").substringBefore('/')!=source.id)return null
        return task.optString("roomOrigin").takeIf{it.isNotBlank()}
    }
    // A detached agent can run on a different mount than the originating UI.
    // Bind the private index to the room's actual user turn, never a requested UID.
    fun roomMessageId(roomId:String):String? {
        val origin=roomMessageId() ?: return null
        val owner=(source?.id ?: return null)+"/"+roomId
        val task=host.task
        if(roomId.isBlank() || '/' in roomId || host.agentScope!=owner || task.optString("roomOwner")!=owner ||
            !host.authorized || task.optBoolean("userStopped") || task.optBoolean("manual") ||
            thread!=task.optString("thread") || thread!=host.recoveryThread ||
            task.optLong("roomEpoch",-1)!=host.access.epoch())return null
        return origin.takeIf {
            host.versions.db.rawQuery(
                "SELECT 1 FROM room_turns WHERE scope=? AND origin=? AND thread=? AND job=? AND seq=?",
                arrayOf(owner,origin,thread,job,messageSeq.toString())
            ).use { row -> row.moveToFirst() }
        }
    }
    /** No persistent grant. Only a foreground reader can choose the profile, even in automatic mode. */
    fun readingOnce(chapter:String, enabled:()->Boolean, answer:()->Unit) {
        val visit=host.foregroundEpoch
        val generation=host.pages.generation
        fun eligible() = host.recoveryThread==null && host.visible() && host.foregroundEpoch==visit &&
            host.pages.top==null && host.pages.generation==generation && host.live?.current()==true &&
            source?.id=="archive" && page==null && current() && host.authorized &&
            host.agentScope==null && !host.task.has("scheduledBy") && !host.task.has("roomOwner") &&
            !host.task.optBoolean("userStopped") && enabled()
        if(!eligible())return fail("unavailable")
        val epoch=host.access.epoch()
        val account=host.gateway.profileKey()
        val before=System.currentTimeMillis()
        fun target()=host.space.target().also { check(!it.optBoolean("unavailable")) }
        val mount=runCatching { target() }.getOrNull()?:return fail("unavailable")
        val tick=host.space.observe()
        val project=mount.getString("id")
        fun active()=runCatching { eligible() && host.access.epoch()==epoch &&
            host.gateway.profileKey()==account && target().let { now ->
                listOf("id","path","revision").all { now.getString(it)==mount.getString(it) }
            } }.getOrDefault(false)
        ask(t("Use a reading preference once?","本次使用阅读偏好？"),
            chapter+" · "+mount.optString("projectName").take(42)+"\n"+
            t("Send only the chosen source, format and revision to this chat’s model. No notes or messages.",
              "仅向本次对话模型提供所选来源、排版格式和修订号，不传笔记或消息。"),"",
            listOf(SkillChoice("Matsumoto",""),SkillChoice("Ophelia",""))) { choice ->
            val role=when(choice){"Matsumoto"->"matsumoto";"Ophelia"->"ophelia";else->return@ask fail("declined")}
            if(!active())return@ask fail("stale")
            val store=SkillUserSpace(host,role).data
            fun read()=runCatching {
                if(!RoomTaste.permitted(role,project,before){store.getString(it,null)})return@runCatching null
                ReadingReference.resolve(role,project,JSONObject(store.getString("taste."+project,"{}")!!),before)
            }.getOrNull()
            host.io.execute {
                if(!current())return@execute
                val ref=if(host.foregroundEpoch==visit && enabled())read() else null
                host.runOnUiThread {
                    synchronized(store) {
                        if(!active())fail("stale")
                        else if(ref==null)answer()
                        else if(!ref.matches(read()))fail("stale")
                        else if(!host.requests.projectOnce(job) { call,input ->
                            runCatching {
                                if(input!=null && host.foregroundEpoch==visit && host.access.epoch()==epoch &&
                                    host.pages.generation==generation && host.space.observe()==tick &&
                                    host.recoveryThread==null && host.visible() && host.pages.top==null &&
                                    host.thread==thread && host.task.optString("taskId")==job && host.authorized &&
                                    enabled() && host.gateway.profileKey()==account && ref.matches(read()))
                                    ref.present(input,call)
                            }
                        })fail("unavailable")
                        else answer()
                    }
                }
            }
        }
    }

    fun comparison(snapshot:JSONObject?) {
        val owner=host.task.optString("roomOwner")
        val origin=host.task.optString("roomOrigin")
        if(source?.id!="interaction_design" || page!=null ||
            (host.skills.module(owner.substringBefore('/')) as? SideRoom)?.supportsComparisons!=true)
            return fail("unavailable")
        fun active():Boolean {
            val t=host.task
            return current() && host.authorized && t.optBoolean("roomForeground") &&
                !t.has("roomReceipt") && !t.has("scheduledBy") && !t.optBoolean("userStopped") &&
                !t.optBoolean("manual") && !t.optBoolean("draftQuestion") &&
                (snapshot==null || !t.optBoolean("readOnly") && !t.optBoolean("planMode")) &&
                host.agentScope==owner && t.optString("roomOwner")==owner &&
                origin.isNotBlank() && t.optString("roomOrigin")==origin && thread==t.optString("thread") &&
                host.access.epoch()==t.optLong("roomEpoch")
        }
        if(!active())return fail("denied")
        host.io.execute {
            val result=try {
                JSONObject().put("ok",true).put("data",RoomComparisons.perform(host,snapshot,::active))
            }catch(e:Exception){
                SkillSpace.failure(when(e){
                    is java.util.ConcurrentModificationException -> "stale"
                    is IllegalArgumentException,is org.json.JSONException -> "invalid"
                    else -> "unavailable"
                })
            }
            host.runOnUiThread { if(current()) { if(active())finish(result) else fail("stale") } }
        }
    }
    val messageSeq get() = TurnStore.seq(host.task)
    val workspacePath get() = host.space.target().getString("path")
    val automaticAccess get() = current() && host.access.automatic()
    inner class ImageRequest {
        private val gateway=host.gateway.transport()
        val cancelled get()=gateway.cancelled
        fun stop() {
            gateway.cancelled=true
            kotlin.concurrent.thread { gateway.connection?.disconnect() }
        }
        fun generate(prompt:String,model:String)=gateway.createImage(prompt,model)
    }
    fun imageRequest()=ImageRequest()
    fun defaultImageModel()=runCatching { host.gateway.imageModel() }.getOrDefault("")
    fun present(ref:Attachments.Ref) {
        if(current())host.live?.media?.let{items->
            items[messageSeq]=items[messageSeq].orEmpty().filter{it.position!=ref.position}+ref
        }
    }
    private val job = host.task.optString("taskId")
    private val zh = host.resources.configuration.locales[0].language == "zh"
    private var done = false

    fun t(en: String, cn: String) = if (zh) cn else en
    fun current() = !done && !host.isDestroyed && !host.isFinishing && thread == host.thread &&
        (page?.invoke() ?: (host.running && worker === host.agent && job == host.task.optString("taskId")))

    /** An explicitly requested local frame follows the same one-exchange policy as screenshots. */
    fun presentRender(token:String) {
        if (current() && page==null && token.matches(Regex("[0-9a-f-]{36}")))
            TurnStore.publish(host,thread,messageSeq,job,"render",token)
    }
    val taskKey get()=job
    fun verificationOrigin():JSONObject? {
        if(source?.id!="ui_preview" || page!=null || !current())return null
        return host.task.optJSONObject("sourcePage")?.let { JSONObject(it.toString()) }
    }
    /** Same worker hold as SkillStep, with choices owned by the inline provider. */
    fun holdMessage():()->Boolean {
        check(current() && page==null && source is MessageSource)
        host.skills.hold()
        var waiting=true
        return {
            if(!waiting || !current() || !host.requests.waitingForUser())false else {
                waiting=false
                host.skills.release()
                true
            }
        }
    }
    fun publish(type:String,ref:String,instance:String="main") {
        val provider=source as? MessageSource ?: return
        if(!current() || page!=null || host.skills.module(provider.id)!==provider || type !in provider.types ||
            !MessageSource.valid(type) || !MessageSource.valid(instance) || ref.length !in 1..1024)return
        TurnStore.publish(host,thread,messageSeq,job,"extension:${provider.id}:$type:$instance",
            JSONObject().put("version",1).put("ref",ref).toString())
    }
    fun offerFrame(frame:android.graphics.Bitmap, ready:(Boolean)->Unit) {
        if (!current() || page != null) return
        host.bridge.ui.offerFrame(frame, ::current, ready)
    }

    fun phase(tag: String, effect: String? = null) {
        if (!current() || page!=null) return
        if (effect != null && host.task.optJSONObject("skillCall")?.has("operation") != true)
            host.task.put("inFlightOp",effect)
        host.skills.checkpoint(tag)
        TaskActivity.mark(host,tag)
    }

    /** Same task and chat authorization as the native schedule tool. No external broadcast. */
    fun schedule(request: JSONObject):JSONObject {
        require(current() && page==null && !host.task.optBoolean("readOnly"))
        return Schedules.change(host,thread,job,request)
    }

    private var progress: RoutineProgress? = null
    fun chain(request:JSONObject,call:JSONObject,restoring:Boolean) {
        val journal=RoutineProgress(host.noBackupFilesDir,host.task,call,workspacePath)
        progress=journal
        host.io.execute {
            val original=runCatching { journal.open(request,restoring) }.getOrNull()
            host.runOnUiThread {
                if (current()) {
                    if (original==null || original.optString("action")!="run_routine" ||
                        original.optString("effectId")!=request.optString("effectId")) fail("unconfirmed")
                    else try { routine(original) } catch (_:Exception) { fail("unconfirmed") }
                }
            }
        }
    }

    fun routine(request:JSONObject) {
        val action=request.getString("action")
        val target=host.space.target()
        val origin=target.getString("path")
        val mount=WorkspacePath.resolve(origin)
        val epoch=host.access.epoch()
        val scope=host.space.routineScope()
        val currentOwner=if(mount.host()) "root" else mount.mount
        val owner=when(val id=request.optString("owner","current")){
            "current" -> currentOwner
            else -> id
        }
        fun allowed():Boolean {
            if(page!=null || source?.id!="skill_creator" || !current() || !host.authorized ||
                thread!=host.task.optString("thread") || target.optBoolean("unavailable") ||
                target.getString("id")!=host.task.optString("targetId") || host.task.optBoolean("manual") ||
                host.task.optBoolean("draftQuestion") || host.task.optBoolean("userStopped"))return false
            if(owner=="root" && scope!=host.space.routineScope())return false
            if(action=="routine")return (!mount.host() && mount.root.isEmpty() && owner==currentOwner) ||
                (automaticAccess && !host.task.optBoolean("readOnly"))
            return automaticAccess && !host.task.optBoolean("readOnly") && !host.task.optBoolean("planMode")
        }
        if(!allowed() || owner.startsWith("skill/") && host.skills.library.forTurn().none {
                it.id==owner.removePrefix("skill/")
            })return fail("denied")
        host.io.execute {
            val result=try {
                if(!allowed())throw SecurityException()
                if(owner=="root" && !host.sessions.mediaScopeMatches(thread,scope))throw java.util.ConcurrentModificationException()
                if (owner=="root" && scope.isEmpty() || owner.startsWith("skill/") && host.space.sharedScope().isEmpty())
                    return@execute host.runOnUiThread { if(current())fail(if (allowed() && origin==workspacePath) "shared_workspace_required" else "stale") }
                when(action){
                    "routine" -> RoutineFiles.receipt(action,host.space.routines(owner).inspect(request),"")
                    "save_routine" -> RoutineFiles.receipt(action,host.space.saveRoutine(owner,request,scope) { allowed() && epoch==host.access.epoch() },"")
                    "run_routine" -> {
                        val files=host.space.routines(owner)
                        fun live()=allowed() && epoch==host.access.epoch() &&
                            host.space.target().let { !it.optBoolean("unavailable") &&
                                it.optString("id")==target.getString("id") && it.optString("path")==origin } &&
                            (!owner.startsWith("skill/") || host.skills.library.forTurn().any {
                                it.id==owner.removePrefix("skill/")
                            })
                        val providers=mutableMapOf<String,String>()
                        files.run(request,currentOwner,object:RoutineFiles.Runner {
                            override fun resume(plan:String,index:Int):JSONObject? {
                                val saved=checkNotNull(progress).resume(plan,index) ?: return null
                                val fingerprint=providers[saved.getString("revision")]
                                if(fingerprint!=null && saved.getJSONObject("data").optString("installation")!=fingerprint)
                                    throw java.util.ConcurrentModificationException()
                                return saved
                            }
                            override fun checkpoint(plan:String,index:Int,reply:JSONObject) {
                                checkNotNull(progress).checkpoint(plan,index,reply)
                            }
                            override fun refusal(call:RoutineFiles.Invocation):String? {
                                if(!live())throw SecurityException()
                                if(!call.program() && call.jni==null) {
                                    call.command()
                                    return null
                                }
                                if(owner.startsWith("/") && owner!=currentOwner)throw SecurityException()
                                val hash=if(call.jni!=null) {
                                    val ep=RoutineDevice.resolve(host,call.jni) ?: return "provider_unavailable"
                                    if(providers.getOrPut(call.digest){ep.fingerprint}!=ep.fingerprint)return "stale"
                                    ep.fingerprint
                                } else call.sourceDigest
                                return if(RoutineApprovals.permits(host,owner,call.name,call.digest,hash)) null
                                    else "approval_required"
                            }

                            override fun execute(call:RoutineFiles.Invocation):JSONObject {
                                if(call.jni!=null) return RoutineDevice.run(host,call) {
                                    live() && RoutineDevice.resolve(host,call.jni)?.fingerprint==providers[call.digest]
                                }
                                if(call.program()) return RoutineProgram.shared.invoke(host,call,
                                    { host.space.routines(owner) }) { revision,hash ->
                                    live() && RoutineApprovals.permits(host,owner,call.name,revision,hash)
                                }
                                fun checkShell() {
                                    if(!live())throw SecurityException()
                                    host.space.routines(owner).requireCurrent(call)
                                }
                                val raw=NativeProbe.shell(host,call.command(),call.stdin,::checkShell)
                                checkShell()
                                return call.receipt(JSONObject(raw))
                            }
                        })
                    }
                    else -> throw IllegalArgumentException()
                }
            }catch(e:Exception){
                SkillSpace.failure(when(e){
                    is SecurityException -> "denied"
                    is java.util.ConcurrentModificationException -> "stale"
                    is IllegalArgumentException,is org.json.JSONException -> "invalid"
                    else -> if(action=="save_routine") "unconfirmed" else "unavailable"
                })
            }
            host.runOnUiThread {
                if(current()){
                    if(!allowed() || origin!=workspacePath || action=="run_routine" && epoch!=host.access.epoch())fail("stale") else finish(result)
                }
            }
        }
    }

    fun connectionCapabilities() {
        if (!current() || page != null || source?.id != "connection") return fail("denied")
        val origin = workspacePath
        fun generationBinding(): String? {
            val active = host.skills.library.forTurn()
            require(active.any { it.id == "connection" && "capabilities" in it.actions })
            return active.firstOrNull { it.id == "image_studio" && "generate" in it.actions }?.binding
        }
        val generation = generationBinding()
        val epoch = host.access.epoch()
        val preferences = if (automaticAccess && !host.task.optBoolean("readOnly")) host.space.exportScope() else null
        host.providers.capabilities(generation != null, preferences) { result ->
            if (current()) {
                if (result == null) fail("unavailable")
                else if (!runCatching { origin == workspacePath && generation == generationBinding() &&
                    (result.optJSONObject("generation")?.has("preferredRoutines") != true ||
                        preferences?.routineCurrent() == true && epoch == host.access.epoch() && automaticAccess && !host.task.optBoolean("readOnly")) }.getOrDefault(false))
                    fail("stale")
                else finish(JSONObject().put("ok", true).put("data", result))
            }
        }
    }

    fun repositorySkill(request: JSONObject, route:DeviceInstallRoute) {
        if (page != null || !current() || (request.optString("action") != "search_public" && workspacePath != WorkspacePath.HOST)) {
            fail("denied")
            return
        }
        SkillReview(host).resolve(this, request,route)
    }

    fun localVersion(request:JSONObject) {
        val epoch=host.generation
        val draft=host.versions.draft
        val owner=host.thread
        val change=request.optString("action") in setOf("record_change","apply_change","remove_change")
        if(change && (!host.access.full() || host.task.optBoolean("readOnly") || host.task.optBoolean("planMode") ||
                host.workspaces.editing()!=null || host.hasCandidate())) { fail("denied");return }
        host.workspace.execute {
            val reply=try {
                LocalEditions.execute(host,request) { host.generation==epoch && owner==host.thread && host.running &&
                    (!change || host.access.full()) && draft===host.versions.draft }
            } catch(e:Exception) {
                SkillSpace.failure("unavailable").put("data",JSONObject().put("reason",e.javaClass.simpleName))
            }
            host.runOnUiThread {
                if(current()){
                    if(reply.optBoolean("sourceEdited") || reply.optBoolean("sourceRevalidated")){
                        val revision=Distribution.revision(host)
                        if(!host.access.automatic() || revision!=reply.getJSONObject("data").getString("revision")){
                            fail("stale")
                            return@runOnUiThread
                        }
                        host.task.put("writtenRevision",revision)
                        host.task.remove("gitReview")
                        host.task.put("gitDraft",reply.remove("gitDraft"))
                        host.task.put("gitRevalidated",reply.optBoolean("sourceRevalidated"))
                        host.verification.invalidate()
                    }
                    finish(reply)
                }
            }
        }
    }

    fun finish(value: JSONObject) {
        if (!current()) return
        done = true
        completed(value)
        progress?.let { journal -> host.io.execute { runCatching { journal.finish() } } }
    }
    fun fail(code: String) = finish(SkillSpace.failure(code))

    fun confirm(title: String, detail: String, button: String, execute: () -> Unit) {
        if (!current()) return
        if(page!=null) {
            Modal(host).setTitle(title).setMessage(detail)
                .setPositiveButton(button){_,_->if(current())execute()}
                .setNegativeButton(t("Cancel","取消")){_,_->fail("declined")}
                .setOnCancelListener { fail("declined") }.show()
        } else if (host.access.automatic()) execute()
        else ask(title, detail, button) { execute() }
    }

    fun ask(title: String, detail: String, button: String, options: List<SkillChoice> = emptyList(),
            next: Boolean = false, previous: Boolean = false, onAnswer: (String) -> Unit) {
        if (!current()) return
        host.skills.hold(SkillStep(job, title, detail, button, options, next, previous) { choice ->
            if (!current()) return@SkillStep
            host.skills.release()
            if (choice == ":cancel") fail("declined") else onAnswer(choice)
        })
    }

    fun external(title: String, detail: String, button: String,
                 launch: ((Boolean) -> Unit) -> Unit, follow: () -> Unit) {
        if (!current()) return
        lateinit var step: SkillStep
        step = SkillStep(job, title, detail, button, emptyList(), false, false) { choice ->
            fun returned(success: Boolean) {
                if (current() && host.skills.step(thread) === step) {
                    host.skills.release()
                    if (success) follow() else fail("declined")
                }
            }
            if (choice == ":cancel") returned(false) else {
                step.opening = true
                try { launch(::returned) } catch (_: Exception) { returned(false) }
            }
        }
        host.skills.hold(step)
    }
}
