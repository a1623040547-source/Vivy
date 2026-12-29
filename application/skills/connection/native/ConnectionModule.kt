package app.vivy.android

import org.json.JSONObject

internal class ConnectionModule : SkillModule, SkillPages {
    override val id = "connection"
    override val routes = setOf("connection")
    override val actions = setOf("capabilities")

    override fun launchActivity(host: Main, route: String): Boolean =
        route == "connection" && host.skills.showConnection()

    override fun execute(guide: SkillGuide, request: JSONObject) {
        if (request.optString("action") != "capabilities") return guide.fail("unavailable")
        guide.connectionCapabilities()
    }
}
