package app.vivy.android

import androidx.compose.runtime.mutableStateMapOf
import org.json.JSONArray
import org.json.JSONObject

/** The installed revision owns the catalog. A draft can stage skills but cannot activate a host action. */
internal class SkillSpace(private val host: Main) {
    val sidebar = SidebarPins()
    val deviceInstall = DeviceInstallRoute()
    companion object {
        @JvmStatic fun catalog(host: Main): JSONArray = host.skills.library.catalog()

        fun failure(code: String) = JSONObject().put("ok", false).put("code", code).put("error", code)
    }

    // Keep the sidebar and the Core member on the same editor and navigation stack.
    fun showConnection(): Boolean {
        val screen = host.live ?: return false
        if (screen.trial || !screen.current()) return false
        screen.action("connection")
        return true
    }

    fun composeInChat() = host.pages.composeInChat()
    fun locateEvent(row:JSONObject)=TraceLinks.locate(host.versions.db,row.optString("latestFailedSession"),row.optString("latestFailedTurn"))
    fun loggedSkill(id:String) = library.installed().firstOrNull{SessionLog.id(it.id)==id}
    val exportBusy = androidx.compose.runtime.mutableStateOf(false)
    fun exportAllLogs(share:Boolean) = LogExport.all(host,share)
    val library = SkillLibrary(host)
    val workspace = SkillWorkspace(host)
    val text = TextService(host)
    private val modules = mutableMapOf<String, SkillModule>().apply {
        installModules { id, module ->
            require(id == module.id && put(id, module) == null)
        }
    }

