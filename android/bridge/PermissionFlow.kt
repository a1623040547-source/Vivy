package app.vivy.android

import android.Manifest.permission.*
import android.content.Context
import android.os.Build
import org.json.JSONObject
import java.util.concurrent.CountDownLatch

/** The main thread owns the ledger. Only Android's current permission grants access. */
internal object PermissionFlow {
    private const val FILE = "android-permission-results"
    private val kinds = listOf("notifications", "location", "health")
    private var wait: CountDownLatch? = null

    private fun permission(kind:String) = when(kind) {
        "notifications" -> POST_NOTIFICATIONS
        "location" -> ACCESS_COARSE_LOCATION
        "health" -> AndroidHealth.READ
        else -> error("unknown permission")
    }

    private fun granted(c:Context, kind:String) =
        (kind=="notifications" && Build.VERSION.SDK_INT<33) ||
            c.checkSelfPermission(permission(kind))==android.content.pm.PackageManager.PERMISSION_GRANTED ||
            (kind=="location" && c.checkSelfPermission(ACCESS_FINE_LOCATION)==android.content.pm.PackageManager.PERMISSION_GRANTED)

    private fun owner(host:Main) = org.json.JSONArray().put(host.thread).put(host.task.optString("taskId")).toString()

    class Attempt(val answer:JSONObject, val signal:CountDownLatch?=null, val failed:Boolean=false)

    fun inspect(host:Main, screen:ShellActivity?, kind:String, request:Boolean):Attempt {
        val c=screen ?: host
        val prefs=c.getSharedPreferences(FILE,0)
        val answer=if(kind=="notifications") TaskNotifications.status(c) else JSONObject()
            .put("status",if(granted(c,kind)) "granted" else "permission_required")
        val previous=prefs.getString("$kind.result","")!!
        val rationale=!granted(c,kind) && screen?.shouldShowRequestPermissionRationale(permission(kind))==true
        val same=prefs.getString("$kind.owner","")==owner(host)
        val now=System.currentTimeMillis()
        val busy=kinds.any { prefs.getInt("$it.code",0)!=0 &&
            now-prefs.getLong("$it.at",0) in 0L..120000L }
        val current=PermissionDecision.state(granted(c,kind),screen!=null,busy,previous,rationale,same)
        val state=if(kind=="notifications") PermissionDecision.notificationState(current,previous,rationale,now-prefs.getLong("$kind.at",0)) else current
        answer.put("permissionState",state)
        if(!request || state !in listOf("first_request","retry_allowed")) return Attempt(answer)
        val window=checkNotNull(screen)
        val code=31000+(prefs.getInt("sequence",0)+1)%30000
        val signal=CountDownLatch(1)
        val edit=prefs.edit()
        for(k in kinds) edit.remove("$k.code")
        edit.putInt("sequence",code-31000).putInt("$kind.code",code).putLong("$kind.at",now)
            .putString("$kind.owner",owner(host)).putBoolean("$kind.rationale",rationale)
            .putString("$kind.result","interrupted").remove("$kind.unread").apply()
        wait=signal
        try {
            window.requestPermissions(arrayOf(permission(kind)),code)
        } catch(_:RuntimeException) {
            complete(window,code,emptyArray(),intArrayOf())
            return Attempt(answer,signal,failed=true)
        }
        return Attempt(JSONObject().put("status","requested").put("permissionState","pending"),signal)
    }

    @JvmStatic fun complete(screen:ShellActivity,code:Int,permissions:Array<out String>,results:IntArray) {
        if(code !in 31000..60999)return
        val prefs=screen.getSharedPreferences(FILE,0)
        val kind=kinds.singleOrNull { prefs.getInt("$it.code",0)==code } ?: return
        val name=permission(kind)
        val i=permissions.indexOf(name)
        if(permissions.isNotEmpty() && i<0)return
        val outcome=PermissionDecision.outcome(results.getOrNull(i),granted(screen,kind),
            prefs.getBoolean("$kind.rationale",false),screen.shouldShowRequestPermissionRationale(name))
        prefs.edit().remove("$kind.code").putString("$kind.result",outcome)
            .putBoolean("$kind.unread",true).apply()
        wait?.countDown()
        wait=null
    }

    fun returnedTo(host:Main, kind:String):Boolean {
        val prefs=host.getSharedPreferences(FILE,0)
        return PermissionDecision.recipient(prefs.getBoolean("$kind.unread",false),
            prefs.getString("$kind.owner",""),owner(host))
    }

    // A cancellation racing with a Settings grant must not authorize the pending read.
    fun confirmed(host:Main,kind:String) = PermissionDecision.confirmed(
        returnedTo(host,kind),host.getSharedPreferences(FILE,0).getString("$kind.result",""),granted(host,kind))

    // Called only after Commands and Scope have both revalidated the recipient.
    fun deliver(host:Main,kind:String,answer:JSONObject):JSONObject {
        val prefs=host.getSharedPreferences(FILE,0)
        if(returnedTo(host,kind)){
            val result=prefs.getString("$kind.result","")
            prefs.edit().remove("$kind.unread").apply()
            val available=granted(host,kind)
            answer.put("permissionReceipt",result).put("permissionGrantedNow",available)
                .put("permissionState",if(result=="granted" && !available) "changed" else result)
        }
        PermissionDecision.next(answer.optString("permissionState")).takeIf { it.isNotEmpty() }?.let {
            answer.put("next",it).put("retryable",false)
        }
        return answer
    }
}
