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

// Only stable local reason codes cross the tool boundary. Never forward exception text.
internal class ReleaseIssue(val reason:String):Exception()

internal object DeviceReceipt {
    fun next(installed:Boolean,update:Boolean,migration:Boolean,bound:Boolean)=when {
        migration -> "migrate"
        update -> "update"
        !installed -> "install"
        !bound -> "bind"
        else -> "none"
    }

    fun failure(data:JSONObject,error:Exception):JSONObject {
        val reason=when(error) {
            is ReleaseIssue -> error.reason
            is SkillImport.Conflict -> when(error.message) {
                "patch" -> "legacy_changes"
                "existing" -> "legacy_mismatch"
                "referenced" -> "referenced"
                "stale" -> "stale"
                else -> "migration_conflict"
            }
            is DeviceRelease.DownloadFailure -> {
                data.put("http",error.status)
                "release_http"
            }
            is java.net.SocketTimeoutException -> "release_timeout"
            is java.net.UnknownHostException -> "release_dns"
            is javax.net.ssl.SSLException -> "release_tls"
            is java.io.IOException -> if(data.optString("phase")=="download") "release_io" else "local_io"
            else -> if(data.optString("phase")=="manifest") "invalid_manifest" else "verification_failed"
        }
        val code=when(reason) {
            "incompatible_sdk","debug_signer","debug_package" -> "incompatible"
            "permission_denied","not_writable" -> "denied"
            "cancelled_or_failed","install_failed","not_verified" -> "not_installed"
            "stale","digest_changed" -> "stale"
            "unsupported_source","invalid_manifest" -> "invalid"
            "release_timeout","release_dns","release_tls","release_io","release_http","local_io",
            "verification_failed","installer_unavailable","background","window_unavailable","busy","request_limit" -> "unavailable"
            else -> "conflict"
        }
        val (next,hint)=when(reason) {
            "stale_binding" -> "review_binding" to "Review the saved identity in Applications. Never transfer trust to a replacement."
            "signer_mismatch","debug_signer","debug_package" -> "resolve_conflict" to "Keep the installed app and data. Obtain a release with the expected signing identity."
            "newer_installed" -> "resolve_conflict" to "Keep the newer version. Check the current release source."
            "legacy_changes","legacy_mismatch","migration_conflict","referenced","legacy_workspace","migration_interrupted" ->
                "review_migration" to "Check the original source, local changes and references before migration. Preserve the existing extension."
            "unsupported_source" -> "review_source" to "Device releases require a public release manifest without a patch path. Do not retry private access anonymously."
            "permission_denied" -> "review_permission" to "Android installation permission is required. Do not retry automatically."
            "not_writable" -> "review_access" to "The current task cannot install this release."
            "incompatible_sdk" -> "review_release" to "A release compatible with this Android version is required."
            "cancelled_or_failed","install_failed","not_verified" -> "inspect" to "The requested release was not verified. Recheck installation state before any retry. Respect cancellation."
            "busy" -> "inspect" to "An installation is already in progress. Wait for its result, then inspect before any new offer."
            "background","window_unavailable","request_limit","installer_unavailable" -> "inspect" to "Android installation could not start. Check the current foreground request before retrying."
            "stale","digest_changed","local_io","verification_failed" -> "inspect" to "Inspect the same source and current package again before proceeding."
            else -> if(code=="conflict") "resolve_conflict" to "Resolve the reported identity or release mismatch. Keep installed data."
                else "review_release" to "Check the release source and reported step. Do not substitute a host patch."
        }
        return SkillSpace.failure(code).put("data",data.put("reason",reason).put("nextAction",next).put("hint",hint))
    }
}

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
        if(pkg.packageName!=name) throw ReleaseIssue("package_mismatch")
        val cert = pkg.signingInfo?.apkContentsSigners?.singleOrNull()?.toByteArray() ?: throw ReleaseIssue("invalid_signers")
        if(MessageDigest.getInstance("SHA-256").digest(cert).hex()!=signer)
            throw ReleaseIssue("signer_mismatch")
        // Signing identity is pinned above. Refuse accidental debug releases even
        // when the build itself has android:debuggable set to false.
        val x509=CertificateFactory.getInstance("X.509")
            .generateCertificate(cert.inputStream()) as X509Certificate
        if(x509.subjectX500Principal.name.contains("CN=Android Debug",ignoreCase=true))
            throw ReleaseIssue("debug_signer")
    }
    private fun component(pkg:PackageInfo):String {
        if(pkg.applicationInfo!!.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0) throw ReleaseIssue("debug_package")
        val entry=pkg.activities.orEmpty().singleOrNull { it.metaData?.containsKey("app.vivy.id")==true }
            ?: throw ReleaseIssue("invalid_entry_count")
        if(!(entry.exported && entry.enabled && entry.permission.isNullOrEmpty() &&
            entry.metaData.getString("app.vivy.id")==id)) throw ReleaseIssue("invalid_entry")
        return entry.name
    }

    // Only compare bytes after package, signer and exported entry identity match.
    internal fun verifyVersion(local:Long,split:Boolean,source:()->File) {
        if(local>revision)throw ReleaseIssue("newer_installed")
        if(local<revision)return
        if(split)throw ReleaseIssue("split_package")
        val file=source()
        if(file.length()!=size)throw ReleaseIssue("installed_size_mismatch")
        val sha=MessageDigest.getInstance("SHA-256")
        file.inputStream().use { stream ->
            val bytes=ByteArray(65536)
            while(true) {
                val n=stream.read(bytes)
                if(n<0) break
                sha.update(bytes,0,n)
            }
        }
        if(sha.digest().hex()!=digest)throw ReleaseIssue("installed_digest_mismatch")
    }

    fun inspect(host:Main, result:JSONObject, commit:(()->Boolean)?=null):JSONObject {
        result.put("runtime","device").put("key",id).put("package",name)
            .put("versionCode",revision).put("digest",digest).put("bytes",size)
            .put("phase","installed_package").put("installed",JSONObject.NULL).put("bound",JSONObject.NULL)
            .put("installedVersionCode",JSONObject.NULL).put("packagePresent",JSONObject.NULL)
        for(key in listOf("updateAvailable","migrationRequired","nextAction","hint")) result.remove(key)
        if(name==host.packageName) throw ReleaseIssue("host_package")
        val installed = try { host.packageManager.getPackageInfo(name,flags) }
            catch(_:PackageManager.NameNotFoundException) { null }
        result.put("packagePresent",installed!=null)
            .put("installedVersionCode",installed?.longVersionCode ?: JSONObject.NULL)
        if(installed?.longVersionCode!=revision)result.put("installed",false)
        result.put("phase","migration")
        val legacy=host.skills.library.installed().singleOrNull { it.id==id }
        if(legacy!=null) {
            val draft=host.versions.draft
            if(legacy.portable) throw ReleaseIssue("portable_collision")
            if(draft==null) throw ReleaseIssue("legacy_workspace")
            if(host.skills.library.installed().any {
                id in it.members || id in it.dependencies || id in it.requires
            }) throw SkillImport.Conflict("referenced")
            // Require the same repository, an applicable inverse and no local changes.
            val clean=LocalEditions.withoutRelease(host,draft,id,origin)
            val root=SkillImport.ROOT+id+"/"
            if(clean===draft || clean.keys().asSequence().any { it.startsWith(root) })
                throw SkillImport.Conflict("existing")
            host.checkProjectPins(mapOf(id to null),migrating=legacy)
        }
        result.put("phase","installed_package")
        // The visible list intentionally hides ambiguous unbound IDs. Installation
        // must also account for those candidates, without trusting a replacement.
        val candidates=DeviceEntries.review(host,id)
        val entries=if(legacy!=null) candidates else DeviceEntries.list(host).filter { it.id==id || it.component.packageName==name }
        if(entries.any { it.bound && !it.available }) throw ReleaseIssue("stale_binding")
        installed?.let(::checkIdentity)
        if(candidates.size>1 && entries.singleOrNull()?.bound!=true) throw ReleaseIssue("ambiguous_id")
        if(entries.size>1 || entries.any { it.id!=id || !it.available || it.component.packageName!=name || it.signer!=signer })
            throw ReleaseIssue("identity_collision")
        if(installed==null && entries.isNotEmpty())throw ReleaseIssue("stale")
        result.put("bound",entries.singleOrNull()?.bound==true)
        installed?.let {
            if(entries.singleOrNull()?.component?.className!=component(it))throw ReleaseIssue("entry_mismatch")
            verifyVersion(it.longVersionCode,!it.splitNames.isNullOrEmpty()) { File(it.applicationInfo!!.sourceDir) }
        }
        if (legacy==null && installed!=null && installed.longVersionCode<revision) {
            val entry=entries.single()
            host.getSharedPreferences("device-updates",0).edit().putString(id,
                JSONObject().put("identity",entry.sidebarId).put("from",entry.revision)
                    .put("origin",origin).put("manifest",manifest).toString()).apply()
        }
        val verified=installed?.longVersionCode==revision
        result.put("installed",verified)
        if(legacy!=null && verified && commit!=null) {
            result.put("phase","migration")
            if(!commit())throw SkillImport.Conflict("stale")
            host.skills.library.retire(legacy)
        }
        val migration=legacy!=null && !(verified && commit!=null)
        val update=installed!=null && installed.longVersionCode<revision
        val bound=entries.singleOrNull()?.bound==true
        val next=DeviceReceipt.next(verified,update,migration,bound)
        if(next=="bind")result.put("hint","Already installed. Binding in Applications is required for tool access. Reinstalling will not grant access.")
        return result.put("phase","verified").put("migrationRequired",migration).put("updateAvailable",update)
            .put("nextAction",next)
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
    class DownloadFailure(val status:Int):java.io.IOException()

    fun prepare(host:Main, result:JSONObject, current:()->Boolean):Prepared? {
        result.put("phase","permission")
        if(!host.packageManager.canRequestPackageInstalls())
            return Prepared(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+host.packageName)))
        result.put("phase","download")
        val dir=File(host.cacheDir,"device-install").apply { mkdirs() }
        dir.listFiles()?.filter { it.name.startsWith("release-") && it.name.endsWith(".apk") &&
            System.currentTimeMillis()-it.lastModified()>86400000L }?.forEach { it.delete() }
        val file=File.createTempFile("release-", ".apk",dir)
        try {
            var location=URL(url)
            for(hop in 0..3) {
                if(!(location.protocol=="https" && location.port in setOf(-1,443) && location.userInfo==null &&
                    location.host in setOf("github.com","release-assets.githubusercontent.com","objects.githubusercontent.com")))throw ReleaseIssue("invalid_redirect")
                val http=location.openConnection() as HttpsURLConnection
                try {
                    http.instanceFollowRedirects=false
                    http.connectTimeout=10000
                    http.readTimeout=20000
                    http.setRequestProperty("Accept-Encoding","identity")
                    val status=http.responseCode
                    if(status in setOf(301,302,303,307,308)) {
                        location=URL(location,http.getHeaderField("Location") ?: throw ReleaseIssue("invalid_redirect"))
                        continue
                    }
                    if(status!=200) throw DownloadFailure(status)
                    val hash=MessageDigest.getInstance("SHA-256")
                    http.inputStream.use { input -> file.outputStream().use { out ->
                        val bytes=ByteArray(65536)
                        var count=0L
                        while(true) {
                            if(!current()) throw SkillImport.Conflict("stale")
                            val n=input.read(bytes)
                            if(n<0) break
                            count+=n
                            if(count>size)throw ReleaseIssue("download_size_mismatch")
                            hash.update(bytes,0,n)
                            out.write(bytes,0,n)
                        }
                        if(count!=size)throw ReleaseIssue("download_size_mismatch")
                        if(hash.digest().hex()!=digest)throw ReleaseIssue("download_digest_mismatch")
                    } }
                    result.put("phase","archive")
                    val info=host.packageManager.getPackageArchiveInfo(file.path,flags) ?: throw ReleaseIssue("invalid_apk")
                    checkIdentity(info)
                    if(info.longVersionCode!=revision)throw ReleaseIssue("archive_version_mismatch")
                    val minimum=requireNotNull(info.applicationInfo).minSdkVersion
                    if(minimum>android.os.Build.VERSION.SDK_INT) {
                        result.put("requiredApi",minimum).put("deviceApi",android.os.Build.VERSION.SDK_INT)
                        throw ReleaseIssue("incompatible_sdk")
                    }
                    val entry=component(info)
                    if(inspect(host,result).getBoolean("installed")) {
                        file.delete()
                        return null
                    }
                    result.put("phase","entry")
                    val previous=DeviceEntries.list(host).filter { it.id==id || it.component.packageName==name }
                    if(previous.any { it.component.className!=entry || it.id!=id || it.signer!=signer })
                        throw ReleaseIssue("entry_mismatch")
                    result.put("phase","installer")
                    val uri=FileProvider.getUriForFile(host,host.packageName+".diagnostics",file)
                    return Prepared(Intent(Intent.ACTION_INSTALL_PACKAGE,uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).putExtra(Intent.EXTRA_RETURN_RESULT,true),file)
                } finally { http.disconnect() }
            }
            throw ReleaseIssue("redirect_limit")
        } catch(e:Exception) { file.delete(); throw e }
    }
}

