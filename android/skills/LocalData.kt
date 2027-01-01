package app.vivy.android

import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64

/** Resolve one bounded public-data batch per open. No workspace, project or model in the input. */
internal object LocalData {
    private val token = Regex("""\{\{local:([A-Za-z0-9_-]{1,4096})\}\}""")
    fun requested(html:String) = token.containsMatchIn(html)

    private fun run(host:Main, shelf:RuntimePackages, encoded:String):JSONObject {
        val query = JSONObject(Base64.getUrlDecoder().decode(encoded).decodeToString())
        val id = query.getString("skill")
        require(id.matches(Regex(SkillImport.ID)) && id!="constructor")
        fun error(code:String) = JSONObject().put("status",code)
        val row = shelf.records.optJSONObject(id) ?: return error("missing")
        if (!row.getBoolean("enabled")) return error("disabled")
        if (!host.access.full()) return error("access_required")
        if (row.getString("version") != query.getString("version")) return error("version_changed")
        val files = row.getJSONObject("files")
        val path = requireNotNull(SkillAssembly.path(files.keys(),id))
        val manifest = JSONObject(files.getString(path))
        val tools = manifest.getJSONObject("tools")
        val calls = query.getJSONArray("calls")
        require(calls.length() in 1..8)
        for (i in 0 until calls.length()) {
            val name = calls.getJSONObject(i).getString("name")
            val tool = JSONObject(files.getString(path.substringBeforeLast('/')+"/"+tools.getString(name)))
            val steps = tool.getJSONArray("steps")
            for (j in 0 until steps.length())
                require(steps.getJSONObject(j).getString("op") in setOf("json.parse","json.get"))
        }
        val live = host.versions.live
        val script = listOf("workspace","extensions","operations","toolkit","skills").joinToString("\n") {
            live.getString("application/evolution/$it.js")
        }
        val program = """(()=>{const environment={register(){},catalog(){return []}};
            $script
            const pkg=skillPackage(JSON.parse(${JSONObject.quote(files.toString())}),${JSONObject.quote(id)});
            const requests=JSON.parse(${JSONObject.quote(calls.toString())});
            return JSON.stringify(requests.map(c=>pkg.run(c.name,c.args||{},{})))})()"""
        val data = host.local.evaluate(program)
        require(data.length <= 96000)
        if (!host.access.full() || live !== host.versions.live || shelf !== host.skills.library.shelf.snapshot())
            return error("changed")
        return JSONObject().put("status","ok").put("skill",id).put("version",row.getString("version"))
            .put("digest",row.getString("digest")).put("results",JSONArray(data))
    }

    fun render(host:Main,shelf:RuntimePackages,id:String,html:String):String {
        val match = token.find(html) ?: return html
        val result = try { run(host,shelf,match.groupValues[1]) }
            catch (_:Exception) { JSONObject().put("status","unavailable") }
        val flags = host.getSharedPreferences("local-app-flags",0).getInt(id,0)
        val bytes = result.put("flags",flags).toString().encodeToByteArray()
        return html.replaceRange(match.range,Base64.getEncoder().encodeToString(bytes))
    }
}
