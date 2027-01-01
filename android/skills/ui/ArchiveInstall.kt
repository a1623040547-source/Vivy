package app.vivy.android

import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject

private const val releaseJson = """{"id":"archive","runtime":"device","hostApi":1,"package":"dev.vivy.archive","versionCode":11,"signerSha256":"a46befe102216f3662024e17764f5679a55aff69b21914f251e87f2c6b80b967","bytes":55594,"tag":"v1.0.0-r11","asset":"Archive-1.0.0-r11.apk","sha256":"45d242adac662dd4390c0aa65c6bc49e9979fd4f57662a095b3b12fc29e4fa83"}"""
private val archiveSigner = JSONObject(releaseJson).getString("signerSha256")

internal fun isArchiveReader(entry:DeviceEntry) = entry.id == "archive" && entry.component.packageName == "dev.vivy.archive" &&
    entry.component.className == "dev.vivy.archive.Reader" && entry.signer == archiveSigner

@Composable
internal fun ArchiveInstall(screen:ChatScreen, page:AppPage, zh:Boolean, ink:Color, installed:()->Unit) {
    val host=screen.host
    var state by remember { mutableStateOf("ready") }
    fun t(en:String,cn:String)=if(zh) cn else en
    fun current()=screen.current() && page.isShowing && !screen.trial
    fun start() {
        if(!current() || state !in setOf("ready","denied","failed","busy"))return
        state="verify"
        val guide=SkillGuide(host,page=::current) { receipt ->
            val data=receipt.optJSONObject("data")
            if(receipt.optBoolean("ok") && data?.optBoolean("installed")==true) installed()
            else state=when(data?.optString("reason")) {
                "permission_denied","cancelled_or_failed" -> "denied"
                "busy" -> "busy"
                "signer_mismatch","stale_binding","identity_collision","ambiguous_id","debug_signer","debug_package" -> "identity"
                "incompatible_sdk" -> "unsupported"
                else -> if(data?.optString("phase")=="download") "failed" else "unknown"
            }
        }
        host.io.execute {
            val data=JSONObject()
            try {
                val release=DeviceRelease("archive","a1623040547-source/vivy-archive",JSONObject(releaseJson))
                release.inspect(host,data)
                if(data.optBoolean("migrationRequired"))throw ReleaseIssue("legacy_workspace")
                if(data.getBoolean("installed")) {
                    host.runOnUiThread { guide.finish(JSONObject().put("ok",true).put("data",data)) }
                } else host.skills.deviceInstall.install(guide,release,data,progress={ phase ->
                    host.runOnUiThread { if(guide.current())state=phase }
                }) { guide.current() }
            } catch(e:Exception) {
                host.runOnUiThread { guide.finish(DeviceReceipt.failure(data,e)) }
            }
        }
    }
    Text(when(state) {
        "ready" -> t("Archive is a separate app for Android 10 or later. Android will ask you to confirm installation.","Archive 是独立应用，需要 Android 10 或更高版本。安装须经系统确认。")
        "confirm" -> t("Waiting for Android to confirm installation.","等待 Android 确认安装。")
        "download" -> t("Downloading and checking Archive…","正在下载并核验 Archive…")
        "verify" -> t("Checking the installed app…","正在检查已安装的应用…")
        "failed" -> t("Download failed. Check your connection and try again.","下载未完成，请检查网络后重试。")
        "denied" -> t("Archive was not installed.","未安装 Archive。")
        "busy" -> t("Another installation is in progress.","另一项安装正在进行。")
        "identity" -> t("Check the installed app’s identity. Your data is unchanged.","请核对已安装应用的身份，原有数据未改动。")
        "unsupported" -> t("Requires Android 10 or later.","需要 Android 10 或更高版本。")
        else -> t("Installation could not be verified. Check Applications.","未能核实安装结果，请返回应用列表查看。")
    })
    if(state in setOf("ready","denied","failed","busy")) {
        Button(onClick=::start,modifier=Modifier.heightIn(min=48.dp),colors=ButtonDefaults.buttonColors(
            containerColor=ink,contentColor=MaterialTheme.colorScheme.surface)) {
            Text(if(state=="failed" || state=="busy") t("Retry","重试") else t("Install Archive","安装 Archive"))
        }
    }
    Text(t("Installation does not bind Archive or enable agent access.","安装不会自动绑定 Archive 或启用智能体访问。"),
        fontSize=14.sp,color=ink.copy(alpha=.7f))
}
