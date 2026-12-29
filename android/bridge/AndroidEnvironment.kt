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
    fun run(host:Main,args:JSONObject):JSONObject{
        fun reject(reason:String)=JSONObject().put("status","unavailable").put("reason",reason)
        val key=args.optString("operation")
        if(key !in entries)return reject("unknown_operation")
        if(!host.access.automatic() || host.task.optBoolean("readOnly") ||
            host.task.optBoolean("planMode") || host.task.optBoolean("draftQuestion"))return reject("task_access")
        val target=if(key in setOf("location.current","location.status","location.request","apps.open","sensors.read")){
            val window=java.util.concurrent.FutureTask<Main?>{host.deviceWindow()}
            android.os.Handler(android.os.Looper.getMainLooper()).post(window)
            window.get(3,java.util.concurrent.TimeUnit.SECONDS) ?:return reject("foreground_required")
        }else host
        if(key=="location.request"){
            val job=host.task.optString("taskId")
            val ask=java.util.concurrent.FutureTask<Boolean>{
                if(host.deviceWindow()!==target || !host.access.automatic() || host.task.optString("taskId")!=job)false
                else {target.askLocation();true}
            }
            android.os.Handler(android.os.Looper.getMainLooper()).post(ask)
            return if(ask.get(3,java.util.concurrent.TimeUnit.SECONDS))JSONObject().put("status","requested")
                else reject("foreground_required")
        }
        val name="android.$key"
        val input=args.optJSONObject("inputs") ?: JSONObject()
        return AndroidLocal.call(target,name,input) ?: AndroidDevices.call(target,name,input)
            ?: AndroidSurfaces.call(host,name,input) ?: reject("unsupported")
    }
}
