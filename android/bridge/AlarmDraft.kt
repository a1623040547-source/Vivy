package app.vivy.android

import org.json.JSONObject

/** Only the clock knows whether an alarm was saved. */
internal object AlarmDraft {
    fun blocked(reason:String)=JSONObject().put("status","unavailable").put("reason",reason).put("retryable",false)

    fun status(allowed:Boolean, handler:Boolean)=when {
        !allowed -> blocked("system_restricted")
        !handler -> blocked("no_handler")
        else -> JSONObject().put("status","available").put("requiresUserAction",true).put("saveReceipt",false)
    }

    fun unknown()=blocked("launch_unknown").put("saveStatus","unknown").put("nextAction","check_clock")

    fun request(input:JSONObject, availability:()->JSONObject, confirm:(String)->JSONObject?,
                open:(Int,Int)->JSONObject?):JSONObject {
        fun integer(value:Any?, max:Long):Int? =
            if(value is Int || value is Long) (value as Number).toLong().takeIf { it in 0L..max }?.toInt() else null
        val hour=integer(input.opt("hour"),23)
        val minute=integer(input.opt("minute"),59)
        if(input.length()!=2 || hour==null || minute==null) return blocked("invalid_alarm_time")
        val state=availability()
        if(state.optString("status")!="available") return state
        confirm(java.lang.String.format(java.util.Locale.ROOT,"%02d:%02d",hour,minute))?.let { return it }
        return open(hour,minute) ?: JSONObject().put("status","launch_requested")
            .put("saveStatus","unknown").put("nextAction","check_clock").put("retryable",false)
    }
}
