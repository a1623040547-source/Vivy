package app.vivy.android

import org.json.JSONObject
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import android.content.Intent
import android.net.Uri
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import java.io.IOException
import java.net.MalformedURLException

internal class Connections(private val host: Main) {
    private val zh get() = host.resources.configuration.locales[0].language == "zh"
    private fun t(en: String, cn: String) = if (zh) cn else en

    private var picked: ((Uri) -> Unit)? = null
    private val unavailable get() = t("Check access and select the connection folder again.",
        "请检查目录授权并重新选择连接目录。")

    // Navigation may cancel the surface. Complete the committed host change on main.
    private suspend fun <T> commit(stopRequests:Boolean=false, change:()->T):T =
        withContext(NonCancellable) {
            val result=withContext(Dispatchers.IO) { change() }
            if (stopRequests) host.requests.disconnect()
            if (stopRequests || !host.running) host.authorized=false
            runCatching { Schedules.restore(host) }
            result
        }

    fun returned(code: Int, result: Int, intent: Intent?): Boolean {
        if (code != 29471) return false
        val callback = picked
        picked = null
        if (result == android.app.Activity.RESULT_OK) intent?.data?.let { callback?.invoke(it) }
        return true
    }

    @Composable private fun Action(label:String, icon:String, hint:String="", enabled:Boolean=true,
                                   destructive:Boolean=false, singleHint:Boolean=false, run:()->Unit) {
        val colors=MaterialTheme.colorScheme
        val ink=if(destructive) colors.error else colors.onSurface
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .clickable(enabled=enabled,role=Role.Button,onClick=run).heightIn(min=50.dp)
            .padding(vertical=6.dp),verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(12.dp)){
            if(icon.isNotEmpty()) Glyph(icon,ink,Modifier.size(20.dp))
            Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)){
                Text(label,color=if(enabled) ink else colors.onSurfaceVariant,fontSize=16.sp,
                    fontWeight=FontWeight.Medium,lineHeight=21.sp)
                if(hint.isNotEmpty()) Text(hint,color=colors.onSurfaceVariant,fontSize=14.sp,lineHeight=19.sp,
                    maxLines=if(singleHint)1 else Int.MAX_VALUE,overflow=if(singleHint)TextOverflow.MiddleEllipsis else TextOverflow.Clip)
            }
            if(!destructive) Glyph("arrow",colors.onSurfaceVariant,Modifier.size(16.dp).rotate(-90f))
        }
    }

    @Composable private fun Folder(page: AppPage, next: Runnable?, available:Boolean=true) {
        val enabled = host.gateway.folderEnabled()
        val title = t("Storage location", "存储位置")
        Destination(title,"folder",if(enabled)t("Encrypted folder","加密文件夹") else t("Device only","仅本机"),available) {
            picked = { uri -> if (page.isShowing) unlock(uri, page, next, title) }
            try {
                host.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION), 29471)
            } catch (_: Exception) { picked = null; host.message(unavailable) }
        }
    }

    private fun unlock(uri: Uri, origin: AppPage, next: Runnable?, title: String) {
        host.pages.open(title, privateInput = true) { page ->
            var selection by remember { mutableStateOf<ConnectionFolder.Selection?>(null) }
            var recoverable by remember { mutableStateOf(false) }
            var busy by remember { mutableStateOf(false) }
            var error by remember { mutableStateOf("") }
            var password by remember { mutableStateOf("") }
            var confirm by remember { mutableStateOf("") }
            val scope = rememberCoroutineScope()
            LaunchedEffect(uri) {
                try { selection = withContext(Dispatchers.IO) { ConnectionFolder.inspect(host.gateway, uri) } }
                catch (_: Exception) { error = unavailable }
            }
            val target = selection
            val mode = target?.mode
            val create = mode == ConnectionFolder.Protection.NEW
            val unlock = mode == ConnectionFolder.Protection.PASSPHRASE
            if (mode == ConnectionFolder.Protection.LOCKED) {
                Text(t("This installation can’t unlock the folder. The key may be missing or the file damaged. The original file is unchanged.",
                    "本次安装无法解锁该目录。密钥可能已丢失，或文件已损坏。原文件未改动。"))
            } else if (target != null) {
                Text(if(unlock)t("Unlock connections","解锁已保存的连接") else t("Encrypted folder","加密文件夹"),
                    fontSize=22.sp,fontWeight=FontWeight.SemiBold)
                if (target.replacing) Text(t("Confirming cancels the unfinished switch. The other folder’s encrypted copy will remain unchanged.",
                    "确认后将取消上次未完成的切换，另一目录的加密副本会保留。"))
                Text(if (target.migrating) t("Copy all connections and keys here. Only this folder will receive future changes. The old encrypted copy will remain in place.",
                    "将全部连接和密钥复制到这里。之后只更新此目录，原目录的加密副本仍会保留。")
                    else if (create) t("Connections and API keys will be saved here. Edits and deletions update this folder.",
                    "连接和 API 密钥将加密保存在这里。修改和删除也会写入此目录。")
                    else if(!host.gateway.folderEnabled() && host.gateway.defaultRevision().isNotEmpty())
                        t("Merge local connections into this folder and use its active connection.",
                          "本机连接将合并到此目录，优先使用目录中的当前连接。")
                    else t("Use connections from this folder. Edits and deletions update it.",
                        "使用此目录中的连接，修改和删除也会写入此目录。"))
                if (!unlock) {
                    Row(Modifier.fillMaxWidth().toggleable(recoverable, enabled = !busy, role = Role.Switch) {
                        recoverable = it
                        password = ""; confirm = ""; error = ""
                    }.padding(vertical=12.dp), verticalAlignment=Alignment.CenterVertically) {
                        Text(t("Recover after reinstall", "卸载重装后恢复"), Modifier.weight(1f), fontWeight=FontWeight.Medium)
                        Switch(checked=recoverable, onCheckedChange=null, enabled=!busy)
                    }
                    Text(if (recoverable) t("Choose at least 12 characters. Keep this passphrase to restore your API keys. It can’t be reset.",
                            "口令至少 12 个字符，请保留以便重装后恢复 API 密钥。口令无法重置。")
                        else t("Android protects the key for this installation. Uninstalling Vivy or clearing app data removes the key.",
                            "密钥由 Android 保护。卸载 Vivy 或清除应用数据后，密钥将丢失。"),
                        color=MaterialTheme.colorScheme.onSurfaceVariant,fontSize=14.sp,lineHeight=20.sp)
                }
                if (unlock || recoverable) {
                    val first = remember { FocusRequester() }
                    val second = remember { FocusRequester() }
                    Field(t("Passphrase", "恢复口令"), password, first, KeyboardType.Password, null,
                        if (recoverable) second else null) { password = it; error = "" }
                    if (recoverable) Field(t("Confirm passphrase", "确认口令"), confirm, second, KeyboardType.Password,
                        null, null) { confirm = it; error = "" }
                }
                Button(enabled = !busy, modifier = Modifier.fillMaxWidth().padding(top=16.dp), onClick = {
                    if ((unlock || recoverable) && (password.isBlank() || (recoverable && (password.length < 12 || password != confirm)))) {
                        error = if(unlock)t("Enter the passphrase.","请输入恢复口令。") else t("Enter matching passphrases of at least 12 characters.", "请输入两次一致且至少 12 字符的口令。")
                        return@Button
                    }
                    val secret = if (unlock || recoverable) password.toCharArray() else null
                    busy = true
                    error = ""
                    scope.launch {
                        try {
                            val ready = commit(stopRequests=true) { ConnectionFolder.bind(host.gateway, uri, secret, target) }
                            if (page.isShowing) {
                                password = ""; confirm = ""
                                origin.dismiss()
                                if (ready && next != null) next.run() else show(next)
                            }
                        } catch (_: Exception) {
                            error = if (!unlock) unavailable else t("Cannot open folder. Check the passphrase, file and write access.",
                                "无法打开，请检查口令、连接文件及目录读写权限。")
                        } finally { secret?.fill('\u0000'); busy = false }
                    }
                }) { Text(if (busy) t("Working…","处理中…") else if (target.migrating) t("Copy and switch","复制并切换") else if (!unlock) t("Use folder","使用此目录") else t("Unlock","解锁")) }
            } else if (error.isEmpty()) LinearProgressIndicator()
            if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
        }
    }

    @Composable private fun EffortFallback(model:String, saved:List<String>, enabled:Boolean, save:(Array<String>)->Unit) {
        val colors=MaterialTheme.colorScheme
        var expanded by remember { mutableStateOf(false) }
        var selected by remember(saved) { mutableStateOf(saved.toSet()) }
        val summary=if(saved.isEmpty())t("Use the model catalogue","跟随模型目录")
            else saved.joinToString(" · "){effortLabel(it,zh)}
        Column {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                .clickable(enabled=enabled,role=Role.Button){
                    selected=saved.toSet()
                    expanded=!expanded
                }.heightIn(min=50.dp).padding(vertical=6.dp),
                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
                Glyph("adjust",colors.onSurface,Modifier.size(20.dp))
                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)){
                    Text(t("Reasoning levels","推理档位"),fontSize=16.sp,fontWeight=FontWeight.Medium,lineHeight=21.sp)
                    Text(summary,color=colors.onSurfaceVariant,fontSize=14.sp,lineHeight=19.sp)
                }
                Glyph("arrow",colors.onSurfaceVariant,Modifier.size(16.dp).disclosureRotation(expanded))
            }
            CollapseBody(expanded){
                Column(Modifier.fillMaxWidth()){
                    Text(t("Only for $model when its catalogue omits levels. Select values your provider supports. Choose the effort in chat.",
                        "仅在 $model 的目录未声明档位时使用。请勾选服务确认支持的值，实际强度在会话中选择。"),
                        style=MaterialTheme.typography.bodyMedium,color=colors.onSurfaceVariant)
                    for(code in ChatWire.MANUAL_EFFORTS){
                        val on=code in selected
                        Row(Modifier.fillMaxWidth().toggleable(value=on,enabled=enabled,role=Role.Checkbox){
                            selected=if(it)selected+code else selected-code
                        }.heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically){
                            Text(if(zh)effortLabel(code,true)+" · "+code else code,Modifier.weight(1f))
                            Checkbox(on,null,enabled=enabled)
                        }
                    }
                    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End){
                        TextButton({expanded=false},enabled=enabled){Text(t("Cancel","取消"))}
                        TextButton({save(selected.toTypedArray())},enabled=enabled&&selected!=saved.toSet()){
                            Text(if(selected.isEmpty())t("Use catalogue","恢复自动") else t("Save","保存"))
                        }
                    }
                }
            }
        }
    }

    @Composable private fun Destination(title:String, icon:String, status:String, enabled:Boolean, open:(()->Unit)?=null) {
        val colors=MaterialTheme.colorScheme
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .then(if(open==null)Modifier else Modifier.clickable(enabled=enabled,role=Role.Button,onClick=open)).heightIn(min=56.dp).padding(vertical=8.dp),
            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            Glyph(icon,colors.onSurface,Modifier.size(20.dp))
            Text(title,Modifier.weight(1f),fontSize=16.sp,fontWeight=FontWeight.Medium)
            Text(status,color=colors.onSurfaceVariant,fontSize=15.sp)
            if(open!=null)Glyph("arrow",colors.onSurfaceVariant,Modifier.size(16.dp).rotate(-90f))
        }
    }

    @Composable private fun Routing(expected:String,enabled:Boolean,detail:Boolean=false,provider:String="",alternatives:List<String> = emptyList(),visible:Boolean=true) {
        val profile=remember(expected){Gateway.profileKey(expected)}
        val live by ResearchEvaluation.state.collectAsState()
        val job=live.takeIf { it.profile==profile } ?: ResearchEvaluation.State(profile)
        LaunchedEffect(profile,live.busy){ResearchEvaluation.restore(host.applicationContext,expected)}
        var selected by remember { mutableStateOf("") }
        var resume by remember { mutableStateOf(false) }
        var confirm by remember { mutableStateOf(false) }
        val muted=MaterialTheme.colorScheme.onSurfaceVariant
        fun now()=android.os.SystemClock.elapsedRealtime()
        var active by remember { mutableStateOf(ResearchRoute.enabled(profile,now())) }
        LaunchedEffect(visible,job,detail){active=ResearchRoute.enabled(profile,now())}
        val proof=job.proof
        var ready by remember(proof,job.catalog){mutableStateOf(proof?.available(job.catalog,profile,now())==true)}
        LaunchedEffect(active,proof,job.catalog){
            if(!ready)confirm=false
            while(active!=null || ready){
                delay(1000)
                active=ResearchRoute.enabled(profile,now())
                ready=proof?.available(job.catalog,profile,now())==true
                if(!ready)confirm=false
            }
        }
        val free=enabled && !live.busy
        val total=ResearchTrial.TASKS*2
        val canResume=job.candidate.isNotEmpty() && proof==null && !job.busy
        val summary=when {
            active!=null -> t("On · Delegated read-only research","已开启 · 委派的只读调研")
            job.stage==ResearchEvaluation.Stage.DISCOVERY -> t("Checking available models…","正在查询可用模型…")
            job.busy -> t("Testing research tasks","正在测试调研任务")+" · "+job.completed+" / "+total
            job.stage==ResearchEvaluation.Stage.FAILED -> t("Check failed · Review options","检查失败 · 查看处理方式")
            canResume && job.completed==total -> t("Results saved · Recheck availability","已保存结果 · 重新核实可用性")
            canResume -> t("Paused","已暂停")+" · "+job.completed+" / "+total
            ready -> t("Ready for read-only research","可用于只读调研")
            proof!=null && job.catalog!=null && !job.catalog.candidates().contains(proof.pair().candidate()) -> t("Off · Model unavailable","关闭 · 模型不可用")
            proof?.ready(profile,now())==true -> t("Off · Check model availability","已关闭 · 请核实模型可用性")
            proof!=null && proof.pair().qualified() -> t("Off · Review expired results","已关闭 · 结果已过期")
            proof!=null -> t("Off · No verified improvement","已关闭 · 未验证到改善")
            job.catalog!=null -> t("Off · Review available models","已关闭 · 查看可用模型")
            else -> t("Off · Set up read-only research","已关闭 · 设置只读调研")
        }
        val title=t("Smart routing","智能路由")
        val status=when {
            active!=null -> t("On","开启")
            job.busy -> t("Checking","检查中")
            canResume && job.completed==total -> t("Recheck","重新检查")
            canResume -> t("Paused","暂停")
            ready -> t("Ready","就绪")
            else -> t("Off","关闭")
        }
        if(!detail){
            Destination(title,"adjust",status,enabled){
                host.pages.open(title,privateInput=true){Routing(expected,true,true,provider,alternatives)}
            }
            return
        }
        fun label(id:String)=job.catalog?.takeIf { id in it.targets() }?.label(id) ?: proof?.catalog()?.takeIf { id in it.targets() }?.label(id) ?: t("Saved comparison","已存对照")
        fun cost(id:String)=when(job.catalog?.cost(id)){
            "subscription" -> t("Subscription","订阅额度")
            "paid" -> t("Metered","按量付费")
            "zero" -> t("Listed as free","目录标价为零")
            else -> t("Price unknown","价格未知")
        }
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            Text(if(job.stage==ResearchEvaluation.Stage.IDLE || ready || active!=null) status else summary,Modifier.weight(1f),fontSize=16.sp,fontWeight=FontWeight.Medium)
            if(active!=null || ready)Switch(checked=active!=null,onCheckedChange={ on ->
                if(on)confirm=true else {ResearchRoute.disable(active);active=null}
            },enabled=active!=null || free,modifier=Modifier.semantics {
                contentDescription=if(active==null)t("Smart routing off","智能路由已关闭") else t("Smart routing on","智能路由已开启")
            })
        }
        if(confirm)AlertDialog(onDismissRequest={confirm=false},title={Text(t("Route research?","启用调研路由？"))},
            text={Text(proof?.let { label(it.pair().candidate())+" · "+cost(it.pair().candidate()) }.orEmpty()+"\n\n"+t(
                "This model can receive new delegated read-only tasks and project excerpts for up to ten minutes from verification. Each task may use quota or incur charges. Chats, edits and manual choices stay unchanged.",
                "自验证起最多十分钟，此模型可接收新委派的只读任务和工程片段，每个任务都可能消耗额度或计费。聊天、编辑与手动选择不变。"))},
            dismissButton={TextButton(onClick={confirm=false}){Text(t("Cancel","取消"))}},
            confirmButton={TextButton(enabled=free && ready,onClick={
                val current=ResearchEvaluation.state.value
                if(!current.busy && current.proof===proof && expected==host.gateway.defaultRevision() &&
                    ResearchRoute.enable(proof,current.catalog,profile,now()))active=proof
                confirm=false
            }){Text(t("Enable","开启"))}})
        if(selected.isNotEmpty())AlertDialog(onDismissRequest={selected=""},
            title={Text(if(resume)t("Resume comparison?","继续对照？") else t("Compare models?","对照测试模型？"))},
            text={Text((job.catalog?.let { list ->
                label(list.current())+" · "+cost(list.current())+"\n"+label(selected)+" · "+cost(selected)
            } ?: t("Saved comparison","已存对照"))+"\n\n"+t("Up to 24 requests on sample projects. Resuming may add requests. Both connections may use quota or incur fees. No personal chats or files. Routing stays off.",
                "示例工程最多发出 24 次请求，续测可能追加。两个连接均可能消耗额度或计费。不使用私人对话或文件，不会自动开启。"))},
            dismissButton={TextButton(onClick={selected=""}){Text(t("Cancel","取消"))}},
            confirmButton={TextButton(enabled=free,onClick={
                ResearchEvaluation.start(host,expected,selected,resume)
                selected=""
            }){Text(if(resume)t("Resume","继续") else t("Start comparison","开始对照"))}})
        Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                (active ?: proof?.takeIf { ready })?.let { route ->
                    Text(t("Read-only research","只读调研")+" · "+route.catalog().label(route.pair().candidate()),fontWeight=FontWeight.Medium)
                    Text(t("Chats & edits","聊天和编辑")+" · "+provider)
                    val until=java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(
                        java.util.Date(System.currentTimeMillis()+(route.catalog().checked()+600000L-now()).coerceAtLeast(0L)))
                    Text(t("Valid until $until","有效期至 $until"),color=muted)
                }
                if(job.busy){
                    Text(t("Completed samples are saved. Keep Vivy open for foreground-only connections.","已保存完成的样本。如连接仅限前台，请保持应用开启。"),fontSize=14.sp,color=muted)
                    TextButton(onClick={ResearchEvaluation.stop(profile)}){Text(t("Stop","停止"))}
                }else {
                    if(proof!=null && job.catalog?.candidates()?.contains(proof.pair().candidate())==true){
                        var show by remember(proof){mutableStateOf(false)}
                        val pair=proof.pair()
                        TextButton(onClick={show=!show}){Text(if(show)t("Hide results","收起结果") else t("View results","查看结果"))}
                        if(show){
                            fun row(id:String,s:ResearchTrial.Score)=buildString {
                                append(label(id)).append(" · ").append(s.millis()).append(" ms\n")
                                if(s.receipts()>=0)append(t("Tool receipts ","工具回执 ")).append(s.receipts()).append("/").append(ResearchTrial.TASKS).append(" · ")
                                append(t("Exact answers ","精确答案 ")).append(s.correct()).append("/").append(ResearchTrial.TASKS)
                            }
                            Text(row(pair.current(),pair.baseline())+"\n"+row(pair.candidate(),pair.alternative()),fontSize=14.sp)
                        }
                    }
                    var comparing by remember(proof){mutableStateOf(false)}
                    if(active==null && ready && !comparing){
                        TextButton(enabled=free,onClick={comparing=true}){Text(t("Review alternatives","查看其他候选"))}
                    }
                    if(active==null && (!ready || comparing)){
                        if(job.stage==ResearchEvaluation.Stage.FAILED)Text(when(job.reason){
                            "foreground","plan_background" -> t("Open Vivy and check again to resume.","请在前台重新检查后继续。")
                            "auth","configuration" -> t("Review the connection settings and try again.","请检查连接设置后重试。")
                            "storage" -> t("Saved results couldn’t be read. Start a new comparison.","无法读取已有结果，请重新对照。")
                            "unavailable" -> t("Model unavailable. Refresh or choose a different model.","模型不可用，请刷新或改选其他模型。")
                            "unsupported","protocol" -> t("Check that the provider supports model discovery.","请确认服务商支持查询模型列表。")
                            "changed" -> t("Connections changed. Check again.","连接已变化，请重新检查。")
                            else -> t("Check your connection and retry.","请检查网络后重试。")
                        },fontSize=15.sp,color=MaterialTheme.colorScheme.error)
                        if(canResume && job.catalog?.candidates()?.contains(job.candidate)==true)
                            Button(enabled=free,onClick={resume=true;selected=job.candidate}){Text(if(job.completed==total)t("Recheck saved results","重新核实已有结果") else t("Resume comparison","继续对照"))}
                        if(job.catalog==null){
                            Text(t("Chat stays on $provider","聊天继续使用 $provider"),fontSize=21.sp,fontWeight=FontWeight.SemiBold)
                            Text(t("Compare models for delegated read-only research. Edits and manual choices stay unchanged.",
                                "仅为委派的只读调研比较模型。编辑和手动选择保持不变。"),fontSize=16.sp,color=muted)
                            HorizontalDivider()
                            Text(t("Saved connections","已保存连接"),fontWeight=FontWeight.Medium)
                            Text(provider+" · "+t("Default","默认"))
                            alternatives.forEach { Text(it) }
                            Button(modifier=Modifier.fillMaxWidth().heightIn(min=48.dp),enabled=free,onClick={ResearchEvaluation.start(host,expected)}){
                                Text(t("Check eligibility","检查可用性"))
                            }
                            Text(t("This check makes no model requests.","此检查不发起模型推理。"),color=muted,fontSize=14.sp)
                        }
                        job.catalog?.let { list ->
                            var visible by remember(list){mutableIntStateOf(8)}
                            Text(t("Default","默认")+" · "+list.label(list.current())+" · "+cost(list.current()),fontSize=15.sp)
                            list.issues().forEach { (name,reason) ->
                                val advice=when(reason){
                                    "incompatible","unsupported" -> t("No compatible model","没有兼容模型")
                                    "auth","configuration" -> t("Review connection","请检查连接设置")
                                    "foreground","plan_background" -> t("Refresh with Vivy open","回前台刷新")
                                    else -> t("Couldn’t load · Refresh to retry","无法加载，请刷新重试")
                                }
                                Text("$name · $advice",color=muted)
                            }
                            val offers=list.candidates().filterNot { ready && proof?.pair()?.candidate()==it }
                            if(offers.isEmpty() && ready)Text(t("No other eligible model","没有其他可用模型"))
                            else if(offers.isEmpty())Text(t("No alternative found. Check your saved connections.",
                                "未发现可比较的模型，请检查已保存连接。"))
                            else Text(t("Choose a model to compare","选择模型进行对照"),fontWeight=FontWeight.Medium)
                            offers.take(visible).forEach { id ->
                                Action(list.label(id),"",cost(id),enabled=free){resume=false;selected=id}
                            }
                            TextButton(enabled=free,onClick={ResearchEvaluation.start(host,expected)}){Text(t("Refresh","刷新"))}
                            if(visible<offers.size)TextButton(onClick={visible+=8}){Text(t("More models","更多模型"))}
                        }
                    }
                }
        }
    }

    @Composable private fun Trial(expected:String,label:String,enabled:Boolean,running:Boolean,setRunning:(Boolean)->Unit) {
        val scope=rememberCoroutineScope()
        var confirm by remember { mutableStateOf(false) }
        var active by remember { mutableStateOf<Gateway?>(null) }
        var status by remember { mutableStateOf("") }
        fun stop(){
            active?.let { transport ->
                transport.cancelled=true
                transport.connection?.let { socket -> host.io.execute { socket.disconnect() } }
            }
        }
        DisposableEffect(enabled){
            onDispose { stop() }
        }
        TextButton(enabled=enabled && !running,onClick={confirm=true}){
            Text(t("Test current model…","测试当前模型…"))
        }
        if(status.isNotEmpty())Text(status,Modifier.semantics { liveRegion=LiveRegionMode.Polite },fontSize=14.sp)
        if(active!=null)TextButton(onClick={stop()}){Text(t("Stop test","停止测试"))}
        if(confirm)AlertDialog(onDismissRequest={confirm=false},
            title={ Text(t("Test tool use?","测试工具调用？")) },
            text={ Text(label+"\n\n"+t("Up to 2 model requests to this provider may use quota or incur charges. Price unknown. Stopping won’t undo charges for sent requests.\n\nA sample lookup tests tool choice and the final answer. No chats, files or real tools are used. Routing stays off.",
                "最多向此服务商发送 2 次模型请求，可能消耗额度或产生费用，价格未知。停止后已发送的请求仍可能计费。\n\n用模拟查询检查工具选择和最终答案，不使用会话、文件或真实工具。路由保持关闭。")) },
            dismissButton={ TextButton(onClick={confirm=false}){ Text(t("Cancel","取消")) } },
            confirmButton={ TextButton(enabled=enabled && !running,onClick={
                if(!confirm || active!=null)return@TextButton
                confirm=false
                val foreground=host.foregroundEpoch
                val transport=Gateway(host)
                active=transport
                setRunning(true)
                status=t("Testing…","测试中…")
                scope.launch {
                    try {
                        val result=withContext(Dispatchers.IO) {
                            transport.beginTurn()
                            fun guard(){
                                ensureActive()
                                check(!transport.cancelled && host.visible() && foreground==host.foregroundEpoch &&
                                    expected==transport.modelRevision() &&
                                    expected==transport.defaultRevision())
                            }
                            try {
                                RoutingTrial.run { request,wire ->
                                    guard()
                                    transport.responses(request,expected,wire,null,{},{}).also { guard() }
                                }
                            } finally { transport.endTurn() }
                        }
                        check(!transport.cancelled && expected==host.gateway.defaultRevision())
                        val summary=when(result.outcome()){
                            RoutingTrial.Outcome.PASSED -> t("Correct tool and answer","工具与答案正确")
                            RoutingTrial.Outcome.WRONG_TOOL -> t("Expected one matching lookup","未正确选择唯一的查询工具和参数")
                            else -> t("Correct lookup, incorrect answer","查询正确，答案不符")
                        }
                        status=summary+" · "+result.replies()+t(" of 2 replies"," / 2 次响应")+" · "+result.millis()+" ms"
                    } catch(cancel:CancellationException){ throw cancel }
                    catch(_:Exception){
                        status=if(transport.cancelled)t("Test stopped.","测试已停止。")
                            else t("Test incomplete. Check the connection and tool support.","测试未完成，请检查连接和工具支持。")
                    } finally { active=null;setRunning(false) }
                }
            }){ Text(t("Start test","开始测试")) } })
    }

    fun show(next: Runnable?) {
        val title = t("Connection", "模型连接")
        val initial=host.gateway.defaultRevision()
        if(initial.isEmpty()) {
            edit(title,null,null,next,initial)
            return
        }
        host.pages.open(title, privateInput = true) { page ->
            var revision by remember { mutableStateOf(initial) }
            val expected=revision
            val colors = MaterialTheme.colorScheme
            val scope = rememberCoroutineScope()
            var profile by remember { mutableStateOf<org.json.JSONObject?>(null) }
            var others by remember { mutableStateOf<Map<String,String>>(emptyMap()) }
            var failed by remember { mutableStateOf(false) }
            LaunchedEffect(expected) {
                try {
                    profile=withContext(Dispatchers.IO){host.gateway.editor(expected)}
                    others=withContext(Dispatchers.IO){ConnectionFolder.alternatives(host.gateway)}
                }catch(_:Exception){failed=true}
            }
            val cfg=profile
            if (cfg==null) {
                if(failed){Text(unavailable,color=colors.error);Folder(page,next)}
                else LinearProgressIndicator()
                return@open
            }
            val model=cfg.optString("model")
            val plan=cfg.optBoolean("chatgpt")
            val service=cfg.optString("displayName").ifBlank {
                if(plan) "ChatGPT" else
                if(cfg.optBoolean("preset")) "DeepSeek" else model.ifBlank { t("Custom service","自定义服务") }
            }
            val planLabel=Regex("""ChatGPT · (?:(.+) · )?([a-f0-9]{6})(?: · [a-f0-9]{8})?""")
            val labels=(others.values+service).mapNotNull{planLabel.matchEntire(it)?.groupValues?.get(1)}
            fun suffix(name:String):String{
                val parts=planLabel.matchEntire(name)?.groupValues ?: return ""
                return if(parts[1].isBlank() || labels.count{it==parts[1]}>1)" · "+parts[2] else ""
            }
            var confirming by remember { mutableStateOf(false) }
            var switching by remember { mutableStateOf(false) }
            val folder = host.gateway.folderEnabled()
            fun update(selecting:Boolean=false,work:()->Unit) {
                if(switching || !page.isShowing)return
                switching=true
                confirming=false
                scope.launch {
                    try {
                        commit { work() }
                        if(page.isShowing){
                            page.dismiss()
                            if(selecting && next!=null && host.gateway.ready())next.run() else show(next)
                        }
                    }catch(_:Exception){host.message(if(folder)unavailable else t("Could not update. Reopen connections.","未能更新，请重新打开连接设置。"))}
                    finally{switching=false}
                }
            }
            var details by remember { mutableStateOf(false) }
            var checking by remember { mutableStateOf(false) }
            var checkResult by remember { mutableStateOf("") }
            val muted=colors.onSurfaceVariant
            Text(t("Agent","助手"),fontWeight=FontWeight.Medium,color=muted,fontSize=14.sp)
            fun shortName(name:String)=if(planLabel.matches(name))"ChatGPT" else name.replace(Regex(""" · [a-f0-9]{8}$"""),"")
            val current=if(plan)"ChatGPT" else service
            Column {
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    .clickable(enabled=!switching,role=Role.Button){details=!details;confirming=false}
                    .heightIn(min=60.dp).padding(vertical=8.dp),
                    verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                    Glyph("check",colors.onSurface,Modifier.size(20.dp))
                    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
                        Text(current,fontWeight=FontWeight.SemiBold,fontSize=17.sp,lineHeight=23.sp)
                        Text(if(plan)t("Subscription","订阅") else t("API key","API 密钥"),color=muted,fontSize=15.sp)
                    }
                    Glyph("arrow",muted,Modifier.size(16.dp).disclosureRotation(details))
                }
                if(host.running)Text(t("Changes apply to new requests.","更改将在新请求中生效。"),color=muted,fontSize=14.sp)
                CollapseBody(details){
                    Column {
                        if(plan) Account(service,suffix(service))
                        if(model.isNotBlank() && model!=service)Text(model)
                        if(checkResult.isNotEmpty())Text(checkResult)
                        var testing by remember { mutableStateOf(false) }
                        val state by ResearchEvaluation.state.collectAsState()
                        Trial(expected,current,!switching && !state.busy,testing){testing=it}

                        Action(if(checking)t("Checking models…","正在检查模型…") else t("Check model access","检查模型访问"),"connection",enabled=!checking&&!switching){
                            checking=true
                            scope.launch {
                                try {
                                    val count=withContext(Dispatchers.IO) {
                                        host.gateway.catalogSize(expected)
                                    }
                                    checkResult=if(count>0)t("Model list accessible","可读取模型列表") else t("No models listed","模型列表为空")
                                } catch(e:Exception){
                                    checkResult=when((e as? ModelFailure)?.code){
                                        "auth","permission"->t("Access denied","访问被拒绝")
                                        "folder"->unavailable
                                        else->t("Couldn’t verify model access","无法确认模型访问")
                                    }
                                } finally {checking=false}
                            }
                        }
                        val change=t("Edit connection","编辑当前连接")
                        Action(change,"connection",enabled=!switching){
                            confirming=false
                            edit(change,cfg,page,next,expected)
                        }
                        if(!plan && cfg.optBoolean("manualAllowed") && model.isNotBlank()){
                            val saved=cfg.getJSONArray("efforts")
                            EffortFallback(model,List(saved.length()){saved.getString(it)},!switching){levels->
                                update { host.gateway.saveEfforts(expected,levels) }
                            }
                        }
                        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                            val disconnect = if(plan)t("Sign out and remove connection","退出并移除连接") else t("Delete current connection", "删除当前连接")
                            Action(disconnect,"delete",destructive=true,enabled=!switching){confirming=true}
                            if(confirming) {
                                val account=if(plan)planLabel.matchEntire(service)?.groupValues?.get(1).orEmpty().ifBlank{"ChatGPT"}+suffix(service) else service
                                ConfirmAction(disconnect,
                                    if(plan)t("Sign out of $account and stop active requests?","退出 $account 并停止正在进行的请求？")
                                    else if(folder)t("Delete $service from the encrypted folder and stop active requests?",
                                        "从加密目录删除“$service”并停止正在进行的模型请求？")
                                    else t("Delete $service from this device and stop active requests?",
                                        "从本机删除“$service”并停止正在进行的模型请求？"),
                                    if(plan)t("Sign out","退出登录") else t("Delete","删除"),t("Cancel","取消"),
                                    {confirming=false}) {
                                    if(page.isShowing && confirming && !switching){
                                        switching=true
                                        confirming = false
                                        scope.launch {
                                            try {
                                                val revoked=commit(stopRequests=true) { host.gateway.disconnect(expected) }
                                                if(plan && !revoked)host.message(t("Signed out locally. Confirm disconnection in ChatGPT settings.",
                                                    "已在本机退出，远端撤销未确认。请在 ChatGPT 设置中断开 Vivy。"))
                                            }
                                            catch (_: Exception) { switching=false; host.message(unavailable); return@launch }
                                            if(!page.isShowing)return@launch
                                            page.dismiss()
                                            show(next)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            HorizontalDivider()
            if(failed)Text(unavailable,color=colors.error)
            Column {
                if(others.isNotEmpty()) Text(t("Switch to","切换到"),fontSize=14.sp,color=colors.onSurfaceVariant,fontWeight=FontWeight.Medium)
                others.forEach { (id,name) ->
                    val label=shortName(name)
                    val matches=others.values.filter { shortName(it)==label }
                    val display=if(matches.size>1 || label==current) label+" "+(matches.indexOf(name)+1) else label
                    Action(display,"connection",
                        hint=if(planLabel.matches(name))t("Subscription","订阅") else t("API key","API 密钥"),enabled=!switching,singleHint=true){
                        update(selecting=true) { ConnectionFolder.store(host.gateway,expected,"",false,id) }
                    }
                }
                val add=t("Add connection","新增连接")
                Action(add,"add",enabled=!switching){edit(add,null,page,next,expected)}
                if(switching)LinearProgressIndicator(Modifier.fillMaxWidth())
            }

            HorizontalDivider()
            Column {
                val services=remember { host.skills.library.installed().mapNotNull { host.skills.module(it.id) as? ConnectionOptions } }
                key(expected) {
                    Routing(expected,!switching,provider=current,alternatives=others.values.map(::shortName),visible=page.active)
                    HorizontalDivider(Modifier.padding(vertical=10.dp))
                    var imageState by remember { mutableStateOf("") }
                    LaunchedEffect(page.active){
                        if(page.active) imageState=try {
                            val routes=withContext(Dispatchers.IO){host.gateway.imageRoutes(expected)}
                            when {
                                services.isEmpty() -> t("No adapter","无适配器")
                                routes.optString("selected").isNotBlank() -> t("Configured","已配置")
                                routes.getJSONArray("choices").length()==0 -> t("No provider","无服务")
                                else -> t("Not set","未设置")
                            }
                        }catch(e:CancellationException){throw e}
                        catch(_:Exception){t("Unavailable","不可用")}
                    }
                    var media by remember { mutableStateOf<MediaPreferences.Selection?>(null) }
                    LaunchedEffect(page.active){
                        if(page.active)media=withContext(Dispatchers.IO){runCatching { MediaPreferences.read(host) }.getOrNull()}
                    }
                    val types=listOf(t("Image","图像") to "photo",t("Video","视频") to "video",
                        t("Audio","音频") to "audio","3D" to "layers")
                    for((name,icon) in types) {
                        val image=icon=="photo"
                        if(!image){
                            val kind=if(icon=="layers") "3d" else icon
                            val label=when {
                                media?.valid?.containsKey(kind)==true -> t("Routine selected","已选 Routine")
                                !media?.pins?.get(kind).isNullOrBlank() -> t("Review","需复核")
                                else -> t("Not set","未设置")
                            }
                            Destination(name,icon,label,!switching){
                                host.pages.open(name,privateInput=true){child -> MediaPicker(child,kind,name)}
                            }
                            continue
                        }
                        if(services.isEmpty()){
                            Destination(name,icon,t("No adapter","无适配器"),false)
                            continue
                        }
                        Destination(name,icon,imageState,!switching){
                            host.pages.open(name,privateInput=true){ child ->
                                var saving by remember { mutableStateOf(false) }
                                services.forEach { option ->
                                    option.Options(zh,!saving,{host.gateway.imageRoutes(expected).put("revision",Gateway.hash(expected.toByteArray()))}) { route,modelName ->
                                        if(!saving && child.isShowing){
                                            saving=true
                                            switching=true
                                            scope.launch {
                                                try{
                                                    // The image binding is part of the sealed connection revision.
                                                    revision=commit {
                                                        synchronized(ConnectionFolder::class.java){
                                                            host.gateway.setImageRoute(expected,route,modelName)
                                                            host.gateway.defaultRevision()
                                                        }
                                                    }
                                                    if(child.isShowing)child.dismiss()
                                                }catch(e:CancellationException){throw e}
                                                catch(_:Exception){host.message(unavailable)}
                                                finally{saving=false;switching=false}
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    HorizontalDivider(Modifier.padding(vertical=10.dp))
                }
                Folder(page,next,!switching)
            }

        }
    }

    @Composable private fun MediaPicker(page:AppPage,kind:String,title:String) {
        val scope=rememberCoroutineScope()
        var state by remember { mutableStateOf<MediaPreferences.Selection?>(null) }
        var options by remember { mutableStateOf(emptyList<MediaPreferences.Choice>()) }
        var refresh by remember { mutableIntStateOf(0) }
        var busy by remember { mutableStateOf(true) }
        var error by remember { mutableStateOf("") }
        LaunchedEffect(refresh){
            busy=true
            error=""
            try {
                val (selection,choices)=withContext(Dispatchers.IO){
                    MediaPreferences.read(host) to MediaPreferences.choices(host,kind)
                }
                state=selection
                options=choices
            }catch(e:CancellationException){ throw e }
            catch(_:Exception){ error=t("Check workspace access.","请检查工作区授权。") }
            finally{busy=false}
        }
        val selection=state
        fun choose(item:MediaPreferences.Choice?){
            if(busy || selection==null)return
            busy=true
            scope.launch {
                try {
                    withContext(Dispatchers.IO){MediaPreferences.save(host,selection,kind,item)}
                    if(page.isShowing)page.dismiss()
                }catch(e:CancellationException){throw e}
                catch(_:Exception){error=t("Could not save. Refresh the list.","未保存，请刷新列表。")}
                finally{busy=false}
            }
        }
        Column(verticalArrangement=Arrangement.spacedBy(12.dp)){
            Text(t("Workspace Routine","工作区 Routine"),style=MaterialTheme.typography.titleMedium)
            if(error.isNotEmpty()){
                Text(error,color=MaterialTheme.colorScheme.error)
                OutlinedButton(onClick={refresh++}){Text(t("Retry","重试"))}
            }else if(busy){
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }else if(selection!=null){
                val selected=selection.valid[kind]
                val pinned=!selection.pins[kind].isNullOrEmpty()
                if(pinned && selected==null)Text(t("The saved Routine changed or is unavailable. Select again before use.","原 Routine 已变更或不可用，请重新选择。"),color=MaterialTheme.colorScheme.error)
                if(options.isEmpty()){
                    Text(t("No $title Routine here yet.","尚无$title Routine。"))
                    Text(t("Use Skill Creator to save a shared Routine with output “$kind”, then refresh.","使用 Skill Creator 保存 output 为 $kind 的共享 Routine 后刷新。"),color=MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedButton(onClick={refresh++}){Text(t("Refresh","刷新"))}
                }else{
                    Text(t("Suggest a Routine to the agent. Selecting one does not run or verify it.","向助手推荐 Routine。选择不会执行或验证它。"),color=MaterialTheme.colorScheme.onSurfaceVariant)
                    Column(Modifier.selectableGroup()){
                        for(item in options)Row(Modifier.fillMaxWidth().selectable(item==selected,role=Role.RadioButton){choose(item)}.padding(vertical=12.dp),
                            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
                            RadioButton(item==selected,onClick=null)
                            Column(Modifier.weight(1f)){
                                Text(item.name,fontWeight=FontWeight.Medium)
                                Text(item.description,color=MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                if(pinned) TextButton(onClick={choose(null)}){Text(t("Clear selection","清除选择"))}
            }
        }
    }

    private fun edit(title: String, cfg: org.json.JSONObject?, parent: AppPage?, next: Runnable?, expected:String) {
        host.pages.open(title, paged=cfg==null, privateInput=true) { page ->
            val add=parent!=null && cfg==null
            var saving by remember { mutableStateOf(false) }
            fun done() {
                if(!page.isShowing)return
                (parent ?: page).dismiss()
                if (next != null) next.run() else { show(null); host.message(
                    t("Connection saved", "已保存连接")) }
            }
            if(cfg!=null) {
                if(cfg.optBoolean("chatgpt")) PlanEditor(page,cfg,expected,false,saving,{saving=it},::done)
                else KeyEditor(page,cfg,expected,false,!cfg.optBoolean("preset"),next,saving,{saving=it},::done)
            } else {
                val focus=LocalFocusManager.current
                var tab by remember { mutableIntStateOf(0) }
                PageTabs(listOf("ChatGPT","DeepSeek",t("Custom","自定义")),enabled=!saving,
                    onChange={tab=it;focus.clearFocus()}) { index ->
                    if(index==0) PlanEditor(page,null,expected,add,saving,{saving=it},::done,tab==0)
                    else KeyEditor(page,null,expected,add,index==2,next,saving,{saving=it},::done)
                    if(parent==null) Folder(page,next,!saving)
                }
            }
        }
    }

    // Each pager child owns its input. Never save secrets through saved instance state.
    @Composable private fun KeyEditor(page:AppPage,cfg:JSONObject?,expected:String,add:Boolean,custom:Boolean,
        next:Runnable?,saving:Boolean,setSaving:(Boolean)->Unit,done:()->Unit) {
            val focus=LocalFocusManager.current
            val canKeepChat=custom && add && next==null && expected.isNotEmpty()
            var switchChat by remember(canKeepChat){mutableStateOf(!canKeepChat)}
            var displayName by remember { mutableStateOf(cfg?.optString("displayName").orEmpty()) }
            val label=remember { FocusRequester() }
            var token by remember(custom) { mutableStateOf("") }
            var url by remember { mutableStateOf(cfg?.optString("url").orEmpty()) }
            var name by remember(custom) { mutableStateOf(if(cfg!=null&&custom!=cfg.optBoolean("preset"))cfg.optString("model") else "") }
            var pin by remember { mutableStateOf("") }
            var advanced by remember { mutableStateOf(false) }
            var options by remember { mutableStateOf(cfg!=null) }
            val address = remember { FocusRequester() }
            val model = remember { FocusRequester() }
            val credential = remember { FocusRequester() }
            val certificate = remember { FocusRequester() }
            var error by remember(custom) { mutableStateOf<String?>(null) }
            var failed by remember(custom) { mutableStateOf<FocusRequester?>(null) }
            fun invalid(field: FocusRequester?, message: String) {
                if(field===label)options=true
                error = message
                failed = field
                if(field==null)focus.clearFocus()
            }
            val scope = rememberCoroutineScope()

            fun save() {
                if (saving) return
                if (!page.isShowing) return
                if (custom && url.isBlank())
                    return invalid(address, t("Enter a full HTTPS URL.", "请填写完整的 HTTPS 地址"))
                if(displayName.trim().length>100)return invalid(label,t("Use up to 100 characters.","连接名称最多 100 个字符。"))
                if (token.isBlank() && cfg==null)
                    return invalid(credential, t("Enter your service credential.", "请填写模型服务密钥"))
                setSaving(true)
                val endpoint = if (custom) url.trim() else ""
                val secret = token.trim()
                val selected = name.trim()
                val fingerprint = if (custom) pin.trim() else ""
                val profileName=displayName.trim()
                scope.launch {
                    try {
                        commit { host.gateway.configure(expected, add, endpoint, secret, selected, fingerprint, profileName,canKeepChat && !switchChat) }
                    } catch (e: Exception) {
                        when {
                            custom && (e is MalformedURLException ||
                                e is IOException && e.message == "Enter a full HTTPS URL without credentials or query") ->
                                invalid(address, t("Use an HTTPS URL without credentials or a query.",
                                    "请填写完整的 HTTPS 地址，不要包含凭据或查询参数"))
                            custom && e is IOException && e.message == "Use a SHA-256 certificate fingerprint" -> {
                                advanced = true
                                failed = certificate
                                error = t("Use 64 hexadecimal characters.", "请填写 64 位十六进制字符")
                            }
                            e.message=="A credential is required" -> invalid(credential,t("Enter a new key for the changed endpoint or certificate.","地址或证书已更改，请重新填写密钥。"))
                            e.message=="Invalid connection label" -> invalid(label,t("Keep credentials out of names.","名称和模型名不能包含密钥。"))
                            e is ModelFailure && host.gateway.folderEnabled() -> invalid(null, unavailable)
                            else -> invalid(null, t("Could not save the connection.", "无法保存连接，请检查配置"))
                        }
                        return@launch
                    } finally { setSaving(false) }
                    token = ""
                    done()
                }
            }

            if(custom){
                Field(t("Connection name (optional)","连接名称（可选）"),displayName,label,KeyboardType.Text,
                    error.takeIf{failed===label},address){displayName=it;error=null}
                Field(t("HTTPS endpoint", "HTTPS 接口地址"), url, address, KeyboardType.Uri,
                    error.takeIf { failed === address }, model) { url = it; error = null }
                Field(t("Model name","模型名称"),name,model,KeyboardType.Ascii,null,credential){name=it;error=null}
            }
            val keyLabel=if(cfg!=null)t("Key (blank to keep)","密钥（留空沿用）")
                else if(custom)t("Provider token","模型服务密钥") else t("DeepSeek API key","DeepSeek API 密钥")
            Field(keyLabel, token, credential, KeyboardType.Password, error.takeIf { failed === credential },
                if (custom && advanced) certificate else null, ::save) { token = it; error = null }
            if(!custom) {
                Row(Modifier.fillMaxWidth().clickable(enabled=!saving,role=Role.Button){
                    focus.clearFocus()
                    options=!options
                }.heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically) {
                    Text(t("Name and model","名称与模型"),Modifier.weight(1f),color=MaterialTheme.colorScheme.onSurfaceVariant)
                    Glyph("arrow",MaterialTheme.colorScheme.onSurfaceVariant,Modifier.size(18.dp).disclosureRotation(options))
                }
                CollapseBody(options){
                    Column {
                        Field(t("Connection name (optional)","连接名称（可选）"),displayName,label,KeyboardType.Text,
                            error.takeIf{failed===label},model){displayName=it;error=null}
                        Field(t("Model (default deepseek-flash)","模型（默认 deepseek-flash）"),
                            name,model,KeyboardType.Ascii,null,null,::save){name=it;error=null}
                    }
                }
            }
            if (custom) {
                val colors = MaterialTheme.colorScheme
                Column {
                    Row(Modifier.fillMaxWidth().clickable(enabled=!saving,role=Role.Button) {
                        focus.clearFocus()
                        advanced = !advanced
                    }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(t("Advanced", "高级设置"), Modifier.weight(1f), color = colors.onSurfaceVariant)
                        Glyph("arrow", colors.onSurfaceVariant, Modifier.size(18.dp).disclosureRotation(advanced))
                    }
                    CollapseBody(advanced) {
                        val caption=if(cfg?.optBoolean("pinned")==true)t("SHA-256 (blank to keep)","SHA-256（留空沿用）")
                            else t("Certificate SHA-256 (optional)", "证书 SHA-256 指纹（可选）")
                        Field(caption,pin,certificate,KeyboardType.Ascii,error.takeIf { failed === certificate },null,::save){
                            pin=it;error=null
                        }
                    }
                }
            }
            error?.takeIf { failed == null }?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            }
            if(canKeepChat) Row(Modifier.fillMaxWidth().toggleable(switchChat,enabled=!saving,role=Role.Checkbox){
                switchChat=it
            }.heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                Checkbox(switchChat,null,enabled=!saving)
                Text(t("Switch chat to this connection","切换聊天到此连接"))
            }
            Button(enabled = !saving, onClick = ::save, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("saveConnection")) {
                Text(if(saving)t("Saving…","保存中…") else if (next == null) t("Save connection", "保存连接") else t("Save and continue", "保存并继续"))
            }
    }

    internal fun manageUsage() {
        try {
            host.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://chatgpt.com/settings/usage")))
        } catch(_:Exception) { host.message(t("Open ChatGPT settings to manage usage.","请到 ChatGPT 设置管理用量。")) }
    }
    @Composable private fun Account(label:String,suffix:String="") {
        val colors=MaterialTheme.colorScheme
        val name=label.removePrefix("ChatGPT · ").takeUnless { it=="ChatGPT" }.orEmpty()
        Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(2.dp)){
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Text(t("ChatGPT plan","ChatGPT 套餐")+suffix,Modifier.weight(1f),fontSize=17.sp,
                    lineHeight=22.sp,fontWeight=FontWeight.SemiBold)
                TextButton(onClick=::manageUsage,contentPadding=PaddingValues(horizontal=6.dp)){
                    Text(t("Manage usage","管理用量"),color=colors.onSurface)
                }
            }
            if(name.isNotEmpty())Text(name.substringBeforeLast(" · ").ifBlank{name},fontSize=14.sp,lineHeight=20.sp,
                color=colors.onSurfaceVariant,maxLines=1,overflow=TextOverflow.MiddleEllipsis)
        }
    }

    private fun catalogMessage(code:String)=when(code){
        "auth"->t("Sign in again to load models.","登录已失效，请重新授权以获取模型。")
        "permission"->t("This account can’t access the model list.","当前账号无权访问模型列表。")
        "plan_unavailable"->t("This account isn’t eligible for plan access.","此账号暂不支持套餐授权。")
        "plan_limit"->t("Plan limit reached. Check usage before retrying.","套餐用量已达上限，请查看用量后再试。")
        "rate_limit"->t("Too many requests. Try again later.","请求过于频繁，请稍后重试。")
        "network"->t("Can’t reach OpenAI. Check your network.","无法连接 OpenAI，请检查网络。")
        "timeout"->t("The model request timed out.","获取模型超时。")
        "tls"->t("Couldn’t verify the connection. Check your network and device clock.","无法验证安全连接，请检查网络和系统时间。")
        "format"->t("The model list couldn’t be read.","无法解析服务返回的模型列表。")
        "too_large"->t("The model list exceeded the size limit.","模型列表超出读取上限。")
        "empty"->t("No models were returned for this account.","服务没有为此账号返回可用模型。")
        "foreground"->t("Keep Vivy open and retry.","请保持 Vivy 在前台并重试。")
        else->t("Model service unavailable. Try again later.","模型服务暂不可用，请稍后重试。")
    }

    @Composable private fun Pending(label:String){
        Row(Modifier.fillMaxWidth().heightIn(min=48.dp).semantics{liveRegion=LiveRegionMode.Polite},
            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
            CircularProgressIndicator(Modifier.size(18.dp),strokeWidth=2.dp,color=MaterialTheme.colorScheme.onSurface)
            Text(label,fontSize=15.sp,lineHeight=21.sp)
        }
    }

    @Composable private fun ModelPicker(choices:List<Pair<String,String>>,model:String,enabled:Boolean,choose:(String)->Unit){
        val colors=MaterialTheme.colorScheme
        var expanded by remember(choices){mutableStateOf(false)}
        val selected=choices.find{it.first==model}
        fun title(item:Pair<String,String>)=if(choices.count{it.second==item.second}>1)
            item.second+" · "+item.first else item.second
        Column {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(enabled=enabled,
                role=Role.Button){expanded=!expanded}.heightIn(min=58.dp).padding(vertical=6.dp),
                verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
                Glyph("layers",colors.onSurface,Modifier.size(20.dp))
                Column(Modifier.weight(1f)){
                    Text(t("Model","模型"),color=colors.onSurfaceVariant,fontSize=14.sp,lineHeight=20.sp)
                    Text(selected?.let(::title)?:t("Choose a model","选择模型"),fontSize=16.sp,
                        lineHeight=22.sp,fontWeight=FontWeight.Medium)
                }
                Glyph("arrow",colors.onSurfaceVariant,Modifier.size(18.dp).disclosureRotation(expanded))
            }
            CollapseBody(expanded){
                Column(Modifier.fillMaxWidth().selectableGroup()){
                    choices.forEach { item->
                        val on=item.first==model
                        Row(Modifier.fillMaxWidth().selectable(on,enabled=enabled,role=Role.RadioButton){
                            choose(item.first);expanded=false
                        }.heightIn(min=48.dp).padding(start=32.dp,end=4.dp,top=8.dp,bottom=8.dp),
                            verticalAlignment=Alignment.CenterVertically){
                            Text(title(item),Modifier.weight(1f),fontSize=15.sp,lineHeight=21.sp,
                                fontWeight=if(on)FontWeight.SemiBold else FontWeight.Normal)
                            if(on)Glyph("check",colors.onSurface,Modifier.size(18.dp))
                        }
                    }
                }
            }
        }
    }

    private fun revoke(record:JSONObject?) {
        if(record==null)return
        CoroutineScope(Dispatchers.IO).launch {
            if(!ChatGptOAuth.revoke(record)) withContext(Dispatchers.Main) {
                if(host.hasWindow())host.message(t("Couldn’t confirm sign-out. Disconnect Vivy in ChatGPT settings.",
                    "未能确认撤销授权，请在 ChatGPT 设置中断开 Vivy。"))
            }
        }
    }

    @Composable private fun PlanEditor(page:AppPage,cfg:JSONObject?,expected:String,add:Boolean,
        saving:Boolean,setSaving:(Boolean)->Unit,done:()->Unit,visible:Boolean=true) {
        val colors=MaterialTheme.colorScheme
        val scope=rememberCoroutineScope()
        var committing by remember { mutableStateOf(false) }
        var login by remember { mutableStateOf<ChatGptOAuth?>(null) }
        var draft by remember { mutableStateOf<JSONObject?>(null) }
        var accounts by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
        var chosen by remember { mutableStateOf<JSONObject?>(null) }
        var consent by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf("") }
        var background by remember { mutableStateOf(cfg?.optBoolean("background")==true) }
        var model by remember { mutableStateOf(cfg?.optString("model").orEmpty()) }
        var choices by remember { mutableStateOf<List<Pair<String,String>>>(emptyList()) }
        var refresh by remember { mutableIntStateOf(0) }
        var loading by remember { mutableStateOf(cfg!=null) }
        var failure by remember { mutableStateOf("") }
        var status by remember { mutableIntStateOf(0) }
        var identifying by remember { mutableStateOf(false) }
        val linked=cfg!=null || draft!=null
        val busy=login!=null || saving || identifying
        DisposableEffect(page) {
            onDispose {
                login?.cancel()
                if(!committing){revoke(draft);draft=null}
            }
        }
        LaunchedEffect(visible,page.active) { if(!visible || !page.active)login?.cancel() }
        LaunchedEffect(page) {
            if(cfg==null)try {
                accounts=withContext(Dispatchers.IO){host.gateway.planAccounts()}
            }catch(_:Exception){error=t("Couldn’t load saved accounts.","未能读取已有账号。")}
        }
        LaunchedEffect(draft,refresh) {
            if(!linked)return@LaunchedEffect
            val current=draft
            loading=true
            failure="";status=0
            choices=emptyList()
            try {
                // The loopback callback can arrive while the browser is still on top.
                val resumeStart=android.os.SystemClock.elapsedRealtime()
                host.lifecycle.currentStateFlow.first { it==androidx.lifecycle.Lifecycle.State.RESUMED }
                ChatGptOAuth.timing("catalog_resume",resumeStart)
                val items=withContext(Dispatchers.IO){
                    val models=host.gateway.planModels(current)
                    List(models.length()){i->
                        val item=models.getJSONObject(i)
                        val slug=item.getString("slug")
                        slug to item.optString("display_name").ifBlank{slug}
                    }.filter{it.first.isNotBlank()}.distinctBy{it.first}
                }
                choices=items
                if(items.isEmpty())failure="empty"
                else if(items.none{it.first==model})model=if(cfg==null)items.first().first else ""
            }catch(cancel:CancellationException){throw cancel}
            catch(e:Exception){failure=PlanCatalog.failure(e);status=PlanCatalog.status(e)}
            finally {loading=false}
        }
        fun signIn() {
            if(busy || !page.isShowing || !visible)return
            val activity=host.baseContext as? android.app.Activity ?: return
            error=""
            try {
                val registration=draft ?: chosen ?: host.gateway.planRegistration(expected,add)
                login=ChatGptOAuth.start(activity,registration,consent || linked){record,reason->
                    val stage=login?.stage().orEmpty()
                    login=null
                    if(!page.isShowing || !visible){revoke(record);return@start}
                    if(record==null){
                        error=when(reason){
                            "cancelled"->""
                            "identity"->t("Use the original account or add another connection.","请使用原账号，或新增一个连接。")
                            "access_denied"->t("Permission declined. No connection was changed.","未获授权，原连接未变更。")
                            "browser"->t("A browser is required to sign in.","请先安装可用的浏览器。")
                            "timeout"->if(stage=="callback") t("No browser response received. Start sign-in again.","未收到浏览器回调，请重新登录。")
                                else t("Sign-in timed out. Try again.","登录超时，请重试。")
                            else->t("Couldn’t sign in. Check your connection and try again.","登录失败，请检查网络后重试。")
                        }
                        if(reason !in setOf("access_denied","identity","browser","timeout") && error.isNotEmpty() && reason.matches(Regex("[a-z_]{1,32}")))
                            error += " · $stage/$reason"
                    } else {
                        identifying=true
                        scope.launch(start=CoroutineStart.UNDISPATCHED) {
                            var retained=false
                            try {
                                withContext(Dispatchers.IO){host.gateway.planIdentity(record)}
                                if(!page.isShowing)return@launch
                                if(ChatGptOAuth.canUsePlan(record)){
                                    loading=true
                                    draft=record
                                    retained=true
                                } else {
                                    chosen=JSONObject(record,arrayOf("client_id","issuer","subject","email","label"))
                                    if(cfg==null)accounts=accounts.filterNot{it.optString("client_id")==record.optString("client_id")}+chosen!!
                                    consent=true
                                    error=t("Signed in without plan access. Authorize plan usage to continue.",
                                        "已登录，但未获套餐使用权限。请重新授权。")
                                }
                            } catch(_:Exception) {
                                error=t("Couldn’t save this account. Sign in again.","账号未保存，请重新登录。")
                            } finally {
                                if(!retained)revoke(record)
                                identifying=false
                            }
                        }
                    }
                }
            }catch(_:Exception){error=t("Reopen Connections and try again.","请重新打开连接后重试。")}
        }
        // A catalogue outage must not prevent withdrawing consent on an existing account.
        // Keep the stored model untouched and never infer a new capability from cached data.
        val validChoice=!loading && choices.any{it.first==model}
        val withdrawing=cfg?.optBoolean("background")==true && !background && draft==null
        fun save() {
            if(busy || !visible || !page.isShowing || (!validChoice && !withdrawing))return
            val record=draft
            val selected=if(validChoice)model else cfg!!.getString("model")
            val allow=background
            committing=true
            setSaving(true)
            scope.launch(start=CoroutineStart.UNDISPATCHED) {
                withContext(NonCancellable) {
                    try {
                        commit {host.gateway.savePlan(expected,add,record,selected,allow)}
                        if(!page.isShowing){draft=null;return@withContext}
                        val welcome=record!=null && withContext(Dispatchers.IO){
                            runCatching {
                                val first=host.versions.get("chatgpt.welcome","").isEmpty()
                                if(first)host.versions.put("chatgpt.welcome","seen")
                                first
                            }.getOrDefault(false)
                        }
                        draft=null
                        if(!page.isShowing)return@withContext
                        done()
                        if(welcome && host.hasWindow()){
                            Modal(host).setTitle(t("You’re using your ChatGPT plan","已启用 ChatGPT 套餐"))
                                .setMessage(t("Eligible requests use your plan or credits. Manage usage in ChatGPT settings.",
                                    "符合条件的请求将消耗套餐额度或点数。可在 ChatGPT 设置中管理用量。"))
                                .setNegativeButton("",null)
                                .setPositiveButton(t("Got it","知道了"),null).show()
                        }
                    } catch(_:Exception) {
                        if(draft==null && record!=null)done()
                        else {
                            error=t("Couldn’t save. Check the current connection.","保存失败，请检查当前连接。")
                            if(!page.isShowing){revoke(record);draft=null}
                        }
                    } finally {committing=false;setSaving(false)}
                }
            }
        }
        val authorizing=login!=null || identifying
        val needsGrant=failure=="auth"
        val restricted=failure=="permission" || failure=="plan_unavailable"
        val reauthorize=t("Reauthorize ChatGPT","重新授权 ChatGPT")
        val ink=colors.onSurface
        val muted=colors.onSurfaceVariant
        val primary=ButtonDefaults.buttonColors(containerColor=ink,contentColor=colors.surface)
        Column(Modifier.fillMaxWidth().animateContentSize(tween(175)),verticalArrangement=Arrangement.spacedBy(14.dp)) {
            if(linked){
                Account(draft?.optString("email").orEmpty().ifBlank{cfg?.optString("displayName").orEmpty()})
                HorizontalDivider()
            } else {
                Column(Modifier.padding(top=6.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
                    Text(t("Use your ChatGPT plan","使用 ChatGPT 套餐"),fontSize=20.sp,
                        lineHeight=26.sp,fontWeight=FontWeight.SemiBold)
                    Text(t("Eligible Plus and Pro accounts can use their plan or credits in Vivy.",
                        "符合条件的 Plus 和 Pro 账号可在 Vivy 中使用套餐额度或点数。"),
                        color=muted,fontSize=15.sp,lineHeight=21.sp)
                }
            }
            if(authorizing){
                if(identifying)Pending(t("Checking account…","正在核对账号…"))
                else {
                    val active=login
                    var phase by remember(active){mutableStateOf(active?.stage())}
                    LaunchedEffect(active){
                        while(active!=null && login===active){
                            phase=active.stage()
                            kotlinx.coroutines.delay(350)
                        }
                    }
                    Pending(when(phase){
                        "token" -> t("Checking authorization…","正在核验授权…")
                        "identity" -> t("Verifying account…","正在验证账号…")
                        else -> t("Waiting for the browser to return…","正在等待浏览器回调…")
                    })
                    OutlinedButton(onClick={login?.cancel()},modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)){
                        Text(t("Cancel sign-in","取消登录"))
                    }
                }
                return@Column
            }
            if(linked){
                when{
                    loading->Pending(t("Loading models…","正在获取模型…"))
                    failure.isNotEmpty()->Column(Modifier.fillMaxWidth().semantics{liveRegion=LiveRegionMode.Polite},
                        verticalArrangement=Arrangement.spacedBy(6.dp)){
                        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)){
                            Glyph("layers",ink,Modifier.size(20.dp))
                            Text(t("Models unavailable","暂时无法获取模型"),Modifier.weight(1f),
                                fontWeight=FontWeight.Medium,fontSize=16.sp,lineHeight=22.sp)
                            if(status>0)Text("HTTP $status",color=muted,fontSize=13.sp)
                        }
                        Text(catalogMessage(failure),Modifier.padding(start=32.dp),color=muted,
                            fontSize=14.sp,lineHeight=20.sp)
                        if(cfg!=null && model.isNotBlank())Text(t("Saved model: $model","已保存的模型：$model"),
                            Modifier.padding(start=32.dp),color=muted,fontSize=14.sp,lineHeight=20.sp)
                        if(needsGrant)Button(onClick=::signIn,enabled=!busy,colors=primary,
                            modifier=Modifier.fillMaxWidth().padding(top=6.dp).heightIn(min=48.dp)){Text(reauthorize)}
                        else if(!restricted)Button(onClick={
                            if(!loading){error="";loading=true;refresh++}
                        },enabled=!busy,colors=primary,modifier=Modifier.fillMaxWidth().padding(top=6.dp)
                            .heightIn(min=48.dp).testTag("retryPlanModels")){
                            Text(t("Retry loading models","重新获取模型"))
                        }
                    }
                    choices.isNotEmpty()->ModelPicker(choices,model,!busy){model=it;error=""}
                }
                if(choices.isNotEmpty() || (cfg?.optBoolean("background")==true && draft==null)){
                    HorizontalDivider()
                    Row(Modifier.fillMaxWidth().toggleable(background,enabled=!busy,role=Role.Switch){background=it}
                        .heightIn(min=56.dp),horizontalArrangement=Arrangement.spacedBy(12.dp),
                        verticalAlignment=Alignment.CenterVertically){
                        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)){
                            Text(t("Background access","后台授权"),fontWeight=FontWeight.Medium,fontSize=16.sp,lineHeight=22.sp)
                            Text(t("Allow background and scheduled tasks to use your plan.",
                                "允许后台和定时任务使用套餐额度。"),color=muted,fontSize=14.sp,lineHeight=20.sp)
                        }
                        Switch(background,null,enabled=!busy,colors=SwitchDefaults.colors(checkedTrackColor=ink,
                            checkedThumbColor=colors.surface,uncheckedTrackColor=colors.surfaceVariant,
                            uncheckedThumbColor=muted,uncheckedBorderColor=colors.outline))
                    }
                }
                if(error.isNotBlank())Text(error,Modifier.semantics{liveRegion=LiveRegionMode.Polite},
                    color=colors.error,fontSize=14.sp,lineHeight=20.sp)
                if(validChoice || withdrawing)Button(onClick=::save,enabled=!busy,
                    colors=if(validChoice)primary else ButtonDefaults.buttonColors(containerColor=colors.surfaceVariant,contentColor=ink),
                    modifier=Modifier.fillMaxWidth().heightIn(min=50.dp).testTag("saveConnection")){
                    Text(if(saving)t("Saving…","保存中…") else if(!validChoice)t("Withdraw background access","撤回后台授权")
                        else t("Save connection","保存连接"))
                }
                if(!needsGrant && !restricted && !loading && cfg!=null && draft==null){
                    TextButton(onClick=::signIn,enabled=!busy,modifier=Modifier.align(Alignment.CenterHorizontally)){
                        Text(reauthorize,color=ink)
                    }
                }
                if(draft!=null)TextButton(onClick={
                    val old=draft
                    draft=null
                    choices=emptyList();failure="";status=0;error=""
                    model=cfg?.optString("model").orEmpty()
                    background=cfg?.optBoolean("background")==true
                    loading=cfg!=null
                    revoke(old)
                },enabled=!busy,modifier=Modifier.align(Alignment.CenterHorizontally)){
                    Text(if(cfg==null)t("Sign out","退出登录") else t("Discard changes","放弃更改"),color=ink)
                }
                return@Column
            }
            if(accounts.isNotEmpty()){
                Column(Modifier.selectableGroup()){
                    Text(t("Sign in again","重新登录"),color=colors.onSurfaceVariant)
                    (accounts+listOf<JSONObject?>(null)).forEach { account->
                        Row(Modifier.fillMaxWidth().selectable(account===chosen,enabled=!busy,role=Role.RadioButton){
                            chosen=account;consent=false;error=""
                        }.heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically){
                            Text(if(account==null)t("Another account","其他账号") else
                                account.optString("email").ifBlank{account.optString("label").ifBlank{"ChatGPT "+(accounts.indexOf(account)+1)}},
                                Modifier.weight(1f),maxLines=1,overflow=TextOverflow.MiddleEllipsis)
                            RadioButton(account===chosen,null,enabled=!busy)
                        }
                    }
                }
            }
            Text(t("OpenAI receives prompts and relevant project content. Sign-in credentials stay on this device.",
                "请求和相关工程内容将发给 OpenAI。登录凭据仅保存在本机。"),
                color=muted,fontSize=14.sp,lineHeight=20.sp)
            if(error.isNotBlank())Text(error,Modifier.semantics{liveRegion=LiveRegionMode.Polite},
                color=colors.error,fontSize=14.sp,lineHeight=20.sp)
            Button(onClick=::signIn,enabled=!busy,modifier=Modifier.fillMaxWidth().heightIn(min=50.dp),colors=primary){
                Text(if(consent)reauthorize else "Continue with ChatGPT")
            }
        }
    }
}

@Composable
private fun Field(
    label: String,
    value: String,
    requester: FocusRequester,
    keyboard: KeyboardType,
    error: String?,
    next: FocusRequester?,
    save: () -> Unit = {},
    onEdit: (String) -> Unit
) {
    val anchor=remember { BringIntoViewRequester() }
    LaunchedEffect(error) {
        if(error!=null) {
            requester.requestFocus()
            withFrameNanos { }
            anchor.bringIntoView()
        }
    }
    OutlinedTextField(
        value, onEdit, Modifier.fillMaxWidth().focusRequester(requester).bringIntoViewRequester(anchor),
        label = { Text(label) },
        singleLine = true,
        shape = RoundedCornerShape(14.dp),
        colors=OutlinedTextFieldDefaults.colors(unfocusedBorderColor=MaterialTheme.colorScheme.outline,
            focusedBorderColor=MaterialTheme.colorScheme.onSurface,focusedLabelColor=MaterialTheme.colorScheme.onSurface),
        isError = error != null,
        supportingText = if (error != null) { { Text(error) } } else null,
        visualTransformation = if (keyboard == KeyboardType.Password) {
            PasswordVisualTransformation()
        } else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(
            keyboardType = keyboard, autoCorrectEnabled = false,
            imeAction = if (next != null) ImeAction.Next else ImeAction.Done
        ),
        keyboardActions = KeyboardActions(onNext = { next?.requestFocus() }, onDone = { save() })
    )
}
