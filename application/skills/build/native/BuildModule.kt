package app.vivy.android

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
        if (runCatching { !WorkspacePath.resolve(requireNotNull(host.skills.target()).getString("path")).host() }.getOrDefault(true)) {
            Text(t("This compiler targets Vivy. Open the Vivy workspace for update details.",
                "此编译器用于构建 Vivy。进入 Vivy 工作区可查看更新详情。"))
            return
        }
        val info = host.skills.buildInfo()
        Text(t("Vivy  /  Local update","Vivy  /  本机更新"), style=MaterialTheme.typography.labelLarge)
        Row(Modifier.fillMaxWidth().background(androidx.compose.ui.graphics.Color(0xffeff4fb),MaterialTheme.shapes.large).padding(18.dp),verticalAlignment=Alignment.CenterVertically) {
            for (next in listOf(false,true)) {
                if (next) Text("→",Modifier.padding(horizontal=12.dp))
                Column(Modifier.weight(1f)) {
                    Text(if(next)t("Next build","下一版") else t("Installed","已安装"))
                    Text(info.optString(if(next)"nextBuild" else "installedBuild"), style=MaterialTheme.typography.headlineMedium,color=if(next) androidx.compose.ui.graphics.Color(0xff204e90) else MaterialTheme.colorScheme.onSurface)
                }
            }
        }
        Text(t("Build capabilities","构建能力"),style=MaterialTheme.typography.titleMedium)
        Column(Modifier.animateContentSize()) {
            SkillField(t("Application", "应用"), info.optString("label"))
            SkillField(t("Compiler", "编译器"), available(info.optBoolean("canCompile")))
            SkillField(t("Update signing", "更新签名"), available(info.optBoolean("canSignUpdate")))
            SkillField(t("APK export", "导出 APK"), available(info.optBoolean("export")))
            var detail by remember { mutableStateOf(false) }
            HorizontalDivider()
            Row(Modifier.fillMaxWidth().clickable { detail = !detail }.padding(vertical = 18.dp)) {
                Text(t("Build details", "构建详情"), Modifier.weight(1f))
                Text(if (detail) "−" else "+")
            }
            if (detail) for (key in info.keys()) SkillField(key, info.optString(key))
        }
    }
}
