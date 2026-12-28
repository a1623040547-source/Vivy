package app.vivy.android

import org.json.JSONObject
import androidx.compose.runtime.Composable
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.material3.*
import androidx.compose.ui.unit.dp

internal class PreviewModule: SkillModule, SkillPages {
    override val routes = setOf("verification")
    @Composable override fun Page(host: Main, route: String, zh: Boolean, open: (String) -> Unit) {
        fun t(en: String, cn: String) = if (zh) cn else en
        SkillTitle(t("Test before installing", "安装前先验证"))
        SkillNote(t("The agent can check changes in the background and report results in chat.",
            "Agent 可以在后台检查改动，在会话中反馈结果。"))
        @Composable fun scope(icon: String, title: String, detail: String) {
            Row(Modifier.fillMaxWidth().padding(vertical=4.dp), horizontalArrangement=Arrangement.spacedBy(16.dp)) {
                SkillIcon(host.skills.artwork(id,icon),title,Modifier.size(24.dp))
                Column(Modifier.weight(1f),verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    SkillNote(detail)
                }
            }
        }
        HorizontalDivider()
        scope("screen",t("Layout", "界面布局"), t("Compare screen renders at different sizes to spot clipped text.",
            "对比不同尺寸的离屏画面，找出被截断的文字。"))
        scope("pointer",t("Interaction", "交互行为"), t("Inspect what changes after a tap, text entry or scroll.",
            "查看点击、输入或滚动前后的界面变化。"))
        scope("checks",t("Logic", "逻辑测试"), t("Run project tests and repeat failed cases after a fix.",
            "运行工程用例，修复后复测失败项。"))
    }

    override val id="ui_preview"
    override val actions=setOf("render","check")
    private val run=PreviewRun()
    override fun execute(guide:SkillGuide,request:JSONObject){
        val logic=request.has("function")
        val observe=!logic && request.optString("observe")=="true"
        val hint=if(observe) guide.t(" The frame will go to the current model once."," 将向当前模型发送一次预览图。") else ""
        guide.confirm(guide.t("Run project code?","执行工程代码？"),guide.t("Only run trusted source and dependencies. They run with Vivy permissions.","仅运行可信源码及其依赖。两者都拥有 Vivy 的应用权限。")+hint,if(logic) guide.t("Run check","运行检查") else guide.t("Preview","预览")){
            run.start(guide,request,guide::current){ result->
                val image=run.image
                run.image=null
                if(observe && result.optBoolean("ok") && image!=null) guide.offerFrame(image){attached->
                    result.getJSONObject("data").put("attached",attached)
                    guide.finish(result)
                } else guide.finish(result)
            }
        }
    }
}
