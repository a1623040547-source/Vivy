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
        Action(title,"file",if(enabled)t("Encrypted folder · primary storage","加密文件夹 · 优先读写")
            else t("Device only · Choose a folder to save or restore","仅本机 · 可选文件夹加密保存或恢复"),enabled=available) {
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

    @Composable private fun LocalCheck(label:String,enabled:Boolean,read:()->String) {
        val scope=rememberCoroutineScope()
        var pending by remember { mutableStateOf(false) }
        var report by remember { mutableStateOf("") }
        TextButton(enabled=enabled && !pending, onClick={
            pending=true
            scope.launch {
                report=try { withContext(Dispatchers.IO) { read() } }
                catch(cancel:CancellationException){ throw cancel }
                catch(_:Exception){ t("Couldn’t read local settings. Check access and retry.","无法读取本地配置，请检查访问权限后重试。") }
                finally { pending=false }
            }
        }) { Text(if(pending)t("Checking…","检查中…") else label) }
        if(report.isNotEmpty())Text(report,Modifier.semantics { liveRegion=LiveRegionMode.Polite },
            fontSize=14.sp,lineHeight=21.sp)
    }

    @Composable private fun ResearchModels(expected:String,enabled:Boolean,running:Boolean,
        setRunning:(Boolean)->Unit,finished:(ResearchRoute.Evidence?)->Unit) {
        val scope=rememberCoroutineScope()
        var catalog by remember { mutableStateOf<ResearchRoute.Catalog?>(null) }
        var selected by remember { mutableStateOf("") }
        var active by remember { mutableStateOf<Gateway?>(null) }
        var status by remember { mutableStateOf("") }
        var progress by remember { mutableIntStateOf(0) }
        fun stop(){
            active?.let { connection ->
                connection.cancelled=true
                connection.connection?.let { socket -> host.io.execute { socket.disconnect() } }
            }
        }
        DisposableEffect(enabled){ onDispose { stop() } }
        fun run(candidate:String){
            if(active!=null || running || !enabled)return
            val transport=Gateway(host)
            val epoch=host.foregroundEpoch
            val models=catalog
            active=transport
            selected=""
            finished(null)
            setRunning(true)
            status=""
            progress=0
            scope.launch {
                try{
                    val result=withContext(Dispatchers.IO){
                        transport.beginTurn()
                        fun present()=isActive && host.visible() && epoch==host.foregroundEpoch && !transport.cancelled &&
                            expected==transport.defaultRevision() && expected==transport.modelRevision()
                        try {
                            check(present())
                            if(candidate.isEmpty())transport.researchModels(expected)
                            else transport.compareResearch(expected,checkNotNull(models),candidate,::present){ count ->
                                host.runOnUiThread { if(active===transport)progress=count }
                            }
                        } finally { transport.endTurn() }
                    }
                    check(!transport.cancelled && epoch==host.foregroundEpoch && expected==host.gateway.defaultRevision())
                    if(result is ResearchRoute.Catalog){
                        catalog=result
                        if(result.candidates().isEmpty())status=t("No pair with text support and verified zero list prices for input, output and requests.",
                            "未找到两个均支持文本且目录明确列出输入、输出和请求均为零价的模型。")
                    }else{
                        val evidence=result as ResearchRoute.Evidence
                        val pair=evidence.pair()
                        fun row(id:String,score:ResearchTrial.Score)="$id · "+score.correct()+"/"+ResearchTrial.TASKS+" · "+score.millis()+" ms"
                        status=row(pair.current(),pair.baseline())+"\n"+row(pair.candidate(),pair.alternative())+"\n"+
                            if(pair.qualified())t("Both rounds passed. Review the routing switch above.","两轮均通过，可在上方选择是否开启路由。")
                            else t("No verified improvement across both rounds. Routing stays off.","两轮未同时满足切换条件，路由保持关闭。")
                        finished(evidence)
                    }
                }catch(cancel:CancellationException){throw cancel}
                catch(_:Exception){
                    catalog=null
                    status=if(transport.cancelled)t("Comparison stopped.","对照已停止。")
                        else t("Couldn’t verify this pair. Check the provider’s model list and try again.","无法验证模型组合，请检查服务商模型目录后重试。")
                }finally{active=null;setRunning(false)}
            }
        }
        Text(t("Read-only project research","只读工程调研"),fontSize=15.sp,fontWeight=FontWeight.Medium)
        Text(t("Check this provider’s model list and prices. No inference during discovery.",
            "向当前服务商查询模型目录和价格，查询本身不发起推理。"),fontSize=14.sp)
        TextButton(enabled=enabled && !running,onClick={run("")}){ Text(t("Check available pairs","查询可对照模型")) }
        if(active==null)catalog?.let { list ->
            list.candidates().forEach { id ->
                TextButton(enabled=enabled && !running,onClick={selected=id}){
                    Text(t("Compare with ","对照模型 ")+id)
                }
            }
        }
        if(active!=null){
            Text(if(progress==0)t("Checking prices…","正在核价…") else t("Model request ","模型请求 ")+progress+"/24")
            TextButton(onClick={stop()}){Text(t("Stop","停止"))}
        }
        if(status.isNotEmpty())Text(status,Modifier.semantics { liveRegion=LiveRegionMode.Polite },fontSize=14.sp)
        if(selected.isNotEmpty())AlertDialog(onDismissRequest={selected=""},
            title={Text(t("Compare models?","对照测试模型？"))},
            text={Text(catalog?.current()+" ↔ "+selected+"\n\n"+t(
                "Two sample projects test listing, reading and search. Up to 24 model requests, 12 per model. Listed prices are zero, but quota or fees may apply even if stopped. No personal files or chat history. Routing stays off.",
                "用两个示例工程测试列举、读取和搜索。每个模型最多 12 次推理，共最多 24 次。目录标价为零，仍可能消耗额度或计费，停止无法撤回已发请求。不使用个人文件或会话。测试不会开启路由。"))},
            dismissButton={TextButton(onClick={selected=""}){Text(t("Cancel","取消"))}},
            confirmButton={TextButton(enabled=enabled && !running,onClick={if(selected.isNotEmpty())run(selected)}){Text(t("Start comparison","开始对照"))}})
    }

    @Composable private fun Routing(expected:String,enabled:Boolean) {
        val scope=rememberCoroutineScope()
        var testing by remember { mutableStateOf(false) }
        var pending by remember { mutableStateOf(false) }
        var review by remember { mutableStateOf<RoutingReview?>(null) }
        var failed by remember { mutableStateOf(false) }
        val muted=MaterialTheme.colorScheme.onSurfaceVariant
        val profile=remember(expected){ Gateway.profileKey(expected) }
        fun now()=android.os.SystemClock.elapsedRealtime()
        var active by remember { mutableStateOf(ResearchRoute.enabled(profile,now())) }
        var proof by remember { mutableStateOf(active) }
        var confirm by remember { mutableStateOf(false) }
        LaunchedEffect(proof,active){
            while(proof!=null){
                delay(1000)
                if(active!=null && active!==ResearchRoute.enabled(profile,now()) || proof?.ready(profile,now())!=true){
                    active=null
                    proof=null
                    confirm=false
                }
            }
        }
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){
            Text(t("Smart routing","智能路由"),Modifier.weight(1f),fontSize=16.sp,fontWeight=FontWeight.Medium)
            Switch(checked=active!=null,onCheckedChange={ on ->
                if(on)confirm=true
                else {ResearchRoute.disable(active);active=null;proof=null}
            },enabled=active!=null || enabled && !testing && proof?.ready(profile,now())==true,
                modifier=Modifier.semantics { contentDescription=if(active==null)t("Smart routing off","智能路由已关闭")
                    else t("Smart routing on","智能路由已开启") })
        }
        if(confirm)AlertDialog(onDismissRequest={confirm=false},title={Text(t("Route research?","启用调研路由？"))},
            text={Text(proof?.pair()?.candidate()+"\n\n"+t(
                "Allow this model on the same provider to receive new delegated read-only project tasks and file excerpts for up to 10 minutes from the price check. May use quota. Chats and edits keep your default. Turning off stops future routed requests.",
                "允许同一服务商的此模型接收新委派的只读工程调研任务和文件摘录。有效期自核价起最多十分钟，可能消耗额度。对话和修改仍用默认模型。关闭后停止后续路由请求。"))},
            dismissButton={TextButton(onClick={confirm=false}){Text(t("Cancel","取消"))}},
            confirmButton={TextButton(onClick={
                if(confirm && expected==host.gateway.defaultRevision() && ResearchRoute.enable(proof,profile,now()))active=proof
                confirm=false
            }){Text(t("Enable","开启"))}})
        if(active!=null){
            Text(t("Delegated read-only research only · ","仅委派的只读调研 · ")+active?.pair()?.candidate(),fontSize=14.sp)
            return
        }
        Text(t("Manual selection takes priority. Local initialization checks saved models and cached capabilities offline.",
            "手动选择优先。本地初始化仅离线检查已保存的模型和能力记录。"),color=muted,fontSize=14.sp)
        TextButton(enabled=enabled && !pending && !testing,onClick={
            failed=false
            pending=true
            review=null
            proof=null
            scope.launch {
                try {
                    val report=withContext(Dispatchers.IO) {
                        val models=ConnectionFolder.routingDefaults(host.gateway,expected)
                        RoutingReview(models,host.providers.routingCatalog(expected))
                    }
                    check(host.gateway.defaultRevision()==expected)
                    review=report
                } catch(cancel:CancellationException){ throw cancel }
                catch(_:Exception){ failed=true }
                finally { pending=false }
            }
        }) { Text(when {
            pending -> t("Checking…","检查中…")
            review!=null -> t("Recheck models","重新检查模型")
            else -> t("Initialize locally","本地初始化")
        }) }
        if(failed) Text(t("Couldn’t check connections. Reopen settings and try again.","无法检查连接，请重新打开设置后再试。"),
            color=MaterialTheme.colorScheme.error)
        review?.let { report ->
            val gap=when(report.gap){
                RoutingReview.Gap.CURRENT_DEFAULT -> t("Choose a default model for the current connection first.","请先为当前连接选择默认模型。")
                RoutingReview.Gap.ALTERNATIVE -> t("No second model found for comparison.","本地未找到可供比较的第二个模型。")
                RoutingReview.Gap.TEXT_INPUT -> t("Text support is unconfirmed for a model pair.","本地尚未确认两个模型均支持文本输入。")
                else -> t("No paired results for the same tasks.","缺少同一任务的成对实测结果。")
            }
            if(proof?.ready(profile,now())!=true) Text(t("Routing stays off. ","路由保持关闭。")+gap,Modifier.semantics { liveRegion=LiveRegionMode.Polite },
                fontSize=15.sp,fontWeight=FontWeight.Medium)
            if(proof?.ready(profile,now())!=true)Text(t("Switching requires verified task outcomes, latency and cost.","开启前还需核对任务结果、耗时与费用。"),
                color=muted,fontSize=14.sp)
            report.rows.forEach { row ->
                Text(row.label().ifBlank { t("Unnamed connection","未命名连接") },
                    Modifier.padding(top=10.dp),fontSize=15.sp,fontWeight=FontWeight.Medium)
                val input=when(row.input()){
                    RoutingReview.Input.TEXT -> t("Text input declared","已声明支持文本")
                    RoutingReview.Input.NON_TEXT -> t("Text input not listed","未列出文本输入")
                    RoutingReview.Input.NO_DEFAULT -> t("No usable default","无可用默认模型")
                    else -> t("Input support unknown","输入能力待确认")
                }
                Text((if(row.current())t("Current · ","当前 · ") else "")+input,color=muted,fontSize=14.sp)
            }
            if(report.additional.isNotEmpty()){
                Text(t("Other text models on this connection","此连接的其他文本模型"),Modifier.padding(top=10.dp),fontSize=14.sp)
                Text(report.additional.take(4).joinToString(" · ")+
                    (if(report.additional.size>4)" +${report.additional.size-4}" else ""),color=muted,fontSize=14.sp)
            }
            report.rows.firstOrNull { it.current() && it.input()!=RoutingReview.Input.NO_DEFAULT &&
                it.input()!=RoutingReview.Input.NON_TEXT }?.let { row ->
                Trial(expected,row.label(),enabled,testing){ testing=it }
                ResearchModels(expected,enabled,testing,{testing=it}){proof=it}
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

    private fun projectRoutines():String {
        val target=host.space.target()
        check(!target.optBoolean("unavailable"))
        val path=WorkspacePath.resolve(target.getString("path"))
        if(path.host() && host.space.sharedScope().isEmpty())
            return t("Choose a shared workspace in Workspace first.","请先在工作空间中选择共享目录。")
        val page=host.space.routines(if(path.host()) "root" else path.mount).inspect(JSONObject())
        val rows=page.getJSONArray("routines")
        val project=target.getString("projectName")
        if(rows.length()==0)return t("No saved routines in $project.","$project 中没有已保存的流程。")
        return buildString {
            append(project)
            for(i in 0 until rows.length()){
                val row=rows.getJSONObject(i)
                append("\n").append(row.getString("name")).append(" · ")
                append(if(row.optBoolean("invalid"))t("Invalid file","文件无效") else row.getString("description"))
            }
            if(page.has("next"))append(t("\nShowing the first 12.","\n仅显示前 12 项。"))
        }
    }

    fun show(next: Runnable?) = show(next,false)
    private fun show(next: Runnable?, openModels:Boolean) {
        val title = t("Connection", "模型连接")
        val expected=host.gateway.defaultRevision()
        if(expected.isEmpty()) {
            edit(title,null,null,next,expected)
            return
        }
        host.pages.open(title, privateInput = true) { page ->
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
            fun update(selecting:Boolean=false,showModels:Boolean=false,work:()->Unit) {
                if(switching || !page.isShowing)return
                switching=true
                confirming=false
                scope.launch {
                    try {
                        commit { work() }
                        if(page.isShowing){
                            page.dismiss()
                            if(selecting && next!=null && host.gateway.ready())next.run() else show(next,showModels)
                        }
                    }catch(_:Exception){host.message(if(folder)unavailable else t("Could not update. Reopen connections.","未能更新，请重新打开连接设置。"))}
                    finally{switching=false}
                }
            }
            var details by remember { mutableStateOf(false) }
            var checking by remember { mutableStateOf(false) }
            var checkResult by remember { mutableStateOf("") }
            val muted=colors.onSurfaceVariant
            Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                Text(t("Agent","助手"),Modifier.weight(1f),fontWeight=FontWeight.Medium,color=muted,fontSize=14.sp)
                Text(if(folder)t("Encrypted folder","加密文件夹") else t("Device only","仅本机"),color=muted,fontSize=13.sp)
            }
            Column {
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    .clickable(enabled=!switching,role=Role.Button){details=!details;confirming=false}
                    .heightIn(min=60.dp).padding(vertical=8.dp),
                    verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                    Glyph("check",colors.onSurface,Modifier.size(20.dp))
                    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(3.dp)) {
                        Text(if(plan)"ChatGPT"+suffix(service) else service,fontWeight=FontWeight.SemiBold,fontSize=18.sp,lineHeight=23.sp)
                        if(model.isNotBlank() && model!=service)Text(model,color=muted,fontSize=14.sp,lineHeight=19.sp)
                        if(checkResult.isNotEmpty())Text(checkResult,color=muted,fontSize=14.sp,lineHeight=19.sp)
                    }
                    Glyph("arrow",muted,Modifier.size(16.dp).disclosureRotation(details))
                }
                if(host.running)Text(t("Changes apply to new requests.","更改将在新请求中生效。"),color=muted,fontSize=14.sp)
                CollapseBody(details){
                    Column {
                        if(plan) Account(service,suffix(service))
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
                    val identity=planLabel.matchEntire(name)?.groupValues
                    Action(if(identity==null)name else "ChatGPT"+suffix(name),"connection",
                        hint=identity?.get(1).orEmpty(),enabled=!switching,singleHint=true){
                        update(selecting=true) { ConnectionFolder.store(host.gateway,expected,"",false,id) }
                    }
                }
                val add=t("Add connection","新增连接")
                Action(add,"add",enabled=!switching){edit(add,null,page,next,expected)}
                if(switching)LinearProgressIndicator(Modifier.fillMaxWidth())
            }

            HorizontalDivider()
            Column {
                Text(t("Settings","设置"),fontSize=14.sp,color=muted,fontWeight=FontWeight.Medium)
                val services=remember { host.skills.library.installed().mapNotNull { host.skills.module(it.id) as? ConnectionOptions } }
                key(expected) {
                    var models by remember { mutableStateOf(openModels) }
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                        .clickable(enabled=!switching,role=Role.Button){models=!models}
                        .heightIn(min=52.dp),verticalAlignment=Alignment.CenterVertically,
                        horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                        Glyph("adjust",colors.onSurface,Modifier.size(20.dp))
                        Column(Modifier.weight(1f).padding(vertical=10.dp)) {
                            Text(t("Models and routing","模型与路由"),fontSize=16.sp,fontWeight=FontWeight.Medium)
                            Text(t("Smart routing · Image, video, audio, 3D","智能路由 · 图像、视频、音频、3D"),
                                fontSize=13.sp,color=muted)
                        }
                        Glyph("arrow",muted,Modifier.size(16.dp).disclosureRotation(models))
                    }
                    CollapseBody(models) {
                        Column(Modifier.fillMaxWidth().padding(start=32.dp)) {
                            services.forEach { option ->
                                option.Options(zh,!switching,{host.gateway.imageRoutes(expected).put("revision",Gateway.hash(expected.toByteArray()))}) { route,name ->
                                    update(showModels=true) { host.gateway.setImageRoute(expected,route,name) }
                                }
                            }
                            if(services.isNotEmpty()) HorizontalDivider(Modifier.padding(vertical=14.dp))
                            Routing(expected,!switching)
                            HorizontalDivider(Modifier.padding(vertical=14.dp))
                            Text(if (services.isEmpty()) t("Image, video, audio and 3D","图像、视频、音频和 3D")
                                else t("Video, audio and 3D","视频、音频和 3D"),fontSize=15.sp,fontWeight=FontWeight.Medium)
                            Text(t("No generator connected. Review saved routines without running them. A listing doesn’t confirm generation support.",
                                "尚未接入生成服务。可查看工程已保存的流程，不会运行或验证生成能力。"),fontSize=14.sp,color=muted)
                            key(host.thread,host.space.observe()) {
                                LocalCheck(t("Check project routines","查看工程流程"),!switching,::projectRoutines)
                            }
                        }
                    }
                }
                Folder(page,next,!switching)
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
