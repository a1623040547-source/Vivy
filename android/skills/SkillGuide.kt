package app.vivy.android

import org.json.JSONObject

/** A step belongs to a single live worker. A switched, cancelled or superseded turn cannot act. */
internal class SkillGuide(val host: Main, private val page: (() -> Boolean)? = null, private val source:SkillModule?=null, private val completed: (JSONObject) -> Unit) {
    private val thread = host.thread
    private val worker = host.agent
    val messageSeq get() = TurnStore.seq(host.task)
    val workspacePath get() = host.space.target().getString("path")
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

    val taskKey get()=job
    /** Same worker hold as SkillStep, with choices owned by the inline provider. */
    fun holdMessage():()->Boolean {
        check(current() && page==null && source is MessageSource)
        host.requests.holdForUser()
        host.skills.checkpoint("awaitUser")
        TaskActivity.mark(host,"handoff")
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

    fun repositorySkill(request: JSONObject) {
        if (page != null || !current() || workspacePath != WorkspacePath.HOST) {
            fail("denied")
            return
        }
        SkillReview(host).resolve(this, request)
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

    fun localBranch(request: JSONObject) {
        val action = request.optString("action")
        val write = action in setOf("create_branch", "switch_branch", "save_branch")
        val pageCall = page != null
        if (write) {
            if (!pageCall && !host.access.automatic()) {
                fail("denied")
                return
            }
            val blocked = LocalBranches.blocker(host, pageCall)
            if (blocked.isNotEmpty() ||
                (pageCall && host.live?.pending() == true)) {
                fail(if (blocked == "denied") "denied" else "busy")
                return
            }
        }
        val epoch = host.generation
        val draft = host.versions.draft
        val owner = host.thread
        val target = runCatching { host.space.target().getString("id") }.getOrDefault("")
        val branch = host.versions.get("branch", "")
        host.workspace.execute {
            val reply = try {
                LocalBranches.execute(host, request) {
                    host.generation == epoch && owner == host.thread &&
                        runCatching { host.space.target().getString("id") }.getOrDefault("") == target &&
                        (!write || (host.access.full() && (pageCall || host.access.automatic()) &&
                            draft === host.versions.draft && branch == host.versions.get("branch", "") &&
                            LocalBranches.blocker(host, pageCall).isEmpty()))
                }
            } catch (e: Exception) {
                SkillSpace.failure("unavailable")
                    .put("data", JSONObject().put("reason", e.javaClass.simpleName))
            }
            host.runOnUiThread {
                if (current()) {
                    val edited = reply.optBoolean("sourceEdited")
                    val switched = reply.optBoolean("switched")
                    if (!pageCall && edited && (!host.access.automatic() ||
                            Distribution.revision(host) !=
                            reply.optJSONObject("data")?.optString("revision"))) {
                        fail("stale")
                        return@runOnUiThread
                    }
                    if (host.generation == epoch) {
                        if (switched || edited) {
                            val selected = host.versions.get("branch", "")
                            val changed = selected.isNotEmpty() && host.versions.changes().length() > 0
                            host.task.put("localBranch", selected)
                            host.task.put("branchDraft", changed)
                            host.task.remove("gitReview")
                            host.task.remove("gitDraft")
                            if (changed) host.task.put("writtenRevision", Distribution.revision(host))
                            else host.task.remove("writtenRevision")
                        }
                        if (edited) host.verification.invalidate()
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
