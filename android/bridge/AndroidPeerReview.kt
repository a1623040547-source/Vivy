package app.vivy.android

import android.app.AlertDialog
import android.content.Intent
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** Review a single unlinked text envelope on the originating room window only. */
internal object AndroidPeerReview {
    fun review(host:Main, scope:AndroidEnvironment.Scope, summary:String,
               binding:DeviceAuthorization.Window):JSONObject {
        fun result(status:String,reason:String)=JSONObject().put("status",status)
            .put("reason",reason).put("retryable",false)
        val stale=result("unavailable","room_changed")
        val task=host.task
        fun active()=host.running && host.task===task && !task.optBoolean("manual") &&
            scope.current()?.let { it!==host && it.access.full() }==true && binding.ready()
        val decision=CompletableFuture<String>()
        val note=PeerDraft.create(summary)
        val main=Handler(Looper.getMainLooper())
        var dialog:AlertDialog?=null
        try {
            val shown=AndroidEnvironment.onMain {
                if(!active() || task.optBoolean("handoffReviewed") || decision.isDone) return@onMain false
                val screen=scope.current()?.permissionWindow() ?: return@onMain false
                if(!screen.hasWindowFocus()) return@onMain false
                task.put("handoffReviewed",true)
                dialog=AlertDialog.Builder(screen)
                    .setTitle(R.string.vi_peer_summary)
                    .setMessage(summary)
                    .setNegativeButton(R.string.vi_cancel){ _,_-> decision.complete("declined") }
                    .setPositiveButton(R.string.vi_peer_choose){ _,_->
                        decision.complete(if(active() && scope.current()?.permissionWindow()===screen)
                            "confirmed" else "room_changed")
                    }
                    .setOnDismissListener { decision.complete("review_interrupted") }.show()
                true
            }
            if(!shown) return result("unavailable","foreground_review_unavailable")
            val until=android.os.SystemClock.elapsedRealtime()+90000
            while(!decision.isDone) {
                if(android.os.SystemClock.elapsedRealtime()>=until) return result("unavailable","review_timeout")
                if(!AndroidEnvironment.onMain { active() }) return stale
                Thread.sleep(150)
            }
            if(android.os.SystemClock.elapsedRealtime()>=until) return result("unavailable","review_timeout")
            when(val outcome=decision.get(1,TimeUnit.SECONDS)) {
                "confirmed" -> return AndroidEnvironment.onMain {
                    if(!active()) return@onMain stale
                    val screen=scope.current()?.permissionWindow() ?: return@onMain stale
                    val share=Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,note.wire())
                    screen.startActivity(Intent.createChooser(share,null))
                    result("launch_requested","delivery_unconfirmed").put("draftId",note.id())
                        .put("requiresUserAction",true)
                }
                "declined" -> return result("declined","user_cancelled")
                else -> return result("unavailable",outcome)
            }
        } catch(e:InterruptedException) {
            Thread.currentThread().interrupt()
            return stale
        } catch(_:Exception) {
            return result("unavailable","handoff_unconfirmed")
        } finally {
            decision.cancel(false)
            main.post { dialog?.dismiss() }
        }
    }
}
