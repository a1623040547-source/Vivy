package app.vivy.android

import android.content.*
import android.content.pm.ServiceInfo
import android.os.*
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** JNI stays in a separately installed, bound extension's isolated service.
 * The manifest names a tool, never a binary, path, UID or arbitrary Intent. */
internal object RoutineDevice {
    const val ACTION="app.vivy.action.ROUTINE_V1"
    data class Endpoint(val app:DeviceEntry,val service:ComponentName,val updated:Long,val ref:String) {
        val fingerprint=Gateway.hash("${app.key}\n${app.firstInstallTime}\n$updated\n${service.flattenToString()}\n$ref".toByteArray())
    }
    private fun service(host:Main,app:DeviceEntry):ServiceInfo? {
        val pkg=app.component.packageName
        val pm=host.packageManager
        val info=pm.queryIntentServices(Intent(ACTION).setPackage(pkg),android.content.pm.PackageManager.GET_META_DATA).singleOrNull()?.serviceInfo ?:return null
        // Resolution excludes disabled components. ServiceInfo.enabled is the manifest
        // default and can remain false after the owner explicitly enables a service.
        if(info.packageName!=pkg || !info.exported ||
            info.flags and ServiceInfo.FLAG_ISOLATED_PROCESS==0 ||
            info.flags and ServiceInfo.FLAG_EXTERNAL_SERVICE!=0 || !DeviceStatus.sameInstallation(host,app))return null
        return info
    }

    @JvmStatic fun capabilities(host:Main,app:DeviceEntry):org.json.JSONArray? = runCatching {
        val names=service(host,app)?.metaData?.getString("app.vivy.routines") ?: return null
        val keys=names.split(',').distinct()
        if(keys.size>16 || keys.any{!it.matches(Regex(RoutineFiles.NAME))})return null
        org.json.JSONArray(keys.map{"${app.id}@${app.revision}/$it"})
    }.getOrNull()

    fun resolve(host:Main,ref:String):Endpoint? {
        val app=DeviceEntries.trusted(host,ref.substringBefore('@')) ?:return null
        if(app.revision.toString()!=ref.substringAfter('@').substringBefore('/'))return null
        val info=service(host,app) ?: return null
        return Endpoint(app,ComponentName(info.packageName,info.name),
            host.packageManager.getPackageInfo(info.packageName,0).lastUpdateTime,ref)
    }

    fun run(host:Main,call:RoutineFiles.Invocation,valid:()->Boolean):JSONObject {
        if(call.stdin.toByteArray().size>4096)return SkillSpace.failure("too_large")
        val ref=checkNotNull(call.jni)
        val ep=resolve(host,ref) ?: return SkillSpace.failure("provider_unavailable")
        val generation=DeviceEntries.generation
        fun ready():Boolean {
            if(!valid() || generation!=DeviceEntries.generation || generation%2L!=0L || ep!=resolve(host,ref))
                throw java.util.ConcurrentModificationException()
            host.space.routines(call.owner).requireCurrent(call)
            return RoutineApprovals.permits(host,call.owner,call.name,call.digest,ep.fingerprint)
        }
        if(!ready())return SkillSpace.failure("approval_required")
        val endpoint=CompletableFuture<IBinder>()
        val result=CompletableFuture<String>()
        val nonce=UUID.randomUUID().toString()
        val connection=object:ServiceConnection{
            override fun onServiceConnected(name:ComponentName,binder:IBinder){
                if(name==ep.service)endpoint.complete(binder) else onServiceDisconnected(name)
            }
            override fun onServiceDisconnected(name:ComponentName){
                endpoint.cancel(false);result.cancel(false)
            }
            override fun onBindingDied(name:ComponentName)=onServiceDisconnected(name)
            override fun onNullBinding(name:ComponentName)=onServiceDisconnected(name)
        }
        val context=host.applicationContext
        val intent=Intent(ACTION).setComponent(ep.service)
        val bound=if(Build.VERSION.SDK_INT>=29)
            context.bindIsolatedService(intent,Context.BIND_AUTO_CREATE,"routine"+nonce.replace("-",""),context.mainExecutor,connection)
        else context.bindService(intent,connection,Context.BIND_AUTO_CREATE)
        if(!bound)return SkillSpace.failure("provider_unavailable")
        try{
            val messenger=Messenger(endpoint.get(4,TimeUnit.SECONDS))
            val req=Message.obtain(null,1)
            req.data=Bundle().apply{
                putString("entry",ref.substringAfter('/'));putString("stdin",call.stdin);putString("nonce",nonce)
            }
            req.replyTo=Messenger(Handler(Looper.getMainLooper()){ response->
                if(!result.isDone)runCatching {
                    val reply=response.data
                    check(response.what==1 && reply.getString("nonce")==nonce && reply.getString("status")=="ok")
                    result.complete(checkNotNull(reply.getString("output")).also{check(it.toByteArray().size<=4096)})
                }.onFailure{result.completeExceptionally(it)}
                true
            })
            if(!ready())return SkillSpace.failure("approval_required")
            messenger.send(req)
            val output=result.get(5,TimeUnit.SECONDS)
            if(!ready())return SkillSpace.failure("denied")
            val receipt=call.receipt(JSONObject().put("status","ok").put("output",output)
                .put("provider",ref).put("installation",ep.fingerprint))
            return receipt.put("proof",Gateway.hash(("jni-v1\n"+ep.fingerprint+"\n"+receipt.getString("proof")).toByteArray()))
        }catch(_:java.util.concurrent.TimeoutException){return SkillSpace.failure("timeout")}
        catch(_:java.util.concurrent.ExecutionException){return SkillSpace.failure("check_failed")}
        finally{result.cancel(false);context.unbindService(connection)}
    }
}
