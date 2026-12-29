package app.vivy.android

import android.util.AtomicFile
import java.io.File
import org.json.JSONObject

/** Private approval for one exact project file and execution target. Never read authority
 * from a manifest, tool argument, shared directory or restored connection. */
internal object RoutineApprovals {
    private fun file(host:Main,owner:String,name:String):AtomicFile {
        val key=Gateway.hash("$owner\n$name".toByteArray())
        return AtomicFile(File(host.noBackupFilesDir,"routine-approval/$key"))
    }

    @JvmStatic @Synchronized fun permits(host:Main,owner:String,name:String,revision:String,sourceHash:String):Boolean {
        return runCatching {
            String(file(host,owner,name).readFully(),Charsets.UTF_8)=="$revision\n$sourceHash"
        }.getOrDefault(false)
    }

    @Synchronized fun revoke(host:Main,owner:String,name:String) {
        file(host,owner,name).delete()
        check(!file(host,owner,name).baseFile.exists())
    }

    private fun entries(host:Main)=File(host.noBackupFilesDir,"routine-approval")
        .listFiles()?.filter { it.name.matches(Regex("[a-f0-9]{64}(\\.bak)?")) }.orEmpty()

    @Synchronized fun hasAny(host:Main)=entries(host).isNotEmpty()
    @Synchronized fun revokeAll(host:Main) {
        entries(host).forEach { AtomicFile(File(it.parentFile,it.name.removeSuffix(".bak"))).delete() }
        check(!hasAny(host))
    }

    fun approve(host:Main,owner:String,shown:JSONObject) {
        val name=shown.getString("name")
        val digest=shown.getString("digest")
        val source=if(shown.has("jni")) checkNotNull(shown.opt("installation") as? String)
            else Gateway.hash(shown.getString("java").toByteArray())
        val fresh=host.space.routines(owner).inspect(JSONObject().put("name",name).put("digest",digest))
        check(!fresh.optBoolean("recoveryOnly") && fresh.getString("owner")==owner)
        if(fresh.has("jni")) check(RoutineDevice.resolve(host,fresh.getString("jni"))?.fingerprint==source)
        else check(fresh.getString("sourceDigest")==source && fresh.getString("java")==shown.getString("java"))
        synchronized(this) {
            val grant=file(host,owner,name)
            val out=grant.startWrite()
            try {
                out.write("$digest\n$source".toByteArray())
                grant.finishWrite(out)
            } catch(e:Exception) {
                grant.failWrite(out)
                throw e
            }
            check(permits(host,owner,name,digest,source))
        }
    }
}
