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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.Locale
import kotlin.math.roundToInt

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
        val colors=MaterialTheme.colorScheme
        val muted=colors.onSurfaceVariant
        val log=remember(host.thread){SessionLog.of(host)}
        // One frozen pair drives both compositions. Never mix illustrative and recorded values.
        val sample by produceState<Pair<Int,Int>?>(null,log){
            value=withContext(Dispatchers.IO){
                runCatching {
                    val metrics=log.query(JSONObject().put("metrics",true),null).getJSONObject("metrics")
                    val all=metrics.getInt("toolResults")
                    val ok=metrics.getInt("uniqueToolSuccess")
                    require(all>0 && ok in 0..all)
                    ok to all
                }.getOrDefault(0 to 0)
            }
        }
        Column(verticalArrangement=Arrangement.spacedBy(6.dp)){
            Text(t("From text to chart","把长句变成图表"),fontSize=21.sp,lineHeight=28.sp,
                fontWeight=FontWeight.SemiBold,modifier=Modifier.semantics{heading()})
            Text(t("Vivy can refine a screen’s layout, contrast and interaction as you develop.",
                "开发中，Agent 可以调整界面层级、文字对比度和交互反馈。"),
                fontSize=15.sp,lineHeight=21.sp,color=muted)
        }
        val counts=sample ?: return
        val real=counts.second>0
        val ok=if(real)counts.first else 18
        val total=if(real)counts.second else 24
        val failed=total-ok
        val rate=ok.toDouble()/total
        val percent=when{
            ok>0 && rate<0.005 -> "<1%"
            failed>0 && rate>=0.995 -> ">99%"
            else -> String.format(Locale.ROOT,"%d%%",(rate*100).roundToInt())
        }
        Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(12.dp)){
            HorizontalDivider()
            Text(if(real)t("Before · This chat","原始描述 · 本会话")
                else t("Before · Example","原始描述 · 示例"),
                fontSize=13.sp,lineHeight=18.sp,color=muted)
            Text(if(total==1) (if(ok==1)t("One tool call succeeded.","一次工具调用成功。") else t("One tool call failed.","一次工具调用失败。")) else t("Of $total tool calls with results, $ok succeeded and $failed failed.",
                "工具共返回 $total 次结果，其中成功 $ok 次，失败 $failed 次。"),fontSize=15.sp,lineHeight=22.sp)
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(colors.surfaceVariant)
                .padding(18.dp),verticalArrangement=Arrangement.spacedBy(14.dp)){
                Text(if(real)t("After · Success rate","调整后 · 成功率") else t("After · Example success rate","调整后 · 示例成功率"),fontSize=15.sp,lineHeight=20.sp,fontWeight=FontWeight.Medium)
                Text(percent,fontSize=40.sp,lineHeight=45.sp,fontWeight=FontWeight.SemiBold)
                Box(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp))
                    .background(colors.onSurface.copy(alpha=.16f)).semantics{
                        progressBarRangeInfo=ProgressBarRangeInfo(rate.toFloat(),0f..1f)
                    }){
                    Box(Modifier.fillMaxHeight().fillMaxWidth(rate.toFloat()).background(colors.onSurface))
                }
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
                    horizontalArrangement=Arrangement.spacedBy(12.dp)){
                    Text(t("$ok of $total succeeded","成功 $ok / $total"),Modifier.weight(1f),fontSize=14.sp,lineHeight=20.sp)
                    Text(t("$failed failed","失败 $failed"),fontSize=14.sp,lineHeight=20.sp,
                        color=if(failed>0)colors.error else muted)
                }
            }
            Text(t("Same results. The proportion comes first, with counts for context.",
                "同一组结果，先看比例，再看样本量和失败次数。"),color=muted,fontSize=14.sp,lineHeight=20.sp)
        }
    }
}
