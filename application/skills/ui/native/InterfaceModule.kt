package app.vivy.android

import org.json.JSONObject

internal class InterfaceModule : SkillModule, ApplicationSurface, SkillPages {
    override val routes = setOf("overview")
    @androidx.compose.runtime.Composable
    override fun Page(host: Main, route: String, zh: Boolean, open: (String) -> Unit) {
        SkillTitle(if (zh) "应用界面" else "Application interface")
        SkillNote(if (zh) "Vivy Core 的界面组件，负责启动画面、聊天与输入、侧边栏、工作空间导航和设置。"
            else "The Vivy Core component for startup, chat, the composer, sidebar, workspace navigation and settings.")
    }
    override val id = "ui"
    override val actions = emptySet<String>()
    override fun execute(guide: SkillGuide, request: JSONObject) = guide.fail("unavailable")
    override fun screen(host: Main, source: JSONObject, trial: Boolean) = ChatScreen(host, source, trial)
    override fun splash(host: Main, parent: android.widget.FrameLayout) =
        host.layoutInflater.inflate(R.layout.vi_pending, parent, false) as android.widget.FrameLayout
}
