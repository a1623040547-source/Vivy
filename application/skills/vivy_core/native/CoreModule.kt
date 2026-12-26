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

internal class CoreModule : SkillModule, SkillPages {
    override val id = "vivy_core"
    override val actions = emptySet<String>()
    override fun execute(guide: SkillGuide, request: JSONObject) = guide.fail("unavailable")
    override val routes = emptySet<String>()
    @Composable override fun Home(host: Main, item: InstalledSkill, zh: Boolean, open:(String)->Unit) {
        fun t(en:String,cn:String) = if (zh) cn else en
        var count by remember { mutableIntStateOf(0) }
        SkillTitle(t("Make an app on your phone.", "在手机上，\n做自己的应用。"))
        Column(Modifier.fillMaxWidth().background(androidx.compose.ui.graphics.Brush.linearGradient(
            listOf(Color(0xff202045),Color(0xff292856),Color(0xff524ac2))),MaterialTheme.shapes.extraLarge)
            .padding(horizontal=20.dp,vertical=12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment=Alignment.CenterVertically) {
                Text(t("Counter demo","计数器示例"),Modifier.weight(1f),color=Color(0xffd6d6ef))
                TextButton({count=0}) { Text(t("Reset","重置"),color=Color.White) }
            }
            Text(t("“Add five per tap.”","“每点一次，加五。”"),color=Color.White,fontWeight=FontWeight.SemiBold)
            Row(verticalAlignment=Alignment.CenterVertically) {
                Text(count.toString(),Modifier.weight(1f),style=MaterialTheme.typography.displayLarge,color=Color.White)
                Button({count+=5},Modifier.heightIn(min=56.dp), colors=ButtonDefaults.buttonColors(
                    containerColor=Color(0xffdeff75),contentColor=Color(0xff212143))) {
                    Text("+5",style=MaterialTheme.typography.headlineMedium)
                }
            }
        }
        Text(t("What would you like to do?","你想做什么？"),style=MaterialTheme.typography.titleLarge)
    }
}
