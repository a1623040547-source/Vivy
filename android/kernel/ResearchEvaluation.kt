package app.vivy.android

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** A comparison belongs to the connection revision, never to an Activity or chat. */
internal object ResearchEvaluation {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var worker: Gateway? = null
    enum class Stage { IDLE, DISCOVERY, READY, RUNNING, STOPPED, INTERRUPTED, FAILED, FINISHED }
    data class State(val profile:String = "", val stage:Stage = Stage.IDLE,
        val catalog:ResearchRoute.Catalog? = null, val candidate:String = "",
        val completed:Int = 0, val proof:ResearchRoute.Evidence? = null,
        val reason:String = "") {
        val busy get() = stage == Stage.DISCOVERY || stage == Stage.RUNNING
    }
    val state = MutableStateFlow(State())

    private fun file(context:Context, profile:String) =
        AtomicFile(File(context.noBackupFilesDir, "research-v1/$profile.json"))

    private fun read(context:Context, profile:String):JSONObject? {
        val source = file(context,profile)
        if (!source.baseFile.exists() && !File(source.baseFile.path+".bak").exists()) return null
        return JSONObject(String(source.readFully(), Charsets.UTF_8))
    }

    private fun save(context:Context, profile:String, run:JSONObject) {
        val dest=file(context,profile)
        val out=dest.startWrite()
        try {
            out.write(run.toString().toByteArray())
            dest.finishWrite(out)
        } catch(e:Exception) {
            dest.failWrite(out)
            throw e
        }
    }

    suspend fun restore(context:Context, profile:String) {
        if(state.value.profile==profile || state.value.busy)return
        val prior=state.value
        val restored=withContext(Dispatchers.IO) {
            try {
                val run=read(context,profile)
                if(run==null) State(profile)
                else State(profile,Stage.INTERRUPTED,candidate=run.getString("candidate"),
                    completed=run.getJSONArray("scores").length())
            } catch(_:Exception) { State(profile,Stage.FAILED,reason="storage") }
        }
        state.compareAndSet(prior,restored)
    }

    @Synchronized fun stop(profile:String) {
        if(state.value.profile!=profile)return
        worker?.let { gateway ->
            gateway.cancelled=true
            gateway.connection?.let { connection -> scope.launch { connection.disconnect() } }
        }
    }

    @Synchronized fun start(context:Context, revision:String, candidate:String="", resume:Boolean=false) {
        if(worker!=null)return
        val app=context.applicationContext
        val profile=Gateway.profileKey(revision)
        val gateway=Gateway(app)
        worker=gateway
        val previous=state.value.takeIf { it.profile==profile } ?: State(profile)
        state.value=previous.copy(stage=Stage.DISCOVERY,reason="")
        scope.launch {
            fun valid() = !gateway.cancelled && gateway.defaultRevision()==revision &&
                gateway.modelRevision()==revision
            var result=previous
            try {
                gateway.beginTurn()
                val catalog=gateway.researchModels(revision)
                check(valid())
                result=previous.copy(stage=Stage.READY,catalog=catalog,reason="")
                if(candidate.isNotEmpty()) {
                    require(candidate in catalog.candidates())
                    val run=if(resume) checkNotNull(read(app,profile)) else
                        JSONObject().put("id",UUID.randomUUID().toString()).put("candidate",candidate)
                            .put("current",catalog.current()).put("scores",JSONArray())
                    check(run.getString("candidate")==candidate && run.getString("current")==catalog.current())
                    val scores=run.getJSONArray("scores")
                    if(!resume)save(app,profile,run)
                    state.value=State(profile,Stage.RUNNING,catalog,candidate,scores.length())
                    val proof=gateway.compareResearch(revision,catalog,candidate,::valid,scores) {
                        check(valid())
                        save(app,profile,run)
                        state.value=state.value.copy(completed=it.length())
                    }
                    check(valid())
                    result=state.value.copy(stage=Stage.FINISHED,proof=proof)
                }
            } catch(e:Exception) {
                val failed=state.value
                result=failed.copy(stage=if(gateway.cancelled) Stage.STOPPED else Stage.FAILED,
                    reason=when(e) {
                        is ModelFailure -> e.code
                        is IllegalArgumentException -> "changed"
                        else -> "check"
                    })
            } finally {
                gateway.endTurn()
                synchronized(this@ResearchEvaluation) {
                    worker=null
                    state.value=result
                }
            }
        }
    }
}
