package app.vivy.android

import org.json.JSONObject
import kotlinx.coroutines.asExecutor

/** User-authorized Android facilities. Catalog discovery does not query device data. */
internal object AndroidEnvironment {
    val waitExecutor = kotlinx.coroutines.Dispatchers.IO.asExecutor()
    private val entries=mapOf(
        "ssh.authorize" to "Foreground SSH for an authorized remote task. Inputs host, user, absolute directory, optional port. User verifies host and selects Android RSA key. Returns task ref for 15 min, not login. Never send credentials.",
        "ssh.exec" to "Inputs ref, command, optional timeoutMs (1–60 s). Remote shell in approved directory. Check exit. After a dispatched timeout inspect effects before retry.",
        "ssh.get" to "SFTP download. Inputs ref, name (simple file in approved directory). Returns base64 up to 16 KiB.",
        "ssh.put" to "SFTP upload new file. Inputs ref, name (simple filename), base64 up to 16 KiB.",
        "ssh.close" to "Release this task's SSH ref. Inputs ref.",
        "files.list" to "List up to 64 text exports in the current project’s user-selected shared workspace. Optional offset from nextOffset. No access to device-only projects.",
        "files.read" to "Read one shared UTF-8 export up to 16 KiB by name in this project.",
        "files.create" to "Save user-requested shared text. Inputs name (simple .txt/.md/.json/.csv), text (UTF-8 up to 16 KiB). Creates project folder as needed. Never overwrites. No secrets.",
        "apps.list" to "Visible apps only. Optional query, offset, limit.",
        "apps.open" to "Request launch in foreground for the user's chosen package. Optional web url.",
        "location.request" to "Request approximate permission only. No coordinates. To get a requested fix use location.current.",
        "location.status" to "Check foreground permission, service and providers without reading a fix.",
        "location.current" to "One foreground fix with age and accuracy. Set requestPermission=true only for a user-requested location to await Android consent and continue here. Optional timeoutMs (500–30000). Default maxAgeMs 30000; only for nearby context that tolerates a recent estimate allow up to 180000. If current=false state the age and uncertainty, never claim a live position. If pending, check location.status. A timeout is not a denial. Without a fix continue the parts that need no location. Respect declined information.",
        "notifications.status" to "Check permission and channel for private background task outcomes.",
        "notifications.request" to "Request permission only when the user asks for task notifications. Check notifications.status if pending. Never loop.",
        "sensors.list" to "Default sensors and units.",
        "sensors.read" to "Single foreground sample. Supply sensor from sensors.list.",
        "alarm.status" to "Check for a compatible clock. No alarm data or notification access.",
        "alarm.draft" to "Only for a requested local clock alarm. Integer hour (0–23) and minute (0–59) only. Foreground confirmation may immediately enable it. Respect cancel. Never retry or claim saved.",
        "calendar.status" to "Check visible event editor and read permission separately. An unseen editor may still handle calendar.draft. No calendar access.",
        "calendar.draft" to "Only for a requested timed event. Foreground handoff to a calendar editor with title (1–256 characters), startMs and endMs (integer Unix milliseconds, end after start). User decides whether to save. Never report it saved or retry automatically.",
        "playback.status" to "State and temporary ref for the audio or video the user opened in this foreground Vivy chat. No other apps.",
        "playback.play" to "Resume requested playback. Input ref from playback.status. Check playing.",
        "playback.pause" to "Pause requested playback. Input ref from playback.status. Check playing.",
        "media.status" to "User-driven picker capabilities.",
        "media.probe" to "Local media metadata only. All media tools take path: current chat attachment, checkout file or earlier output. Results stay in this workspace.",
        "media.frame" to "Nearest video frame as JPEG. path, atMs (default 0), width 64–1280. Use view_image on the returned path.",
        "media.sheet" to "JPEG contact sheet. path, optional startMs/endMs and count 2–24, or timesMs array for up to 24 event times. Optional minChange 0–1 filters by mean RGB change. Labels are requested times, not measured frame PTS.",
        "media.clip" to "Remux local video and optional audio to MP4. path, startMs/endMs. Starts at preceding sync frame, reports actual sample times. Up to 120 seconds and 64 MiB.",
        "media.levels" to "Measure audio in a local file. path, optional startMs/endMs (120s, 64 MiB decoded), count 1–24 equal windows capped by duration in ms. RMS and peak dBFS, floor -96, null for gaps, no_samples if all empty. No transcription.",
        "media.audio" to "Extract an audio track. path, optional startMs/endMs, format m4a (default) or wav. Up to 120 seconds and 64 MiB.",
        "media.receipts" to "Check explicit deliveries for this turn or a prior user seq from session_history. Optional id for one file. Only attached confirms local integrity. Never proves user viewing.",
        "media.deliver" to "Attach a finished local image, video or audio (64 MiB), or UTF-8 Markdown/HTML document (256 KiB, self-contained HTML with inline JS, no external resources) to this conversation. For optional room feedback use one visible <output data-vivy-result> with a short single-line result. Use path or, for new documents, filename and content together without a path. Use for requested deliverables, not intermediate observations. No external sharing.",
        "camera.status" to "Camera hardware and manual chat + → Camera action only. Handler unverified. No automatic capture.",
        "health.status" to "Check Android 14+ Health Connect read access for steps. No records or permission prompt.",
        "health.steps" to "Only for a user-requested step total. Inputs: source (exact Android package ID), startMs and endMs (Unix milliseconds, last 30 days), optional requestPermission=true. Ask for missing details. Requires foreground confirmation each time. No raw records. no_data is not zero. Never retry refusal.",
        "bluetooth.status" to "Adapter power state. Separate permissionStatus. No scan or connection.",
        "peer.prepare" to "Only for a requested device handoff in the current foreground chat. Supply summary: concise single line (1–400 UTF-16 units) of the current request, no private details. Ordinary chat: review in Environment → Devices. In a room: review before Android sharing. Never infer delivery.",
        "surfaces.status" to "Home widgets and system surfaces. Long-press the Vivy tile to choose Open Vivy or Device storage. Unlock to use. Registration does not imply user placement. No persistent pairing. Environment → Devices lets the user review the current task text and share a draft. Receive via temporary same-Wi-Fi pairing with code comparison. No agent send or remote execution.",
        "surfaces.refresh" to "Refresh existing storage widgets without opening the app."
    )
    fun catalog(args:JSONObject):JSONObject{
        val group=args.optString("group")
        return JSONObject().put("sdk",android.os.Build.VERSION.SDK_INT)
            .put("operations",JSONObject(entries.filterKeys{group.isBlank() || it.substringBefore('.')==group}))
    }
    // Capture the originating UI on dispatch. Leaving and returning is a new visit.
    class Scope(private val host:Main,args:JSONObject) {
        private val key=args.optString("operation")
        val exportScope=if(key.startsWith("files."))host.space.exportScope() else null
        private val locationLog=if(key=="location.current")SessionLog.of(host) else null
        private val started=android.os.SystemClock.elapsedRealtime()
        private val job=host.task.optString("taskId")
        private val thread=host.thread
        private val epoch=host.access.epoch()
        private val window=host.deviceWindow()
        private var visit=window?.foregroundEpoch
        private val page=window?.pages?.generation
        private val seq=TurnStore.seq(host.task)
        private val peerGeneration=if(key=="peer.prepare") host.space.observe() else -1
        private val roomReview=if(key=="peer.prepare" && host.agentScope!=null)
            DeviceAuthorization.Window.capture(host) else null
        private var prepared:Pair<PeerSummary,JSONObject>?=null
        fun preparePeer(input:JSONObject):JSONObject {
            fun reject(reason:String)=JSONObject().put("status","unavailable").put("reason",reason)
            val summary=PeerSummary.summary(input) ?: return reject("invalid_summary")
            if(host.agentScope!=null) return AndroidPeerReview.review(host,this,summary,
                roomReview ?: return reject("foreground_required"))
            if(host.recoveryThread!=null || window!==host)
                return reject("ordinary_chat_required")
            return try {
                val target=host.space.target()
                val expected=PeerSummary.source(host.task,thread,target.optString("id"))
                if(expected.isEmpty()) return reject("ordinary_chat_required")
                val visible=host.sessions.peerText(thread,seq,expected)
                val draft=PeerSummary.prepare(summary,thread,host.task,seq,target,peerGeneration,epoch,visible)
                    ?: return reject("source_changed")
                prepared=draft to target
                JSONObject().put("status","prepared").put("sent",false).put("requiresUserAction",true)
                    .put("nextAction","review_in_environment_devices")
            } catch (_:Exception) { reject("workspace_unavailable") }
        }

