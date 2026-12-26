package app.vivy.android

import org.json.JSONObject
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.*

internal class GitModule : SkillModule, AccountService, SkillPages {
    override val routes = setOf("repository")
    @Composable override fun Page(host:Main,route:String,zh:Boolean,hasDraft: Boolean, startChat: () -> Unit, open:(String)->Unit) {
        fun t(en:String,cn:String)=if(zh)cn else en
        val target=host.skills.target() ?: return
        var sourceReady by remember(target) { mutableStateOf(false) }
        val source by produceState<SkillSnapshot?>(null,target) {
            value=kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { host.skills.workspace.pin() }.getOrNull()
            }
            sourceReady=true
        }
        if(!sourceReady)return
        val snapshot=source
        if(snapshot==null) { Text(t("Project unavailable","项目不可用")); return }
        SkillTitle(t("Compare before you publish.","发布前，\n先对比改动。"))
        Text(t("Compare this project with a GitHub branch.","把本机项目和 GitHub 分支放在一起比较。"))
        val name=listOf(target.optString("projectName"),target.optString("distinguish")).filter { it.isNotBlank() }.joinToString(" · ")
        var valid by remember { mutableStateOf(true) }
        DisposableEffect(Unit) { onDispose { valid=false } }
        var busy by remember { mutableStateOf(false) }
        var repo by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
        var branch by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
        var connected by remember { mutableStateOf(GitHubAuth.connected(host)) }
        var result by remember { mutableStateOf<JSONObject?>(null) }
        fun run(action:String) {
            if(busy || !snapshot.current())return
            busy=true
            val guide=SkillGuide(host,{valid && snapshot.current()}) { receipt -> if(valid) { if(snapshot.current()) result=receipt; busy=false } }
            execute(guide,JSONObject().put("action",action).put("repo",repo).put("branch",branch))
        }
        if (busy) LinearProgressIndicator()
        if(!connected) {
            Text(t("Example   ·   Local / $name","比较示意   ·   本机 / $name"))
            SkillIllustration(host.skills.artwork(id,"illustration"))
            Text(t("GitHub   /   Not connected","GitHub   /   尚未连接"),color=Color(0xffa43715))
            Button({ GitHubAuth.connect(host,""){if(valid)connected=GitHubAuth.connected(host)} },Modifier.fillMaxWidth().heightIn(min=50.dp)) {
                Text(t("Connect GitHub","连接 GitHub"))
            }
            Text(t("Choose a repository and branch to see added and edited files. Review before publishing.","连接后选择仓库和分支，查看新增、修改的文件数。发布前还会请你核对。"))
        } else {
        Text(name)
        TextButton({run("repositories")},enabled=!busy){Text(t("List repositories","列出仓库"))}
        result?.optJSONArray("repositories")?.let { rows ->
            for(i in 0 until rows.length()){
                val name=rows.getJSONObject(i).getString("name")
                TextButton({repo=name;branch="";result=null}){Text(name)}
            }
        }
        OutlinedTextField(repo,{repo=it;branch="";result=null},enabled=!busy,label={Text("owner/repo")})
        OutlinedTextField(branch,{branch=it;result=null},enabled=!busy,label={Text(t("Branch","分支"))})
        Button({run("preview")},enabled=!busy&&repo.isNotBlank()){Text(t("Compare","比较快照"))}
        result?.let { r ->
            if(!r.optBoolean("ok")) Text(r.optString("code","error"))
            else if(r.has("branch")) {
                Text(listOf("repository","branch","added","updated","head","status","verified").filter { r.has(it) }.joinToString("\n"){it+" · "+r.optString(it)})
                if(!r.has("changed"))Button({run("publish")},enabled=!busy){Text(t("Review publication","核对发布"))}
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
    override val actions = setOf("status", "connect", "query", "request", "repositories", "preview", "publish")

    override fun status(host: Main): JSONObject {
        val source = runCatching { if (host.skills.workspace.pin().project) "workspace" else "live" }
            .getOrDefault("unavailable")
        return JSONObject().put("ok", true).put("connected", GitHubAuth.connected(host))
            .put("provider", "github").put("source", source)
    }

    override fun execute(guide: SkillGuide, request: JSONObject) {
        GitSession(guide, request).start()
    }

    override fun onResult(host: Main, code: Int, result: Int) = GitHubAuth.result(host, code, result)

    override fun disconnectLabel(host: Main, zh: Boolean): String? {
        if (!GitHubAuth.connected(host)) return null
        return if (zh) "断开 GitHub 连接" else "Disconnect GitHub"
    }

    override fun disconnect(host: Main) = GitHubAuth.disconnect(host)
}
