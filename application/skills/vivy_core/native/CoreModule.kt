package app.vivy.android


import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import org.json.JSONObject
import androidx.compose.foundation.clickable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal class CoreModule : SkillModule, SkillPages {
    override val id = "vivy_core"
    override val actions = emptySet<String>()
    override fun execute(guide: SkillGuide, request: JSONObject) = guide.fail("unavailable")
    override val routes = emptySet<String>()
    @Composable override fun Home(host: Main, item: InstalledSkill, zh: Boolean, open:(String)->Unit) {
        fun t(en:String,cn:String) = if (zh) cn else en
        SkillTitle(t("Improve apps on your phone", "在手机上改进应用"))
        SkillNote(t("Go from an idea to an installable app. You can even change Vivy itself.",
            "从一个想法到能安装的版本。\n也可以直接改进 Vivy 本身。"))
        val colors=MaterialTheme.colorScheme
        @Composable fun entry(icon:String,label:String,detail:String,action:()->Unit){
            Row(Modifier.fillMaxWidth().clickable(role=Role.Button,onClick=action)
                .heightIn(min=60.dp).padding(vertical=8.dp),verticalAlignment=Alignment.CenterVertically,
                horizontalArrangement=Arrangement.spacedBy(14.dp)){
                Glyph(icon,colors.onSurface,Modifier.size(24.dp))
                Column(Modifier.weight(1f)){
                    Text(label,fontWeight=FontWeight.Medium,fontSize=16.sp,lineHeight=22.sp)
                    Text(detail,color=colors.onSurfaceVariant,fontSize=14.sp,lineHeight=20.sp)
                }
                Glyph("arrow",colors.onSurfaceVariant,Modifier.size(16.dp).rotate(-90f))
            }
        }
        Column {
            HorizontalDivider()
            entry("schedule",t("Scheduled tasks","定时任务"),t("Manage tasks in this chat","管理当前会话的任务安排")){
                openSchedules(host)
            }
            HorizontalDivider(Modifier.padding(start=38.dp))
            entry("standby",t("Enter standby","进入驻机模式"),t("Dim Vivy. Press and hold to return.","调暗 Vivy，长按屏幕返回。")){
                host.standby.enter()
            }
            HorizontalDivider()
        }
    }
}
