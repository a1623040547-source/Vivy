package app.vivy.android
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
    override val routes = setOf("interaction","review")

    @Composable override fun Page(host:Main, route:String, zh:Boolean, hasDraft:Boolean, startChat:()->Unit, open:(String)->Unit) {
        fun t(en:String,cn:String) = if (zh) cn else en
        val blue=androidx.compose.ui.graphics.Color(0xff18549e)
        val field=androidx.compose.ui.graphics.Color(0xffedf4ff)
        val review=route=="review"
        Text(t("Motion   /   Reading position","动效   /   阅读位置"),color=blue,style=MaterialTheme.typography.labelLarge)
        Text(if(review)t("Does the text move?","原来的文字移动了吗？") else t("Keep your place","留在原处"),
            style=MaterialTheme.typography.headlineMedium,fontWeight=FontWeight.SemiBold)
        Text(if(review)t("Compare the two blue markers.","看两侧蓝色标记是否对齐。")
            else t("Read the first line, then open the details.","记住第一行的位置，再展开详情。"))
        if(review) {
            Row(Modifier.fillMaxWidth().background(field,MaterialTheme.shapes.large).padding(12.dp),
                horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                for (opened in listOf(false,true)) {
                    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                        Text(if(opened)t("Expanded","已展开") else t("Collapsed","已收起"),style=MaterialTheme.typography.labelMedium)
                        Column(Modifier.fillMaxWidth().background(androidx.compose.ui.graphics.Color.White,MaterialTheme.shapes.medium)
                            .padding(10.dp),verticalArrangement=Arrangement.spacedBy(10.dp)) {
                            Text(t("Start here","从这里开始"),color=blue,fontWeight=FontWeight.SemiBold)
                            HorizontalDivider(color=blue,thickness=2.dp)
                            Text(if(opened)t("Details  −","详情  −") else t("Details  +","详情  +"),style=MaterialTheme.typography.bodyMedium)
                            if(opened) for(fraction in listOf(1f,.7f,.8f))
                                Box(Modifier.fillMaxWidth(fraction).height(4.dp).background(field))
                        }
                    }
                }
            }
            Text(t("Only the space below the marker changes. A moving first line makes the reader search again.",
                "变化只发生在蓝线下方。首行一旦移动，读者就得重新找位置。"))
            Disclosure(zh,t("How to compare results","怎样对照实测"),t("Repeat on the same screen with the same text size. Use video for motion and frame traces for delays.",
                "在相同屏幕和字号下重复操作。用录屏检查位置变化，用帧追踪排查卡顿。"))
        } else {
            Column(Modifier.fillMaxWidth().background(field,MaterialTheme.shapes.large).padding(16.dp),
                verticalArrangement=Arrangement.spacedBy(12.dp)) {
                Text(t("Interactive example","交互示例"),color=blue,style=MaterialTheme.typography.labelLarge)
                Column(Modifier.fillMaxWidth().background(androidx.compose.ui.graphics.Color.White,MaterialTheme.shapes.medium).padding(14.dp)) {
                    Text(t("Article preview","文章预览"),style=MaterialTheme.typography.titleMedium)
                    Text(t("Start here","从这里开始"),Modifier.padding(vertical=14.dp),color=blue)
                    HorizontalDivider(color=blue)
                    Disclosure(zh,t("Details","详情"),t("More context appears here, below the original sentence.","新内容在这里出现，原先的文字留在上方。"))
                }
            }
            Text(t("Try reversing mid-motion","试试中途反向"),style=MaterialTheme.typography.titleMedium)
            Text(t("Tap Details twice before the section finishes opening.","在完全展开前，再点一次详情。"))
            TextButton({open("review")}) { Text(t("Review a change","如何评估")+"  ›",color=blue) }
            Disclosure(zh,t("Try larger text","大字号下再看"),t("Check that the sentence wraps and the control stays visible.","检查文字能否换行、按钮是否仍然可见。"))
        }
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
