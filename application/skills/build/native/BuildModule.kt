package app.vivy.android

import androidx.compose.ui.graphics.Color

import androidx.compose.runtime.*
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.material3.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.json.JSONObject

internal class BuildModule : SkillModule, SkillPages {
    override val id = "build"
    override val actions = emptySet<String>()
    override fun execute(guide: SkillGuide, request: JSONObject) = guide.fail("unavailable")
    override val routes = setOf("build")

    @Composable override fun Page(host:Main, route:String, zh:Boolean, hasDraft:Boolean, startChat:()->Unit, open:(String)->Unit) {
        fun t(en:String,cn:String) = if (zh) cn else en
        fun available(ok:Boolean) = if(ok)t("Available","可用") else t("Unavailable","不可用")
        val target = host.skills.target() ?: return
        val path = runCatching { WorkspacePath.resolve(target.getString("path")) }.getOrNull()
        if (path==null || target.optBoolean("unavailable")) {
            Text(t("Workspace unavailable", "工作区不可用"))
            return
        }
        val info = host.skills.buildInfo()
        val external=!path.host()
        val name=listOf(target.optString("projectName"),target.optString("distinguish")).filter { it.isNotBlank() }.joinToString(" · ")
        SkillTitle(t("Try your changes on Android.", "把改动装进手机。"))
        Text(if(external)t("Package $name as a standalone Android app.", "将「$name」打包为独立的 Android 应用。")
            else t("Update Vivy on this device.","在本机更新 Vivy。"))
        SkillIllustration(host.skills.artwork(id,"illustration"))
        if (!external) {
            Text(t("Installed → Next build","已安装 → 下一版"),style=MaterialTheme.typography.labelLarge)
            Text(info.optString("installedBuild")+" → "+info.optString("nextBuild"), style=MaterialTheme.typography.headlineMedium)
        }
        SkillField(t("Built-in compiler","内置编译器"),available(info.optBoolean(if(external)"standalone" else "canCompile")))
        Text(if(external)t("Choose where to save the APK. Android asks before installing it.","构建后选择保存位置。安装时由你确认。")
            else t("Confirm the update in Android after signing.","签名后，在 Android 中确认更新。"))
        ChatAction(zh,hasDraft,t("Request a build in chat","去对话里请求构建"),Color(0xff4934a9),startChat)
        Disclosure(t("Build details","检查构建目标")) {
            if(!external) {
                SkillField(t("Update signing", "更新签名"), available(info.optBoolean("canSignUpdate")))
                SkillField(t("APK export", "导出 APK"), available(info.optBoolean("export")))
            }
            Text(t("Package","包名"),style=MaterialTheme.typography.labelLarge)
            Text(if(external) path.project else info.optString("target"))
            Text(t("Workspace","工作区"),style=MaterialTheme.typography.labelLarge)
            Text(target.optString("path"))
            Text(t("Revision","修订"),style=MaterialTheme.typography.labelLarge)
            Text(target.optString("revision"),style=MaterialTheme.typography.bodySmall)
        }
    }
}
