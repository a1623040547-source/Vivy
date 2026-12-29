package app.vivy.android

internal object PermissionDecision {
    fun recipient(unread:Boolean, recorded:String?, current:String) =
        unread && recorded==current && current.isNotBlank()

    fun canResumeLocation(ownReceipt:Boolean, samePage:Boolean, pauses:Long) =
        ownReceipt && samePage && pauses in 0L..1L

    fun outcome(result:Int?, granted:Boolean, before:Boolean, after:Boolean) = when {
        result==null -> "interrupted"
        result==0 && granted -> "granted"
        result==0 || granted -> "changed"
        after -> "denied"
        before -> "settings_required"
        else -> "dismissed_or_blocked"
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
