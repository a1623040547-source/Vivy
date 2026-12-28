package app.vivy.android

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp

@Composable internal fun WebDecision(kind:String,detail:String,zh:Boolean,ink:Color,choose:(String)->Unit){
    fun t(en:String,cn:String)=if(zh)cn else en
    Column(Modifier.fillMaxWidth()){
        Text(detail,color=ink,fontSize=14.sp,lineHeight=21.sp)
        Spacer(Modifier.height(10.dp))
        Button({choose(if(kind=="guide")"take" else "once")},Modifier.fillMaxWidth().heightIn(min=48.dp),
            shape=androidx.compose.foundation.shape.RoundedCornerShape(24.dp),
            colors=ButtonDefaults.buttonColors(containerColor=ink,contentColor=if(ink.luminance()>.45f)Color.Black else Color.White)){Text(when(kind){
            "site"->t("Allow for this task","仅本次任务允许")
            "guide"->t("Take over","接管网页")
            "paused"->t("Resume","恢复")
            else->t("Confirm once","确认本次操作")
        })}
        WebActionRow(buildList {
            if(kind=="site")add(t("Remember for this model","记住此连接和模型") to "remember")
            add(if(kind=="guide")t("Skip this step","跳过这一步") to "skip" else t("Decline","拒绝") to "deny")
        },ink,choose)
    }
}
