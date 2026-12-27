package app.vivy.android

import org.json.JSONObject

fun exportCheck(): Boolean {
    val source = JSONObject().put("application/distribution.json", "{\"skills\":[\"one\"]}")
        .put("application/skills/one/skill.json", "{\"id\":\"one\"}")
        .put("application/skills/two/skill.json", "{\"id\":\"two\"}")
        .put("application/skills/two/native/Example.kt", "example")
        .put(".skill/skills.json", "{}")
    check(SkillExport.select(source, "release").length() == 2)
    check(SkillExport.select(source, "candidate").length() == 2)
    val broken = JSONObject(source.toString()).put("application/skills/one/skill.json",
        """{"id":"one","composition":1,"relations":[{"kind":"depends","skill":"two","capability":"face","version":"1.x"}]}""")
    check(runCatching { SkillExport.select(broken, "release") }.isFailure)
    check(SkillExport.select(source, "skill:two").length() == 2)
    check(SkillExport.select(source, "composition").length() == 5)
    check(runCatching { SkillExport.select(source, "skill:..") }.isFailure)
    return runCatching { SkillExport.select(source, "skill:missing") }.isFailure
}
