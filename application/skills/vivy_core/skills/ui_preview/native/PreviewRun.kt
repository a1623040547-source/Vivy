package app.vivy.android

import android.content.*
import android.os.*
import android.graphics.BitmapFactory
import android.os.SystemClock.elapsedRealtime
import org.json.*
import java.io.File
import java.util.UUID
import kotlin.concurrent.thread

internal class PreviewRun {
    private var busy=false
    var image:android.graphics.Bitmap?=null
    fun list(guide:SkillGuide, request:JSONObject) {
        val host=guide.host
        val owner=host.thread
        host.workspace.execute {
            val receipt=try {
                val target=host.skills.target()
                val result=VerificationRuns.read(host.cacheDir,target,request.optString("run_id"),
                    if(request.has("offset"))request.getString("offset").toInt() else 0)
                val now=host.skills.target()
                when {
                    owner!=host.thread || now.optBoolean("unavailable") || now.optString("id")!=target.optString("id") ||
                        now.optString("path")!=target.optString("path") -> SkillSpace.failure("stale")
                    result==null -> SkillSpace.failure("not_found")
                    else -> JSONObject().put("ok",true).put("data",result)
                }
            } catch(_:Exception){ SkillSpace.failure("invalid") }
            host.runOnUiThread { guide.finish(receipt) }
        }
    }
    fun start(guide:SkillGuide,request:JSONObject,current:()->Boolean,done:(JSONObject)->Unit){
        val host=guide.host
        if(busy){done(SkillSpace.failure("busy"));return}
        if(android.os.Build.VERSION.SDK_INT<30){done(SkillSpace.failure("unsupported"));return}
        val start=elapsedRealtime()
        val owner=host.thread
        val task=guide.taskKey
        val seq=guide.messageSeq
        val build=host.skills.installedBuild
        if(!current())return
        val style=DialogStyle.current(host)
        val token=UUID.randomUUID().toString()
        val root=File(host.cacheDir,"ui-preview")
        val dir=File(root,token)
        image=null
        fun fail(t:Exception){
            dir.deleteRecursively()
            host.runOnUiThread { busy=false;if(current())done(SkillSpace.failure("invalid").put("data",JSONObject().put("diagnostic",t.toString().take(800)).put("stale",true))) }
        }
        busy=true
        host.workspace.execute {
            try{
                val target=host.skills.target()
                check(!target.optBoolean("unavailable") && host.thread==owner) { "Project changed" }
                val path=WorkspacePath.resolve(target.getString("path"))
                val logic=request.has("function")
                val snapshot=host.skills.workspace.workingSource()
                val scenario=PreviewCase(request,snapshot,path.host())
                val q=scenario.request
                fun sameTarget():Boolean {
                    if(owner!=host.thread)return false
                    val now=host.skills.target()
                    return !now.optBoolean("unavailable") && listOf("id","revision","path").all { now.getString(it)==target.getString(it) }
                }
                check(sameTarget()) { "Project changed" }
                val selected=JSONObject()
                // The tool cannot supply a lock, a repository, or a parent folder. Only
                // the dependency declaration visible in this exact root is eligible.
                if(path.root.isEmpty() && snapshot.has(MavenGraph.PATH))
                    selected.put(MavenGraph.PATH,snapshot.getString(MavenGraph.PATH))
                val paths=q.getJSONArray("files")
                if(q.has("steps")) require(q.getJSONArray("steps").length()<=16) { "Expected up to 16 steps" }
                for(key in listOf("width","height","font"))
                    require(!q.has(key) || q.getString(key).toDoubleOrNull()?.isFinite()==true){"Invalid $key"}
                require(paths.length()>0)
                for(i in 0 until paths.length()){
                    val item=paths.getString(i)
                    require(item.endsWith(".kt")||item.endsWith(".java")) { "files accepts only relative Kotlin or Java source paths. Project libraries are resolved automatically." }
                    selected.put(path.root+item,snapshot.getString(item))
                }
                for(item in snapshot.keys())if((path.root+item).startsWith("android/app/res/"))selected.put(path.root+item,snapshot.getString(item))
                val input=JSONObject(q.toString()).put("ink",if(path.host())style.ink else android.graphics.Color.BLACK).put("namespace",if(path.host())AppIdentity.NAMESPACE else path.project)
                    .put("folderOnly",path.root.isNotEmpty()).put("takes_data",q.has("data")).put("source",selected)
                if(logic) input.put("component",q.getString("function"))
                input.remove("hostPalette")
                if(path.host()) input.put("hostPalette",JSONObject().put("surface",style.surface).put("accent",style.accent))
                val sourceHash=VerificationRuns.source(selected)
                val env=JSONObject().put("api",Build.VERSION.SDK_INT).put("build",build)
                    .put("density",host.resources.displayMetrics.density.toDouble())
                    .put("inputSha256",VerificationRuns.hash(JSONObject(q.toString()).apply {
                        remove("callId"); remove("effectId"); remove("observe")
                    }.toString()))
                if(scenario.path.isNotEmpty())env.put("scenario",q.getString("scenario"))
                    .put("caseSha256",VerificationRuns.hash(scenario.raw))
                root.listFiles()?.filter { it.name.length==36 }?.sortedByDescending { it.lastModified() }
                    ?.forEachIndexed { i,file ->
                        if(i>=3 || file.lastModified()<System.currentTimeMillis()-86400000L)file.deleteRecursively()
                    }
                check(dir.mkdirs())
                File(dir,"input").writeText(input.toString())
                host.runOnUiThread {
                    if(!current() || host.thread!=owner){
                        busy=false
                        thread(name="preview-discard") { dir.deleteRecursively() }
                        return@runOnUiThread
                    }
                    val session=host.requests.holdCheck()
                    fun receive(result:Boolean) {
                        if (!current() || host.workspace.isShutdown) {
                            busy=false
                            thread(name="preview-discard") { dir.deleteRecursively() }
                            return
                        }
                        host.workspace.execute {
                            try {
                                val answer=if(result) JSONObject(File(dir,"result").readText())
                                    else SkillSpace.failure("render_failed").put("data",JSONObject().put("stale",true))
                                File(dir,"input").delete()
                                val png=File(dir,"frame.png")
                                val captured=!logic && answer.optString("code") in setOf("check_failed","inconclusive") &&
                                    png.isFile
                                val frame=!logic && (answer.optBoolean("ok") || captured)
                                val data=answer.optJSONObject("data") ?: JSONObject().also { answer.put("data",it) }
                                check(sameTarget()) { "Project changed" }
                                if(result){
                                    val now=host.skills.workspace.workingSource()
                                    if(path.root.isEmpty())check(now.has(MavenGraph.PATH)==selected.has(MavenGraph.PATH)) { "Libraries changed" }
                                    check(now.keys().asSequence().none { (path.root+it).startsWith("android/app/res/") && !selected.has(path.root+it) }){"Resources changed"}
                                    for(name in selected.keys())check(now.getString(name.removePrefix(path.root))==selected.getString(name)){"Stale preview"}
                                    if(scenario.path.isNotEmpty())check(now.getString(scenario.path)==scenario.raw){"Case changed"}
                                    data.put("total_ms",elapsedRealtime()-start)
                                    if(frame){
                                        check(png.length()>0) { "Missing preview frame" }
                                        if(q.optString("observe")=="true")
                                            image=checkNotNull(BitmapFactory.decodeFile(png.path))
                                        data.put("file",png.path)
                                        data.optJSONObject("timeline")?.apply {
                                            if(optBoolean("images"))put("sheet",File(dir,"timeline.png").path)
                                            put("index",File(dir,"timeline.json").path)
                                        }
                                    }
                                }
                                if(!frame) dir.deleteRecursively() else File(dir,"result").delete()
                                guide.verificationOrigin()?.let { data.put("sourcePage",it) }
                                scenario.assess(answer)
                                if(current()){
                                    try {
                                        data.put("run",VerificationRuns.record(host.cacheDir,target,owner,task,token,
                                            if(logic)"check" else "render",env,sourceHash,answer,elapsedRealtime()-start))
                                    } catch(_:Exception) { data.put("indexed",false) }
                                    if(scenario.path.isNotEmpty() && answer.optBoolean("ok")){
                                        // Named cases return the measured outcome without echoing the UI tree.
                                        data.remove("nodes")
                                        data.remove("steps")
                                    }
                                }
                                val saved = frame && current() &&
                                    ChatArtifacts(host,owner,seq,task).render(token,current)
                                host.runOnUiThread receipt@{
                                    busy=false
                                    if (!current()) {
                                        image=null
                                        thread(name="preview-discard") { dir.deleteRecursively() }
                                        return@receipt
                                    }
                                    // Only the latest observed render belongs to the turn. Never log full paths or pixels.
                                    if (!saved && image!=null && q.optString("observe")=="true") {
                                        guide.presentRender(token)
                                    }
                                    done(answer)
                                }
                            }catch(t:Exception){fail(t)}
                        }
                    }
                    bind(host,token,{session?.active() ?: current()}) { result ->
                        when {
                            session==null -> receive(result)
                            !session.active() -> receive(false)
                            else -> session.finish { receive(result) }
                        }
                    }
                }
            }catch(t:Exception){fail(t)}
        }
    }

