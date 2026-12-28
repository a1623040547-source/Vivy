package app.vivy.android

import org.json.JSONObject

/** Only called by the shelf's IO worker before a package mutation. No rewriting project files. */
internal fun Main.checkProjectPins(id: String, nextVersion: String?) =
    checkProjectPins(mapOf(id to nextVersion))

internal fun Main.checkProjectPins(changes: Map<String, String?>) {
    val affected = linkedSetOf<String>()
    val v = versions
    fun inspect(source: JSONObject) {
        if (SkillScope.affected(source, changes)) affected.add("Vivy")
    }
    inspect(v.live)
    v.draft?.let(::inspect)
    SpaceHistory.affectedProjects(v.db, changes, affected)

    // A resumable task can pin a different checkout. Do not treat every old Git
    // commit as an active consumer or an uninstalled package could never be removed.
    if ("Vivy" !in affected) {
        val refs = linkedSetOf<String>()
        v.db.rawQuery(
            """SELECT head FROM work_refs
               UNION SELECT head FROM turn_runs WHERE context IS NOT NULL AND head IS NOT NULL
               UNION SELECT substr(v,5) FROM chat_state WHERE k='draft' AND v LIKE 'rev:%'""", null
        ).use { rows ->
            while (rows.moveToNext()) rows.getString(0)?.takeIf { it.isNotEmpty() }?.let(refs::add)
        }
        for (ref in refs) {
            inspect(v.store.read(ref))
            if ("Vivy" in affected) break
        }
    }
    if (affected.isNotEmpty()) throw SkillImport.Conflict("referenced",
        affected.joinToString(separator = "、", limit = 3, truncated = "…") { it.take(48) })
}
