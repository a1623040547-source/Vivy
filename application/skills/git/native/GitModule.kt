package app.vivy.android

import org.json.JSONObject
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.font.FontWeight
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
        val project=listOf(target.optString("projectName"),target.optString("distinguish"))
            .filter{it.isNotBlank()}.joinToString(" · ")
        val colors=MaterialTheme.colorScheme
        key(target,accountChange){
            Column {
                LocalChanges(host,target,zh)
                HorizontalDivider()
                Row(Modifier.fillMaxWidth().clickable(role=Role.Button){
                    host.pages.open(t("Publish to GitHub","发布到 GitHub")){page->
                        Publication(host,page,target,project,zh)
                    }
                }.heightIn(min=62.dp),verticalAlignment=Alignment.CenterVertically,
                    horizontalArrangement=Arrangement.spacedBy(12.dp)){
                    Column(Modifier.weight(1f)){
                        Text(t("Publish to GitHub","发布到 GitHub"),fontWeight=FontWeight.Medium)
                        Text(t("Compare before publishing","选择仓库并比较变更"),fontSize=14.sp,lineHeight=20.sp,
                            color=colors.onSurfaceVariant)
                    }
                    Glyph("arrow",colors.onSurfaceVariant,Modifier.size(16.dp).rotate(-90f))
                }
                Disclosure(t("Project details","工程详情")){
                    var summary by remember{mutableStateOf<Pair<Int,String>?>(null)}
                    LaunchedEffect(target){
                        summary=withContext(Dispatchers.IO){
                            runCatching{
                                val snapshot=host.skills.workspace.pin()
                                require(snapshot.revision==target.optString("revision"))
                                snapshot.files().size to snapshot.revision
                            }.getOrDefault(-1 to "")
                        }
                    }
                    val info=summary
                    when{
                        info==null->CircularProgressIndicator(Modifier.size(18.dp),strokeWidth=2.dp)
                        info.first<0->SkillNote(t("Snapshot unavailable","无法读取项目快照"))
                        else->Column{
                            SkillField(t("Files","文件"),info.first.toString())
                            SkillField(t("Revision","修订"),info.second)
                        }
                    }
                }
            }
        }
    }

    @Composable private fun Publication(host:Main,page:AppPage,target:JSONObject,project:String,zh:Boolean){
        fun t(en:String,cn:String)=if(zh)cn else en
        val colors=MaterialTheme.colorScheme
        val scope=rememberCoroutineScope()
        var repo by remember {mutableStateOf("")}
        var branch by remember {mutableStateOf("")}
        var manual by remember {mutableStateOf(false)}
        var connected by remember(accountChange){mutableStateOf(GitHubAuth.connected(host))}
        var result by remember{mutableStateOf<JSONObject?>(null)}
        var running by remember{mutableStateOf("")}
        var source by remember{mutableStateOf<SkillSnapshot?>(null)}
        val busy=running.isNotEmpty()
        val thread=remember{host.thread}
        fun run(action:String){
            if(running.isNotEmpty() || !page.isShowing)return
            running=action
            result=null
            val request=JSONObject().put("action",action).put("repo",repo.trim()).put("branch",branch.trim())
            scope.launch {
                val snapshot=source ?: withContext(Dispatchers.IO){runCatching{host.skills.workspace.pin()}.getOrNull()}
                if(!page.isShowing || host.thread!=thread || snapshot==null || !snapshot.current() ||
                    target.optString("revision")!=snapshot.revision || host.skills.target().optString("id")!=target.optString("id")){
                    result=SkillSpace.failure("stale")
                    running=""
                    return@launch
                }
                source=snapshot
                val guide=SkillGuide(host,{page.isShowing && thread==host.thread}) { receipt ->
                    result=receipt
                    running=""
                }
                GitSession(guide,request,snapshot).start()
            }
        }
        Text(project,fontWeight=FontWeight.SemiBold,fontSize=18.sp,lineHeight=24.sp)
        if(!connected){
            SkillNote(t("Connect to compare changes before publishing.","连接 GitHub 后，可先比较变更再发布。"))
            OutlinedButton({GitHubAuth.connect(host,""){if(page.isShowing)connected=GitHubAuth.connected(host)}},
                Modifier.fillMaxWidth().heightIn(min=50.dp)){
                Text(t("Connect GitHub","连接 GitHub"),color=colors.onSurface)
            }
        } else {
            Column {
                HorizontalDivider()
                Row(Modifier.fillMaxWidth().clickable(enabled=!busy,role=Role.Button){
                    host.pages.open(t("Choose repository","选择仓库"),scroll=false){picker->
                        Repositories(host,picker,project,repo,zh){name->
                            if(name!=repo){repo=name;branch="";result=null}
                            manual=name.isBlank()
                            picker.dismiss()
                        }
                    }
                }.heightIn(min=56.dp),verticalAlignment=Alignment.CenterVertically){
                    Text(if(manual || repo.isBlank())t("Choose repository","选择仓库") else repo,Modifier.weight(1f),fontWeight=FontWeight.Medium)
                    Glyph("arrow",colors.onSurfaceVariant,Modifier.size(16.dp).rotate(-90f))
                }
                if(!manual && repo.isBlank())TextButton({manual=true},enabled=!busy,contentPadding=PaddingValues(0.dp)){
                    Text(t("Enter repository manually","手动输入仓库"),color=colors.onSurfaceVariant)
                }
                if(manual)OutlinedTextField(repo,{repo=it;branch="";result=null},modifier=Modifier.fillMaxWidth(),
                    singleLine=true,shape=MaterialTheme.shapes.medium,enabled=!busy,
                    label={Text(t("Repository","仓库"))},placeholder={Text(t("owner/repo","所有者/仓库名"))})
            }
            if(repo.isNotBlank()){
                OutlinedTextField(branch,{branch=it;result=null},modifier=Modifier.fillMaxWidth(),singleLine=true,
                    shape=MaterialTheme.shapes.medium,enabled=!busy,label={Text(t("Branch (optional)","分支（可选）"))},
                    placeholder={Text(t("Default branch","默认分支"))})
                if(busy) Row(Modifier.heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically,
                    horizontalArrangement=Arrangement.spacedBy(12.dp)){
                    CircularProgressIndicator(Modifier.size(18.dp),strokeWidth=2.dp,color=colors.onSurface)
                    Text(if(running=="preview")t("Comparing changes…","正在比较变更…")
                         else t("Preparing publication…","正在处理发布…"))
                }else if(result?.optBoolean("ok")!=true) Button({run("preview")},Modifier.fillMaxWidth().heightIn(min=50.dp),
                    colors=ButtonDefaults.buttonColors(containerColor=colors.onSurface)){
                    Text(t("Compare changes","比较变更"))
                }
            }
            result?.let { r ->
                if(!r.optBoolean("ok")) {
                    val message = when (r.optString("code")) {
                        "declined" -> t("Publication cancelled","已取消发布")
                        "private_module" -> t("This snapshot contains a restricted module. Choose a private repository.","此快照含受限模块，请选择私有仓库。")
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
    }

    @Composable private fun Repositories(host:Main,page:AppPage,project:String,current:String,zh:Boolean,pick:(String)->Unit){
        fun t(en:String,cn:String)=if(zh)cn else en
        val colors=MaterialTheme.colorScheme
        var query by remember{mutableStateOf("")}
        var rows by remember{mutableStateOf<Map<String,Boolean>>(emptyMap())}
        var number by remember{mutableIntStateOf(1)}
        var more by remember{mutableStateOf(true)}
        var busy by remember{mutableStateOf(false)}
        var failed by remember{mutableStateOf(false)}
        fun load(){
            if(busy || !more || !page.isShowing)return
            busy=true
            failed=false
            val guide=SkillGuide(host,{page.isShowing}){receipt->
                busy=false
                val items=receipt.optJSONArray("repositories")
                if(items==null)failed=true
                else{
                    rows=rows+List(items.length()){i->
                        val item=items.getJSONObject(i)
                        item.getString("name") to item.getBoolean("private")
                    }
                    more=receipt.optBoolean("more")
                    number++
                }
            }
            execute(guide,JSONObject().put("action","repositories").put("page",number))
        }
        val shown=remember(rows,query){rows.keys.filter{it.contains(query.trim(),ignoreCase=true)}}
        val list=androidx.compose.foundation.lazy.rememberLazyListState()
        LaunchedEffect(query){list.scrollToItem(0)}
        Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
                Text(project,Modifier.weight(1f),fontSize=15.sp,color=colors.onSurfaceVariant)
                if(current.isNotBlank())TextButton({pick("")}){Text(t("Enter manually","手动输入"))}
            }
            OutlinedTextField(query,{query=it},Modifier.fillMaxWidth(),singleLine=true,
                leadingIcon={Glyph("search",colors.onSurfaceVariant,Modifier.size(19.dp))},
                placeholder={Text(t("Filter repositories","筛选仓库"))},shape=MaterialTheme.shapes.large)
        }
        LazyColumn(Modifier.fillMaxWidth(),state=list){
            items(shown,key={it}){name->
                Row(Modifier.fillMaxWidth().clickable(role=Role.Button){pick(name)}
                    .heightIn(min=56.dp).padding(vertical=7.dp),verticalAlignment=Alignment.CenterVertically,
                    horizontalArrangement=Arrangement.spacedBy(10.dp)){
                    Column(Modifier.weight(1f)){
                        Text(name.substringAfter('/'),fontSize=16.sp,lineHeight=21.sp,fontWeight=FontWeight.Medium)
                        Text(name.substringBefore('/')+" · "+if(rows[name]==true)t("Private","私有")else t("Public","公开"),
                            fontSize=13.sp,lineHeight=18.sp,color=colors.onSurfaceVariant)
                    }
                    if(name==current)Glyph("check",colors.onSurface,Modifier.size(18.dp))
                }
            }
            if(more)item{
                if(failed)TextButton({load()}){Text(t("Retry loading repositories","重新读取仓库"))}
                else{
                    LaunchedEffect(number){load()}
                    Box(Modifier.fillMaxWidth().height(48.dp),contentAlignment=Alignment.Center){
                        CircularProgressIndicator(Modifier.size(18.dp),strokeWidth=2.dp,color=colors.onSurface)
                    }
                }
            } else if(shown.isEmpty())item{
                SkillNote(if(query.isBlank())t("No writable repositories","暂无可写仓库")
                    else t("No matching repositories","没有匹配的仓库"))
            }
        }
    }

    override val id = "git"
    override val actions = setOf("editions","record_change","apply_change","remove_change","versions_diff","status", "connect", "query", "request", "repositories", "preview", "publish")

    override fun status(host: Main): JSONObject {
        val source = runCatching { if (host.skills.workspace.pin().project) "workspace" else "live" }
            .getOrDefault("unavailable")
        return JSONObject().put("ok", true).put("connected", GitHubAuth.connected(host))
            .put("provider", "github").put("source", source)
    }

    override fun execute(guide: SkillGuide, request: JSONObject) {
        when(request.optString("action")){
            "editions","record_change","apply_change","remove_change","versions_diff" -> guide.localVersion(request)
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
