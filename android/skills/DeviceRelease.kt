package app.vivy.android

import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.URL
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.net.ssl.HttpsURLConnection

/** A device release is a signed Android package, never source to apply to the host. */
internal class DeviceRelease(val id:String, private val origin:String, private val manifest:JSONObject) {
    private val name = manifest.getString("package")
    private val revision = manifest.getLong("versionCode")
    private val signer = manifest.getString("signerSha256")
    val digest = manifest.getString("sha256")
    private val size = manifest.getLong("bytes")
    private val tag = manifest.getString("tag")
    private val asset = manifest.getString("asset")
    private val repository = origin.substringBefore(" @ ")
    private val url = "https://github.com/$repository/releases/download/$tag/$asset"
    init {
        require(manifest.getString("id")==id && manifest.getInt("hostApi")==1 &&
            manifest.getString("runtime")=="device" && manifest.length()==10)
        require(name.matches(Regex("[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+")))
        require(revision>0 && size in 1L..(128L shl 20))
        require(listOf(signer,digest).all { it.matches(Regex("[a-f0-9]{64}")) })
        require(tag.matches(Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,79}")))
        require(asset.matches(Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,90}\\.apk")))
    }

    private val flags = PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_ACTIVITIES or PackageManager.GET_META_DATA
    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
    private fun checkIdentity(pkg:PackageInfo) {
        require(pkg.packageName==name)
        val cert = pkg.signingInfo!!.apkContentsSigners.single().toByteArray()
        if(MessageDigest.getInstance("SHA-256").digest(cert).hex()!=signer)
            throw SkillImport.Conflict("signer_mismatch")
        // Signing identity is pinned above. Refuse accidental debug releases even
        // when the build itself has android:debuggable set to false.
        val x509=CertificateFactory.getInstance("X.509")
            .generateCertificate(cert.inputStream()) as X509Certificate
        if(x509.subjectX500Principal.name.contains("CN=Android Debug",ignoreCase=true))
            throw SkillImport.Conflict("debug_signer")
    }
    private fun component(pkg:PackageInfo):String {
        require(pkg.applicationInfo!!.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE == 0)
        val entry=pkg.activities.orEmpty().single { it.metaData?.containsKey("app.vivy.id")==true }
        require(entry.exported && entry.enabled && entry.permission.isNullOrEmpty() &&
            entry.metaData.getString("app.vivy.id")==id)
        return entry.name
    }

    fun inspect(host:Main, result:JSONObject, commit:(()->Boolean)?=null):JSONObject {
        if(name==host.packageName) throw SkillImport.Conflict("existing")
        val legacy=host.skills.library.installed().singleOrNull { it.id==id }
        if(legacy!=null) {
            val draft=host.versions.draft
            if(legacy.portable || draft==null || host.skills.library.installed().any {
                id in it.members || id in it.dependencies || id in it.requires
            }) throw SkillImport.Conflict("referenced")
            // Require the same repository, an applicable inverse and no local changes.
            val clean=LocalEditions.withoutRelease(host,draft,id,origin)
            val root=SkillImport.ROOT+id+"/"
            if(clean===draft || clean.keys().asSequence().any { it.startsWith(root) })
                throw SkillImport.Conflict("existing")
            host.checkProjectPins(mapOf(id to null),migrating=legacy)
        }
        val installed = try { host.packageManager.getPackageInfo(name,flags) }
            catch(_:PackageManager.NameNotFoundException) { null }
        // The visible list intentionally hides ambiguous unbound IDs. Installation
        // must also account for those candidates, without trusting a replacement.
        val candidates=DeviceEntries.review(host,id)
        val entries=if(legacy!=null) candidates else DeviceEntries.list(host).filter { it.id==id || it.component.packageName==name }
        if(entries.any { it.bound && !it.available }) throw SkillImport.Conflict("stale_binding")
        installed?.let(::checkIdentity)
        require(candidates.size<=1 || entries.singleOrNull()?.bound==true)
        require(entries.size<=1 && entries.all { it.id==id && it.available && it.component.packageName==name && it.signer==signer })
        installed?.let {
            require(it.longVersionCode<=revision && entries.singleOrNull()?.component?.className==component(it))
            if(it.longVersionCode==revision) {
                val source=File(it.applicationInfo!!.sourceDir)
                require(entries.size==1 && source.length()==size && it.splitNames.isNullOrEmpty())
                val sha=MessageDigest.getInstance("SHA-256")
                source.inputStream().use { stream ->
                    val bytes=ByteArray(65536)
                    while(true) {
                        val n=stream.read(bytes)
                        if(n<0) break
                        sha.update(bytes,0,n)
                    }
                }
                require(sha.digest().hex()==digest)
            }
        }
        if (legacy==null && installed!=null && installed.longVersionCode<revision) {
            val entry=entries.single()
            host.getSharedPreferences("device-updates",0).edit().putString(id,
                JSONObject().put("identity",entry.sidebarId).put("from",entry.revision)
                    .put("origin",origin).put("manifest",manifest).toString()).apply()
        }
        val verified=installed?.longVersionCode==revision
        if(legacy!=null && verified && commit!=null) {
            if(!commit())throw SkillImport.Conflict("stale")
            host.skills.library.retire(legacy)
        }
        return result.put("migrationRequired",legacy!=null && commit==null).put("runtime","device").put("key",id).put("package",name)
            .put("versionCode",revision).put("digest",digest).put("bytes",size)
            .put("installed",verified)
            .put("installedVersionCode",installed?.longVersionCode ?: JSONObject.NULL)
            .put("updateAvailable",installed != null && installed.longVersionCode < revision)
            .put("bound",entries.singleOrNull()?.bound==true)
    }

    companion object {
        // Never offer a previous installation’s update, even after same-signer reinstall.
        fun update(host:Main, entry:DeviceEntry):DeviceRelease? = runCatching {
            val row=JSONObject(host.getSharedPreferences("device-updates",0).getString(entry.id,null) ?: return null)
            if (row.getString("identity")!=entry.sidebarId || row.getLong("from")!=entry.revision) return null
            DeviceRelease(entry.id,row.getString("origin"),row.getJSONObject("manifest"))
        }.getOrNull()
    }

    data class Prepared(val intent:Intent,val file:File?=null)
    class DownloadFailure(val reason:String, val status:Int=0):java.io.IOException()

    fun prepare(host:Main, current:()->Boolean):Prepared {
        if(!host.packageManager.canRequestPackageInstalls())
            return Prepared(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+host.packageName)))
        val dir=File(host.cacheDir,"device-install").apply { mkdirs() }
        dir.listFiles()?.filter { it.name.startsWith("release-") && it.name.endsWith(".apk") &&
            System.currentTimeMillis()-it.lastModified()>86400000L }?.forEach { it.delete() }
        val file=File.createTempFile("release-", ".apk",dir)
        try {
            var location=URL(url)
            for(hop in 0..3) {
                require(location.protocol=="https" && location.port in setOf(-1,443) && location.userInfo==null &&
                    location.host in setOf("github.com","release-assets.githubusercontent.com","objects.githubusercontent.com"))
                val http=location.openConnection() as HttpsURLConnection
                try {
                    http.instanceFollowRedirects=false
                    http.connectTimeout=10000
                    http.readTimeout=20000
                    http.setRequestProperty("Accept-Encoding","identity")
                    val status=http.responseCode
                    if(status in setOf(301,302,303,307,308)) {
                        location=URL(location,requireNotNull(http.getHeaderField("Location")))
                        continue
                    }
                    if(status!=200) throw DownloadFailure("release_http",status)
                    val hash=MessageDigest.getInstance("SHA-256")
                    http.inputStream.use { input -> file.outputStream().use { out ->
                        val bytes=ByteArray(65536)
                        var count=0L
                        while(true) {
                            if(!current()) throw SkillImport.Conflict("stale")
                            val n=input.read(bytes)
                            if(n<0) break
                            count+=n
                            require(count<=size)
                            hash.update(bytes,0,n)
                            out.write(bytes,0,n)
                        }
                        require(count==size && hash.digest().hex()==digest)
                    } }
                    val info=requireNotNull(host.packageManager.getPackageArchiveInfo(file.path,flags))
                    checkIdentity(info)
                    require(info.longVersionCode==revision)
                    val minimum=requireNotNull(info.applicationInfo).minSdkVersion
                    if(minimum>android.os.Build.VERSION.SDK_INT)
                        throw SkillImport.Conflict("incompatible_sdk",minimum.toString())
                    val entry=component(info)
                    if(inspect(host,JSONObject()).getBoolean("installed")) throw SkillImport.Conflict("stale")
                    val previous=DeviceEntries.list(host).filter { it.id==id || it.component.packageName==name }
                    if(previous.any { it.component.className!=entry || it.id!=id || it.signer!=signer })
                        throw SkillImport.Conflict("existing")
                    val uri=FileProvider.getUriForFile(host,host.packageName+".diagnostics",file)
                    return Prepared(Intent(Intent.ACTION_INSTALL_PACKAGE,uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).putExtra(Intent.EXTRA_RETURN_RESULT,true),file)
                } finally { http.disconnect() }
            }
            error("Redirect limit")
        } catch(e:Exception) { file.delete(); throw e }
    }
}

