package app.vivy.android

import org.json.JSONObject
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.material3.*

internal class GitModule : SkillModule, AccountService, SkillPages, RepositoryService {
    override fun repository(host: Main): SkillRepository.Fetch = GitRepositoryRead.open(host)
    override val routes = setOf("repository")
    @Composable override fun Page(host:Main,route:String,zh:Boolean,open:(String)->Unit) {
        fun t(en:String,cn:String)=if(zh)cn else en
        val target=skillTarget(host) ?: return
        if (target.optBoolean("unavailable")) {
            SkillNote(t("Project unavailable","项目不可用"))
            return
        }
        var refresh by remember(target) { mutableIntStateOf(0) }
        var pageValid by remember(target) { mutableStateOf(true) }
        DisposableEffect(target) { onDispose { pageValid=false } }
        val branchAction: (JSONObject, (JSONObject) -> Unit) -> Unit = { request, done ->
            val guide = SkillGuide(host, { pageValid }) { receipt -> done(receipt) }
            execute(guide, request)
        }
        key(target) {
            LocalBranchesPanel(host, zh, refresh, { refresh++ }, branchAction)
            LocalChanges(host, target, zh, refresh)
        }
        HorizontalDivider()
        Text(t("Publish to GitHub","发布到 GitHub"), style = MaterialTheme.typography.titleMedium,
            fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
        var sourceReady by remember(target) { mutableStateOf(false) }
        val source by produceState<SkillSnapshot?>(null,target) {
            value=kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { host.skills.workspace.pin() }.getOrNull()
            }
            sourceReady=true
        }
        if(!sourceReady){ LinearProgressIndicator(Modifier.fillMaxWidth()); return }
        val snapshot=source
        if(snapshot==null) { Text(t("Project unavailable","项目不可用")); return }
        var valid by remember(snapshot,accountChange) { mutableStateOf(true) }
        DisposableEffect(snapshot,accountChange) { onDispose { valid=false } }
        var busy by remember(snapshot,accountChange) { mutableStateOf(false) }
        var repo by androidx.compose.runtime.saveable.rememberSaveable(accountChange) { mutableStateOf("") }
        var branch by androidx.compose.runtime.saveable.rememberSaveable(accountChange) { mutableStateOf("") }
        var connected by remember(accountChange) { mutableStateOf(GitHubAuth.connected(host)) }
        var result by remember(snapshot,accountChange) { mutableStateOf<JSONObject?>(null) }
        fun run(action:String) {
            if(busy) return
            if(!snapshot.current()) {
                result=SkillSpace.failure("stale")
                return
            }
            busy=true
            val guide=SkillGuide(host,{valid && snapshot.current()}) { receipt -> if(valid) { if(snapshot.current()) result=receipt; busy=false } }
            execute(guide,JSONObject().put("action",action).put("repo",repo).put("branch",branch))
        }
        if (busy) LinearProgressIndicator()
        if(!connected) {
            SkillNote(t("Compare the project and target branch before publishing.","先比较项目和目标分支，再核对发布。"))
            OutlinedButton({ GitHubAuth.connect(host,""){if(valid)connected=GitHubAuth.connected(host)} },Modifier.fillMaxWidth().heightIn(min=50.dp),shape=MaterialTheme.shapes.large) {
                Text(t("Connect GitHub","连接 GitHub"),color=MaterialTheme.colorScheme.onSurface)
            }
        } else {
            TextButton({ if(result?.has("repositories")==true) result=null else run("repositories") },
                Modifier.fillMaxWidth(),enabled=!busy){
                Text(t("List repositories","列出仓库"),Modifier.weight(1f),color=MaterialTheme.colorScheme.onSurface)
                Glyph("arrow", MaterialTheme.colorScheme.onSurfaceVariant, Modifier.size(18.dp))
            }
            result?.optJSONArray("repositories")?.let { rows ->
                if(rows.length()==0) SkillNote(t("No accessible repositories","没有可访问的仓库"))
                for(i in 0 until rows.length()){
                    val name=rows.getJSONObject(i).getString("name")
                    TextButton({repo=name;branch="";result=null},Modifier.fillMaxWidth()){Text(name,Modifier.fillMaxWidth())}
                }
            }
            OutlinedTextField(repo,{repo=it;branch="";result=null},modifier=Modifier.fillMaxWidth(),singleLine=true,shape=MaterialTheme.shapes.medium,enabled=!busy,label={Text(t("Repository","仓库"))},placeholder={Text(t("owner/repo","所有者/仓库名"))})
            OutlinedTextField(branch,{branch=it;result=null},modifier=Modifier.fillMaxWidth(),singleLine=true,shape=MaterialTheme.shapes.medium,enabled=!busy,label={Text(t("Branch","分支"))},placeholder={Text(t("Default branch","默认分支"))})
            Button({run("preview")},Modifier.fillMaxWidth().heightIn(min=50.dp),shape=MaterialTheme.shapes.large,
                colors=ButtonDefaults.buttonColors(containerColor=MaterialTheme.colorScheme.onSurface),
                enabled=!busy&&repo.isNotBlank()){Text(if(busy)t("Working…","处理中…") else t("Compare snapshot","比较快照"))}
            result?.let { r ->
                if(!r.optBoolean("ok")) {
                    val message = when (r.optString("code")) {
                        "declined" -> t("Publication cancelled","已取消发布")
                        "stale" -> t("The project or account changed. Reopen Git.","项目或账号已变更，请重新打开 Git 管理。")
                        "unconfirmed" -> t("Check remote status before retrying","请先核对远端状态，避免重复发布。")
                        else -> t("Check the repository, branch and permissions.","请核对仓库、分支和访问权限。")
                    }
                    Text(message,color=if (r.optString("code")=="declined") MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
                    if(r.optString("code")!="declined") Disclosure(t("Details","错误详情")) { Text(r.optString("code","error")) }
                } else if(r.has("branch")) {
                    val targetBranch=r.optString("branch")
                    val heading=when {
                        r.optString("status")=="unchanged" -> t("No changes","没有变更")
                        r.optBoolean("changed") && r.optBoolean("verified") -> t("Published and verified","已发布并核验")
                        r.has("changed") -> t("Check remote status before retrying","请先核对远端状态")
                        else -> t("Compared with","比较结果")
                    }
                    SkillField(heading,targetBranch)
                    for ((field,label) in listOf("added" to t("Added files","新增文件"), "updated" to t("Updated files","更新文件")))
                        if(r.has(field)) SkillField(label,r.optString(field))
                    if(!r.has("changed")) OutlinedButton({run("publish")},Modifier.fillMaxWidth().heightIn(min=48.dp),
                        shape=MaterialTheme.shapes.medium,enabled=!busy){Text(t("Review publication","核对发布"))}
                }
            }
        }
        Disclosure(t("Project snapshot","本机项目快照")) {
            var count by remember { mutableIntStateOf(-1) }
            LaunchedEffect(source) {
                val files=kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default){
                    runCatching { snapshot.files().size }.getOrDefault(-2)
                }
                count=if(snapshot.current())files else -2
            }
            if(count == -2) Text(t("Snapshot unavailable","快照不可用"))
            if(count>=0) SkillField(t("Files","文件"),count.toString())
            Text(t("Revision","修订"),style=MaterialTheme.typography.labelLarge)
            Text(snapshot.revision,style=MaterialTheme.typography.bodySmall)
        }
    }
    override val id = "git"
    override val actions = setOf("local_branches","create_branch","switch_branch","save_branch","editions","record_change","apply_change","remove_change","versions_diff","status", "connect", "query", "request", "repositories", "preview", "publish")

    override fun status(host: Main): JSONObject {
        val source = runCatching { if (host.skills.workspace.pin().project) "workspace" else "live" }
            .getOrDefault("unavailable")
        return JSONObject().put("ok", true).put("connected", GitHubAuth.connected(host))
            .put("provider", "github").put("source", source)
    }

    override fun execute(guide: SkillGuide, request: JSONObject) {
        when(request.optString("action")){
            "editions","record_change","apply_change","remove_change","versions_diff" -> guide.localVersion(request)
            "local_branches","create_branch","switch_branch","save_branch" -> guide.localBranch(request)
            else -> GitSession(guide, request).start()
        }
    }

    override fun onResult(host: Main, code: Int, result: Int) = GitHubAuth.result(host, code, result)

    override fun disconnectLabel(host: Main, zh: Boolean): String? {
        if (!GitHubAuth.connected(host)) return null
        return if (zh) "断开 GitHub 连接" else "Disconnect GitHub"
    }

    private var accountChange by mutableIntStateOf(0)
    override fun disconnect(host: Main) {
        GitHubAuth.disconnect(host)
        accountChange++
    }
}
