package app.vivy.android

import androidx.compose.ui.graphics.Color
import org.json.JSONObject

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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription

internal class MobileDesignModule : SkillModule, SkillPages {
    override val id = "mobile_design"
    override val actions = emptySet<String>()
    override fun execute(guide: SkillGuide, request: JSONObject) = guide.fail("unavailable")
    override val routes = setOf("interaction")

    @Composable override fun Page(host:Main,route:String,zh:Boolean,hasDraft:Boolean,startChat:()->Unit,open:(String)->Unit) {
        fun t(en:String,cn:String) = if (zh) cn else en
        SkillTitle(t("Does the text jump when you expand it?", "展开详情，\n文字会跳吗？"))
        val blue=androidx.compose.ui.graphics.Color(0xff18549e)
        val field=androidx.compose.ui.graphics.Color(0xffedf4ff)
        Column(Modifier.fillMaxWidth().background(field,MaterialTheme.shapes.large).padding(16.dp),
                verticalArrangement=Arrangement.spacedBy(12.dp)) {
                Text(t("Interactive example","交互示例"),color=blue,style=MaterialTheme.typography.labelLarge)
                Column(Modifier.fillMaxWidth().background(androidx.compose.ui.graphics.Color.White,MaterialTheme.shapes.medium).padding(14.dp)) {
                    Text(t("Watch the blue line. Open and close the details.","看蓝线，点开再收起。"),style=MaterialTheme.typography.titleMedium)
                    Text(t("Start here","从这里开始"),Modifier.padding(vertical=14.dp),color=blue)
                    HorizontalDivider(color=blue)
                    Disclosure(zh,t("Details","详情"),t("More context appears here, below the original sentence.","新内容在这里出现，原先的文字留在上方。"))
                }
            }
        Text(t("Ask for a UI review","让助手帮你检查界面"),style=MaterialTheme.typography.titleMedium)
        Text(t("Describe the step where you lost your place.","告诉助手，哪一步让你丢了阅读位置。"))
        ChatAction(zh,hasDraft,t("Describe the issue","在对话里描述问题"),blue,startChat)
    }

    @Composable private fun Disclosure(zh:Boolean,label:String,body:String) {
        var shown by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
        Column(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().semantics { stateDescription=if(shown) (if(zh)"已展开" else "Expanded") else (if(zh)"已收起" else "Collapsed") }.clickable(role=androidx.compose.ui.semantics.Role.Button){shown=!shown}
                .heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically) {
                Text(label,Modifier.weight(1f),fontWeight=FontWeight.Medium)
                Text(if(shown)"−" else "+")
            }
            AnimatedVisibility(shown) { Text(body,Modifier.padding(bottom=12.dp)) }
        }
    }
}
