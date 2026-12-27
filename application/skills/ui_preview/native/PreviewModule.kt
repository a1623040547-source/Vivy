package app.vivy.android

import org.json.JSONObject

internal class PreviewModule: SkillModule {
    override val id="ui_preview"
    override val actions=setOf("render","check")
    private val run=PreviewRun()
    override fun execute(guide:SkillGuide,request:JSONObject){
        val logic=request.has("function")
        val observe=!logic && request.optString("observe")=="true"
        val hint=if(observe) guide.t(" The frame will go to the current model once."," 将向当前模型发送一次预览图。") else ""
        guide.confirm(guide.t("Run project code?","执行工程代码？"),guide.t("Only run trusted source and dependencies. They run with Vivy permissions.","仅运行可信源码及其依赖。两者都拥有 Vivy 的应用权限。")+hint,if(logic) guide.t("Run check","运行检查") else guide.t("Preview","预览")){
            run.start(guide,request,guide::current){ result->
                val image=run.image
                run.image=null
                if(observe && result.optBoolean("ok") && image!=null) guide.offerFrame(image){attached->
                    result.getJSONObject("data").put("attached",attached)
                    guide.finish(result)
                } else guide.finish(result)
            }
        }
    }
}