        private val viewer=if(key.startsWith("playback.") && host===window && window?.pages?.active==false)
            host.viewerControl else null
        fun playback(action:String, input:JSONObject):JSONObject {
            if(current()!==host || viewer==null) return ViewerControl.error("open_media_in_current_chat")
            return viewer.run(this,action,input)
        }
        private val cwd=if(key.startsWith("media."))host.requests.workingDirectory(thread,job) else null
        fun media(operation:String,input:JSONObject):JSONObject {
            if(!authorized())return JSONObject().put("status","cancelled")
            return try {
                val files=AttachmentFiles(host)
                if(operation=="receipts")return DeliveryReceipts.read(host.versions.db,
                    java.io.File(files.mediaRoot(thread),"events"),thread,seq,SessionLog.of(host).project,
                    host.agentScope,host.task.optJSONObject("roomTarget")?.optString("id")
                        ?.takeIf{it.isNotEmpty()}?.let{SessionLog.id(it)},host.task,input,::authorized)
                val path=host.space.target().getString("path")
                val media=java.io.File(files.mediaRoot(thread),EnvironmentStore.hash(path))
                val events=ChatArtifacts(host,thread,seq,job)
                if(operation=="deliver") {
                    if(input.has("content") || input.has("filename")) {
                        if(input.has("path") || input.opt("filename") !is String || input.opt("content") !is String)
                            return JSONObject().put("status","error").put("reason","expected_filename_and_content_without_path")
                        return try { events.document(input.getString("filename"),input.getString("content"),::authorized) }
                        catch (_:java.io.IOException) { JSONObject().put("status","error").put("reason","invalid_document_or_storage_failure") }
                        catch (_:Exception) { JSONObject().put("status","error").put("reason","delivery_failed") }
                    }
                    return try { events.file("delivery",input.getString("path"),cwd,media,::authorized) }
                    catch (_:IllegalArgumentException) { JSONObject().put("status","error").put("reason","invalid_or_outside_media") }
                    catch (_:Exception) { JSONObject().put("status","error").put("reason","delivery_failed") }
                }
                AndroidMedia.run(operation,input,cwd,files.root(thread),media,::authorized).also { answer ->
                    if(answer.optString("status")=="ok" && operation in setOf("frame","sheet","clip","audio")) {
                        val shown=runCatching { events.file(operation,answer.getString("path"),cwd,media,::authorized) }.isSuccess
                        answer.put("eventSaved",shown)
                    }
                }
            }catch(_:Exception){ JSONObject().put("status","unavailable").put("reason","workspace") }
        }
        val owner=org.json.JSONArray().put(thread).put(job).put(epoch).toString()
        fun authorized()=host.access.automatic() && host.access.epoch()==epoch &&
            host.thread==thread && host.task.optString("taskId")==job &&
            !host.task.optBoolean("readOnly") && !host.task.optBoolean("planMode") &&
            !host.task.optBoolean("draftQuestion") && !host.task.optBoolean("userStopped")
        fun current():Main?=window?.takeIf { authorized() && it.visible() &&
            host.deviceWindow()===it && it.foregroundEpoch==visit && it.pages.generation==page &&
            (it!==host || !it.pages.active) }
        // Android can deliver the result between onPause and onResume. Only the
        // original room/page and its own returned dialog may renew this visit.
        fun resumePermission(kind:String):Boolean {
            val origin=window ?: return false
            val start=visit ?: return false
            if(!authorized() || host.deviceWindow()!==origin || !origin.visible() ||
                (origin===host && origin.pages.active)) return false
            if(!PermissionDecision.canResumePermission(PermissionFlow.returnedTo(host,kind),
                    origin.pages.generation==page, origin.foregroundEpoch-start)) return false
            visit=origin.foregroundEpoch
            return true
        }
        fun publish(answer:JSONObject):JSONObject {
            val result=publishChecked(answer)
            if(key=="location.current") {
                val found=result.has("latitude") && result.has("longitude")
                val outcome=PermissionDecision.locationOutcome(found,result.optString("permissionState"),result.optString("reason"))
                locationLog?.event("platform",if(found)"ok" else if(outcome=="pending")"waiting" else "error",
                    SessionLog.span(),"location_"+outcome,0,result.optInt("cacheRechecks").coerceIn(0,3),0,
                    android.os.SystemClock.elapsedRealtime()-started)
                result.put("fixAvailable",found)
                if(!found && !result.has("next")) result.put("retryable",false).put("next",when(result.optString("permissionState")){
                    "pending" -> "check_permission_status"
                    "first_request" -> "request_permission_if_user_requested_location"
                    else -> "continue_without_location"
                })
            }
            return result
        }
        private fun publishChecked(answer:JSONObject):JSONObject {
            if(answer.has("ref") && key.startsWith("playback.") &&
                (current()!==host || viewer?.matches(answer.optString("ref"))!=true))
                return ViewerControl.error("player_closed")
            if(exportScope!=null && answer.optString("status")=="ok" && !exportScope.current())
                return JSONObject().put("status","unavailable").put("reason","workspace_access_changed")
            val sample=key=="location.current" || key=="location.status" || key=="sensors.read"
            if(!authorized() || (sample && current()==null)) {
                // Never forward coordinates across visits. Preserve a non-data failure
                // when the originating request already had no foreground window.
                val reason=answer.optString("reason")
                if(authorized() && key.startsWith("location.") && !answer.has("latitude") &&
                    (reason=="foreground_required" || answer.optString("status")=="requested")) return answer
                return JSONObject().put("status","unavailable").put("reason","scope_changed")
            }
            // Commit only on the original task's UI callback. Do not replace an open editor.
            if(key=="peer.prepare" && answer.optString("status")=="prepared") {
                val (draft,target)=prepared ?: return JSONObject().put("status","unavailable").put("reason","source_changed")
                val live=host.live
                if(current()!==host || live==null || !live.current() || live.trial ||
                    host.agentScope!=null || host.recoveryThread!=null ||
                    !draft.matches(host.thread,host.task,TurnStore.seq(host.task),target,host.space.observe(),host.access.epoch()) ||
                    (WorkspacePath.resolve(draft.path).host() && target.optString("revision")!=host.versions.id.toString()) ||
                    host.versions.get(PeerDraft.slot(thread,draft.path),"").isNotEmpty())
                    return JSONObject().put("status","unavailable").put("reason","foreground_or_link_changed")
                host.sessions.peerSummary=draft
            }
            if(key=="health.steps" && StepWindow.hasData(answer)) {
                if(current()==null) return StepWindow.failure("scope_changed")
                if(!AndroidHealth.allowed(host)) return StepWindow.failure("permission_changed")
            }
            if(key=="location.current" && answer.has("latitude")) {
                val permission=if(answer.optString("precision")=="fine") android.Manifest.permission.ACCESS_FINE_LOCATION
                    else android.Manifest.permission.ACCESS_COARSE_LOCATION
                if(host.checkSelfPermission(permission)!=android.content.pm.PackageManager.PERMISSION_GRANTED)
                    return JSONObject().put("status","permission_required").put("reason","permission_changed")
            }
            return if(key in setOf("health.steps","health.status","location.request","notifications.request","location.status","location.current","notifications.status"))
                PermissionFlow.deliver(host,key.substringBefore('.'),answer)
            else answer
        }
    }
    fun <T> onMain(block:()->T):T {
        val task=java.util.concurrent.FutureTask<T>{block()}
        android.os.Handler(android.os.Looper.getMainLooper()).post(task)
        try { return task.get(3,java.util.concurrent.TimeUnit.SECONDS) }
        finally { task.cancel(false) }
    }
    fun run(host:Main,args:JSONObject,scope:Scope):JSONObject{
        fun reject(reason:String)=JSONObject().put("status","unavailable").put("reason",reason)
        val key=args.optString("operation")
        if(key !in entries)return reject("unknown_operation")
        if(!host.access.automatic() || host.task.optBoolean("readOnly") ||
            host.task.optBoolean("planMode") || host.task.optBoolean("draftQuestion"))return reject("task_access")
        if(!scope.authorized())return reject("scope_changed")
        val name="android.$key"
        if(key=="media.receipts" && args.has("inputs") && args.opt("inputs") !is JSONObject)
            return reject("invalid_input")
        val input=args.optJSONObject("inputs") ?: JSONObject()
        if(key.startsWith("media.") && key!="media.status")return scope.media(key.substringAfter('.'),input)
        if(key.startsWith("ssh."))return AndroidSsh.call(host,scope,key.substringAfter('.'),input)
        if(key.startsWith("playback.")) return scope.playback(key.substringAfter('.'),input)
        if(key.startsWith("files.")) {
            if(!SharedText.valid(key,input)) return reject("invalid_shared_text_request")
            return try { scope.exportScope!!.exchange(key,input,scope::authorized) }
            catch (_:SecurityException) { reject("workspace_access_changed") }
            catch (_:Exception) { reject("workspace_io_error").put("next","check_folder_and_list_before_retry") }
        }
        if(key=="peer.prepare")return scope.preparePeer(input)
        if(key=="alarm.status")return AndroidAlarm.status(host)
        if(key=="alarm.draft")return AndroidAlarm.request(host,scope,input)
        if(key=="calendar.draft") {
            return try {
                onMain {
                    CalendarDraft.request(input) { title, start, end ->
                        val target=scope.current() ?: return@request false
                        CalendarDraft.open(target,title,start,end)
                        target.calendarLaunched()
                        true
                    }
                }
            } catch (_: java.util.concurrent.TimeoutException) {
                reject("launch_unknown")
            } catch (_: java.util.concurrent.ExecutionException) {
                reject("launch_unknown")
            }
        }
        val steps=if(key=="health.steps" || key=="health.status") {
            val status=AndroidDevices.call(host,"android.health.status",JSONObject()) ?: return reject("health_connect")
            if(status.optString("status") !in setOf("available","permission_required")) return status
            val state=onMain {
                if(scope.authorized() && host.task.optBoolean("healthDeclined"))
                    status.put("shareReview","declined").put("retryable",false)
                PermissionFlow.inspect(host,scope.current()?.permissionWindow(),"health",false)
                    .answer.optString("permissionState")
            }
            status.put("permissionState",state)
            if(key=="health.status") return status
            val q=StepWindow.parse(input,System.currentTimeMillis()) ?: return reject("invalid_step_window")
            if(state!="granted" && (!q.request || state !in setOf("first_request","retry_allowed"))) return status
            AndroidHealth.review(host,scope,q)?.let {return it}
            q
        } else null
        val locate=key=="location.current" && input.opt("requestPermission")==true
        if(key=="notifications.status" || key=="notifications.request" || key=="location.request" || locate || steps!=null){
            val kind=key.substringBefore('.')
            val request=locate || key.endsWith(".request") || steps?.request==true
            fun inspect(ask:Boolean)=onMain {
                val screen=scope.current()?.permissionWindow()
                if(ask && screen==null) PermissionFlow.Attempt(reject("foreground_required"))
                else PermissionFlow.inspect(host,screen,kind,ask)
            }
            val attempt=inspect(request)
            val signal=attempt.signal
            if(kind=="notifications") {
                val answer=if(signal!=null && signal.await(30,java.util.concurrent.TimeUnit.SECONDS))
                    inspect(false).answer else attempt.answer
                return answer.put("scope","background_task_outcomes")
                    .put("permissionDispatch",PermissionDecision.dispatch(request,signal!=null,attempt.failed))
                    .put("dialogVisibility","unknown")
            }
            if(signal!=null) {
                val end=android.os.SystemClock.elapsedRealtime()+115_000L
                while(!signal.await(1,java.util.concurrent.TimeUnit.SECONDS)) {
                    if(!onMain { scope.authorized() }) return reject("scope_changed")
                    if(android.os.SystemClock.elapsedRealtime()>=end) return attempt.answer
                }
                val resumeBy=android.os.SystemClock.elapsedRealtime()+2_000L
                while(!onMain { scope.resumePermission(kind) }) {
                    if(android.os.SystemClock.elapsedRealtime()>=resumeBy) return reject("foreground_required")
                    Thread.sleep(60)
                }
            }
            val permission=if(signal==null) attempt.answer else inspect(false).answer
            if(permission.optString("status")!="granted") return permission
            // A later grant cannot replace a denied or cancelled decision for this request.
            if(signal!=null && !onMain { PermissionFlow.confirmed(host,kind) }) return reject("permission_changed")
            if(steps!=null) {
                return AndroidHealth.Api34.aggregate(host,scope,steps)
            }
            if(!locate) return permission
        }
        val target=if(key.startsWith("location.") || key=="sensors.read" || key=="apps.open"){
            onMain {scope.current()} ?:return reject("foreground_required")
        }else host
        val answer=AndroidLocal.call(target,name,input,{ onMain { scope.current()===target } }) { intent ->
            onMain {
                if(scope.current()!==target) false
                else {target.startActivity(intent); true}
            }
        } ?: AndroidDevices.call(target,name,input)
            ?: AndroidSurfaces.call(host,name,input) ?: reject("unsupported")
        if(key=="location.status" || key=="location.current")answer.put("permissionState",onMain {
            PermissionFlow.inspect(host,scope.current()?.permissionWindow(),"location",false).answer.optString("permissionState")
        })
        return answer
    }
}
