package app.vivy.android

import org.json.JSONObject

internal class InterfaceModule : SkillModule, ApplicationSurface {
    override val id = "ui"
    override val actions = emptySet<String>()
    override fun execute(guide: SkillGuide, request: JSONObject) = guide.fail("unavailable")
    override fun screen(host: Main, source: JSONObject, trial: Boolean) = ChatScreen(host, source, trial)
    override fun splash(host: Main, parent: android.widget.FrameLayout) =
        host.layoutInflater.inflate(R.layout.vi_pending, parent, false) as android.widget.FrameLayout
}
