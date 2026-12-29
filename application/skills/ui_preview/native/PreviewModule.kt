package app.vivy.android

import org.json.JSONObject
import androidx.compose.runtime.Composable
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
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
        NarrowExample(zh)
        scope("screen",t("Layout", "界面布局"), t("Does the full draft fit on a narrow screen?",
            "窄屏上能看全草稿吗？"))
        scope("pointer",t("Interaction", "交互行为"), t("Does Send change to Stop after a tap?",
            "轻点发送后，按钮会变成停止吗？"))
        scope("checks",t("Logic", "逻辑测试"), t("Do the project tests pass after the fix?",
            "修复后，工程测试通过了吗？"))
    }

    @Composable private fun NarrowExample(zh:Boolean) {
        val colors=MaterialTheme.colorScheme
        val draft=if(zh) "把发送按钮放在输入框下方，留出更多空间。" else "Move Send below the draft to leave more room for text."
        @Composable fun sendMark() {
            Surface(shape=CircleShape,color=colors.onSurface) {
                Glyph("send",colors.surface,Modifier.padding(7.dp).size(20.dp))
            }
        }
        Surface(color=colors.onSurface.copy(alpha=.045f),shape=RoundedCornerShape(22.dp)) {
            Column(Modifier.fillMaxWidth().padding(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                Text(if(zh) "示例 · 窄屏输入" else "Example · Narrow screen",
                    style=MaterialTheme.typography.labelLarge,color=colors.onSurfaceVariant)
                Column(Modifier.widthIn(max=300.dp).fillMaxWidth().align(Alignment.CenterHorizontally)
                    .clearAndSetSemantics {
                        contentDescription=if(zh) "上下排列后，原先被截断的草稿可以完整显示。" else
                            "The first layout cuts off the draft. Moving the controls below it shows the full text."
                    },verticalArrangement=Arrangement.spacedBy(10.dp)) {
                    Surface(shape=RoundedCornerShape(24.dp),color=colors.surface) {
                        Row(Modifier.fillMaxWidth().padding(start=12.dp,end=8.dp,top=8.dp,bottom=8.dp),
                            horizontalArrangement=Arrangement.spacedBy(10.dp),verticalAlignment=Alignment.CenterVertically) {
                            Glyph("add",colors.onSurface,Modifier.size(20.dp))
                            Text(draft,Modifier.weight(1f),style=MaterialTheme.typography.bodyLarge,
                                maxLines=1,overflow=TextOverflow.Ellipsis)
                            sendMark()
                        }
                    }
                    Surface(shape=RoundedCornerShape(24.dp),color=colors.surface) {
                        Column(Modifier.fillMaxWidth().padding(start=12.dp,end=8.dp,top=12.dp,bottom=8.dp),
                            verticalArrangement=Arrangement.spacedBy(8.dp)) {
                            Text(draft,Modifier.padding(end=6.dp),style=MaterialTheme.typography.bodyLarge)
                            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,
                                verticalAlignment=Alignment.CenterVertically) {
                                Glyph("add",colors.onSurface,Modifier.size(20.dp))
                                sendMark()
                            }
                        }
                    }
                }
            }
        }
    }

    override val id="ui_preview"
    override val actions=setOf("render","check","runs")
    private val run=PreviewRun()
    override fun execute(guide:SkillGuide,request:JSONObject){
        if(request.optString("action")=="runs"){
            val host=guide.host
            val owner=host.thread
            host.workspace.execute {
                val receipt=try {
                    val target=host.skills.target()
                    val result=VerificationRuns.read(host.cacheDir,target,request.optString("run_id"),
                        if(request.has("offset"))request.getString("offset").toInt() else 0)
                    val now=host.skills.target()
                    when {
                        owner!=host.thread || now.optBoolean("unavailable") || now.optString("id")!=target.optString("id") ||
                            now.optString("path")!=target.optString("path") -> SkillSpace.failure("stale")
                        result==null -> SkillSpace.failure("not_found")
                        else -> JSONObject().put("ok",true).put("data",result)
                    }
                } catch(_:Exception){ SkillSpace.failure("invalid") }
                host.runOnUiThread { guide.finish(receipt) }
            }
            return
        }
        val logic=request.has("function")
        val observe=!logic && request.optString("observe")=="true"
        val hint=if(observe) guide.t(" The frame will go to the current model once."," 将向当前模型发送一次预览图。") else ""
        guide.confirm(guide.t("Run project code?","执行工程代码？"),guide.t("Only run trusted source and dependencies. They run with Vivy permissions.","仅运行可信源码及其依赖。两者都拥有 Vivy 的应用权限。")+hint,if(logic) guide.t("Run check","运行检查") else guide.t("Preview","预览")){
            run.start(guide,request,guide::current){ result->
                val image=run.image
                run.image=null
                if(observe && image!=null) guide.offerFrame(image){attached->
                    result.getJSONObject("data").put("attached",attached)
                    guide.finish(result)
                } else guide.finish(result)
            }
        }
    }
}
