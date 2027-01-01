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
    fun opted(context:Context,profile:String)=
        context.getSharedPreferences("research-policy",0).getBoolean(profile,false)

    fun policy(context:Context,profile:String,on:Boolean) {
        if(!on) ResearchRoute.disable(ResearchRoute.enabled(profile,android.os.SystemClock.elapsedRealtime()))
        context.getSharedPreferences("research-policy",0).edit().putBoolean(profile,on).apply()
    }

    private var worker: Gateway? = null
    enum class Stage { IDLE, DISCOVERY, READY, RUNNING, STOPPED, INTERRUPTED, FAILED, FINISHED }
    data class State(val profile:String = "", val stage:Stage = Stage.IDLE,
        val catalog:ResearchRoute.Catalog? = null, val candidate:String = "",
        val completed:Int = 0, val proof:ResearchRoute.Evidence? = null,
        val reason:String = "") {
        val busy get() = stage == Stage.DISCOVERY || stage == Stage.RUNNING
    }
    val state = MutableStateFlow(State())

    // A fresh vault seal is normal when returning to the same saved connection.
    // The binding stays encrypted; neither the key nor its digest becomes a filename.
    private fun account(context:Context, revision:String):String {
        val prefs=context.getSharedPreferences("vault",0)
        check(prefs.getString("model","")==revision)
        return Gateway.profileKey(prefs.getString("activeProfile",null) ?: revision)
    }

    private fun binding(gateway:Gateway, revision:String):String {
        val cfg=gateway.open(revision)
        val values=JSONArray()
        for(field in listOf("url","pin","token","model","chatgpt","background")) values.put(cfg.optString(field))
        return Gateway.hash(values.toString().toByteArray())
    }

    private fun file(context:Context, profile:String) =
        AtomicFile(File(context.noBackupFilesDir, "research-pairs/$profile.json"))

    private fun read(context:Context, revision:String):JSONObject? {
        val source = file(context,account(context,revision))
        if (!source.baseFile.exists() && !File(source.baseFile.path+".bak").exists()) return null
        val gateway=Gateway(context)
        val run=gateway.open(String(source.readFully(), Charsets.UTF_8))
        return run.takeIf { it.optString("binding")==binding(gateway,revision) &&
            it.optInt("suite")==ResearchTrial.SUITE && System.currentTimeMillis()-it.optLong("started") in 0L..600_000L }
    }

    private fun save(context:Context, revision:String, run:JSONObject) {
        val dest=file(context,account(context,revision))
        val out=dest.startWrite()
        try {
            out.write(Gateway(context).seal(run).toByteArray())
            dest.finishWrite(out)
        } catch(e:Exception) {
            dest.failWrite(out)
            throw e
        }
    }

    suspend fun restore(context:Context, revision:String) {
        val profile=Gateway.profileKey(revision)
        if(state.value.profile==profile || state.value.busy)return
        val prior=state.value
        val restored=withContext(Dispatchers.IO) {
            try {
                val run=read(context,revision)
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

    @Synchronized fun start(context:Main, revision:String, candidate:String="", resume:Boolean=false) {
        if(worker!=null)return
        val app=context.applicationContext
        val profile=Gateway.profileKey(revision)
        val gateway=Gateway.evaluation(context)
        worker=gateway
        val previous=state.value.takeIf { it.profile==profile } ?: State(profile)
        state.value=previous.copy(stage=Stage.DISCOVERY,catalog=null,reason="")
        scope.launch {
            fun valid() = !gateway.cancelled && gateway.defaultRevision()==revision &&
                gateway.modelRevision()==revision
            var result=previous
            try {
                gateway.beginTurn()
                // Only a check started after revocation may offer a new grant.
                // Keep the original score clock and require fresh user approval.
                val old=previous.proof
                val renew=old?.revoked()==true
                val catalog=gateway.researchModels(revision)
                check(valid())
                val offer=if(renew && old!=null && old.ready(profile,catalog.checked()) &&
                    catalog.covers(old.catalog(),old.pair().candidate()) && old.pair().candidate() in catalog.candidates())
                    ResearchRoute.Evidence(old.catalog(),old.pair()) else old
                result=previous.copy(stage=Stage.READY,catalog=catalog,proof=offer,reason="")
                if(candidate.isNotEmpty()) {
                    require(candidate in catalog.candidates())
                    val run=if(resume) requireNotNull(read(app,revision)) else
                        JSONObject().put("id",UUID.randomUUID().toString()).put("candidate",candidate)
                            .put("current",catalog.current()).put("scores",JSONArray())
                            .put("suite",ResearchTrial.SUITE).put("started",System.currentTimeMillis()).put("binding",binding(gateway,revision))
                    check(run.getString("candidate")==candidate && run.getString("current")==catalog.current())
                    val scores=run.getJSONArray("scores")
                    if(!resume)save(app,revision,run)
                    state.value=State(profile,Stage.RUNNING,catalog,candidate,scores.length())
                    val proof=gateway.compareResearch(revision,catalog,candidate,::valid,scores) {
                        check(valid())
                        save(app,revision,run)
                        state.value=state.value.copy(completed=it.length())
                    }
                    check(valid())
                    // Refreshing the price must not extend the lifetime of old measurements.
                    val age=System.currentTimeMillis()-run.getLong("started")
                    require(age in 0L..600_000L)
                    val verified=proof.catalog()
                    val checked=minOf(verified.checked(),android.os.SystemClock.elapsedRealtime()-age)
                    val bounded=verified.checkedAt(checked)
                    result=state.value.copy(stage=Stage.FINISHED,proof=ResearchRoute.Evidence(bounded,proof.pair()))
                }
            } catch(e:Exception) {
                val failed=if(e is IllegalArgumentException)State(profile) else state.value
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
                    state.value=if(gateway.cancelled) state.value.copy(stage=Stage.STOPPED) else result
                }
            }
        }
    }
}
