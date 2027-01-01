package app.vivy.android

import android.net.Uri
import org.json.JSONObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One review is bound to the project, active revision and conversation that requested it. */
internal class SkillReview(private val host: Main) {
    private val owner = host.thread
    private val revision = host.versions.id
    private val base = host.versions.live
    private val cache = host.cacheDir.toPath()
    private val git = host.applicationInfo.nativeLibraryDir + "/libgit.so"
    private var reviewed: Pair<SkillImport, RuntimePackages.Plan>? = null
    val dependencies: List<SkillImport> get() = reviewed?.second?.additions?.drop(1).orEmpty()

    // Never extend a private Git connection to a repository named by downloaded data.
    private fun plan(item: SkillImport, source: JSONObject = base, current: () -> Boolean): RuntimePackages.Plan {
        val repos = mutableMapOf<Pair<String, String>, SkillRepository>()
        if(item.replaces.isNotEmpty()) host.checkProjectPins(mapOf(item.id to item.version),item)
        return original.plan(item, if(item.replaces.isEmpty()) base else source) { id, url, commit ->
            val repo = repos.getOrPut(url to commit) {
                host.skills.workspace.repository(url, commit, false, current)
            }
            if (repo.origin.substringAfterLast(" @ ") != commit || id !in repo.ids)
                throw SkillImport.Conflict("dependency")
            repo.prepare(id, base, cache, git)
        }
    }

