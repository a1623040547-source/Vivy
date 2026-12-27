package app.vivy.android

import org.json.JSONObject

internal class MobileDesignModule : SkillModule {
    override val id = "mobile_design"
    override val actions = emptySet<String>()
    override fun execute(guide: SkillGuide, request: JSONObject) = guide.fail("unavailable")
}
