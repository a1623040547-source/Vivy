package app.vivy.android

import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import android.provider.AlarmClock
import org.json.JSONObject
import java.util.concurrent.CompletableFuture

internal object AndroidAlarm {
    fun status(host:Main):JSONObject = try {
        val allowed=host.checkSelfPermission(android.Manifest.permission.SET_ALARM)==PackageManager.PERMISSION_GRANTED
        val handler=allowed && host.packageManager.queryIntentActivities(
            Intent(AlarmClock.ACTION_SET_ALARM),PackageManager.MATCH_DEFAULT_ONLY).any {
            val info=it.activityInfo
            info.exported && info.enabled && (info.permission.isNullOrEmpty() ||
                host.checkSelfPermission(info.permission)==PackageManager.PERMISSION_GRANTED)
        }
        AlarmDraft.status(allowed,handler)
    } catch (_:SecurityException) { AlarmDraft.blocked("system_restricted") }

    fun request(host:Main,scope:AndroidEnvironment.Scope,input:JSONObject):JSONObject = try {
        AlarmDraft.request(input,{status(host)},{time -> review(host,scope,time)}) { hour,minute ->
            AndroidEnvironment.onMain {
                val screen=scope.current()?.permissionWindow() ?: return@onMain AlarmDraft.blocked("scope_changed")
                if(!host.running) return@onMain AlarmDraft.blocked("scope_changed")
                // Clock can immediately enable an alarm. Never skip UI or assume a save.
                try {
                    screen.startActivity(Intent(AlarmClock.ACTION_SET_ALARM)
                        .putExtra(AlarmClock.EXTRA_HOUR,hour)
                        .putExtra(AlarmClock.EXTRA_MINUTES,minute)
                        .putExtra(AlarmClock.EXTRA_SKIP_UI,false))
                    null
                } catch (_:ActivityNotFoundException) { AlarmDraft.blocked("no_handler") }
                  catch (_:SecurityException) { AlarmDraft.blocked("system_restricted") }
            }
        }
    } catch (_:java.util.concurrent.TimeoutException) { AlarmDraft.unknown() }
      catch (_:java.util.concurrent.ExecutionException) { AlarmDraft.unknown() }

    private fun review(host:Main,scope:AndroidEnvironment.Scope,time:String):JSONObject? {
        val accepted=CompletableFuture<String>()
        val until=SystemClock.elapsedRealtime()+90000
        val dialog=AndroidEnvironment.onMain {
            val screen=scope.current()?.permissionWindow() ?: return@onMain null
            if(!host.running || host.task.optBoolean("alarmDeclined")) return@onMain null
            AlertDialog.Builder(screen)
                .setTitle(screen.getString(R.string.vi_alarm_title,time))
                .setMessage(R.string.vi_alarm_review)
                .setNegativeButton(R.string.vi_cancel) { _,_ -> accepted.complete("declined") }
                .setPositiveButton(R.string.vi_alarm_confirm) { _,_ ->
                    accepted.complete(if(scope.current()?.permissionWindow()===screen) "confirmed" else "scope_changed")
                }
                .setOnDismissListener { accepted.complete("review_interrupted") }.show()
        } ?: return if(host.task.optBoolean("alarmDeclined")) declined() else AlarmDraft.blocked("foreground_required")
        try {
            while(!accepted.isDone) {
                if(SystemClock.elapsedRealtime()>=until) return AlarmDraft.blocked("review_timeout")
                if(!AndroidEnvironment.onMain { host.running && scope.current()!=null })
                    return AlarmDraft.blocked("scope_changed")
                Thread.sleep(150)
            }
            if(SystemClock.elapsedRealtime()>=until) return AlarmDraft.blocked("review_timeout")
            when(val decision=accepted.get()) {
                "confirmed" -> return null
                "declined" -> Unit
                else -> return AlarmDraft.blocked(decision)
            }
            AndroidEnvironment.onMain { if(scope.authorized()) host.task.put("alarmDeclined",true) }
            return declined()
        } finally {
            accepted.cancel(false)
            android.os.Handler(android.os.Looper.getMainLooper()).post { if(dialog.isShowing) dialog.dismiss() }
        }
    }

    private fun declined()=JSONObject().put("status","declined").put("retryable",false)
}
