package app.vivy.android

import org.json.JSONObject

/** One in-memory preview. Its binding never leaves the originating host. */
internal class PeerSummary private constructor(
    val text:String, private val thread:String, private val job:String, private val seq:Int,
    private val project:String, val path:String, private val revision:String,
    private val generation:Int, private val epoch:Long, private val requirement:String
) {
    companion object {
        fun summary(inputs:JSONObject):String? =
            (inputs.opt("summary") as? String)?.takeIf { inputs.length()==1 && PeerDraft.valid(it) }

        fun source(task:JSONObject?,thread:String,project:String):String {
            if(task==null || thread.isEmpty() || project.isEmpty() || task.optString("thread")!=thread ||
                task.optString("targetId")!=project || task.optString("taskId").isEmpty() ||
                task.optBoolean("manual") || task.optBoolean("reviewOnly") || task.has("scheduledBy") ||
                task.has("reviewOf") || task.has("roomOwner") || task.has("roomTarget") ||
                task.optBoolean("roomForeground")) return ""
            return task.optString("requirement")
        }

        fun prepare(text:String,thread:String,task:JSONObject,seq:Int,target:JSONObject,
                    generation:Int,epoch:Long,visible:String):PeerSummary? {
            val project=target.optString("id")
            val path=target.optString("path")
            val revision=target.optString("revision")
            if(!PeerDraft.valid(text) || path.isEmpty() || revision.isEmpty() || target.optBoolean("unavailable") ||
                seq<=0 || visible.isBlank() || visible!=source(task,thread,project)) return null
            return PeerSummary(text,thread,task.getString("taskId"),seq,project,path,revision,generation,epoch,visible)
        }
    }

    fun matches(chat:String,task:JSONObject?,turn:Int,target:JSONObject,space:Int,access:Long):Boolean =
        task!=null && !task.optBoolean("userStopped") && !task.optBoolean("readOnly") &&
        chat==thread && task.optString("taskId")==job && turn==seq && space==generation && access==epoch &&
        !target.optBoolean("unavailable") && project==target.optString("id") && path==target.optString("path") &&
        revision==target.optString("revision") && requirement==source(task,chat,project)
}
