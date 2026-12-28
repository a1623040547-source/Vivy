package app.vivy.android

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun WebDecision(kind:String,detail:String,zh:Boolean,ink:Color,choose:(String)->Unit){
    fun t(en:String,cn:String)=if(zh)cn else en
    Column(Modifier.fillMaxWidth()){
        Text(detail,color=ink,fontSize=14.sp,lineHeight=21.sp)
        Spacer(Modifier.height(10.dp))
        Button({choose("once")},Modifier.fillMaxWidth().heightIn(min=48.dp),
            shape=androidx.compose.foundation.shape.RoundedCornerShape(6.dp),
            colors=ButtonDefaults.buttonColors(containerColor=ink,contentColor=if(ink.luminance()>.45f)Color.Black else Color.White)){Text(when(kind){
            "site"->t("This task","仅本次任务")
            "guide"->t("I've finished","我已完成")
            "paused"->t("Resume","恢复")
            else->t("Confirm once","确认本次操作")
        })}
        WebActionRow(buildList {
            if(kind=="site")add(t("Remember site","记住此站点") to "remember")
            add(if(kind=="guide")t("Skip this step","跳过这一步") to "skip" else t("Decline","拒绝") to "deny")
        },ink,choose)
    }
}

@Composable fun WebDecisionCheck(input:org.json.JSONObject){
    var result by remember {mutableStateOf("")}
    Column(Modifier.fillMaxWidth().padding(12.dp)){
        if(result.isEmpty())WebDecision(input.optString("kind","site"),"测试授权",true,Color.Black){result=it}
        else Text(result)
    }
}
