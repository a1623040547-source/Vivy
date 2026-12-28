package app.vivy.android

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.*
import org.json.JSONObject

internal class WebSession(private val owner:Main,val job:String){
    val thread=owner.thread
    private var stopped=false
    private val main=Handler(Looper.getMainLooper())
    var prompt by mutableStateOf("")
    var promptOrigin by mutableStateOf("")
    var detail by mutableStateOf("")
    var answer by mutableStateOf<((String)->Unit)?>(null)
    private var count=0
    private var origin=""
    private fun command(action:String)=JSONObject().put("action",action).put("job",job)
    fun stop(){
        stopped=true;answer=null
        WebClient.send(owner,command("stop")){_,_->}
    }
    fun execute(guide:SkillGuide,input:JSONObject){
        val action=input.getString("action")
        // Internal protocol fields (grant, job, stamp) never come from a tool.
        // The same turn-pinned opaque profile identity used by Tasks and Queue. The model
        // cannot set it, and no connection material enters the browser process.
        if(!owner.gateway.ready())return guide.fail("denied")
        val recipient=owner.gateway.profileKey()
        val request=command(action).put("recipient",recipient)
        for(field in listOf("url","brief","tab","mode","ref","revision","query","value","offset","x","y","dy","key"))
            if(input.has(field))request.put(field,input.optString(field))
        val readOnly=action in setOf("snapshot","read","find","wait","screenshot")
        val budget=if(readOnly) 25000L else 10000L
        var deadline=SystemClock.elapsedRealtime()+budget
        webOrigin(request.optString("url")).takeIf { it.isNotEmpty() }?.let { origin=it }
        fun valid()=!stopped && guide.current()
        fun show(state:String,reason:String="",http:Int=0){
            guide.publish("browser",JSONObject().put("state",state).put("origin",origin)
                .put("reason",reason).put("http",http).put("action",action).put("steps",count).toString())
        }
        fun fail(reason:String,http:Int=0,transport:Int=0){
            show(if(reason=="declined")"declined" else "error",reason,http)
            val recovery=when(reason){
                "stale"->"Refresh tabs and snapshot. Use the returned ref and revision together. Do not replay an uncertain action."
                "limit"->"List tabs and close an unused tab first."
                "site_denied","rate_limit","authentication","unsafe","tls"->"Stop. Do not retry or bypass the site's access or security controls."
                "network","network_timeout","connect","dns"->"Check connectivity and the requested address. Only retry safe navigation after a transient failure, never resend a write."
                "timeout"->"Read the current tab state before deciding whether to wait. Do not repeat a write."
                "http"->"Check the HTTP status before proceeding. Do not replay a write."
                "protocol","renderer","response_limit"->"The browser did not return a usable observation. Do not infer a page result."
                "unconfirmed"->"An event may have fired. Observe the outcome without repeating it."
                else->null
            }
            if(http>0 || transport!=0 || recovery!=null)guide.finish(SkillSpace.failure(WebFailure.category(reason)).put("data",JSONObject().apply {
                put("reason",reason)
                if(http>0)put("http",http)
                if(transport!=0)put("webViewCode",transport)
                if(recovery!=null)put("next",recovery)
            }))
            else if(reason=="not_found")guide.finish(SkillSpace.failure(reason).put("data",JSONObject().put("next","Refresh snapshot and find the named link or visible text instead. No event sent.")))
            else if(reason=="manual")guide.finish(SkillSpace.failure("protected").put("data",JSONObject().put("next","Inspect snapshot for a usable alternative. Only use guide for a required human step.")))
            else guide.fail(reason)
        }
        var working=false
        fun ask(kind:String,text:String,next:(String)->Unit){
            working=false
            val release=guide.holdMessage()
            promptOrigin=origin;prompt=kind;detail=text;show(kind)
            answer={choice->
                if(release()){
                    prompt="";detail="";answer=null
                    if(choice=="deny")fail("declined")
                    else if(choice=="skip"){
                        show("skipped")
                        guide.finish(SkillSpace.failure("skipped").put("data",JSONObject().put("skipped",true)
                            .put("next","User skipped this step. Do not repeat it. Continue with available information.")))
                    }
                    else if(owner.skills.library.forTurn().none {it.id=="web"})fail("denied")
                    else { deadline=SystemClock.elapsedRealtime()+budget;next(choice) }
                }
            }
        }
        fun runStep(){
            if(!valid())return
            if(!owner.gateway.ready() || owner.gateway.profileKey()!=recipient)return fail("stale")
            if(!working){working=true;show("working")}
            // The task's live authority is host-only. Never accept it from tool arguments.
            val automatic=guide.automaticAccess
            request.put("automatic",automatic)
            WebClient.send(owner,request,::valid){data,image->
                if(!owner.gateway.ready() || owner.gateway.profileKey()!=recipient || automatic && !guide.automaticAccess)
                    return@send fail(if(action in WebPage.writes)"unconfirmed" else "stale")
                if(data.has("origin"))origin=data.optString("origin")
                val error=data.optString("error")
                if(error=="paused"){
                    ask("paused",guide.t("Browser paused","浏览器已暂停")){
                        WebClient.send(owner,command("resume"),::valid){_,_->runStep()}
                    }
                    return@send
                }
                if(error=="loading" || action=="wait" && error.isEmpty() && !data.has("ask") && !data.optBoolean("ready")){
                    if(SystemClock.elapsedRealtime()<deadline)main.postDelayed({runStep()},300) else fail("timeout")
                    return@send
                }
                if(error.isNotEmpty())return@send fail(error,data.optInt("http"),data.optInt("webViewCode"))
                when(data.optString("ask")){
                    "site"->{
                        ask("site",guide.t("Allow this chat’s model to read and interact with this site?","允许本次会话的模型读取并操作此网站？")){
                            request.put("allow",origin).put("permit",data.getString("permit")).put("remember",it=="remember")
                            runStep()
                        };return@send
                    }
                }
                count++
                val reply=JSONObject().put("ok",true).put("origin",origin).put("data",data)
                if(action=="guide"){
                    ask("guide",request.optString("brief")){choice->
                        if(choice=="returned"){
                            show("ready");guide.finish(reply.put("status","userReported").put("userReported",true))
                        } else fail("declined")
                    };return@send
                }
                if(action in WebPage.writes){
                    if(!data.optBoolean("dispatched"))return@send fail("unconfirmed")
                    reply.put("verified",true).put("status","dispatched").put("event",input.getString("effectId"))
                }
                show("ready")
                if(action=="screenshot" && image!=null)guide.offerFrame(image){attached->
                    data.put("attached",attached);guide.finish(reply)
                } else guide.finish(reply)
            }
        }
        runStep()
    }
}
