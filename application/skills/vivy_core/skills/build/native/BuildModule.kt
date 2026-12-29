package app.vivy.android


import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.json.JSONObject

internal class BuildModule : SkillModule, SkillPages {
    override val id = "build"
    override val actions = emptySet<String>()
    override fun execute(guide: SkillGuide, request: JSONObject) = guide.fail("unavailable")
    override val routes = setOf("build")

    @Composable override fun Page(host:Main, route:String, zh:Boolean, open:(String)->Unit) {
        fun t(en:String,cn:String) = if (zh) cn else en
        fun available(ok:Boolean) = if(ok)t("Available","可用") else t("Unavailable","不可用")
        val target = skillTarget(host) ?: return
        val path = runCatching { WorkspacePath.resolve(target.getString("path")) }.getOrNull()
        if (path==null || target.optBoolean("unavailable")) {
            Text(t("Workspace unavailable", "工作区不可用"))
            return
        }
        val info = host.skills.buildInfo()
        val external=!path.host()
        val name=listOf(target.optString("projectName"),target.optString("distinguish")).filter { it.isNotBlank() }.joinToString(" · ")
        SkillTitle(if (external) t("Package standalone app","打包独立应用") else t("Update this app","更新本机应用"))
        SkillField(t("Build target","构建目标"),name)
        if (!external) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            for (installed in listOf(true, false)) {
                if (!installed) Text("→", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.headlineSmall)
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SkillNote(if (installed) t("Installed","已安装") else t("Next build","下一版"))
                    Text(info.optString(if (installed) "installedBuild" else "nextBuild"), fontWeight = FontWeight.SemiBold,
                        style = MaterialTheme.typography.headlineMedium,
                        color = if (installed) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
                }
            }
        }
        SkillField(t("Built-in compiler","内置编译器"),available(info.optBoolean(if(external)"standalone" else "canCompile")))
        Disclosure(t("Build details","构建详情")) {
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
        SkillNote(if(external)t("The APK is saved in the project. Confirm installation if Android asks.","APK 自动保存在项目中。仅在 Android 提示时确认安装。")
            else t("After signing, confirm only if Android asks.","签名后，仅在 Android 提示时确认更新。"))
    }
}
