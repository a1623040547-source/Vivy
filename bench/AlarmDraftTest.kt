package app.vivy.android

import org.json.JSONObject

fun main() {
    var prompts=0
    var launches=0
    val ok=AlarmDraft.status(true,true)
    val input=JSONObject().put("hour",7).put("minute",5L)
    fun run(args:JSONObject=input,state:JSONObject=ok,review:JSONObject?=null,
            dispatch:JSONObject?=null,expected:String="07:05")=
        AlarmDraft.request(args,{state},{time -> check(time==expected); prompts++; review}) { h,m ->
            check(h==args.getInt("hour") && m==args.getInt("minute"))
            if(dispatch==null) launches++
            dispatch
        }
    for(bad in listOf(-1,24,4294967296L,1.2,"7",true,JSONObject.NULL))
        check(run(JSONObject().put("hour",bad).put("minute",0)).getString("reason")=="invalid_alarm_time")
    for(bad in listOf(JSONObject(),JSONObject("{hour:1}"),JSONObject("{hour:1,minute:60}"),
            JSONObject("{hour:1,minute:0,skipUI:true}")))
        check(run(bad).getString("reason")=="invalid_alarm_time")
    check(run(state=AlarmDraft.status(true,false)).getString("reason")=="no_handler")
    check(run(state=AlarmDraft.status(false,true)).getString("reason")=="system_restricted")
    check(prompts==0)
    check(run(review=JSONObject("{status:declined}")).getString("status")=="declined")
    check(run(review=AlarmDraft.blocked("review_timeout")).getString("reason")=="review_timeout")
    check(run(dispatch=AlarmDraft.blocked("scope_changed")).getString("reason")=="scope_changed")
    check(run(dispatch=AlarmDraft.blocked("no_handler")).getString("reason")=="no_handler")
    check(run(dispatch=AlarmDraft.unknown()).getString("saveStatus")=="unknown")
    check(launches==0)
    for(result in listOf(run(),run(JSONObject("{hour:16,minute:0}"),expected="16:00"),run(JSONObject("{hour:0,minute:0}"),expected="00:00"),
            run(JSONObject("{hour:23,minute:59}"),expected="23:59"))) {
        check(result.getString("status")=="launch_requested" && result.getString("saveStatus")=="unknown")
        check(!result.getBoolean("retryable") && !result.has("saved"))
    }
    check(launches==4)
    println("Alarm draft: strict local times, missing clock, restrictions, review, cancellation, stale scope and unknown save passed")
}
