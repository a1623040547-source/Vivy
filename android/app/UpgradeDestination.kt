package app.vivy.android

import android.content.Context
import android.content.Intent
import org.json.JSONObject

/** A return address only. No installer decision, prompt or task may be replayed from here. */
internal object UpgradeDestination {
    private const val KEY="paused"
    private fun storage(a:Main)=a.getSharedPreferences("update_destination",Context.MODE_PRIVATE)
    private fun mount(a:Main)=SessionLog.id(a.space.currentProject().ifBlank { "chat/"+a.thread })

    // A foreground process can disappear without onPause. Ignore teardown after onStop.
    fun pageChanged(a:Main) {
        if(a.visible()) pause(a)
    }

    @JvmStatic fun pause(a:Main) {
        if(a.recoveryThread!=null || a.live==null || a.live.trial)return
        val page=a.pages.top
        val id=page?.takeIf { it.active && it.isShowing }?.applicationId
        val address=if(id.isNullOrBlank())null else runCatching {
            JSONObject().put("build",a.versions.code).put("thread",a.thread)
                .put("mount",mount(a)).put("application",id).toString()
        }.getOrNull()
        storage(a).edit().putString(KEY,address).apply()
    }

    @JvmStatic fun resume(a:Main,explicit:Boolean) {
        if(a.recoveryThread!=null || !a.visible() || a.live==null)return
        val pref=storage(a)
        val value=pref.getString(KEY,null) ?: return
        if(a.pages.active) {
            pageChanged(a)
            return
        }
        pref.edit().remove(KEY).apply()
        if(explicit || a.live.trial || a.permissionWindow()?.intent?.action!=Intent.ACTION_MAIN)return
        runCatching {
            val address=JSONObject(value)
            if(address.getLong("build") !in 1L until a.versions.code ||
                address.getString("thread")!=a.thread || address.getString("mount")!=mount(a))return
            RoomOutcome.openApplication(a,address.getString("application"))
        }.onFailure { a.startupEvent("worker","error") }
    }
}
