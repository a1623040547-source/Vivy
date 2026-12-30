package app.vivy.android

import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.ConcurrentModificationException

/** Private, one active chain per task. No program source or grants in the conversation. */
internal class RoutineProgress(dir: File, task: JSONObject, call: JSONObject, private val origin: String) {
    private val identity = JSONArray().apply {
        for (key in listOf("thread", "taskId", "targetId")) put(task.getString(key))
        for (key in listOf("binding", "operation", "chainId")) put(call.getString(key))
        put(origin)
    }.toString()
    private val file = AtomicFile(File(folder(dir,task.getString("thread")), Gateway.hash(identity.toByteArray())))
    private val claim = call.getString("callId")

    companion object {
        private val lock = Any()
        private fun folder(dir:File,thread:String) =
            File(dir,"routine-runs/"+Gateway.hash(thread.toByteArray()))
        fun forget(host:Main,thread:String) {
            val files=folder(host.noBackupFilesDir,thread)
            host.io.execute {
                synchronized(lock) { files.listFiles()?.forEach { it.delete() } }
            }
        }
        // Only consider a confirmed boundary in the same active, authorized workspace.
        fun recover(host:Main) {
            val task=host.task
            val call=task.optJSONObject("skillCall") ?: return
            fun eligible() = host.task===task && !host.running && !host.busy &&
                !host.isDestroyed && !host.isFinishing && !host.hasCandidate() &&
                task.optString("status")=="Interrupted" && task.has("checkpoint") && pending(task) &&
                !task.optBoolean("manual") && !task.optBoolean("draftQuestion") &&
                !task.has("distributionTarget") && !task.optBoolean("sentMedia") &&
                task.optLong("base",-1)==host.versions.id && host.thread==task.optString("thread") &&
                !host.attachments.hasPending() && !host.attachments.selecting() && !host.attachments.awaitingRequest() &&
                host.gateway.ready() && host.gateway.profileKey()==task.optString("effortProfile") &&
                host.access.full() && host.access.epoch()==call.optLong("accessEpoch",-1)
            if (!eligible()) return
            val target=host.space.target()
            if (target.optBoolean("unavailable") || target.optString("id")!=task.optString("targetId")) return
            val journal=RoutineProgress(host.noBackupFilesDir,task,call,target.getString("path"))
            host.io.execute {
                val confirmed=runCatching { synchronized(lock) {
                    val state=journal.read()
                    !state.has("started") && state.getJSONArray("steps").length()>0
                } }.getOrDefault(false)
                if (confirmed) host.runOnUiThread {
                    if (eligible()) host.tasks.resumeTurn(task.getString("taskId"))
                }
            }
        }
        fun pending(task: JSONObject): Boolean {
            val c = task.optJSONObject("skillCall") ?: return false
            return c.has("chainId") && !c.optBoolean("ended") &&
                c.optString("operation") == task.optString("inFlightOp") &&
                c.optString("thread") == task.optString("thread") && c.optString("taskId") == task.optString("taskId") &&
                !task.optBoolean("userStopped") && !task.optBoolean("readOnly") && !task.optBoolean("planMode")
        }
    }

    private fun read(): JSONObject {
        val raw = file.readFully().toString(Charsets.UTF_8)
        val body = raw.substringAfter('\n')
        if (Gateway.hash(body.toByteArray()) != raw.substringBefore('\n')) throw IOException("Damaged checkpoint")
        val state = JSONObject(body)
        if (state.getString("identity") != identity) throw ConcurrentModificationException()
        return state
    }

    private fun write(state: JSONObject) {
        val out = file.startWrite()
        try {
            val body = state.toString().toByteArray()
            out.write((Gateway.hash(body)+"\n").toByteArray())
            out.write(body)
            out.fd.sync()
        }
        catch (e: Exception) { file.failWrite(out); throw e }
        file.finishWrite(out)
        if (read().toString() != state.toString()) throw IOException("Checkpoint not committed")
    }

    fun open(request: JSONObject, restoring: Boolean): JSONObject = synchronized(lock) {
        val state = if (restoring) read() else {
            if (file.baseFile.exists()) throw IOException("Duplicate start")
            JSONObject().put("identity",identity).put("request",request).put("steps",JSONArray())
        }
        if (state.has("started")) throw IOException("Step outcome unknown")
        write(state.put("claim",claim))
        state.getJSONObject("request")
    }

    fun resume(plan: String, index: Int): JSONObject? = synchronized(lock) {
        val state = read()
        if (state.getString("claim") != claim || state.optString("plan",plan) != plan)
            throw ConcurrentModificationException()
        val steps = state.getJSONArray("steps")
        if (state.has("started") || index > steps.length()) throw IOException("Step outcome unknown")
        if (index < steps.length()) return@synchronized steps.getJSONObject(index)
        write(state.put("plan",plan).put("started",index))
        null
    }

    fun checkpoint(plan: String, index: Int, reply: JSONObject) = synchronized(lock) {
        val state = read()
        val steps = state.getJSONArray("steps")
        if (state.getString("claim") != claim || state.getString("plan") != plan ||
            state.getInt("started") != index || steps.length() != index) throw ConcurrentModificationException()
        steps.put(reply)
        state.remove("started")
        write(state)
    }

    fun finish() = synchronized(lock) {
        if (file.baseFile.exists() && read().optString("claim") == claim) file.delete()
    }
}
