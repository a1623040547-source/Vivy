package app.vivy.android

import android.graphics.Bitmap
import androidx.compose.runtime.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import org.json.*

internal class PreviewModule: SkillModule,SkillPages {
    override val id="ui_preview"
    override val actions=setOf("render")
    override val routes=setOf("canvas")
    private val run=PreviewRun()
    override fun execute(guide:SkillGuide,request:JSONObject){
        val observe=request.optString("observe")=="true"
        val hint=if(observe) guide.t(" The frame will go to the current model once."," 将向当前模型发送一次预览图。") else ""
        guide.confirm(guide.t("Run project code?","执行工程代码？"),guide.t("Use only trusted source. The page runs with Vivy permissions.","仅运行可信源码。页面拥有 Vivy 的应用权限。")+hint,guide.t("Preview","预览")){
            run.start(guide.host,request,guide::current){ result->
                val image=run.image
                if(observe && result.optBoolean("ok") && image!=null) guide.offerFrame(image){attached->
                    result.getJSONObject("data").put("attached",attached)
                    guide.finish(result)
                } else guide.finish(result)
            }
        }
    }
    override fun onResult(host:Main,code:Int,result:Int)=run.returned(host,code,result)
    @Composable override fun Page(host:Main,route:String,zh:Boolean,hasDraft:Boolean,startChat:()->Unit,open:(String)->Unit) {
        fun t(en:String,cn:String)=if(zh)cn else en
        val target=skillTarget(host)?:return
        val path=target.optString("path")
        var screen by remember(path){mutableStateOf<Bitmap?>(null)}
        var info by remember(path){mutableStateOf("")}
        var loading by remember(path){mutableStateOf(false)}
        var mounted by remember {mutableStateOf(true)}
        DisposableEffect(Unit){onDispose{mounted=false}}
        SkillTitle(t("Preview before installing.","安装前，先看界面。"))
        Text(t("Render a Compose component from this project. Only run trusted code. It shares Vivy’s permissions.","直接渲染工程中的 Compose 组件。仅运行可信源码，预览拥有 Vivy 的权限。"))
        var large by remember { mutableStateOf(false) }
        if(path=="/vivy" && host.skills.fullAccess) {
            val colors=FilterChipDefaults.filterChipColors(selectedContainerColor=Color(0xff17191c),selectedLabelColor=Color.White)
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min),horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                FilterChip(!large,{large=false},{Text(t("System text","系统字号"))},modifier=Modifier.weight(1f).fillMaxHeight(),enabled=!loading,colors=colors)
                FilterChip(large,{large=true},{Text(t("Large text · 140%","大字号 · 140%"))},modifier=Modifier.weight(1f).fillMaxHeight(),enabled=!loading,colors=colors)
            }
        }
        LaunchedEffect(large){screen=null;info=""}
        screen?.let { Image(it.asImageBitmap(),t("Rendered page","已渲染的页面"),Modifier.fillMaxWidth().heightIn(max=420.dp).border(1.dp,Color.LightGray)) }
        if(info.isNotEmpty())Text(info,style=MaterialTheme.typography.bodyMedium)
        if(path=="/vivy" && host.skills.fullAccess) {
            Button(onClick={
                loading=true
                screen=null
                info=t("Rendering…","正在渲染…")
                val q=JSONObject().put("component","app.vivy.android.DesignExample")
                    .put("files",JSONArray().put("application/skills/mobile_design/native/DesignExample.kt"))
                    .put("width",308).put("height",if(large)520 else 340)
                if(large)q.put("font",1.4)
                run.start(host,q,{mounted},{ r->
                    loading=false
                    screen=run.image
                    val d=r.optJSONObject("data")?:JSONObject()
                    info=if(r.optBoolean("ok")) "${d.optInt("width")} × ${d.optInt("height")} px  ·  ${d.optLong("total_ms")} ms"
                        else d.optString("diagnostic",r.optString("code"))
                })
            },enabled=!loading,modifier=Modifier.fillMaxWidth(),colors=ButtonDefaults.buttonColors(containerColor=Color(0xff17191c))){
                Text(t("Preview Mobile Design","预览移动设计组件"))
            }
            TextButton(startChat,Modifier.fillMaxWidth()) { Text(t("Choose a component in chat","在聊天中指定组件")) }
        } else {
            Text(t("The built-in example needs Vivy source and full access.", "内置示例需要在 Vivy 源码目录下以完全访问运行。"))
            ChatAction(zh,hasDraft,t("Choose a component in chat","在聊天中指定组件"),Color(0xff17191c),startChat)
        }
    }
}
