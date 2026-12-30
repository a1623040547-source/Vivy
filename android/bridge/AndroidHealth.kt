package app.vivy.android

import android.app.AlertDialog
import android.health.connect.*
import android.health.connect.datatypes.DataOrigin
import android.health.connect.datatypes.StepsRecord
import android.os.OutcomeReceiver
import android.os.SystemClock
import android.view.WindowManager
import org.json.JSONObject
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** No automatic access to health data, even with an existing Android grant. */
internal object AndroidHealth {
    const val READ = "android.permission.health.READ_STEPS"
    fun allowed(host:Main) = host.checkSelfPermission(READ)==android.content.pm.PackageManager.PERMISSION_GRANTED

    fun review(host:Main,scope:AndroidEnvironment.Scope,query:StepWindow):JSONObject? {
        val accepted=CompletableFuture<Boolean>()
        if(AndroidEnvironment.onMain { scope.authorized() && host.task.optBoolean("healthDeclined") })
            return JSONObject().put("status","declined")
        val dialog=AndroidEnvironment.onMain {
            val screen=scope.current()?.permissionWindow() ?: return@onMain null
            val modal=AlertDialog.Builder(screen)
                .setTitle(R.string.vi_steps_title)
                .setMessage(screen.getString(R.string.vi_steps_review,query.source,
                    query.time(query.start),query.time(query.end)))
                .setNegativeButton(R.string.vi_cancel,null)
                .setPositiveButton(R.string.vi_steps_share) { _,_ -> accepted.complete(scope.current()!=null) }
                .setOnDismissListener { accepted.complete(false) }.create()
            modal.window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            modal.show()
            modal
        } ?: return StepWindow.failure("foreground_required")
        return try {
            val until=SystemClock.elapsedRealtime()+90000
            while(!accepted.isDone) {
                if(SystemClock.elapsedRealtime()>=until) return StepWindow.failure("review_timeout")
                if(!AndroidEnvironment.onMain { scope.current()!=null }) return StepWindow.failure("scope_changed")
                Thread.sleep(150)
            }
            if(accepted.get()) null else {
                AndroidEnvironment.onMain { if(scope.current()!=null) host.task.put("healthDeclined",true) }
                JSONObject().put("status","declined")
            }
        } finally {
            accepted.cancel(false)
            android.os.Handler(android.os.Looper.getMainLooper()).post { if(dialog.isShowing) dialog.dismiss() }
        }
    }

    // Loaded only after the platform and declared permission checks on Android 14+.
    @android.annotation.TargetApi(34)
    internal object Api34 {
        fun aggregate(host:Main,scope:AndroidEnvironment.Scope,q:StepWindow):JSONObject {
            val pending=CompletableFuture<JSONObject>()
            fun blocked() = when {
                scope.current()==null -> StepWindow.failure("scope_changed")
                !allowed(host) -> StepWindow.failure("permission_changed")
                else -> null
            }
            try {
                AndroidEnvironment.onMain {
                    blocked()?.let { pending.complete(it);return@onMain }
                    val manager=host.getSystemService(HealthConnectManager::class.java)
                    if(manager==null){pending.complete(StepWindow.failure("health_connect"));return@onMain}
                    val range=TimeInstantRangeFilter.Builder()
                        .setStartTime(java.time.Instant.ofEpochMilli(q.start))
                        .setEndTime(java.time.Instant.ofEpochMilli(q.end)).build()
                    val metric=StepsRecord.STEPS_COUNT_TOTAL
                    val request=AggregateRecordsRequest.Builder<Long>(range)
                        .addDataOriginsFilter(DataOrigin.Builder().setPackageName(q.source).build())
                        .addAggregationType(metric).build()
                    manager.aggregate(request,host.mainExecutor,
                        object:OutcomeReceiver<AggregateRecordsResponse<Long>,HealthConnectException>{
                            override fun onResult(result:AggregateRecordsResponse<Long>) {
                                if(pending.isDone) return
                                try {
                                    blocked()?.let { pending.complete(it);return }
                                    val count=result.get(metric)
                                    val origins=if(count==null) emptySet() else result.getDataOrigins(metric).map { it.packageName }.toSet()
                                    pending.complete(q.result(count,origins))
                                } catch(_:RuntimeException){pending.complete(StepWindow.failure("platform_failure"))}
                            }
                            override fun onError(error:HealthConnectException) {
                                pending.complete(StepWindow.failure(when(error.errorCode){
                                    HealthConnectException.ERROR_SECURITY -> "access_denied"
                                    HealthConnectException.ERROR_RATE_LIMIT_EXCEEDED -> "rate_limited"
                                    HealthConnectException.ERROR_UNSUPPORTED_OPERATION -> "unsupported_operation"
                                    else -> "platform_failure"
                                }))
                            }
                        })
                }
                return pending.get(15,TimeUnit.SECONDS)
            } catch(_:TimeoutException){return StepWindow.failure("timeout")}
              catch(e:java.util.concurrent.ExecutionException){
                return StepWindow.failure(if(e.cause is SecurityException) "access_denied" else "platform_failure")
            } finally { pending.cancel(false) }
        }
    }
}