    // Presentation metadata only. Never hand the task, connection or source map to a page.
    val installedBuild get() = host.versions.code
    val connectionConfigured get() = host.gateway.ready()
    val fullAccess get() = host.access.full()
    // No coordinates, delivery history or permission prompts on a capability check.
    suspend fun deviceAccess(): Pair<String,String> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val location = AndroidLocal.call(host,"android.location.status",JSONObject(),{true}) { false }
        val where = when (location?.optString("status")) {
            "available" -> location.optString("precision")
            "permission_required" -> "permission"
            else -> location?.optString("reason").orEmpty()
        }
        val notices = runCatching { TaskNotifications.status(host).getString("status") }.getOrDefault("unknown")
        where to notices
    }
    fun target(): JSONObject =
        runCatching {
            val target=host.space.target()
            val path=WorkspacePath.resolve(target.getString("path"))
            if(!path.host() && !target.optBoolean("unavailable")) {
                val name=target.getString("projectName")
                val matches=(host.space.localProjects()+host.space.rows(null,false))
                    .filter { it.item.startsWith("app/") && it.title==name }
                    .map { it.item.removePrefix("app/") }
                if(matches.size>1) {
                    val parts=path.project.split('.')
                    val suffix=parts.indices.asSequence().map { parts.takeLast(it+1).joinToString(".") }
                        .firstOrNull { end -> matches.count { it==end || it.endsWith(".$end") }==1 }
                    target.put("distinguish",suffix ?: path.project)
                }
            }
            target
        }.getOrElse { JSONObject().put("unavailable",true) }
    fun buildInfo() = Delivery.describe(host,host.builder.capabilities(),null)
        .put("standalone",LocalBuild.available(host))
    data class Palette(val ink:Int,val paper:Int,val bubble:Int,val accent:Int,val radius:Int,val body:Int)
    fun palette():Palette? = host.live?.spec?.run { Palette(ink,paper,bubble,accent,radius,body) }
    fun artwork(id:String, name:String):String? {
        if (name == "icon") return library.installed().firstOrNull { it.id == id }?.icon
        if (id !in modules || !name.matches(Regex("[a-zA-Z0-9_-]{1,48}"))) return null
        val root = library.installed().firstOrNull { it.id == id }?.root ?: return null
        return host.versions.live.optString(root + "$name.svg").ifEmpty { null }
    }
    suspend fun requestTitle(thread: String, seq: Int): String {
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            host.sessions.requestTitle(thread, seq)
        }
    }
    fun sessionInfo(): JSONObject {
        host.sessions.observe()
        val task=host.task
        val rows=task.optJSONArray("activity")
        val end=rows?.optJSONObject(rows.length()-1)
        val error=task.optJSONObject("providerError")
        val seq=TurnStore.seq(task)
        val last=host.conversation.optJSONObject(host.conversation.length()-1)
        return JSONObject().put("requestSeq", if (host.thread == task.optString("thread")) seq else 0)
            .put("empty",host.sessions.count()==0)
            .put("status",task.optString("status")).put("running",host.running)
            .put("reply",seq>0 && host.sessions.count()==seq+1 && last?.optString("role")=="assistant")
            .put("elapsedMs",end?.optJSONObject("totals")?.optLong("elapsedMs"))
            .put("failure",error?.let { ModelFailure.describeReceipt(it, host.resources.configuration.locales[0].language == "zh") })
            .put("http",error?.optInt("http")).put("code",error?.optString("code"))
    }

    fun preferenceSources() = modules.values.filterIsInstance<TaskPreferenceSource>()
    fun module(id: String): SkillModule? = modules[id]
    fun onResult(code: Int, result: Int) = modules.values.any { it.onResult(host,code,result) }
    private inline fun <reified T> service(): T? = library.installed().asSequence()
        .mapNotNull { module(it.id) as? T }.singleOrNull()

    fun browserIntent(url: String, brief: String) =
        service<BrowserService>()?.browserIntent(host,url,brief)
    fun browse(url: String, brief: String, done: (Boolean) -> Unit) =
        service<BrowserService>()?.browse(host,url,brief,done) == true

    fun checkpoint(phase: String) {
        val call = host.task.optJSONObject("skillCall") ?: return
        if (call.optBoolean("ended")) return
        call.put("phase",phase).put("seq",call.optInt("seq") + 1)
        host.versions.put("task",host.task.toString())
    }

    private val steps = mutableStateMapOf<String, SkillStep?>()
    fun step(thread: String): SkillStep? = steps[thread]
    fun cancel(thread:String) { modules.values.forEach { it.cancel(thread) } }
    fun abandon(thread: String) { steps.remove(thread) }

    // An inline provider owns its controls but shares the same worker hold.
    fun awaiting(thread:String) = steps.containsKey(thread)
    fun hold(step: SkillStep? = null) {
        host.requests.holdForUser()
        steps[host.thread] = step
        checkpoint("awaitUser")
        TaskActivity.mark(host,"handoff")
    }

    fun release() {
        checkpoint("resumed")
        host.requests.releaseUserStep()
        steps.remove(host.thread)
    }

    fun choose(step: SkillStep, choice: String) {
        if (steps[host.thread] === step && step.taskId == host.task.optString("taskId") &&
            host.requests.waitingForUser() && !step.opening && host.running) step.choose(choice)
    }

    fun publicRequest(search: Boolean, value: String, resume: java.util.function.Consumer<Boolean>) {
        if (host.access.automatic()) {
            resume.accept(true)
            return
        }
        val zh = host.resources.configuration.locales[0].language == "zh"
        val title = if (search) { if (zh) "搜索公开资料" else "Search the web" }
            else if (zh) "读取公开网页" else "Read public page"
        val hint = if (zh) "只读取公开内容，结果将提供给当前模型。" else
            "Public results will be shared with the current model."
        hold(SkillStep(host.task.getString("taskId"),title,"$value\n$hint",
            if (zh) "继续" else "Continue",emptyList(),false,false) {
            release()
            resume.accept(it == ":action")
        })
    }

    fun request(request: JSONObject): JSONObject {
        val namespace = request.optString("namespace")
        val action = request.optString("action")
        fun reply(result: JSONObject) = result.put("namespace", namespace).put("action", action)
        val active = library.forTurn().firstOrNull { it.id == namespace }
            ?: return reply(failure("unavailable"))
        if (action == "fingerprint") {
            val text = request.optString("value")
            if (text.isBlank() || text.length > 65536) return reply(failure("invalid"))
            return reply(JSONObject().put("id",EnvironmentStore.hash(text).take(32)))
        }
        if (action == "resource") {
            val name = request.optString("name")
            if (request.optString("scope") != "active" || name !in active.resources) return reply(failure("invalid"))
            val live = library.assets(active)
            val root = active.root
            val file = JSONObject(live.getString(root+"skill.json")).getJSONObject("resources").getString(name)
            return reply(JSONObject().put("ok",true).put("resource",JSONObject(live.getString(root+file))))
        }
        if (action == "assets") {
            if (request.optString("scope") != "active") return reply(failure("invalid"))
            val live = library.assets(active)
            val root = active.root
            val assets = JSONObject()
            for (path in live.keys()) {
                if (SkillAssembly.owns(root,path) && !path.startsWith(root + "native/"))
                    assets.put(path, live.getString(path))
            }
            val snapshot = host.space.snapshot()
            val source = JSONObject()
            val mount = WorkspacePath.resolve(target().getString("path"))
            for (path in snapshot.keys()) {
                val full = mount.root + path
                if (!mount.host() || !full.startsWith("application/skills/") || SkillAssembly.owns(root,full))
                    source.put(path, snapshot.get(path))
            }
            return reply(JSONObject().put("ok", true).put("scope", "active")
                .put("assets", assets).put("source", source))
        }
        val module = module(namespace)
        if (module == null || action !in active.actions) return reply(failure("unavailable"))
        if (action == "status") return reply(module.status(host))
        val call = JSONObject().put("callId",java.util.UUID.randomUUID().toString())
            .put("namespace",namespace).put("action",action).put("binding",active.binding)
            .put("taskId",host.task.getString("taskId")).put("thread",host.thread)
        val effectId = request.optString("effectId")
        val read = active.actionSpecs.getJSONObject(action).getString("effect") == "read"
        if (!read && !effectId.matches(Regex("[0-9a-f]{32}"))) return reply(failure("invalid"))
        val operation = "skill.$namespace.$action" + if (read) "" else ".$effectId"
        val chain = namespace=="skill_creator" && action=="run_routine"
        val restoring = chain && request.optBoolean("resumeChain")
        if (restoring) {
            val prior = host.task.optJSONObject("skillCall") ?: return reply(failure("unconfirmed"))
            if (!RoutineProgress.pending(host.task) || operation!=prior.optString("operation") ||
                prior.optLong("accessEpoch",-1)!=host.access.epoch() ||
                active.binding!=prior.optString("binding")) return reply(failure("unconfirmed"))
            call.put("chainId",prior.getString("chainId"))
        } else if (chain && request.has("then")) call.put("chainId",call.getString("callId"))
        if (call.has("chainId")) call.put("accessEpoch",host.access.epoch())
        host.task.put("inFlightOp",operation).put("skillCall",call.put("operation",operation))
        if (!read) call.put("effectEpoch",host.access.epoch())
        checkpoint("started")
        val guide = SkillGuide(host,source=module) { raw ->
            val activeCall = host.task.optJSONObject("skillCall")
            if (activeCall != null && !activeCall.optBoolean("ended") &&
                activeCall.optString("callId") == call.getString("callId") &&
                activeCall.optString("binding") == active.binding &&
                activeCall.optString("thread") == host.thread &&
                activeCall.optString("taskId") == host.task.optString("taskId")) {
                val spec = active.actionSpecs.getJSONObject(action)
                val state = SkillDelivery.phase(spec,raw)
                val result = when {
                    state=="uncertain" && raw.optBoolean("ok") -> failure("unconfirmed")
                    state=="cancelled" && raw.optBoolean("ok") -> failure("declined")
                    else -> raw
                }
                if (state == "completed" && !read && host.running &&
                    SkillDelivery.owner(host.task,activeCall,host.thread,call.getString("taskId"))) {
                    host.requests.stageSkill(activeCall,spec,result)
                }
                TaskActivity.skillResult(host, result)
                activeCall.put("phase",state).put("ended",true).put("seq",activeCall.getInt("seq")+1)
                host.versions.put("task",host.task.toString())
                host.busy = false
                host.agent.event("skill", reply(result).put("callId",call.getString("callId")))
            }
        }
        host.busy = true
        host.frame.post {
            if (!guide.current()) return@post
            try {
                if (library.forTurn().none { it.id == namespace && it.binding == active.binding })
                    guide.fail("stale")
                else if (call.has("chainId")) guide.chain(request,call,restoring)
                else module.execute(guide,request)
            } catch (_: Exception) {
                guide.fail("unavailable")
            }
        }
        return JSONObject().put("accepted", true).put("callId",call.getString("callId"))
    }
}
