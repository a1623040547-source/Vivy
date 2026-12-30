package app.vivy.android

import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** One immutable, explicitly reviewed Health Connect aggregation. */
internal class StepWindow private constructor(val source:String, val start:Long, val end:Long, val request:Boolean) {
    companion object {
        private const val HISTORY = 30L * 86400000L
        private val sourceId = Regex("[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+")
        private val keys = setOf("source","startMs","endMs","requestPermission")
        fun parse(input:JSONObject, now:Long):StepWindow? {
            if(input.keys().asSequence().any { it !in keys }) return null
            val source = input.opt("source") as? String ?: return null
            if(source.length>255 || (source!="android" && !sourceId.matches(source))) return null
            fun millis(key:String):Long? = when(val n=input.opt(key)){
                is Long -> n
                is Int -> n.toLong()
                else -> null
            }
            val start=millis("startMs") ?: return null
            val end=millis("endMs") ?: return null
            if(start<now-HISTORY || start>=end || end>now) return null
            if(input.has("requestPermission") && input.opt("requestPermission") !is Boolean) return null
            return StepWindow(source,start,end,input.optBoolean("requestPermission"))
        }
        fun failure(reason:String)=JSONObject().put("status","unavailable").put("reason",reason)
        fun hasData(answer:JSONObject)=answer.has("steps") || answer.optString("status")=="no_data"
    }

    fun time(ms:Long):String = DateTimeFormatter.ISO_OFFSET_DATE_TIME
        .format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))

    fun result(count:Long?, origins:Set<String>):JSONObject = when {
        count==null -> JSONObject().put("status","no_data")
        origins!=setOf(source) -> failure("source_mismatch")
        count<0 -> failure("invalid_measure")
        else -> JSONObject().put("status","ok").put("steps",count).put("unit","count")
    }
}
