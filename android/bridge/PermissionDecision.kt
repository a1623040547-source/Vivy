package app.vivy.android

internal object PermissionDecision {
    // Fixed vocabulary only. Provider strings, coordinates and user content are never logged.
    fun locationOutcome(found:Boolean, state:String, reason:String):String {
        if(found) return "fix"
        return when(reason) {
            "timeout","stale","stale_or_inaccurate","invalid_time","invalid_accuracy","invalid_max_age","location_disabled","scope_changed",
            "no_location_service","foreground_required","no_eligible_provider","provider_rejected",
            "provider_restricted","permission_changed","system_restricted","interrupted" -> reason
            else -> when(state) {
                "pending","first_request","retry_allowed","denied","dismissed_or_blocked",
                "interrupted","settings_required","already_requested" -> state
                else -> "no_fix"
            }
        }
    }

    fun recipient(unread:Boolean, recorded:String?, current:String) =
        unread && recorded==current && current.isNotBlank()

    fun confirmed(ownUnreadReceipt:Boolean, result:String?, grantedNow:Boolean) =
        ownUnreadReceipt && result=="granted" && grantedNow

    fun next(state:String) = when(state) {
        "settings_required" -> "Android cannot show another request. Stop this step. If the user chooses to change access, explain which permission in App info > Permissions."
        "denied","dismissed_or_blocked","already_requested","interrupted","changed" -> "Stop this step. Do not request again."
        "pending" -> "Wait for the original decision. Do not request again."
        else -> ""
    }

    fun canResumePermission(ownReceipt:Boolean, samePage:Boolean, pauses:Long) =
        ownReceipt && samePage && pauses in 0L..1L

    fun outcome(result:Int?, granted:Boolean, before:Boolean, after:Boolean) = when {
        result==null -> "interrupted"
        result==0 && granted -> "granted"
        result==0 || granted -> "changed"
        after -> "denied"
        before -> "settings_required"
        else -> "dismissed_or_blocked"
    }

    // A negative callback alone cannot prove that Android showed a dialog.
    fun notificationState(state:String, previous:String, rationale:Boolean, sinceRequestMs:Long) =
        if(state=="retry_allowed" && previous=="dismissed_or_blocked" && !rationale && sinceRequestMs in 0L..120000L)
            "dismissed_or_blocked" else state

    fun dispatch(requested:Boolean, submitted:Boolean, failed:Boolean) = when {
        !requested -> "status_only"
        failed -> "dispatch_failed"
        submitted -> "submitted"
        else -> "not_submitted"
    }

    fun state(granted:Boolean, visible:Boolean, busy:Boolean, previous:String, rationale:Boolean, same:Boolean) = when {
        granted -> "granted"
        !visible -> "foreground_required"
        busy -> "pending"
        !rationale && previous in listOf("settings_required","denied") -> "settings_required"
        same && previous.isNotEmpty() -> "already_requested"
        rationale || previous.isNotEmpty() -> "retry_allowed"
        else -> "first_request"
    }
}
