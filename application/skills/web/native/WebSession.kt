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
    private fun command(action:String)=JSONObject().put("action",action).put("job",job)
    fun stop(){
        stopped=true;answer=null
        WebClient.send(owner,command("stop")){_,_->}
    }
    fun execute(guide:SkillGuide,input:JSONObject){
        val action=input.getString("action")
        // Internal protocol fields (grant, job, stamp) never come from a tool.
        val request=command(action)
        for(field in listOf("url","brief","tab","mode","ref","revision","query","value","offset","x","y","dy","key"))
            if(input.has(field))request.put(field,input.optString(field))
        var deadline=SystemClock.elapsedRealtime()+10000
        var origin=webOrigin(request.optString("url"))
        fun valid()=!stopped && guide.current()
        fun show(state:String){
            guide.publish("browser",JSONObject().put("state",state).put("origin",origin)
                .put("action",action).put("steps",count).toString())
        }
        fun fail(reason:String,http:Int=0){
            show("error")
            val recovery=when(reason){
                "stale"->"Refresh tabs and snapshot. Use the returned ref and revision together. Do not replay an uncertain action."
                "limit"->"List tabs and close an unused tab first."
                "network","rate_limit","timeout"->"Check the current page state. Do not resend a write."
                "unconfirmed"->"An event may have fired. Observe the outcome without repeating it."
                else->null
            }
            if(http>0 || recovery!=null)guide.finish(SkillSpace.failure(reason).put("data",JSONObject().apply {
                if(http>0)put("http",http)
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
                        guide.finish(SkillSpace.failure("unsupported").put("data",JSONObject().put("skipped",true)))
                    }
                    else if(owner.skills.library.forTurn().none {it.id=="web"})fail("denied")
                    else { deadline=SystemClock.elapsedRealtime()+10000;next(choice) }
                }
            }
        }
        fun runStep(){
            if(!valid())return
            if(!working){working=true;show("working")}
            WebClient.send(owner,request,::valid){data,image->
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
                if(error.isNotEmpty())return@send fail(error,data.optInt("http"))
                when(data.optString("ask")){
                    "site"->{
                        ask("site",guide.t("Share this site's content with the current model?","允许将此站点内容发送给当前模型？")){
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
                            return@ask
                        }
                        WebClient.send(owner,command("resume"),::valid){result,_->
                            if(result.has("error"))fail("stale") else {
                                show("ready");guide.finish(reply.put("status","userReported").put("userReported",true))
                            }
                        }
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