    private suspend fun review(item: SkillImport): Pair<SkillImport, RuntimePackages.Plan> {
        val job = kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]
        return item to plan(item) { job?.isActive != false && !host.isDestroyed && host.thread == owner &&
            host.versions.live === base }
    }
    val shelf = host.skills.library.shelf
    private var original = shelf.snapshot()
    // A named Git change alone is not proof of an imported Skill.
    suspend fun sourceImports(): List<InstalledSkill> = withContext(Dispatchers.IO) {
        fun current() = owner == host.thread && base === host.versions.live &&
            host.space.target().optString("path") == WorkspacePath.HOST
        check(current())
        // Group restores do not have a per-Skill Git edition. Match the running
        // build's pins to its compiled manifests, never a draft or a past edition.
        val pinned = InstalledModules.pinned(base)
        host.skills.library.installed().filter { item ->
            item.visible && !item.portable && pinned[item.id] == item.version
        }.also { check(current()) }
    }

    fun openSource(item: InstalledSkill) {
        if (owner == host.thread && base === host.versions.live)
            host.live?.let { openSkillLibrary(it, directId = item.id) }
    }

    fun previous(item: SkillImport) = original.records.optJSONObject(item.id)
    val target get() = "/vivy · r$revision"

    private fun prepare(repo:SkillRepository,id:String,draft:JSONObject):SkillImport {
        val clean=if(id.matches(Regex(SkillImport.ID)) && host.space.target().getString("path")==WorkspacePath.HOST)
            LocalEditions.withoutRelease(host,draft,id,repo.origin) else draft
        if(clean!==draft) {
            val dir=SkillAssembly.roots(draft.keys()).getValue(id)
            val residual=clean.keys().asSequence().filter { SkillAssembly.owns(dir,it) }.take(12).toList()
            if(residual.isNotEmpty())throw SkillImport.Conflict("patch",residual.joinToString("\n"))
        }
        val incoming=repo.prepare(id,clean,cache,git)
        val reviewed = if(clean===draft) incoming else {
            val old=JSONObject(draft.getString(SkillAssembly.path(draft.keys(),id)))
            SkillImport.reviewedDelta(incoming,draft,clean,old.getString("version"))
        }
        LocalEditions.checkRelease(host,draft,reviewed)
        return reviewed
    }

    class DeviceOffer(val release:DeviceRelease,val signer:String,val info:JSONObject)
    suspend fun device(repo:SkillRepository,id:String):DeviceOffer? = withContext(Dispatchers.IO) {
        val manifest=repo.deviceManifest(id) ?: return@withContext null
        if(!canManage())throw SkillImport.Conflict("root")
        val release=DeviceRelease(id,repo.origin,manifest)
        DeviceOffer(release,manifest.getString("signerSha256"),release.inspect(host,JSONObject()))
    }

    fun installDevice(offer:DeviceOffer, active:()->Boolean, finish:(JSONObject)->Unit) {
        val guide=SkillGuide(host,page=active,completed=finish)
        fun writable()=guide.current() && canManage() && !host.running && !host.hasCandidate() &&
            host.workspaces.editing()==null && original===shelf.snapshot() && base===host.versions.live
        host.io.execute {
            val data=JSONObject()
            try {
                if(!writable()) throw ReleaseIssue("not_writable")
                offer.release.inspect(host,data)
                if(data.optBoolean("migrationRequired") || data.opt("nextAction")!=offer.info.opt("nextAction")
                    || data.opt("installedVersionCode")!=offer.info.opt("installedVersionCode"))throw ReleaseIssue("stale")
                host.skills.deviceInstall.install(guide,offer.release,data,::writable)
            } catch(e:Exception) { host.runOnUiThread { guide.finish(DeviceReceipt.failure(data,e)) } }
        }
    }

    suspend fun fromRepo(repo: SkillRepository, id: String) = withContext(Dispatchers.IO) {
        review(prepare(repo,id,base))
    }.also { reviewed = it }.first

    suspend fun fromFile(uri: Uri) = withContext(Dispatchers.IO) {
        require(uri.scheme == "content")
        val raw = requireNotNull(host.contentResolver.openInputStream(uri)).use {
            SkillImport.read(it, SkillImport.LIMIT)
        }
        val text = SkillImport.text(raw)
        val item = if (text.startsWith("---")) SkillDocument.prepare(base, "SKILL.md", raw)
        else if (text.trimStart().startsWith("{")) {
            val id = JSONObject(text).getString("id")
            require(id.matches(Regex(SkillImport.ID)))
            SkillImport(base, "skill.json", SkillImport.sha(raw),
                mapOf("application/skills/$id/skill.json" to text))
        } else SkillImport.patch(base, "Git patch", raw, cache, git)
        LocalEditions.checkRelease(host,base,item)
        review(item)
    }.also { reviewed = it }.first

    private fun canManage() = owner == host.thread && revision == host.versions.id &&
        host.access.full() && host.space.target().getString("path") == WorkspacePath.HOST &&
        !host.isFinishing && !host.isDestroyed

    suspend fun change(expected: RuntimePackages, id: String, enabled: Boolean?) = withContext(Dispatchers.IO) {
        shelf.change(expected, id, enabled, ::canManage)
        original = shelf.snapshot()
    }

    suspend fun install(item: SkillImport) {
        val selection = reviewed
        if (owner != host.thread || revision != host.versions.id || selection == null || item !== selection.first)
            throw SkillImport.Conflict("stale")
        if (item.dataOnly && !canManage()) throw SkillImport.Conflict("root")
        if (item.dataOnly) withContext(Dispatchers.IO) {
            shelf.install(original, selection.second, ::canManage)
            original = shelf.snapshot()
        } else {
            if (original !== shelf.snapshot()) throw SkillImport.Conflict("stale")
            if (previous(item) != null) throw SkillImport.Conflict("existing")
            withContext(Dispatchers.IO) {
                LocalEditions.checkRelease(host,base,item)
                if(item.replaces.isNotEmpty())host.checkProjectPins(mapOf(item.id to item.version),item)
            }
            if(owner!=host.thread || base!==host.versions.live || original!==shelf.snapshot())throw SkillImport.Conflict("stale")
            host.tasks.installSkill(item)
        }
        reviewed = null
    }

    /** Conversation and Creator use the same pinned repository reader and patch validator. */
    fun resolve(guide:SkillGuide, q:JSONObject, route:DeviceInstallRoute) {
        val op=q.getString("action")
        val draft=host.versions.draft
        val epoch=host.generation
        fun current()=owner==host.thread && epoch==host.generation && host.running &&
            revision==host.versions.id && !host.isDestroyed && !host.isFinishing
        fun writable()=current() && InstallScope.allowsSkillOperation(host.task,op) && draft===host.versions.draft && host.access.full() &&
            !host.task.optBoolean("readOnly") && !host.task.optBoolean("planMode") &&
            !host.hasCandidate() && host.workspaces.editing()==null
        fun finish(data:JSONObject) {
            host.runOnUiThread {
                if(guide.current()) guide.finish(JSONObject().put("ok",true).put("data",data))
            }
        }
        fun fail(reason:String, dependency:String? = null, read:List<String>? = null) {
            host.runOnUiThread {
                if (guide.current()) {
                    if (read != null) {
                        guide.finish(SkillSpace.failure(reason).put("data",JSONObject()
                            .put("object",read[0]).put("phase",read[1]).put("http",read[2].toInt())
                            .put("attempts",read[3].toInt())
                            .put("retryAtUnixSeconds",read.getOrNull(4)?.toLongOrNull())
                            .put("hint",when(reason) {
                                "auth" -> "Access denied. Do not retry anonymously."
                                "not_found" -> "Repository or revision not found. Check access and the revision."
                                "rate_limited" -> "GitHub limit reached. Retain the same target, retry after reset. Do not replace an installation request with source edits."
                                else -> "GitHub read failed. Report the failed step. Recheck the same source later before changing or installing anything."
                            })))
                    } else if (reason=="builtin_only") {
                        guide.finish(SkillSpace.failure("builtin_only").put("data",JSONObject()
                            .put("hint","Host module only. Check available capabilities in this build. No separate APK or binding.")))
                    } else if (reason in setOf("dependency","missing_dependency","disabled_dependency","native_dependency","cycle","referenced")) {
                        val data = JSONObject().put("reason", reason)
                        if (dependency != null) data.put("dependency", dependency)
                        guide.finish(SkillSpace.failure("conflict").put("data", data))
                    } else if(reason=="auth" && q.optString("connection")=="github") {
                        guide.finish(SkillSpace.failure(reason).put("data",JSONObject()
                            .put("reason","github_connection_unavailable")
                            .put("hint","For a known public URL omit connection. Do not retry private access anonymously.")))
                    } else guide.fail(reason)
                }
            }
        }
        if(op=="install_device" && !writable()) {
            host.runOnUiThread {
                guide.finish(DeviceReceipt.failure(JSONObject().put("phase","request"),ReleaseIssue("not_writable")))
            }
            return
        }
        if(op in setOf("install_data","stage_skill") && !writable()) { fail("denied"); return }
        kotlin.concurrent.thread(name="SkillRepository") {
            try {
                val manifest=JSONObject(base.getString(SkillAssembly.path(base.keys(),"skill_creator")))
                val contract=manifest.getJSONObject("importContract")
                // Continuations come from the installed capability, never the downloaded source.
                fun hint(data:JSONObject, action:String):JSONObject {
                    val schema=manifest.optJSONObject("actionSpecs")?.optJSONObject(action) ?: return data
                    return data.put("availableAction",JSONObject().put("namespace",manifest.getString("id"))
                        .put("action",action).put("required",schema.getJSONArray("required"))
                        .put("effect",schema.getString("effect")))
                }
                if(contract.getString("version")!="1.0.0" || contract.getInt("schema")!=2 ||
                    contract.getInt("hostApi")!=1)
                    return@thread fail("incompatible")
                if(op=="search_public") {
                    val query=q.optString("query").trim()
                    val offset=q.optInt("offset",0)
                    if(query.length !in 1..120 || offset !in 0..950 || offset%50!=0) return@thread fail("invalid")
                    val results=SkillRepository.SEARCH.find(query,offset) { current() }
                    val matched=results.optBoolean("keywordMatch") && results.getJSONArray("candidates").length()==1
                    return@thread finish(if(matched && guide.workspacePath==WorkspacePath.HOST &&
                        !host.task.optBoolean("planMode") && !host.task.optBoolean("readOnly"))
                        hint(results,"discover") else results)
                }
                val discover=op=="discover"
                val ref=if(discover) q.optString("ref") else q.getString("commit")
                if(!discover && !ref.matches(Regex("[0-9a-f]{40}"))) return@thread fail("invalid")
                val account=q.optString("connection")
                if(account.isNotEmpty() && account!="github") return@thread fail("invalid")
                val repo=host.skills.workspace.repository(q.getString("url"),ref,account=="github") {
                    current() && draft===host.versions.draft
                }
                val commit=repo.origin.substringAfterLast(" @ ")
                val result=JSONObject().put("commit",commit)
                if(discover) return@thread finish(hint(result.put("contract",contract).put("keys",org.json.JSONArray(repo.ids)),"inspect_skill"))
                if(commit!=ref) return@thread fail("stale")
                val key=q.getString("key")
                val device=repo.deviceManifest(key)
                if(device!=null) {
                    result.put("key",key).put("runtime","device").put("phase","manifest")
                    try {
                        if(account.isNotEmpty() || q.optString("path").isNotEmpty()) throw ReleaseIssue("unsupported_source")
                        val apk=DeviceRelease(key,repo.origin,device)
                        apk.inspect(host,result)
                        if(op=="inspect_skill")return@thread finish(
                            if(result.getBoolean("installed") && !result.getBoolean("migrationRequired")) result
                            else hint(result,"install_device"))
                        result.put("phase","request")
                        if(op!="install_device" || q.optString("digest")!=apk.digest)throw ReleaseIssue("digest_changed")
                        if(result.getBoolean("installed"))return@thread finish(apk.inspect(host,result,::writable))
                        return@thread route.install(guide,apk,result,::writable)
                    } catch(e:Exception) {
                        val receipt=DeviceReceipt.failure(result,e)
                        return@thread host.runOnUiThread { guide.finish(receipt) }
                    }
                }
                if(op=="install_device")return@thread fail("invalid")
                val release="dist/$key.patch.txt"
                if(op=="inspect_skill" && q.optString("path")==release){
                    val raw=repo.reviewPatch(key)
                    val start=q.optInt("offset",0).coerceIn(0,raw.length)
                    return@thread finish(result.put("untrusted",true).put("length",raw.length)
                        .put("content",raw.substring(start,minOf(start+2400,raw.length))))
                }
                if(op=="inspect_skill" && q.optString("path").isEmpty() && key in repo.ids &&
                    key.matches(Regex(SkillImport.ID)) && guide.workspacePath==WorkspacePath.HOST){
                    val installed=LocalEditions.installedRelease(host,draft,key,repo.origin)
                    if(!current() || draft!==host.versions.draft) return@thread fail("stale")
                    if(installed!=null) return@thread finish(installed.put("commit",commit))
                }
                val item=try { prepare(repo,key,draft) }
                catch(e:SkillImport.Conflict) {
                    val reason=when(e.message){
                        "patch" -> "patch_conflict"
                        "existing" -> "already_present"
                        "version_conflict" -> "version_conflict"
                        else -> throw e
                    }
                    val data=result.put("reason",reason)
                        .put("staged",false).put("key",key)
                    if(e.message=="patch")data.put("paths",org.json.JSONArray(e.related.lines().filter{it.isNotBlank()}))
                        .put("reviewPath",release)
                    host.runOnUiThread {
                        if(guide.current())guide.finish(SkillSpace.failure("conflict").put("data",data))
                    }
                    return@thread
                }
                result.put("digest",item.digest).put("id",item.id).put("version",item.version)
                    .put("hostChanges",item.hostChanges).put("dataOnly",item.dataOnly)
                if(item.replaces.isNotEmpty())result.put("replaces",item.replaces).put("removals",org.json.JSONArray(item.removals))
                if(op!="inspect_skill" && q.getString("digest")!=item.digest) return@thread fail("stale")
                val bundle=plan(item,draft) { current() && draft===host.versions.draft }
                val additions=org.json.JSONArray()
                for (dep in bundle.additions.drop(1)) additions.put(JSONObject()
                    .put("id",dep.id).put("version",dep.version).put("source",dep.source).put("digest",dep.digest))
                if (additions.length()>0) result.put("additionalPackages", additions)
                if(op=="inspect_skill") {
                    val path=q.optString("path")
                    if(path.isEmpty()) result.put("paths",org.json.JSONArray(item.files.keys))
                    else {
                        val body=item.files[path] ?: return@thread fail("not_found")
                        val start=q.optInt("offset",0).coerceIn(0,body.length)
                        result.put("length",body.length).put("content",
                            if(body.startsWith("base64:")) "Binary" else body.substring(start,minOf(start+2400,body.length)))
                    }
                    return@thread finish(hint(result,if(item.dataOnly)"install_data" else "stage_skill"))
                }
                if(op=="install_data" && item.dataOnly) {
                    shelf.install(original,bundle) { writable() && canManage() }
                    return@thread finish(result.put("installed",true)
                        .put("enabled",shelf.snapshot().records.getJSONObject(item.id).getBoolean("enabled")))
                }
                if(op!="stage_skill" || item.dataOnly || previous(item)!=null) return@thread fail("conflict")
                host.workspace.execute {
                    try {
                        if(!writable() || guide.workspacePath!=WorkspacePath.HOST || original !== shelf.snapshot()) return@execute fail("stale")
                        val edits=item.edits()
                        host.space.checkEdits(edits)
                        host.versions.apply(edits) { writable() }
                        val written=host.versions.draft
                        val provenance=item.provenance()
                        val indexed=runCatching {
                            LocalEditions.capture(host,written,provenance,draft)
                        }.getOrDefault(false)
                        result.put("historyChecked",indexed)
                        if(!indexed) result.put("warning","Draft retained. Version history was not confirmed. Check editions before installation.")
                        host.runOnUiThread {
                            if(!guide.current()) return@runOnUiThread
                            if(written!==host.versions.draft || !current()) return@runOnUiThread guide.fail("stale")
                            host.task.put("writtenRevision",Distribution.revision(host))
                            host.task.remove("gitReview")
                            host.verification.invalidate()
                            guide.finish(JSONObject().put("ok",true).put("sourceEdited",true)
                                .put("data",result.put("staged",true).put("installed",false)))
                        }
                    } catch(_:Exception) { fail("conflict") }
                }
            } catch(e:SkillImport.Conflict) {
                fail(when(e.message){
                    "dependency","missing_dependency","disabled_dependency","native_dependency","cycle","referenced" -> e.message!!
                    "auth","rate_limited","unavailable","builtin_only" -> e.message!!
                    "stale" -> "stale"
                    "repository","empty" -> "not_found"
                    else -> "conflict"
                }, e.related.takeIf { e.message != "referenced" && it.isNotEmpty() },
                    e.related.takeIf { it.matches(Regex("(commit|tree|blob|search):[a-z_]+:[0-9]{1,3}:[12](:[0-9]{1,10})?")) }?.split(':'))
            }
              catch(_:Exception) { fail("unavailable") }
        }
    }
}
