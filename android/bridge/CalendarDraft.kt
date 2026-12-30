package app.vivy.android

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.CalendarContract
import org.json.JSONObject

/** A timed event offered to a calendar editor. No calendar provider access or save receipt. */
internal object CalendarDraft {
    private fun time(value: Any?): Long? = when (value) {
        is Long -> value
        is Int -> value.toLong()
        else -> null
    }?.takeIf { it in 1L..253402300799999L }

    fun request(input: JSONObject, open: (String, Long, Long) -> Boolean): JSONObject {
        fun reject(reason: String) = JSONObject().put("status","unavailable").put("reason",reason)
        val title = (input.opt("title") as? String)?.trim()
        val start = time(input.opt("startMs"))
        val end = time(input.opt("endMs"))
        if (input.length() != 3 || title.isNullOrEmpty() || title.length > 256 ||
            title.any { it.isISOControl() } || start == null || end == null || start >= end)
            return JSONObject().put("status","error").put("reason","invalid_calendar_draft")
        return try {
            if (!open(title,start,end)) reject("foreground_required")
            else JSONObject().put("status","launch_requested").put("requiresUserAction",true)
                .put("saveStatus","unknown")
        } catch (_: ActivityNotFoundException) {
            reject("no_handler")
        } catch (_: SecurityException) {
            reject("system_restricted")
        }
    }

    fun open(target: Context, title: String, start: Long, end: Long) {
        target.startActivity(Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
            .putExtra(CalendarContract.Events.TITLE, title)
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, start)
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, end)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