/** Only the active request may consume its activity result. Never infer success from RESULT_OK. */
internal class DeviceInstallRoute {
    private var pending:Pair<Int,()->Unit>?=null
    private var next=22400
    fun install(guide:SkillGuide, apk:DeviceRelease, result:JSONObject, writable:()->Boolean) {
        val host=guide.host
        // Keep the inspected baseline while the final package read refreshes current state.
        result.put("previousVersionCode",result.get("installedVersionCode"))
        fun failure(reason:String, fallback:String="stale") {
            val code=when(reason) {
                "incompatible_sdk","debug_signer" -> "incompatible"
                "permission_denied" -> "denied"
                "cancelled_or_failed" -> "not_installed"
                else -> fallback
            }
            host.runOnUiThread { guide.finish(SkillSpace.failure(code).put("data",result.put("reason",reason))) }
        }
        fun attempt(asked:Boolean) {
            if(!writable())return failure("stale")
            if(asked && !host.packageManager.canRequestPackageInstalls())return failure("permission_denied")
            val prepared=try { apk.prepare(host,writable) }
            catch(e:SkillImport.Conflict) {
                when(e.message) {
                    "incompatible_sdk" -> {
                        result.put("requiredApi",e.related.toInt()).put("deviceApi",android.os.Build.VERSION.SDK_INT)
                        failure("incompatible_sdk")
                    }
                    "debug_signer" -> failure("debug_signer")
                    else -> host.runOnUiThread { guide.fail("conflict") }
                }
                return
            }
            catch(_:IllegalArgumentException) { host.runOnUiThread { guide.fail("conflict") }; return }
            catch(e:Exception) {
                // Do not expose a redirect URL, private file path or exception text.
                val reason=when(e) {
                    is DeviceRelease.DownloadFailure -> {
                        result.put("http",e.status)
                        e.reason
                    }
                    is java.net.SocketTimeoutException -> "release_timeout"
                    is java.net.UnknownHostException -> "release_dns"
                    is javax.net.ssl.SSLException -> "release_tls"
                    is java.io.IOException -> "release_io"
                    else -> "prepare_failed"
                }
                return failure(reason,"unavailable")
            }
            val file=prepared.file
            host.runOnUiThread {
                if(!guide.current() || !writable() || !host.visible() || !host.hasWindow() ||
                    pending!=null || next>=24400 || (asked && file==null)) {
                    file?.delete()
                    return@runOnUiThread guide.fail("conflict")
                }
                val code=next++
                pending=code to {
                    kotlin.concurrent.thread(name="DeviceReceipt") {
                        file?.delete()
                        if(file==null) attempt(true)
                        else try {
                            apk.inspect(host,result,writable)
                            if(!result.getBoolean("installed"))failure("cancelled_or_failed")
                            else host.runOnUiThread { guide.finish(JSONObject().put("ok",true).put("data",result)) }
                        }catch(_:Exception) { host.runOnUiThread { guide.fail("conflict") } }
                    }
                    Unit
                }
                try { host.startActivityForResult(prepared.intent,code) }
                catch(_:Exception) { pending=null; file?.delete(); guide.fail("unavailable") }
            }
        }
        attempt(false)
    }
    fun returned(code:Int):Boolean {
        val request=pending ?: return false
        if(code!=request.first)return false
        pending=null
        request.second()
        return true
    }
}
