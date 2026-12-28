package app.vivy.android

import org.json.JSONObject
import androidx.compose.runtime.Composable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.*
import androidx.compose.ui.unit.dp

internal class PreviewModule: MessageProvider, SkillPages {
    override val types=setOf("render")
    @Composable override fun Render(message:MessageContent,context:MessageRenderContext) {
        RenderEvidence(context.screen,message.reference,context.zh)
    }
    override val routes = setOf("verification")
    @Composable override fun Page(host: Main, route: String, zh: Boolean, open: (String) -> Unit) {
        fun t(en: String, cn: String) = if (zh) cn else en
        SkillTitle(t("Check changes before installing", "先验证，再决定是否安装"))
        SkillNote(t("The agent can test changes in the background and report results in chat.",
            "开发时，Agent 可以在后台按需验证改动，在会话里告诉你结果。"))
        @Composable fun scope(title: String, detail: String) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                SkillNote(detail)
            }
        }
        HorizontalDivider()
        scope(t("Screen preview", "界面预览"), t("Render a screen offscreen to check spacing and text at different sizes.",
            "离屏渲染不同尺寸的界面，检查文字和布局，不占用当前屏幕。"))
        scope(t("Interaction", "交互行为"), t("The agent checks how screens respond to taps, typing and scrolling.",
            "模拟点击、输入和滚动，检查操作后界面是否符合预期。"))
        scope(t("Logic", "逻辑测试"), t("Run project cases, investigate failures and retest the fix.",
            "运行工程用例，定位失败原因，修复后再验证。"))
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
