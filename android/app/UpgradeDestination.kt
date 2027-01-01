package app.vivy.android

import android.content.Context
import android.content.Intent
import org.json.JSONObject

/** A return address only. No installer decision, prompt or task may be replayed from here. */
internal object UpgradeDestination {
    private const val KEY="paused"
    private fun storage(a:Main)=a.getSharedPreferences("update_destination",Context.MODE_PRIVATE)
    fun mount(a:Main)=SessionLog.id(a.space.currentProject().ifBlank { "chat/"+a.thread })

    // A foreground process can disappear without onPause. Ignore teardown after onStop.
    fun pageChanged(a:Main) {
        if(a.visible()) save(a,true)
    }

    @JvmStatic fun pause(a:Main) = save(a,false)

    // Only an interrupted foreground page can reopen at the same build.
    // A normal pause still records the address for package replacement.
    private fun save(a:Main,foreground:Boolean) {
        if(a.recoveryThread!=null || a.live==null || a.live.trial)return
        val page=a.pages.top
        val id=page?.takeIf { it.active && it.isShowing }?.applicationId
        val address=if(id.isNullOrBlank())null else runCatching {
            JSONObject().put("build",a.versions.code).put("thread",a.thread)
                .put("mount",mount(a)).put("application",id)
                .put("foreground",foreground).put("visit",java.util.UUID.randomUUID().toString()).toString()
        }.getOrNull()
        storage(a).edit().putString(KEY,address).apply()
    }

    @JvmStatic fun resume(a:Main,explicit:Boolean) {
        if(a.recoveryThread!=null || !a.visible() || a.live==null)return
        if(a.pages.active) {
            pageChanged(a)
            return
        }
        val pref=storage(a)
        val value=pref.getString(KEY,null) ?: return
        restore(a,value,explicit,true)
    }

    private fun restore(a:Main,value:String,explicit:Boolean,retry:Boolean) {
        val pref=storage(a)
        // Opening a page may itself save a newer return address.
        fun discard() {
            if(pref.getString(KEY,null)==value)pref.edit().remove(KEY).apply()
        }
        if(explicit || a.live.trial)return discard()
        val launch = a.permissionWindow()?.intent ?: return discard()
        // Android may recreate the foreground task after package replacement without MAIN.
        val restartFlags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        if(launch.data!=null || launch.clipData!=null || launch.extras!=null)return discard()
        val replacement = launch.action == null && (launch.flags and restartFlags) == restartFlags
        val direct = launch.action == null && launch.flags == Intent.FLAG_ACTIVITY_NEW_TASK
        runCatching {
            val address=JSONObject(value)
            val from=address.getLong("build")
            val current=a.versions.code.toLong()
            val interrupted=from==current && address.optBoolean("foreground")
            if(launch.action!=Intent.ACTION_MAIN && !replacement && !(direct && interrupted))return discard()
            if((!interrupted && from !in 1L until current) ||
                address.getString("thread")!=a.thread || address.getString("mount")!=mount(a))return discard()
            if(RoomOutcome.openApplication(a,address.getString("application"))) discard()
            else if(retry) a.retryRoomReturn {
                if(a.visible() && a.live!=null && a.recoveryThread==null && !a.pages.active &&
                    pref.getString(KEY,null)==value)
                    restore(a,value,false,false)
            } else {
                discard()
                a.startupEvent("worker","error")
            }
        }.onFailure { discard(); a.startupEvent("worker","error") }
    }
}
