package app.vivy.android

import org.json.JSONObject

/** User-authorized Android facilities. Catalog discovery does not query device data. */
internal object AndroidEnvironment {
    private val entries=mapOf(
        "apps.list" to "Visible apps only. Optional query, offset, limit.",
        "apps.open" to "Request launch in foreground for the user's chosen package. Optional web url.",
        "location.request" to "Request Android location permission for a foreground user request. Recheck status afterwards.",
        "location.status" to "Check foreground location permission and service.",
        "location.current" to "Single foreground location with age and accuracy. Optional timeoutMs.",
        "notifications.status" to "Check permission and channel for private background task outcomes.",
        "notifications.request" to "Request permission only when the user asks for task notifications. Recheck status after the system prompt.",
        "sensors.list" to "Default sensors and units.",
        "sensors.read" to "Single foreground sample. Supply sensor from sensors.list.",
        "calendar.status" to "Read permission only.",
        "media.status" to "User-driven picker capabilities.",
        "camera.status" to "Camera hardware and capture availability.",
        "health.status" to "Health Connect steps permission only.",
        "bluetooth.status" to "Adapter and connect permission. No scan.",
        "surfaces.status" to "Home widget placement and availability of system surfaces.",
        "surfaces.refresh" to "Refresh existing storage widgets without opening the app."
    )
    fun catalog(args:JSONObject):JSONObject{
        val group=args.optString("group")
        return JSONObject().put("sdk",android.os.Build.VERSION.SDK_INT)
            .put("operations",JSONObject(entries.filterKeys{group.isBlank() || it.substringBefore('.')==group}))
    }
    // Capture the originating UI on dispatch. Leaving and returning is a new visit.
    class Scope(private val host:Main,args:JSONObject) {
        private val key=args.optString("operation")
        private val job=host.task.optString("taskId")
        private val thread=host.thread
        private val epoch=host.access.epoch()
        private val window=host.deviceWindow()
        private val visit=window?.foregroundEpoch
        private val page=window?.pages?.generation
        private fun authorized()=host.access.automatic() && host.access.epoch()==epoch &&
            host.thread==thread && host.task.optString("taskId")==job
        fun current():Main?=window?.takeIf { authorized() && it.visible() &&
            host.deviceWindow()===it && it.foregroundEpoch==visit && it.pages.generation==page &&
            (it!==host || !it.pages.active) }
        fun publish(answer:JSONObject):JSONObject {
            val sample=key=="location.current" || key=="location.status" || key=="sensors.read"
            return if(!authorized() || (sample && current()==null))
                JSONObject().put("status","unavailable").put("reason","scope_changed")
            else answer
        }
    }
    private fun <T> onMain(block:()->T):T {
        val task=java.util.concurrent.FutureTask<T>{block()}
        android.os.Handler(android.os.Looper.getMainLooper()).post(task)
        try { return task.get(3,java.util.concurrent.TimeUnit.SECONDS) }
        finally { task.cancel(false) }
    }
    fun run(host:Main,args:JSONObject,scope:Scope):JSONObject{
        fun reject(reason:String)=JSONObject().put("status","unavailable").put("reason",reason)
        val key=args.optString("operation")
        if(key !in entries)return reject("unknown_operation")
        if(!host.access.automatic() || host.task.optBoolean("readOnly") ||
            host.task.optBoolean("planMode") || host.task.optBoolean("draftQuestion"))return reject("task_access")
        val name="android.$key"
        val input=args.optJSONObject("inputs") ?: JSONObject()
        if(key=="notifications.status" || key=="notifications.request"){
            val state=TaskNotifications.status(host)
            if(key=="notifications.status" || state.optString("status")!="permission_required")return state
            return onMain {
                val target=scope.current() ?:return@onMain reject("foreground_required")
                target.askNotifications()
                JSONObject().put("status","requested")
            }
        }
        if(key=="location.request")return onMain {
            val target=scope.current() ?:return@onMain reject("foreground_required")
            target.askLocation()
            JSONObject().put("status","requested")
        }
        val target=if(key.startsWith("location.") || key=="sensors.read" || key=="apps.open"){
            onMain {scope.current()} ?:return reject("foreground_required")
        }else host
        return AndroidLocal.call(target,name,input) { intent ->
            onMain {
                if(scope.current()!==target) false
                else {target.startActivity(intent); true}
            }
        } ?: AndroidDevices.call(target,name,input)
            ?: AndroidSurfaces.call(host,name,input) ?: reject("unsupported")
    }
}
