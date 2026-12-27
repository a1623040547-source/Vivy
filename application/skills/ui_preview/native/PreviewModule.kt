package app.vivy.android

import org.json.JSONObject

internal class PreviewModule: SkillModule {
    override val id="ui_preview"
    override val actions=setOf("render")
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
}
