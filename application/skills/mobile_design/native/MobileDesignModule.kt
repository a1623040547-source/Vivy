package app.vivy.android

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.animation.*
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.selection.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import org.json.JSONObject

internal class MobileDesignModule : SkillModule, SkillPages {
    override val id = "mobile_design"
    override val routes = setOf("design")
    override val actions = setOf("contrast")

    override fun execute(guide: SkillGuide, request: JSONObject) {
        if(request.optString("action")!="contrast") return guide.fail("unavailable")
        fun luminance(key:String):Double? {
            val value=request.optString(key)
            if(!value.matches(Regex("#[0-9a-fA-F]{6}")))return null
            return android.graphics.Color.luminance(android.graphics.Color.parseColor(value)).toDouble()
        }
        val fg=luminance("foreground") ?: return guide.fail("invalid")
        val bg=luminance("background") ?: return guide.fail("invalid")
        val ratio=(maxOf(fg,bg)+0.05)/(minOf(fg,bg)+0.05)
        guide.finish(JSONObject().put("ok",true).put("data",JSONObject()
            .put("ratio",ratio).put("normalTextAA",ratio>=4.5).put("largeTextAA",ratio>=3.0)))
    }

    @Composable override fun Page(host:Main,route:String,zh:Boolean,open:(String)->Unit){
        fun t(en:String,cn:String)=if(zh)cn else en
        val spec=host.skills.palette()
        val colors=MaterialTheme.colorScheme
        val ink=spec?.let{Color(it.ink)} ?: colors.onSurface
        val paper=spec?.let{Color(it.paper)} ?: colors.surface
        val accent=spec?.let{Color(it.accent)} ?: ink
        val radius=((spec?.radius ?: 23)+6).dp
        val body=(spec?.body ?: 17).sp
        val muted=colors.onSurfaceVariant
        val states=listOf(t("Short","短句"),t("Multiline","多行"),t("Sent","已发送"))
        val short=t("Tidy up.","整理一下。")
        val long=t("Tidy up. Keep Send within reach as I type.",
            "整理一下。长消息向上展开，发送键留在手边。")
        var step by rememberSaveable { mutableIntStateOf(1) }
        val captions=listOf(
            t("A short draft fits between the two actions.","短句放在两个操作之间，一行就够。"),
            t("Longer drafts grow upward. Both controls stay under your thumbs.","长句向上展开，正文占满行宽。两侧按钮留在原位。"),
            t("While Vivy works, Stop takes the place of Send.","消息进入对话。任务运行时，原来的发送键变为停止键。")
        )
        Column(verticalArrangement=Arrangement.spacedBy(7.dp)){
            Text(t("Room to write","给文字留出空间"),fontWeight=FontWeight.Bold,
                fontSize=27.sp,lineHeight=34.sp,modifier=Modifier.semantics { heading() })
            Text(t("The agent can tailor layout and motion to the purpose of each screen.",
                "开发时，Agent 可根据页面用途调整布局、动效和反馈。"),
                fontSize=16.sp,lineHeight=23.sp,color=muted)
        }
        Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(12.dp)){
            HorizontalDivider()
            Text(t("Vivy composer  ·  Design study","Vivy 输入框  ·  设计示例"),
                fontSize=14.sp,lineHeight=20.sp,color=muted,fontWeight=FontWeight.Medium)
            // The study is local. It borrows the live typography and geometry but never
            // attaches to a conversation, an editable field, a file picker or a task.
            val rtl=LocalLayoutDirection.current==LayoutDirection.Rtl
            val density=LocalDensity.current
            var drag by remember { mutableFloatStateOf(0f) }
            val travelWidth=with(density){112.dp.toPx()}
            val fraction=(drag/travelWidth).coerceIn(-1f,1f)
            val position by animateFloatAsState(
                (step+(if(rtl)fraction else -fraction)).coerceIn(0f,2f),
                tween(if(drag==0f)180 else 0),label="composer study")
            Box(Modifier.fillMaxWidth()
                .draggable(rememberDraggableState{drag+=it},Orientation.Horizontal,
                    onDragStarted={drag=0f},onDragStopped={velocity->
                        val travel=if(kotlin.math.abs(velocity)>with(density){500.dp.toPx()})velocity else drag
                        if(kotlin.math.abs(travel)>with(density){36.dp.toPx()})
                            step=(step+if((travel<0) != rtl)1 else -1).coerceIn(0,2)
                        drag=0f
                    }).clearAndSetSemantics{
                        contentDescription=states[step]+" · "+captions[step]
                    }.drawBehind{
                        val unit=12.dp.toPx()
                        val faint=ink.copy(alpha=.12f)
                        var y=size.height-46.dp.toPx()
                        while(y>0f){
                            var x=size.width/2 % unit
                            while(x<size.width){drawCircle(faint,.75.dp.toPx(),Offset(x,y)); x+=unit}
                            y-=unit
                        }
                    }.padding(horizontal=6.dp,vertical=18.dp),
                contentAlignment=Alignment.BottomCenter){
                // Keep bubble and composer together during reversals. Each layer
                // draws a complete state, with controls anchored to the same baseline.
                Crossfade(step,Modifier.fillMaxWidth(),animationSpec=tween(160),label="draft handoff"){scene->
                    Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.BottomEnd){
                        // Reserve the same height in every layer, even at large font scales.
                        Column(Modifier.fillMaxWidth().alpha(0f).clearAndSetSemantics {}){
                            Text(long,Modifier.padding(horizontal=26.dp,vertical=10.dp),
                                fontSize=body,lineHeight=body*1.45f,maxLines=5,overflow=TextOverflow.Ellipsis)
                            Spacer(Modifier.height(80.dp))
                        }
                        if(scene==2){
                            Text(long,Modifier.padding(start=20.dp,bottom=70.dp).background(spec?.let{Color(it.bubble)} ?: colors.surfaceVariant,
                                RoundedCornerShape(radius-6.dp)).padding(horizontal=16.dp,vertical=10.dp),
                                fontSize=body,lineHeight=body*1.45f,color=ink,maxLines=5,overflow=TextOverflow.Ellipsis)
                        }
                        val shape=RoundedCornerShape(radius)
                        Box(Modifier.fillMaxWidth().softEdge(radius).background(paper,shape)
                            .border(1.dp,Color(0xffd9dde2),shape).clip(shape)
                            .padding(4.dp),
                            contentAlignment=Alignment.BottomStart){
                            val wide=scene==1
                            if(wide){
                                Text(long,Modifier.fillMaxWidth().padding(horizontal=12.dp).padding(top=12.dp,bottom=60.dp),
                                    color=ink,fontSize=body,lineHeight=24.sp,maxLines=5,overflow=TextOverflow.Ellipsis)
                            }
                            else Text(if(scene==0) short else t("Message","发消息"),
                                Modifier.fillMaxWidth().padding(start=51.dp,
                                    end=56.dp,top=12.dp,bottom=12.dp),
                                color=if(scene==2)ink.copy(alpha=.65f)else ink,fontSize=body,lineHeight=24.sp,
                                maxLines=1,overflow=TextOverflow.Ellipsis)
                            Spacer(Modifier.height(48.dp))
                        }
                    }
                }
                Box(Modifier.fillMaxWidth().padding(4.dp)){
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                        Box(Modifier.size(48.dp),contentAlignment=Alignment.Center){Glyph("add",ink,Modifier.size(20.dp))}
                        Box(Modifier.size(48.dp),contentAlignment=Alignment.Center){
                            Box(Modifier.size(38.dp).background(accent,CircleShape),contentAlignment=Alignment.Center){
                                Crossfade(step==2,animationSpec=tween(120),label="send or stop"){busy->
                                    Glyph(if(busy)"stop" else "send",Color.White)
                                }
                            }
                        }
                    }
                }
            }
            Column(Modifier.fillMaxWidth().selectableGroup()){
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)){
                    states.forEachIndexed { index,name->
                        Text(name,Modifier.weight(1f).fillMaxHeight().selectable(selected=step==index,role=Role.RadioButton,
                            onClick={step=index}).heightIn(min=48.dp).padding(vertical=13.dp),
                            textAlign=TextAlign.Center,fontSize=15.sp,lineHeight=21.sp,
                            fontWeight=if(step==index)FontWeight.SemiBold else FontWeight.Normal,
                            color=if(step==index)colors.onSurface else muted)
                    }
                }
                val active=colors.onSurface
                Canvas(Modifier.fillMaxWidth().height(2.dp)){
                    val dx=size.width/3
                    val x=dx*((if(rtl)2-position else position)+.5f)
                    drawLine(active.copy(alpha=.12f),Offset(0f,center.y),Offset(size.width,center.y),1.dp.toPx())
                    drawLine(active,Offset(x-dx*.28f,center.y),Offset(x+dx*.28f,center.y),2.dp.toPx(),StrokeCap.Round)
                }
            }
            Text(captions[step],Modifier.fillMaxWidth().animateContentSize(),fontSize=16.sp,lineHeight=23.sp)
        }
    }
}
