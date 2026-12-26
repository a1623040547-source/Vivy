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
    override val routes=setOf("snapshot","repository")
    @Composable override fun Home(host:Main,item:InstalledSkill,zh:Boolean,open:(String)->Unit) {
        TextButton({open("snapshot")}) { Text(if(zh)"当前项目快照" else "Project snapshot") }
        TextButton({open("repository")}) { Text(if(zh)"仓库与提交" else "Repositories and commits") }
    }
    @Composable override fun Page(host:Main,route:String,zh:Boolean,hasDraft: Boolean, startChat: () -> Unit, open:(String)->Unit) {
        fun t(en:String,cn:String)=if(zh)cn else en
        val source=remember { runCatching { host.skills.workspace.pin() }.getOrNull() }
        Text(source?.label ?: t("Project unavailable","项目不可用"))
        if(source==null)return
        if(route=="snapshot") {
            var count by remember { mutableIntStateOf(-1) }
            LaunchedEffect(source) { count=kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default){source.files().size} }
            if(count>=0) SkillHeading(t("Local snapshot","本地快照"),t("$count files","共 $count 个文件"))
            SkillField(t("Revision","修订"),source.revision)
            SkillField(t("GitHub", "GitHub"),if(GitHubAuth.connected(host))t("Connected","已连接") else t("Not connected","未连接"))
            return
        }
        TextButton({ open("snapshot") }) { Text(t("Project snapshot", "当前项目快照") + "   ›") }
        var valid by remember { mutableStateOf(true) }
        DisposableEffect(Unit) { onDispose { valid=false } }
        var busy by remember { mutableStateOf(false) }
        var repo by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
        var branch by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
        var connected by remember { mutableStateOf(GitHubAuth.connected(host)) }
        var result by remember { mutableStateOf<JSONObject?>(null) }
        fun run(action:String) {
            if(busy || !source.current())return
            busy=true
            val guide=SkillGuide(host,{valid && source.current()}) { receipt -> if(valid) { if(source.current()) result=receipt; busy=false } }
            execute(guide,JSONObject().put("action",action).put("repo",repo).put("branch",branch))
        }
        HorizontalDivider()
        Text(t("Compare changes", "比较更改"), style=MaterialTheme.typography.headlineSmall)
        if (busy) LinearProgressIndicator()
        if(!connected) {
            Column(Modifier.fillMaxWidth().background(Color(0xfff4f4f3),MaterialTheme.shapes.large).padding(18.dp)) {
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                    SkillIcon(host.skills.artwork(id,"icon"),"G",Modifier.size(24.dp))
                    Text(t("Local project","本地项目"),style=MaterialTheme.typography.titleMedium)
                }
                Box(Modifier.padding(start=11.dp).height(28.dp).width(1.dp).background(Color(0xff999999)))
                Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                    Text("○",Modifier.width(24.dp),textAlign=androidx.compose.ui.text.style.TextAlign.Center)
                    Text(t("GitHub branch","GitHub 分支"))
                }
            }
            Text(t("Connect GitHub to compare with a remote branch.", "连接 GitHub 后可与远端分支比较。"))
            Button({ GitHubAuth.connect(host,""){if(valid)connected=GitHubAuth.connected(host)} },Modifier.fillMaxWidth().heightIn(min=50.dp)) {
                Text(t("Connect GitHub","连接 GitHub"))
            }
            return
        }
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