/** Only the active request may consume its activity result. Never infer success from RESULT_OK. */
internal class DeviceInstallRoute {
    // Reserve the host's one installer before any download. Never share consent
    // between callers, even if both requested the same artifact.
    private val reserved=java.util.concurrent.atomic.AtomicBoolean()
    private var pending:Pair<Int,(Int)->Unit>?=null
    // Restore the request cursor only. A recreated host must not inherit consent or a callback.
    var nextRequest=22400
        private set
    fun restoreCursor(cursor:Int) {
        if(cursor in nextRequest..24400) nextRequest=cursor
    }
    fun install(guide:SkillGuide, apk:DeviceRelease, result:JSONObject, writable:()->Boolean) =
        install(guide,apk,result,{},writable)

    fun install(guide:SkillGuide, apk:DeviceRelease, result:JSONObject, progress:(String)->Unit, writable:()->Boolean) {
        val host=guide.host
        result.put("previousVersionCode",result.get("installedVersionCode"))
        result.put("phase","request")
        if(!reserved.compareAndSet(false,true)) {
            host.runOnUiThread { guide.finish(DeviceReceipt.failure(result,ReleaseIssue("busy"))) }
            return
        }
        fun finish(receipt:JSONObject) {
            reserved.set(false)
            host.runOnUiThread { guide.finish(receipt) }
        }
        fun failure(error:Exception)=finish(DeviceReceipt.failure(result,error))
        fun verify() {
            try {
                progress("verify")
                if(!guide.current() || !writable())throw ReleaseIssue("stale")
                val cancelled=result.optString("installerResult") in setOf("cancelled","failed")
                apk.inspect(host,result,if(cancelled)null else writable)
                result.put("phase","receipt")
                if(cancelled && result.optBoolean("migrationRequired") && result.getBoolean("installed")) {
                    failure(ReleaseIssue("migration_interrupted"))
                } else if(!result.getBoolean("installed")) {
                    val reason=when(result.optString("installerResult")) {
                        "cancelled" -> "cancelled_or_failed"
                        "failed" -> "install_failed"
                        else -> "not_verified"
                    }
                    failure(ReleaseIssue(reason))
                } else finish(JSONObject().put("ok",true).put("data",result))
            } catch(e:Exception) { failure(e) }
        }
        fun attempt(asked:Boolean) {
            result.put("phase","permission")
            val prepared=try {
                progress(if(host.packageManager.canRequestPackageInstalls()) "download" else "confirm")
                if(!guide.current() || !writable())throw ReleaseIssue("not_writable")
                if(asked) {
                    if(!host.packageManager.canRequestPackageInstalls())throw ReleaseIssue("permission_denied")
                    // Another installer may have finished while Settings was open.
                    if(apk.inspect(host,result).getBoolean("installed"))return verify()
                }
                apk.prepare(host,result,writable) ?: return verify()
            } catch(e:Exception) { return failure(e) }
            val file=prepared.file
            host.runOnUiThread {
                val issue=when {
                    !guide.current() || !writable() -> "stale"
                    !host.visible() -> "background"
                    !host.hasWindow() -> "window_unavailable"
                    pending!=null -> "busy"
                    nextRequest>=24400 -> "request_limit"
                    asked && file==null -> "permission_denied"
                    else -> null
                }
                if(issue!=null) {
                    file?.delete()
                    return@runOnUiThread failure(ReleaseIssue(issue))
                }
                val code=nextRequest++
                pending=code to { outcome:Int ->
                    kotlin.concurrent.thread(name="DeviceReceipt") {
                        file?.delete()
                        if(file==null) attempt(true)
                        else {
                            result.put("installerResultCode",outcome).put("installerResult",when(outcome) {
                                android.app.Activity.RESULT_OK -> "ok"
                                android.app.Activity.RESULT_CANCELED -> "cancelled"
                                else -> "failed"
                            })
                            verify()
                        }
                    }
                    Unit
                }
                progress("confirm")
                try { host.startActivityForResult(prepared.intent,code) }
                catch(_:Exception) { pending=null; file?.delete(); failure(ReleaseIssue("installer_unavailable")) }
            }
        }
        attempt(false)
    }
    fun returned(code:Int,outcome:Int):Boolean {
        val request=pending ?: return false
        if(code!=request.first)return false
        pending=null
        request.second(outcome)
        return true
    }
}
