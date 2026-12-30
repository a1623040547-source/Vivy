package app.vivy.android

import org.json.JSONObject

/** Synthetic dispatch only. Run on the JVM with android.jar and an org.json implementation. */
fun main() {
    val start = 1893456000000L
    fun event() = JSONObject().put("title", " Review 🌸 ").put("startMs", start).put("endMs", start + 60000)
    var calls = 0
    val opened = CalendarDraft.request(event()) { title, from, to ->
        calls++
        check(title == "Review 🌸" && from == start && to == start + 60000)
        true
    }
    check(calls == 1 && opened.getString("status") == "launch_requested")
    check(opened.getBoolean("requiresUserAction") && opened.getString("saveStatus") == "unknown")
    check(!opened.has("title") && !opened.has("startMs") && !opened.has("endMs"))
    check(CalendarDraft.request(event()) { _,_,_ -> false }.getString("reason") == "foreground_required")
    check(CalendarDraft.request(event()) { _,_,_ -> throw SecurityException() }.getString("reason") == "system_restricted")
    for (bad in listOf(JSONObject(),event().put("title","  "),event().put("title","A".repeat(257)),
        event().put("title","a\nb"),event().put("title",42),event().put("startMs",1.1),
        event().put("startMs",start.toString()),event().put("startMs",-1),
        event().put("endMs",Long.MAX_VALUE),event().put("endMs",start),event().put("endMs",start-1),
        event().put("attendees","not supported"),event().put("allDay",true))) {
        check(CalendarDraft.request(bad) { _,_,_ -> error("unexpected dispatch") }
            .getString("reason") == "invalid_calendar_draft")
    }
    println("PASS timed draft, result privacy, foreground loss, restriction and 13 invalid inputs")
}
