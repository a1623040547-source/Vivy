package app.vivy.android

import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.*
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.AnnotatedString
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One renderer, with a bound store for the lifetime of each screen.
 * A manual visit cannot read the user's transcript, the draft or a verifier fixture.
 */
private sealed interface ScreenBinding {
    val draft: String get() = ""
    val messages: JSONArray
    val data: JSONObject
    fun owns(screen: ChatScreen): Boolean
    fun store(next: JSONObject)
    fun replace(next: JSONArray)
    fun append(role: String, text: String) {}

    class Live(private val host: Main) : ScreenBinding {
        override val draft get() = host.sessions.takeComposer()
        override val messages get() = host.conversation
        override val data get() = host.versions.data
        override fun owns(screen: ChatScreen) = host.live === screen
        override fun store(next: JSONObject) = host.versions.store(next, false)
        override fun replace(next: JSONArray) { host.conversation = next }
        override fun append(role: String, text: String) = host.sessions.append(role, text)
    }

    class Probe(private val host: Main) : ScreenBinding {
        private val checks = requireNotNull(host.checks)
        override val messages get() = checks.thread
        override val data get() = host.versions.trial
        override fun owns(screen: ChatScreen) = host.preview === screen && host.checks === checks
        override fun store(next: JSONObject) = host.versions.store(next, true)
        override fun replace(next: JSONArray) { checks.thread = next }
    }

    class Visit(val window: PreviewVisit) : ScreenBinding {
        override var messages = JSONArray()
            private set
        override var data = JSONObject()
            private set
        override fun owns(screen: ChatScreen) = window.active
        override fun store(next: JSONObject) {
            require(next.toString().length <= 128000)
            data = next
        }
        override fun replace(next: JSONArray) { messages = next }
    }
}