    @androidx.annotation.RequiresApi(30)
    private fun bind(host: Main, token: String, current: ()->Boolean, result: (Boolean)->Unit) {
        val context = host.applicationContext
        val handler = Handler(Looper.getMainLooper())
        val expires = elapsedRealtime()+120000
        var remote: Messenger? = null
        var ended = false
        lateinit var connection: ServiceConnection
        fun finish(success: Boolean) {
            if (ended) return
            ended = true
            handler.removeCallbacksAndMessages(null)
            if (!success) runCatching { remote?.send(Message.obtain()) }
            runCatching { context.unbindService(connection) }
            result(success)
        }
        connection = object: ServiceConnection {
            override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                if (!ended) remote=Messenger(binder)
            }
            override fun onNullBinding(name: ComponentName) = finish(false)
            override fun onBindingDied(name: ComponentName) = finish(false)
            override fun onServiceDisconnected(name: ComponentName) = finish(false)
        }
        val response = object: ResultReceiver(handler) {
            override fun onReceiveResult(code: Int, data: Bundle?) = finish(code==1)
        }
        val intent = Intent(context,PreviewService::class.java).setAction(token).putExtra("response",response)
        try {
            if (!context.bindService(intent,connection,Context.BIND_AUTO_CREATE)) return finish(false)
            handler.post(object: Runnable {
                override fun run() {
                    if (ended) return
                    if (!current() || elapsedRealtime()>=expires) finish(false)
                    else handler.postDelayed(this,200)
                }
            })
        } catch (_: Exception) { finish(false) }
    }
}
