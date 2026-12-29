package app.vivy.android

import org.json.JSONObject

/** Only called by the shelf's IO worker before a package mutation. No rewriting project files. */
internal fun Main.checkProjectPins(id: String, nextVersion: String?) =
    checkProjectPins(mapOf(id to nextVersion))

internal fun Main.checkProjectPins(changes: Map<String, String?>, release: SkillImport? = null, migrating: InstalledSkill? = null) {
    val affected = linkedSetOf<String>()
    val v = versions
    fun inspect(source: JSONObject) {
        val implicit = migrating?.takeIf { item ->
            // A saved worktree with the same version but modified code is a consumer.
            fun files(tree: JSONObject) = tree.keys().asSequence()
                .filter { SkillAssembly.owns(item.root,it) }.toSet()
            source === v.live || files(source).let { paths ->
                paths.isNotEmpty() && paths == files(v.live) && paths.all { source.get(it) == v.live.get(it) }
            }
        }
        if (SkillScope.affected(source, changes, implicit?.id, implicit?.version)) affected.add("Vivy")
    }
    // RuntimePackages already checks the composed host including nested pins.
    // Never treat the old root declaration being replaced as another consumer.
    if (release == null) {
        inspect(v.live)
        v.draft?.let(::inspect)
    }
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
            val saved = v.store.read(ref)
            // A resumable host snapshot can inherit the installed root binding
            // verbatim. Only that exact pin is implicit. Keep all folder pins.
            val manifest = release?.let { SkillAssembly.path(v.live.keys(),it.id) }
            if (release != null && manifest != null && saved.has(SkillScope.FILE) &&
                saved.optString(manifest) == v.live.getString(manifest)) {
                val refs = JSONObject(saved.getString(SkillScope.FILE))
                if (refs.optString(release.id) == release.replaces) {
                    refs.remove(release.id)
                    val bindings = JSONObject().put(SkillScope.FILE, refs.toString())
                    for (path in saved.keys()) if (path.endsWith("/"+SkillScope.FILE)) bindings.put(path,saved.get(path))
                    inspect(bindings)
                    continue
                }
            }
            inspect(saved)
            if ("Vivy" in affected) break
        }
    }
    if (affected.isNotEmpty()) throw SkillImport.Conflict("referenced",
        affected.joinToString(separator = "、", limit = 3, truncated = "…") { it.take(48) })
}