internal class ChatScreen private constructor(
    val host: Main, source: JSONObject, private val binding: ScreenBinding
) {
    constructor(host: Main, source: JSONObject, trial: Boolean) : this(
        host, source, if (trial) ScreenBinding.Probe(host) else ScreenBinding.Live(host))
    constructor(host: Main, source: JSONObject, visit: PreviewVisit) :
        this(host, source, ScreenBinding.Visit(visit))

    @JvmField val trial = binding !is ScreenBinding.Live
    private val visit = (binding as? ScreenBinding.Visit)?.window
    val interactivePreview get() = visit != null
    @JvmField val view = ComposeView(host)
    @JvmField var checked = false
    @JvmField var fault = ""
    @JvmField var expected = JSONArray()
    val spec = ScreenSpec(source)
    private val behavior = Behavior(this,source)
    val rendered = mutableSetOf<String>()
    var bindings by mutableStateOf(JSONObject())
    var draft by mutableStateOf(binding.draft)
    val composerFocus = androidx.compose.ui.focus.FocusRequester()
    var revisingPlan by mutableStateOf(false)
    // Read the committed handoff once at mount. Only Tasks.ready may claim the request.
    private val link = if (trial) null else runCatching { JSONObject(host.versions.get("workspace.link","{}")) }.getOrNull()
    val origin = link?.optString("from").orEmpty()
    var arriving by mutableStateOf(link?.optString("request").orEmpty())
    val arrivingName = link?.optJSONObject("progress")?.takeIf { arriving.isNotEmpty() }?.let { progress ->
        val created=progress.optJSONArray("created") ?: return@let null
        (0 until created.length()).mapNotNull { created.optJSONObject(it) }
            .firstOrNull { it.optString("path")==progress.optString("path") }?.optString("name")
    }.orEmpty()
    var working by mutableStateOf(false)
    var activityLog by mutableStateOf(JSONArray())
    private val turnActivities = mutableStateMapOf<Int, MutableState<JSONObject>>()

    internal data class PublicItem(val key:String,val body:String)
    internal class History(val start:Int, val rows:List<JSONObject>) {
        val end get() = start + rows.size - 1
    }
    val media=mutableStateMapOf<Int,List<Attachments.Ref>>()
    var history by mutableStateOf<History?>(null)
        private set
    var paging by mutableStateOf(false)
        private set
    var pagePivot by mutableStateOf(0)
        private set
    var failedPivot by mutableStateOf<Int?>(null)
        private set
    var restoreFailed by mutableStateOf(false)
        private set
    var switchingChat by mutableStateOf(false)
    var historyReady by mutableStateOf(true)
    val publicRows=mutableStateMapOf<Int,List<PublicItem>>()
    var streamingSeq by mutableIntStateOf(0)
    var streamingText by mutableStateOf("")
    fun streaming(seq:Int,text:String) {
        if (text.isNotEmpty() && (!current() || !working || seq<=0)) return
        streamingText=text
        streamingSeq=if(text.isEmpty()) 0 else seq
    }
    fun publicItem(seq:Int,key:String,text:String) {
        val prior=publicRows[seq].orEmpty()
        val item=PublicItem(key,text)
        publicRows[seq]=if(prior.none { it.key==key }) prior+item else prior.map { if(it.key==key)item else it }
    }
    private fun groupPublic(rows: List<Array<String>>) =
        rows.groupBy({ it[0].toInt() }, { PublicItem(it[1], it[2]) })

    // Query absolute sequence ranges. An arriving assistant reply cannot shift this cursor.
    // UI projections read committed rows; do not queue them behind workspace
    // snapshots, Git operations or compiler preparation. Cancel on unmount.
    private val reads=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private var pageRead:Job?=null
    private var requestId=0
    fun goToLatest() {
        if (trial || !current()) return
        host.sessions.rememberReading(host.thread, null, 0)
        latest()
        readingVisit++
    }

    private fun latest() {
        widgetFocus=null
        requestId++
        pageRead?.cancel()
        history=null
        paging=false
        failedPivot=null
        restoreFailed=false
        historyReady=true
        trimHistory(Int.MAX_VALUE,0)
    }

    private fun trimHistory(from:Int,to:Int) {
        val liveStart=host.sessions.count()-messages.length()+1
        media.keys.filter { it<liveStart && it !in from..to }.forEach { media.remove(it) }
        publicRows.keys.filter { it<liveStart && it !in from..to }.forEach { publicRows.remove(it) }
        turnActivities.keys.filter { it<liveStart && it !in from..to }.forEach { turnActivities.remove(it) }
    }

    fun loadPage(pivot:Int, initial:Boolean=false) {
        if (trial || !current() || paging) return
        val thread=host.thread
        val db=host.versions.db
        val base=host.versions.id
        val last=host.sessions.count()
        val first=(pivot-48).coerceIn(1,(last-95).coerceAtLeast(1))
        val end=minOf(last,first+95)
        val id=++requestId
        if (initial) historyReady=false
        pagePivot=pivot
        paging=true
        failedPivot=null
        restoreFailed=false
        pageRead=reads.launch {
            val page=runCatching {
                val rows=TurnStore.transcript(db,thread,first,end)
                ensureActive()
                check(rows.size==end-first+1)
                Triple(History(first,rows) to host.attachments.refs(thread,first,end),groupPublic(TurnStore.publicPage(db,thread,first,end)),
                    TurnStore.activityPage(db,thread,base,first,end).also { rowsByTurn ->
                        rowsByTurn.forEach { (seq,row) -> InstallReceipts.present(db,thread,seq,row) }
                    })
            }
            withContext(Dispatchers.Main.immediate) {
                if (!current() || thread!=host.thread || id!=requestId) return@withContext
                page.onSuccess { (slice,loaded,activities) ->
                    trimHistory(first,end)
                    history=slice.first
                    media.putAll(slice.second)
                    loaded.forEach { (seq,items) ->
                        publicRows[seq]=(publicRows[seq].orEmpty()+items).distinctBy { it.key }
                    }
                    if (base==host.versions.id) activities.forEach { (seq,row) -> if (activity(seq)==null) bindActivity(seq,row) }
                }
                failedPivot=if(page.isFailure) pivot else null
                restoreFailed=initial && page.isFailure
                paging=false
                historyReady=true
            }
        }
    }

    private fun loadPublic(first:Int,last:Int,initial:Boolean=false,restoreRuns:Boolean=false) {
        if(trial || last<first)return
        if (initial) historyReady=false
        val thread=host.thread
        val db=host.versions.db
        val base=host.versions.id
        reads.launch {
            val page = runCatching {
                check(db.isOpen)
                // A recovery remount has already consumed the startup snapshot.
                val runs=if (restoreRuns) TurnStore.activityPage(db,thread,base,first,last) else emptyMap()
                runs.forEach { (seq,row) -> InstallReceipts.present(db,thread,seq,row) }
                Triple(groupPublic(TurnStore.publicPage(db,thread,first,last)),host.attachments.refs(thread,first,last),runs)
            }

            withContext(Dispatchers.Main.immediate) {
                if (!current() || thread!=host.thread) return@withContext
                page.onSuccess { (rows,refs,runs) ->
                    if (base==host.versions.id) runs.forEach { (seq,row) ->
                        if (activity(seq)==null) bindActivity(seq,row)
                    }
                    media.putAll(refs)
                    rows.forEach { (seq,items) ->
                        publicRows[seq]=(publicRows[seq].orEmpty()+items).distinctBy { it.key }
                    }
                }.onFailure { host.message(if(zh) "无法读取消息详情" else "Could not load message details") }
                if (initial) historyReady=true
            }
        }
    }

    fun activity(seq:Int):JSONObject? = turnActivities[seq]?.value
    private fun bindActivity(seq:Int, value:JSONObject) {
        val slot=turnActivities[seq]
        if (slot == null) turnActivities[seq]=mutableStateOf(value) else slot.value=value
    }

    fun loadActivities(firstSeq:Int, lastSeq:Int) {
        if (trial || !current() || firstSeq > lastSeq) return
        loadPublic(firstSeq,lastSeq)
        val rows = TurnStore.page(host, firstSeq, lastSeq)
        rows.forEach { (seq,row) -> bindActivity(seq,row) }
    }

    fun refreshInstallations() {
        if (trial || !current()) return
        val updates = turnActivities.mapNotNull { (seq, slot) ->
            val turn=slot.value
            val status = turn.optString("status")
            if (!turn.has("installation") && status !in setOf("Awaiting install", "Installing", "Checking update", "Awaiting evidence"))
                return@mapNotNull null
            val next = JSONObject(turn.toString())
            InstallReceipts.present(host, seq, next)
            if (next.has("installation")) seq to next else null
        }
        updates.forEach { (seq,row) -> bindActivity(seq,row) }
    }

    fun resumeTurn(taskId:String, retryEffort:String? = null) {
        if (current() && !trial && !working) host.tasks.resumeTurn(taskId, retryEffort)
    }

    private var activityQueued = false
    fun publishActivity() {
        if (trial || !current() || activityQueued) return
        activityQueued = true
        val task = host.task
        host.frame.postOnAnimation {
            activityQueued = false
            if (!current() || !host.running || host.task !== task) return@postOnAnimation
            val seq = TurnStore.seq(task)
            if (!task.has("status") || !task.has("taskId")) return@postOnAnimation
            val snapshot = TurnStore.presentation(task)
            if (seq > 0 && host.thread == task.optString("thread") &&
                !task.optBoolean("reviewOnly") && !task.has("reviewOf") &&
                !task.optString("requirement").startsWith("/local ")) bindActivity(seq,snapshot)
            else activityLog = snapshot.getJSONArray("activity")
        }
    }
    var progress by mutableStateOf("")
    var messages by mutableStateOf(binding.messages)
    private var loaded = false
    private var disposed = false
    fun current() = !disposed && binding.owns(this)
    fun pending() = behavior.pending
    fun data(): JSONObject = binding.data
    fun store(data: JSONObject) {
        if (current()) binding.store(data)
    }
    fun replace(next: JSONArray) {
        if (!current()) return
        binding.replace(next)
        messages = next
    }
    private fun append(role: String, text: String) {
        if (!current()) return
        // Commands owns completion by active task. Separate turns may produce
        // identical answers, including adjacent results after resuming an older turn.
        // Queued and scheduled work also appends a user row. Only direct input
        // expresses an intent to leave the current reading position.
        val direct = !trial && role=="user" && !host.tasks.queue.sending()
        val selected=if (!trial && role=="user") host.tasks.queue.refs() ?: host.attachments.sending() else emptyList()
        binding.append(role, text.take(16000))
        if (!trial && role=="user") {
            val seq=host.sessions.count()
            if (selected.isNotEmpty()) media[seq]=selected
        }
        val rows = JSONArray(List(messages.length()) { messages.get(it) }).put(JSONObject().put("role",role).put("text",text.take(16000)))
        var length=rows.toString().length
        while(rows.length()>1 && (rows.length()>60 || length>90000)) {
            length-=rows.remove(0).toString().length+1
        }
        if (!direct && !trial && rows.length() <= messages.length()) {
            // The bounded live tail may evict the row being read on this append.
            // Keep one bounded page until the reader moves or asks for latest.
            val last = host.sessions.count() - 1
            val first = last - messages.length() + 1
            val saved = host.sessions.reading(host.thread)?.key()?.substringBefore('/')?.toIntOrNull()
            val page = history
            if (saved != null && saved in first..(last-rows.length()+1) &&
                (page == null || saved > page.end)) {
                history = History(first,List(messages.length()) { messages.getJSONObject(it) })
            }
        }
        replace(rows)
        // trimHistory must see the same tail length as the newly committed count.
        if (direct) goToLatest()
        if (role != "notice") behavior.submit("message",role,text.take(16000))
    }
    fun created() = behavior.submit("new")
    // Animation callbacks can run before Compose has placed any controls.
    // The first placement wakes this check without polling or extending its deadline.
    private var awaitingPlacement = false
    private var deadlineElapsed = false
    fun placed(id:String) {
        rendered.add(id)
        if (!awaitingPlacement || checked || !current()) return
        awaitingPlacement = false
        view.postOnAnimation { checkLayout(12) }
    }
    private var remounted = false
    private var installLayoutPending = false
    // A stopped Activity cannot lay out the installation probe. Resume the same
    // probe on its next render target. UpgradeJournal still owns the deadline.
    private fun deferInstallLayout(): Boolean {
        if (visit != null || !trial || !loaded || !host.stoppedInstallProbe(this)) return false
        if (!installLayoutPending) host.layoutEvent(this,"waiting",rendered.size)
        awaitingPlacement = false
        installLayoutPending = true
        view.removeCallbacks(startupTimeout)
        return true
    }
    fun resumeInstallLayout() {
        if (!installLayoutPending || !current() || checked) return
        installLayoutPending = false
        view.postDelayed(startupTimeout, 10000)
        view.postOnAnimation { checkLayout(12) }
    }
    private val startupTimeout: Runnable = Runnable {
        if(current() && !checked && !deferInstallLayout() && !retryStoppedLayout()) {
            // Placement may have completed just before this callback, with the
            // next animation frame still queued. Decide from the current controls.
            if (trial && loaded && rendered.isNotEmpty()) {
                deadlineElapsed = true
                checkLayout(0)
            } else if (trial || awaitingPlacement) {
                host.layoutEvent(this,"error",rendered.size)
                failed("Startup timed out")
            }
            else {
                deadlineElapsed = true
                host.startupEvent("screen","waiting")
            }
        }
    }
    private fun retryStoppedLayout(): Boolean {
        if (!loaded || trial || visit != null || remounted || !host.mountStoppedCheck(this)) return false
        remounted = true
        deadlineElapsed = false
        awaitingPlacement = false
        host.layoutEvent(this,"start",rendered.size)
        view.removeCallbacks(startupTimeout)
        view.postDelayed(startupTimeout, 10000)
        view.postOnAnimation { checkLayout(12) }
        return true
    }
    // An explicit widget tap has its own initial row, even for an already mounted chat.
    private var widgetFocus:WidgetRoute.Target?=null
    var readingVisit by mutableIntStateOf(0)
        private set

    fun initialReading(owner:String):Sessions.Reading? {
        if(trial)return null
        val target=widgetFocus ?: return host.sessions.reading(owner)
        widgetFocus=null
        if(target.thread()==owner && activity(target.seq())?.optString("taskId")==target.job() &&
            TaskWidget.valid(host,target)) return Sessions.Reading(target.anchor(),0)
        view.post { if(current())host.message(host.getString(R.string.vi_task_gone)) }
        return host.sessions.reading(owner)
    }

    fun focusWidget(target: WidgetRoute.Target) {
        if (trial || !current() || target.thread()!=host.thread || !TaskWidget.valid(host,target)) return
        latest()
        widgetFocus=target
        readingVisit++
        loadPage(target.seq(),initial=true)
    }

    fun start() {
        if (!trial) {
            val n = host.sessions.count()
            val first=n-messages.length()+1
            val saved=host.sessions.reading(host.thread)?.key()?.substringBefore('/')?.toIntOrNull()
            val initialRuns=host.sessions.takeTurns()
            initialRuns?.forEach { (seq,row) -> bindActivity(seq,row) }
            val target=host.sessions.openingWidget
            // The saved page can be far from the live tail. Returning to latest
            // cancels the page read, so the tail must have its own bounded read.
            val earlier=saved!=null && saved in 1 until first
            loadPublic(first,n,initial=target==null && !earlier,restoreRuns=initialRuns==null)
            if (target!=null) focusWidget(target)
            else if (earlier) loadPage(requireNotNull(saved),initial=true)
        }
        if (visit != null) {
            visit.mount(this)
        } else {
            mountScreen()
        }
        view.postDelayed(startupTimeout, 10000)
        behavior.submit("start")
    }

    // A detached worker still needs its first real layout for the startup check.
    // Its messages remain observable by the foreground recovery page.
    fun retireWorkerSurface() {
        if (host.recoveryThread != null && checked && !trial && visit == null) {
            view.setContent {}
        }
    }

    private fun mountScreen() {
        if (trial) {
            view.alpha = 0f
            view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        host.frame.addView(view, 0, ViewGroup.LayoutParams(-1, -1))
        view.setContent { ConversationUI(this) }
    }

    fun dispose() {
        draftCheckpoint?.let { view.removeCallbacks(it) }
        draftCheckpoint=null
        disposed = true
        reads.cancel()
        view.removeCallbacks(startupTimeout)
        behavior.dispose()
        view.disposeComposition()
    }

    fun ready() {
        if (!current() || loaded) return
        loaded = true
        view.postOnAnimation { checkLayout(12) }
    }
    private fun checkLayout(remaining: Int) {
        if (!current() || checked) return
        // A panel can cover a healthy shell. Explicit assertions, unlike the
        // startup mounting check, must pass in the foreground viewport.
        val core = listOf("requirement","run","workspace","new")
        val missing = core.firstOrNull { it !in rendered }
            ?: List(expected.length()) { expected.getString(it).removePrefix("#") }
                .firstOrNull { !visibleNow(it) }
        if (missing!=null) {
            if (deferInstallLayout()) return
            if (remaining>0) view.postOnAnimation { checkLayout(remaining-1) }
            else if (!retryStoppedLayout()) {
                if (rendered.isEmpty() && visit == null && !deadlineElapsed) {
                    awaitingPlacement = true
                    host.layoutEvent(this,"waiting",0)
                    return
                }
                host.layoutEvent(this,"error",rendered.size)
                failed("Missing Compose control $missing")
            }
            return
        }
        checked=true
        view.removeCallbacks(startupTimeout)
        host.layoutEvent(this,"ok",rendered.size)
        if (visit != null) visit.ready(this) else host.health(trial,true,"")
    }
    fun failed(reason:String) {
        if (!current()) return
        view.removeCallbacks(startupTimeout)
        if (visit != null) {
            checked=true
            fault=reason
            visit.failed()
        } else if (!checked || trial) {
            fault=reason
            checked=true
            host.health(trial,true,reason)
        } else host.message("The custom action failed. Your last saved state is intact.")
    }

    private val zh = host.resources.configuration.locales[0].language == "zh"

    fun previewRestriction() {
        if (current() && interactivePreview)
            host.message(if (zh) "请在正式界面中使用此操作。" else "Use this action in the live app.")
    }

    fun event(name:String,payload:Any?) {
        if(name in setOf("begin","manual","resumed","cancel","failed","status","answer","discarded")) streaming(0,"")
        val text=payload.toString()
        when(name) {
            "begin" -> {
                revisingPlan=false
                activityLog=JSONArray()
                if (trial || !host.tasks.queue.sending()) draft=""
                progress=if (zh) "思考中…" else "Thinking…"
                working=true
                append("user",text)
                if (host.task.has("originTaskId")) {
                    loadActivities(host.sessions.count()-messages.length()+1,host.sessions.count())
                }
            }
            "manual" -> { draft=""; working=true; progress=if (zh) "正在检查改动…" else "Checking the change…" }
            "requesting" -> { working=true; progress=if (zh) "等待模型回复…" else "Waiting for model…" }
            "resumed" -> { working=true; progress=if (zh) "正在继续…" else "Resuming…" }
            "answer" -> { working=false; append("assistant", text) }
            "failed", "status" -> { working=false; if (text.isNotBlank()) append("notice",text) }
            "progress" -> progress=text
            "building" -> {
                if (!trial && current()) BuildTip.hide(host)
                progress=if (zh) "正在构建更新…" else "Building the update…"
            }
            "cancel","discarded" -> working=false
            else -> if(name.startsWith("native.")) behavior.submit("native",name.substring(7),text.take(4000))
        }
    }
    private fun rowKey(tag: String) = tag.substringAfter('[',"").removeSuffix("]")
    private fun rowFor(tag: String): JSONObject? {
        val source = spec.repeatParent[tag.substringBefore('[')] ?: return null
        val rows = bindings.optJSONArray(source) ?: return null
        val key = rowKey(tag)
        for (i in 0 until rows.length()) {
            val row = rows.getJSONObject(i)
            if (row.getString("key") == key) return row
        }
        return null
    }

    private val variable = Regex("""\{(item|state)\.([a-zA-Z0-9_]+)\}""")
    fun template(text: String, row: JSONObject?): String = buildString {
        var cursor = 0
        for (match in variable.findAll(text)) {
            append(text,cursor,minOf(match.range.first,cursor + 4000 - length))
            if (length >= 4000) return@buildString
            val obj = if (match.groupValues[1] == "item") row else bindings
            append(obj?.optString(match.groupValues[2])?.take(4000-length).orEmpty())
            if (length >= 4000) return@buildString
            cursor = match.range.last + 1
        }
        append(text,cursor,minOf(text.length,cursor + 4000 - length))
    }

    fun label(id:String):String = when(id) {
        "title" -> spec.title
        "welcome" -> spec.welcome
        "requirement" -> draft
        "messages" -> messages.toString()
        "new" -> "New chat"
        "connection" -> "Connection"
        "workspace" -> "Switch workspace"
        "run" -> if(working) "Stop" else "Send"
        else -> if (bindings.has(id)) bindings.optString(id)
            else template(spec.custom[id.substringBefore('[')]?.label ?: id,rowFor(id))
    }

    // Package replacement can terminate the process without an Activity stop.
    // Use the existing thread-bound writer. Avoid saving a stale pre-send value.
    private var draftCheckpoint: Runnable? = null
    fun input(id:String,text:String) {
        require(text.length<=4000)
        if (id=="requirement") {
            draft=text
            if (trial || !current() || host.recoveryThread!=null) return
            draftCheckpoint?.let { view.removeCallbacks(it) }
            val owner=host.thread
            val checkpoint=Runnable {
                draftCheckpoint=null
                if (current() && owner==host.thread && draft==text) host.sessions.queueInput()
            }
            draftCheckpoint=checkpoint
            view.postDelayed(checkpoint,300L)
        } else {
            val node = id.substringBefore('[')
            require(spec.custom[node]?.definition?.interaction == ComponentLibrary.Interaction.Input)
            bindings=JSONObject(bindings.toString()).put(id,text)
            behavior.submit("input",node,text,rowKey(id))
        }
    }
    fun close() {
        bindings=JSONObject(bindings.toString()).put("panel","")
        behavior.submit("close")
    }
    fun action(id:String,value:String="") {
        if (!current()) return
        if (trial && working && id!="run") error("Action disabled during task")
        when(id) {
            "close" -> close()
            "new" -> {
                if (!trial) {
                    host.sessions.fresh()
                    return
                }
                replace(JSONArray())
                draft=""
                created()
            }
            "run" -> {
                if (visit != null) {
                    if (draft.isNotBlank()) {
                        append("user",draft.trim())
                        draft=""
                    }
                    return
                }
                check(!trial)
                if (working) {
                    host.tasks.cancel()
                }
                else if(draft.isNotBlank()) host.tasks.begin(draft.trim())
                else if(host.attachments.hasPending()) host.tasks.begin(host.attachments.defaultPrompt())
            }
            "connection" -> { check(!trial); host.connections.show(null) }
            else -> {
                val item=requireNotNull(spec.custom[id.substringBefore('[')])
                val key = rowKey(id)
                if (key.isNotEmpty()) require(rowFor(id) != null) { "Stale row" }
                when(item.definition.interaction) {
                    ComponentLibrary.Interaction.Native -> {
                        if ((working || host.busy) && item.value !in setOf("describe", "model.info")
                            && !Operations.isAttachment(item.value)) return
                        val row = rowFor(id)
                        val args = JSONObject(item.args.toString())
                        for (name in args.keys().asSequence().toList()) {
                            val arg = args.get(name)
                            if (arg is String) args.put(name,template(arg,row))
                        }
                        val result = host.features.invoke(item.value,args,trial,item.id)
                        if (result != null) behavior.submit("native",item.value,result.toString().take(4000),key)
                    }
                    ComponentLibrary.Interaction.Click,ComponentLibrary.Interaction.List -> {
                        if (item.definition.interaction == ComponentLibrary.Interaction.List) {
                            val rows=bindings.getJSONArray(item.id)
                            require((0 until rows.length()).any { rows.getJSONObject(it).getString("key")==value })
                        }
                        behavior.submit("click",item.id,value,key)
                    }
                    else -> error("No interaction")
                }
            }
        }
    }
    // A change to an always-present entry point needs to survive both empty
    // and ongoing conversations. Conditional content is exercised by its steps.
    fun entryIds(): Array<String> = entryIds("all")
    fun entryIds(placement: String): Array<String> {
        val results = mutableListOf<String>()
        fun collect(id: String) {
            val item = spec.custom[id] ?: return
            if (item.kind in setOf("repeat","list")) return
            // A currently rendered conditional entry is still a real entry.
            if (item.visibleWhen.isNotEmpty() && !bindings.optBoolean(item.visibleWhen)) return
            if (item.definition.interaction != ComponentLibrary.Interaction.None) results.add(id)
            item.children.forEach(::collect)
        }
        for ((place, ids) in spec.roots) if (placement == "all" || placement == place) {
            ids.forEach(::collect)
        }
        return results.toTypedArray()
    }

    // Walk this ComposeView's current tree only. Never retain a node beyond
    // the query: lazy lists recycle them, the IME and panels change the viewport.
    private class Control(val id: String, val rect: Rect, val node: SemanticsNode) {
        val enabled get() = !node.config.contains(SemanticsProperties.Disabled)
        val click get() = node.config.getOrNull(SemanticsActions.OnClick)?.action
        val input get() = node.config.getOrNull(SemanticsActions.SetText)?.action
        val actionable get() = enabled && (click != null || input != null)
        val lines = mutableListOf<String>()
        val captions = mutableListOf<String>()
        var edit: String? = null
        val text get() = edit ?: lines.joinToString("\n")
    }

    private fun controls(): Map<String, Control> {
        if (!current() || !view.isAttachedToWindow || !view.isShown) return emptyMap()
        val root = (view.getChildAt(0) as? RootForTest)?.semanticsOwner?.unmergedRootSemanticsNode
            ?: return emptyMap()
        val location = IntArray(2)
        view.getLocationOnScreen(location)
        val window = android.graphics.Rect()
        view.getWindowVisibleDisplayFrame(window)
        window.offset(-location[0],-location[1])
        val viewport = Rect(0f,0f,view.width.toFloat(),view.height.toFloat())
            .intersect(Rect(window.left.toFloat(),window.top.toFloat(),window.right.toFloat(),window.bottom.toFloat()))
        val nodes = linkedMapOf<String,Control>()
        val panel = bindings.optString("panel")
        fun visit(node: SemanticsNode, foreground: Boolean, owner: Control?) {
            val cfg = node.config
            val id = cfg.getOrNull(SemanticsProperties.TestTag)
            val active = foreground || id == panel
            if (!active) {
                node.children.forEach { visit(it,false,null) }
                return
            }
            val rect = node.boundsInRoot.intersect(viewport)
            if (rect.isEmpty) return
            // Scroll containers can leave a sliver of an otherwise hidden item.
            // Require its centre and at least half of both axes to be reachable.
            val centre = node.positionInRoot + androidx.compose.ui.geometry.Offset(
                node.size.width / 2f, node.size.height / 2f)
            val visible = rect.contains(centre) && rect.width * 2 >= node.size.width &&
                rect.height * 2 >= node.size.height
            val target = if (id == null) owner else if (visible) {
                Control(id,rect,node).also { nodes[id] = it }
            } else null
            if (target != null) {
                cfg.getOrNull(SemanticsProperties.EditableText)?.let { target.edit = it.text }
                cfg.getOrNull(SemanticsProperties.Text)?.forEach {
                    target.lines.add(it.text)
                    if (visible) target.captions.add(it.text)
                }
                cfg.getOrNull(SemanticsProperties.ContentDescription)?.let { target.lines.addAll(it) }
            }
            node.children.forEach { visit(it,true,target) }
        }
        visit(root,panel.isEmpty(),null)
        return nodes
    }

    fun visibleNow(id: String) = controls().containsKey(id.removePrefix("#"))
    fun placed(selector: String, placement: String): Boolean =
        placed(controls(), selector.removePrefix("#"), placement)

    // Validate the current frame independently of the button's enabled state.
    // A disabled control may still be on screen while a task is finishing.
    private fun placed(nodes: Map<String,Control>, tag: String, placement: String): Boolean {
        val owner = tag.substringBefore('[').substringBefore('/')
        if (placement !in spec.roots || spec.placements[owner] != placement) return false
        val rect = nodes[tag]?.rect ?: return false
        fun inside(region: String): Boolean {
            val area = nodes[region]?.rect ?: return false
            return rect.left >= area.left - 1f && rect.top >= area.top - 1f &&
                rect.right <= area.right + 1f && rect.bottom <= area.bottom + 1f
        }
        if (placement == "home") return messages.length() == 0 && inside("home")
        if (!inside("@$placement")) return false
        if (placement == "top" || placement == "bottom") {
            val content = nodes[if (messages.length() == 0) "home" else "messages"]?.rect
            val composer = nodes["@composer"]?.rect ?: return false
            if (rect.bottom > composer.top + 1f) return false
            // Home may be intentionally empty and have no visible bounds.
            return content == null || if (placement == "top") rect.bottom <= content.top + 1f
                else rect.top >= content.bottom - 1f
        }
        if (!inside("@composer")) return false
        val field = nodes["requirement"]?.rect ?: return false
        if (placement == "composerAbove") return rect.bottom <= field.top + 1f
        if (rect.top >= field.bottom || rect.bottom <= field.top) return false
        val send = nodes["run"]?.rect ?: return false
        val ltr = field.center.x < send.center.x
        return when (placement) {
            "composerStart" -> if (ltr) rect.right <= field.left + 1f else rect.left >= field.right - 1f
            "composerEnd" -> if (ltr) rect.left >= field.right - 1f && rect.right <= send.left + 1f
                else rect.right <= field.left + 1f && rect.left >= send.right - 1f
            else -> false
        }
    }

    fun actionable(id: String): Boolean {
        val tag = id.removePrefix("#")
        val nodes = controls()
        if (spec.custom[tag.substringBefore('[')]?.kind == "list")
            return nodes.values.any { it.id.startsWith("$tag/") && it.actionable }
        return nodes[tag]?.actionable == true
    }
    fun observedText(id: String): String {
        val tag = id.removePrefix("#")
        val nodes = controls()
        if (spec.custom[tag.substringBefore('[')]?.kind == "list") {
            val visible = nodes.values.filter { it.id.startsWith("$tag/") }
            if (visible.isNotEmpty()) return visible.joinToString("\n") { it.text }
        }
        return nodes[tag]?.text.orEmpty()
    }

    fun matchesText(id:String, step:JSONObject):Boolean {
        val key = id.removePrefix("#")
        val field = controls()[key] ?: return false
        val value = if (field.edit == null) observedText(key) else field.text
        val text = if (field.edit == "") field.captions.joinToString("\n") else value
        return (step.has("text") || step.has("value")) &&
            (!step.has("text") || text.contains(step.getString("text"))) &&
            (!step.has("value") || value == step.getString("value"))
    }

    fun outline(): JSONArray = outline("")
    fun outline(filter: String): JSONArray {
        val out = JSONArray()
        val nodes = controls()
        for ((id, control) in nodes) {
            if ((id.startsWith("@") && id !in setOf("@attach","@sidebar")) || '/' in id || (filter.isNotEmpty() && filter.removePrefix("#") != id)) continue
            val node = spec.custom[id.substringBefore('[')]
            val rect = control.rect
            val action = when {
                node?.kind == "list" -> nodes.values.any { it.id.startsWith("$id/") && it.actionable }
                else -> control.actionable
            }
            val item = JSONObject().put("id", id).put("visible",true)
                .put("viewport",if (messages.length()==0) "empty" else "active")
                .put("enabled",control.enabled).put("actionable",action)
                .put("bounds", JSONArray(listOf(rect.left.toInt(), rect.top.toInt(), rect.right.toInt(), rect.bottom.toInt())))
            if (node != null) {
                item.put("kind",node.kind).put("interaction",node.definition.interaction.name)
                val place = spec.placements.getValue(node.id)
                item.put("placement", if (place == "panel" || placed(nodes,id,place)) place else "unverified")
            }
            control.node.config.getOrNull(SemanticsProperties.Role)?.let { item.put("role",it.toString()) }
            // The agent may inspect static captions. Never forward dynamic
            // values, messages, draft input, list content or provider replies.
            val caption = when {
                id == "requirement" && control.edit == "" -> control.captions.joinToString(" ")
                id in setOf("workspace","new","run","close","@attach","@sidebar") -> control.text
                node != null && node.kind != "list" && node.kind != "field" && '[' !in id &&
                    !bindings.has(id) && '{' !in node.label && control.text == node.label -> node.label
                else -> ""
            }
            if (caption.isNotBlank()) item.put("label",caption.take(120))
            out.put(item)
        }
        return out
    }

    fun test(step: JSONObject): Boolean {
        check(trial)
        val id = step.getString("selector").removePrefix("#")
        val nodes = controls()
        if (step.getString("op") == "absent") return id !in nodes
        val control = nodes[id] ?: return false
        return when(step.getString("op")) {
            "click" -> {
                val item = spec.custom[id.substringBefore('[')]
                val value = step.optString("value")
                val target = if (item?.kind == "list") {
                    val rows = bindings.optJSONArray(item.id) ?: return false
                    val index = (0 until rows.length()).firstOrNull {
                        rows.getJSONObject(it).getString("key") == value
                    } ?: return false
                    nodes["$id/$index"] ?: return false
                } else {
                    if (value.isNotEmpty()) return false
                    control
                }
                target.enabled && target.click?.invoke() == true
            }
            "input" -> {
                val text = step.getString("value")
                text.length <= 4000 && control.enabled && control.input?.invoke(AnnotatedString(text)) == true
            }
            "expect" -> matchesText(id,step)
            "visible" -> true
            "placed" -> placed(nodes,id,step.optString("placement"))
            "actionable" -> actionable(id)
            else -> false
        }
    }
}
