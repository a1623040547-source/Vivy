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
                .put("saveStatus","unknown").put("nextAction","review_and_save_in_calendar")
        } catch (_: ActivityNotFoundException) {
            reject("no_handler")
        } catch (_: SecurityException) {
            reject("system_restricted")
        }
    }

    private fun editor() = Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)

    fun status(context: Context, read: JSONObject): JSONObject {
        // Package visibility can hide a handler even when dispatch works.
        val visible = editor().resolveActivity(context.packageManager) != null
        return JSONObject().put("status", "available").put("scope", "calendar_capabilities")
            .put("editor", if (visible) "advertised" else "unknown")
            .put("readPermission", read).put("requiresUserAction", true)
            .put("saveReceipt", false)
    }

    fun open(target: Context, title: String, start: Long, end: Long) {
        val draft = editor()
            .putExtra(CalendarContract.Events.TITLE, title)
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, start)
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, end)
        // Keep a default editor and the real no-handler error. A system chooser owns
        // its own title so no app overlay can obscure the choice.
        val handler = draft.resolveActivity(target.packageManager)
        val launch = if (handler?.packageName == "android" &&
            target.packageManager.queryIntentActivities(draft, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY).size > 1)
            Intent.createChooser(draft, target.getText(R.string.vi_calendar_handoff))
        else draft
        target.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
