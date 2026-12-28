package app.vivy.android

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONObject

@Composable internal fun WebPanel(origin:String,status:String,tabs:Int,steps:Int,zh:Boolean,ink:Color,
    failed:Boolean,svg:String?,controls:List<Pair<String,String>>,act:(String)->Unit,content:@Composable ()->Unit){
    val shape=RoundedCornerShape(8.dp)
    val line=ink.copy(alpha=.12f)
    val warning=if(ink.luminance()>.5f)Color(0xffffad96) else Color(0xffa63421)
    val counts=buildList {
        if(tabs>1)add(if(zh)"$tabs 个标签页" else "$tabs tabs")
        if(steps>0)add(if(zh)"$steps 步" else if(steps==1)"1 step" else "$steps steps")
    }
    Column(Modifier.fillMaxWidth().clip(shape).border(1.dp,line,shape).background(ink.copy(alpha=.022f))
        .semantics { testTag="webBrowserCard" }){
        Row(Modifier.fillMaxWidth().padding(horizontal=14.dp,vertical=12.dp),
            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
            Box(Modifier.size(36.dp).background(Color(0xffe0f2ec),RoundedCornerShape(8.dp)),contentAlignment=Alignment.Center){
                SkillIcon(svg,"Web",Modifier.size(21.dp))
            }
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(2.dp)){
                Text(origin.removePrefix("https://").ifBlank {if(zh)"网页浏览器" else "Browser"},
                    color=ink,fontSize=15.sp,lineHeight=21.sp,fontWeight=FontWeight.SemiBold)
                BoxWithConstraints(Modifier.fillMaxWidth()){
                    val measure=rememberTextMeasurer()
                    val style=TextStyle(fontSize=13.sp,lineHeight=19.sp)
                    val label=if(failed)status else (0..counts.size).map { (listOf(status)+counts.drop(it)).joinToString(" · ") }
                        .firstOrNull { measure.measure(it,style).size.width<=constraints.maxWidth } ?: status
                    Text(label,color=if(failed)warning else ink.copy(alpha=.68f),style=style)
                }
            }
        }
        Column(Modifier.fillMaxWidth().padding(horizontal=14.dp)){content()}
        if(controls.isNotEmpty()){
            HorizontalDivider(color=line)
            WebActionRow(controls,ink,act)
        }
    }
}

@Composable internal fun WebActionRow(items:List<Pair<String,String>>,ink:Color,act:(String)->Unit){
    BoxWithConstraints(Modifier.fillMaxWidth()){
        val style=TextStyle(fontSize=14.sp,lineHeight=20.sp,fontWeight=FontWeight.Medium,textAlign=TextAlign.Center)
        val measure=rememberTextMeasurer()
        val padding=with(LocalDensity.current){20.dp.roundToPx()}
        val stacked=items.any { (measure.measure(it.first,style).size.width+padding)*items.size>constraints.maxWidth }
        @Composable fun cell(item:Pair<String,String>,modifier:Modifier){
            Box(modifier.heightIn(min=48.dp).clickable(role=Role.Button){act(item.second)}
                .padding(horizontal=8.dp,vertical=10.dp),contentAlignment=Alignment.Center){
                Text(item.first,color=ink,style=style)
            }
        }
        if(stacked)Column {for(item in items)cell(item,Modifier.fillMaxWidth())}
        else Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            items.forEachIndexed { index,item->
                if(index>0)VerticalDivider(Modifier.height(16.dp),color=ink.copy(alpha=.14f))
                cell(item,Modifier.weight(1f))
            }
        }
    }
}

@Composable fun WebPanelCheck(input:JSONObject){
    val failed=input.optBoolean("failed")
    var state by remember {mutableStateOf(if(failed)"浏览器连接中断" else "正在读取网页")}
    Column(Modifier.padding(16.dp)){
        WebPanel("https://m.taobao.com",state,2,5,true,Color(0xff191919),failed,input.optString("svg"),
            if(failed)listOf("重新连接" to "retry") else listOf("查看" to "view","暂停" to "pause","接管" to "take"),
            {state=it}){}
    }
}
