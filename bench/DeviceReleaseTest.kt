package app.vivy.android

import java.io.File
import java.security.MessageDigest
import org.json.JSONObject

// Offline policy tests. The bytes are synthetic. Android must still verify the signer and entry.
fun main() {
    val bytes=byteArrayOf(1,2,3)
    val digest=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it)}
    val file=File.createTempFile("release-test",".bin")
    fun issue(expected:String, run:()->Unit) {
        try { run(); error("Expected $expected") }
        catch(e:ReleaseIssue) { check(e.reason==expected) }
    }
    try {
        for(id in listOf("notes","gallery")) {
            val manifest=JSONObject().put("id",id).put("package","sample.$id").put("hostApi",1)
                .put("versionCode",8).put("signerSha256","a".repeat(64)).put("sha256",digest)
                .put("bytes",3).put("runtime","device").put("tag","v8").put("asset","$id.apk")
            val apk=DeviceRelease(id,"sample/$id @ "+"0".repeat(40),manifest)
            apk.verifyVersion(7,false) { error("An older release has different bytes") }
            issue("newer_installed"){apk.verifyVersion(9,false){file}}
            file.writeBytes(bytes)
            apk.verifyVersion(8,false){file}
            issue("split_package"){apk.verifyVersion(8,true){file}}
            file.writeBytes(byteArrayOf(3,2,1))
            issue("installed_digest_mismatch"){apk.verifyVersion(8,false){file}}
            file.writeBytes(byteArrayOf())
            issue("installed_size_mismatch"){apk.verifyVersion(8,false){file}}
        }
    } finally { file.delete() }
    check(DeviceReceipt.next(false,false,false,false)=="install")
    check(DeviceReceipt.next(false,true,false,true)=="update")
    check(DeviceReceipt.next(true,false,true,false)=="migrate")
    check(DeviceReceipt.next(true,false,false,false)=="bind")
    check(DeviceReceipt.next(true,false,false,true)=="none")
    fun failure(error:Exception,phase:String="installed_package"):JSONObject {
        val result=DeviceReceipt.failure(JSONObject().put("phase",phase).put("installedVersionCode",7),error)
        check(!result.getBoolean("ok") && !result.toString().contains("private-text"))
        return result.getJSONObject("data").also {
            check(it.getString("phase")==phase && it.getLong("installedVersionCode")==7L && it.has("hint"))
        }
    }
    check(failure(ReleaseIssue("stale_binding")).getString("nextAction")=="review_binding")
    check(failure(ReleaseIssue("signer_mismatch")).getString("nextAction")=="resolve_conflict")
    check(failure(SkillImport.Conflict("patch","private-text"),"migration").getString("nextAction")=="review_migration")
    check(failure(ReleaseIssue("cancelled_or_failed"),"receipt").getString("nextAction")=="inspect")
    check(failure(DeviceRelease.DownloadFailure(403),"download").getInt("http")==403)
    check(failure(Exception("private-text")).getString("reason")=="verification_failed")
    println("PASS device release versions, actions, conflict reasons and redaction")
}
