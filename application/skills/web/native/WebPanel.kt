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

@Composable internal fun WebPanel(origin:String,status:String,tabs:Int,steps:Int,zh:Boolean,ink:Color,
    failed:Boolean,svg:String?,controls:List<Pair<String,String>>,act:(String)->Unit,content:@Composable ()->Unit){
    val headerAction=controls.singleOrNull()?.takeIf { it.second=="view" }
    val shape=RoundedCornerShape(18.dp)
    val line=ink.copy(alpha=.12f)
    val warning=if(ink.luminance()>.5f)Color(0xffffad96) else Color(0xffa63421)
    val counts=buildList {
        if(tabs>1)add(if(zh)"$tabs 个标签页" else "$tabs tabs")
        if(steps>0)add(if(zh)"$steps 步" else if(steps==1)"1 step" else "$steps steps")
    }
    Column(Modifier.fillMaxWidth().clip(shape).border(1.dp,line,shape).background(ink.copy(alpha=.012f))
        .semantics { testTag="webBrowserCard" }){
        Row(Modifier.fillMaxWidth().padding(horizontal=14.dp,vertical=12.dp),
            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
            SkillIcon(svg,"Web",Modifier.size(24.dp))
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
            if(headerAction!=null){
                TextButton({act(headerAction.second)},Modifier.widthIn(min=48.dp,max=92.dp).heightIn(min=48.dp)){
                    Text(headerAction.first,color=ink,fontSize=14.sp,lineHeight=20.sp)
                }
            }
        }
        Column(Modifier.fillMaxWidth().padding(horizontal=14.dp)){content()}
        if(headerAction==null && controls.isNotEmpty()){
            WebActionRow(controls,ink,act)
        }
    }
}

@Composable internal fun WebActionRow(items:List<Pair<String,String>>,ink:Color,act:(String)->Unit){
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal=6.dp).padding(bottom=4.dp)){
        val style=TextStyle(fontSize=14.sp,lineHeight=20.sp,fontWeight=FontWeight.Medium,textAlign=TextAlign.Center)
        val measure=rememberTextMeasurer()
        val padding=with(LocalDensity.current){20.dp.roundToPx()}
        val stacked=items.any { (measure.measure(it.first,style).size.width+padding)*items.size>constraints.maxWidth }
        @Composable fun cell(item:Pair<String,String>,modifier:Modifier){
            Box(modifier.heightIn(min=48.dp).clip(RoundedCornerShape(14.dp)).clickable(role=Role.Button){act(item.second)}
                .padding(horizontal=8.dp,vertical=10.dp),contentAlignment=Alignment.Center){
                Text(item.first,color=ink,style=style)
            }
        }
        if(stacked)Column {for(item in items)cell(item,Modifier.fillMaxWidth())}
        else Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            items.forEach { item->
                cell(item,Modifier.weight(1f))
            }
        }
    }
}
