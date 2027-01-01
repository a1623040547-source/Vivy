package app.vivy.android

import org.json.JSONObject

/** A workspace preference pins a live Routine revision. It grants no execution rights. */
internal object MediaPreferences {
    val kinds = listOf("image","video","audio","3d")
    data class Choice(val name:String,val digest:String,val description:String)
    data class Selection(val workspace:String,val pins:Map<String,String>,val valid:Map<String,Choice>)

    private fun prefs(host:Main) = host.getSharedPreferences("media.routines",0)
    private fun lookup(files:RoutineFiles,kind:String,name:String):Choice? {
        val doc=files.inspect(JSONObject().put("name",name))
        if (doc.optString("output")!=kind || doc.optBoolean("recoveryOnly")) return null
        return Choice(name,doc.getString("digest"),doc.getString("description"))
    }

    fun read(host:Main):Selection {
        val workspace=host.space.routineScope().also { check(it.isNotEmpty()) }
        val snapshot=prefs(host).all
        val pins=kinds.associateWith { snapshot["$workspace/$it"] as? String ?: "" }
        val files by lazy { host.space.routines("root") }
        val valid=mutableMapOf<String,Choice>()
        for ((kind,pin) in pins) if(pin.isNotEmpty()){
            val item=runCatching { lookup(files,kind,pin.substringBefore(':')) }.getOrNull()
            if(item!=null && pin=="${item.name}:${item.digest}")valid[kind]=item
        }
        check(workspace==host.space.routineScope())
        return Selection(workspace,pins,valid)
    }

    fun choices(host:Main,kind:String):List<Choice> {
        val files=host.space.routines("root")
        val items=mutableListOf<Choice>()
        var offset=0
        do {
            val page=files.inspect(JSONObject().put("offset",offset))
            val rows=page.getJSONArray("routines")
            for(i in 0 until rows.length()){
                val row=rows.getJSONObject(i)
                if(row.optString("output")==kind) lookup(files,kind,row.getString("name"))?.let(items::add)
            }
            offset=page.optInt("next",-1)
        }while(offset>=0)
        return items
    }

    @Synchronized fun save(host:Main,state:Selection,kind:String,item:Choice?) {
        require(kind in kinds)
        check(state.workspace==host.space.routineScope())
        if(item!=null) check(lookup(host.space.routines("root"),kind,item.name)==item)
        check(state.workspace==host.space.routineScope())
        val key="${state.workspace}/$kind"
        val settings=prefs(host)
        check(settings.getString(key,"")==state.pins[kind])
        check(settings.edit().putString(key,item?.let { "${it.name}:${it.digest}" }).commit())
    }

    @JvmStatic fun describe(host:Main,generation:JSONObject,scope:SharedSpace.ExportScope) {
        if(prefs(host).all.isEmpty() || !scope.routineCurrent())return
        val state=runCatching { read(host) }.getOrNull() ?: return
        if(state.workspace!=scope.workspaceId() || !scope.routineCurrent())return
        val suggestions=JSONObject()
        for((kind,pin) in state.pins) if(pin.isNotEmpty()){
            val item=state.valid[kind]
            val info=if(item==null) JSONObject().put("state","needs_review")
                else JSONObject().put("state","unverified").put("owner","root")
                    .put("name",item.name).put("digest",item.digest)
            suggestions.put(kind,info)
        }
        if(suggestions.length()>0)generation.put("preferredRoutines",suggestions)
            .put("next","Inspect the selected revision with skill_creator.routine before use. A preference is not proof of generation or permission.")
    }
}
