package app.vivy.android

import org.json.JSONObject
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
import androidx.compose.ui.graphics.Color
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
    private val unavailable get() = t("Check folder access and unlock the current connection again.",
        "请检查目录授权并重新解锁当前连接文件。")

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
                                   destructive:Boolean=false, run:()->Unit) {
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
                if(hint.isNotEmpty()) Text(hint,color=colors.onSurfaceVariant,fontSize=14.sp,lineHeight=19.sp)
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
            var exists by remember { mutableStateOf<Boolean?>(null) }
            var busy by remember { mutableStateOf(false) }
            var error by remember { mutableStateOf("") }
            var password by remember { mutableStateOf("") }
            var confirm by remember { mutableStateOf("") }
            val scope = rememberCoroutineScope()
            LaunchedEffect(uri) {
                try { exists = withContext(Dispatchers.IO) { ConnectionFolder.exists(host.gateway, uri) } }
                catch (_: Exception) { error = unavailable }
            }
            val create = exists == false
            if (create && host.gateway.folderEnabled()) {
                Text(t("No connection file here. Select your original folder.", "这里没有连接文件，请选择原目录。"))
            } else if (exists != null) {
                Text(if(create)t("Set a recovery passphrase","设置恢复口令") else t("Unlock connections","解锁已保存的连接"),
                    fontSize=24.sp,fontWeight=FontWeight.SemiBold)
                Text(if (create) t("Save all connections and keys here. Changes and deletions will update this folder. Keep the passphrase for reinstalling. It cannot be reset.",
                    "所有连接和密钥将加密存入此目录，修改和删除也会同步写入。重装后可凭口令恢复，口令无法重置。")
                    else if(!host.gateway.folderEnabled() && host.gateway.defaultRevision().isNotEmpty())
                        t("Unlock and merge local connections and keys into this folder. Its active connection takes priority.",
                          "解锁后，本机连接和密钥将合并到此加密目录，优先使用目录中的当前连接。")
                    else t("Use connections and keys from this folder. Changes and deletions will update it.",
                        "使用此加密目录中的连接和密钥，后续修改和删除将同步写入。"))
                val first = remember { FocusRequester() }
                val second = remember { FocusRequester() }
                Field(t("Passphrase", "恢复口令"), password, first, KeyboardType.Password, null,
                    if (create) second else null) { password = it; error = "" }
                if (create) Field(t("Confirm passphrase", "确认口令"), confirm, second, KeyboardType.Password,
                    null, null) { confirm = it; error = "" }
                Button(enabled = !busy, modifier = Modifier.fillMaxWidth(), onClick = {
                    if (password.isBlank() || (create && (password.length < 12 || password != confirm))) {
                        error = if(!create)t("Enter the passphrase.","请输入恢复口令。") else t("Enter matching passphrases of at least 12 characters.", "请输入两次一致且至少 12 字符的口令。")
                        return@Button
                    }
                    val secret = password.toCharArray()
                    busy = true
                    error = ""
                    scope.launch {
                        try {
                            val ready = commit(stopRequests=true) { ConnectionFolder.bind(host.gateway, uri, secret, create) }
                            if (page.isShowing) {
                                password = ""; confirm = ""
                                origin.dismiss()
                                if (ready && next != null) next.run() else show(next)
                            }
                        } catch (_: Exception) {
                            error = t("Cannot open folder. Check the passphrase, file and write access.",
                                "无法打开，请检查口令、连接文件及目录读写权限。")
                        } finally { secret.fill('\u0000'); busy = false }
                    }
                }) { Text(if (busy) t("Working…","处理中…") else if (create) t("Use folder","使用此目录") else t("Unlock","解锁")) }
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

    fun show(next: Runnable?) {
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
            var confirming by remember { mutableStateOf(false) }
            var switching by remember { mutableStateOf(false) }
            val folder = host.gateway.folderEnabled()
            fun update(work:()->Unit) {
                if(switching || !page.isShowing)return
                switching=true
                confirming=false
                scope.launch {
                    try {
                        commit { work() }
                        if(page.isShowing){
                            page.dismiss()
                            show(next)
                        }
                    }catch(_:Exception){host.message(if(folder)unavailable else t("Could not update. Reopen connections.","未能更新，请重新打开连接设置。"))}
                    finally{switching=false}
                }
            }
            Column(verticalArrangement=Arrangement.spacedBy(6.dp)) {
                Text(t("Current connection","当前连接"),color=colors.onSurfaceVariant,fontSize=14.sp,fontWeight=FontWeight.Medium)
                Text(service,fontSize=24.sp,lineHeight=30.sp,fontWeight=FontWeight.SemiBold)
                if(model.isNotBlank() && model!=service)Text(model,color=colors.onSurfaceVariant,fontSize=16.sp)
                if(host.running)Text(t("Changes apply to new requests.","更改将在新请求中生效。"),color=colors.onSurfaceVariant,fontSize=14.sp)
            }
            val change=t("Edit connection","编辑当前连接")
            Action(change,"connection",enabled=!switching){
                confirming=false
                edit(change,cfg,page,next,expected)
            }
            if(plan) Usage()
            if(!plan && cfg.optBoolean("manualAllowed") && model.isNotBlank()){
                val saved=cfg.getJSONArray("efforts")
                EffortFallback(model,List(saved.length()){saved.getString(it)},!switching){levels->
                    update { host.gateway.saveEfforts(expected,levels) }
                }
            }
            if(!plan) host.skills.library.installed().forEach { item ->
                (host.skills.module(item.id) as? ConnectionOptions)?.Options(host,zh,cfg.optString("imageModel"),!switching){value->
                    update { host.gateway.setImageModel(expected,value) }
                }
            }
            HorizontalDivider()
            if(failed)Text(unavailable,color=colors.error)
            Column {
                if(others.isNotEmpty()) Text(t("Switch to","切换到"),fontSize=14.sp,color=colors.onSurfaceVariant,fontWeight=FontWeight.Medium)
                others.forEach { (id,name) ->
                    Action(name,"connection",enabled=!switching){
                        update { ConnectionFolder.store(host.gateway,expected,"",false,id) }
                    }
                }
                val add=t("Add connection","新增连接")
                Action(add,"add",enabled=!switching){edit(add,null,page,next,expected)}
                if(switching)LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            HorizontalDivider()
            Folder(page,next,!switching)
            HorizontalDivider()
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                val disconnect = t("Delete current connection", "删除当前连接")
                if (!confirming) {
                    Action(disconnect,"delete",destructive=true,enabled=!switching){confirming=true}
                } else {
                    Text(if(plan)t("Sign out of $service and stop active requests? You can disconnect Vivy in ChatGPT settings.",
                            "退出“$service”并停止当前请求？也可在 ChatGPT 设置中断开 Vivy。")
                        else if(folder)t("Delete $service from the encrypted folder and stop active requests?",
                            "从加密目录删除“$service”并停止正在进行的模型请求？")
                        else t("Delete $service from this device and stop active requests?",
                            "从本机删除“$service”并停止正在进行的模型请求？"),
                        color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = { confirming = false }) { Text(t("Cancel", "取消")) }
                        TextButton(onClick = {
                            if (!page.isShowing) return@TextButton
                            if(switching)return@TextButton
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
                        }) { Text(disconnect, color = colors.error) }
                    }
                }
            }
        }
    }

    private fun edit(title: String, cfg: org.json.JSONObject?, parent: AppPage?, next: Runnable?, expected:String) {
        host.pages.open(title, scroll=cfg!=null, privateInput=true) { page ->
            val add=parent!=null && cfg==null
            var saving by remember { mutableStateOf(false) }
            fun done() {
                if(!page.isShowing)return
                (parent ?: page).dismiss()
                if (next != null) next.run() else { show(null); host.message(
                    if (host.running) t("Saved for new requests", "已保存，新任务将使用此连接")
                    else t("Connection saved", "已保存连接")) }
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
            var displayName by remember { mutableStateOf(cfg?.optString("displayName").orEmpty()) }
            val label=remember { FocusRequester() }
            var token by remember(custom) { mutableStateOf("") }
            var url by remember { mutableStateOf(cfg?.optString("url").orEmpty()) }
            var name by remember(custom) { mutableStateOf(if(cfg!=null&&custom!=cfg.optBoolean("preset"))cfg.optString("model") else "") }
            var pin by remember { mutableStateOf("") }
            var advanced by remember { mutableStateOf(false) }
            val address = remember { FocusRequester() }
            val model = remember { FocusRequester() }
            val credential = remember { FocusRequester() }
            val certificate = remember { FocusRequester() }
            var error by remember(custom) { mutableStateOf<String?>(null) }
            var failed by remember(custom) { mutableStateOf<FocusRequester?>(null) }
            fun invalid(field: FocusRequester?, message: String) {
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
                        commit { host.gateway.configure(expected, add, endpoint, secret, selected, fingerprint, profileName) }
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

            Field(t("Connection name (optional)","连接名称（可选）"),displayName,label,KeyboardType.Text,
                error.takeIf{failed===label},if(custom)address else model){displayName=it;error=null}
            if (custom) {
                Field(t("HTTPS endpoint", "HTTPS 接口地址"), url, address, KeyboardType.Uri,
                    error.takeIf { failed === address }, model) { url = it; error = null }
            }
            Field(if(custom)t("Model name","模型名称") else t("Model (default deepseek-flash)","模型（默认 deepseek-flash）"),
                name,model,KeyboardType.Ascii,null,credential){name=it;error=null}
            val keyLabel=if(cfg!=null)t("Key (blank to keep)","密钥（留空沿用）")
                else if(custom)t("Provider token","模型服务密钥") else t("DeepSeek API key","DeepSeek API 密钥")
            Field(keyLabel, token, credential, KeyboardType.Password, error.takeIf { failed === credential },
                if (custom && advanced) certificate else null, ::save) { token = it; error = null }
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
            Button(enabled = !saving, onClick = ::save, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("saveConnection")) {
                Text(if(saving)t("Saving…","保存中…") else if (next == null) t("Save connection", "保存连接") else t("Save and continue", "保存并继续"))
            }
    }

    internal fun manageUsage() {
        try {
            host.startActivity(Intent(Intent.ACTION_VIEW,Uri.parse("https://chatgpt.com/settings/usage")))
        } catch(_:Exception) { host.message(t("Open ChatGPT settings to manage usage.","请到 ChatGPT 设置管理用量。")) }
    }
    @Composable private fun Usage() {
        val colors=MaterialTheme.colorScheme
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
            Text(t("Using ChatGPT plan","使用 ChatGPT 套餐"), Modifier.weight(1f), color=colors.onSurfaceVariant)
            TextButton(onClick=::manageUsage) { Text(t("Manage usage","管理用量")) }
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
        var loading by remember { mutableStateOf(false) }
        var identifying by remember { mutableStateOf(false) }
        val linked=cfg!=null || draft!=null
        val busy=login!=null || saving || identifying
        val unavailableModels=t("No models available. Retry or sign in again.","无法获取可用模型，请重试或重新登录。")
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
            choices=emptyList()
            try {
                // The loopback callback can arrive while the browser is still on top.
                host.lifecycle.currentStateFlow.first { it==androidx.lifecycle.Lifecycle.State.RESUMED }
                val items=withContext(Dispatchers.IO){
                    val models=host.gateway.planModels(current)
                    List(models.length()){i->
                        val item=models.getJSONObject(i)
                        val slug=item.getString("slug")
                        slug to item.optString("display_name").ifBlank{slug}
                    }.filter{it.first.isNotBlank()}.distinctBy{it.first}
                }
                choices=items
                if(items.isEmpty())error=unavailableModels
                else if(items.none{it.first==model})model=if(cfg==null)items.first().first else ""
            }catch(cancel:CancellationException){throw cancel}
            catch(_:Exception){error=unavailableModels}
            finally {loading=false}
        }
        fun signIn() {
            if(busy || !page.isShowing || !visible)return
            val activity=host.baseContext as? android.app.Activity ?: return
            error=""
            try {
                val registration=chosen ?: host.gateway.planRegistration(expected,add)
                login=ChatGptOAuth.start(activity,registration,consent || cfg!=null){record,reason->
                    login=null
                    if(!page.isShowing || !visible){revoke(record);return@start}
                    if(record==null){
                        error=when(reason){
                            "cancelled"->""
                            "identity"->t("Use the original account or add another connection.","请使用原账号，或新增一个连接。")
                            "access_denied"->t("Permission declined. No connection was changed.","未获授权，原连接未变更。")
                            "browser"->t("A browser is required to sign in.","请先安装可用的浏览器。")
                            "timeout"->t("Sign-in timed out. Try again.","登录超时，请重试。")
                            else->t("Couldn’t sign in. Check your connection and try again.","登录失败，请检查网络后重试。")
                        }
                    } else {
                        identifying=true
                        scope.launch(start=CoroutineStart.UNDISPATCHED) {
                            var retained=false
                            try {
                                withContext(Dispatchers.IO){host.gateway.planIdentity(record)}
                                if(!page.isShowing)return@launch
                                if(ChatGptOAuth.canUsePlan(record)){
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
                        draft=null
                        if(!page.isShowing)return@withContext
                        val welcome=withContext(Dispatchers.IO){
                            runCatching {
                                val first=host.versions.get("chatgpt.welcome","").isEmpty()
                                if(first)host.versions.put("chatgpt.welcome","seen")
                                first
                            }.getOrDefault(false)
                        }
                        if(!page.isShowing)return@withContext
                        if(!welcome)done()
                        else {
                            Modal(host).setTitle(t("You’re using your ChatGPT plan","已启用 ChatGPT 套餐"))
                                .setMessage(t("Eligible requests use your plan or credits. Manage usage in ChatGPT settings.",
                                    "符合条件的请求将消耗套餐额度或点数。可在 ChatGPT 设置中管理用量。"))
                                .setPositiveButton(t("Got it","知道了")){_,_->done()}
                                .setOnCancelListener{done()}.show()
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
        Column(verticalArrangement=Arrangement.spacedBy(8.dp)) {
            Text(if(linked)cfg?.optString("displayName").orEmpty().ifBlank{draft?.optString("email").orEmpty().ifBlank{"ChatGPT"}}
                else t("Use your ChatGPT plan","使用 ChatGPT 套餐"),fontSize=23.sp,lineHeight=30.sp,fontWeight=FontWeight.SemiBold)
            if(!linked)Text(t("Eligible Plus and Pro accounts can use plan allowances or credits.",
                "符合条件的 Plus 和 Pro 账号可使用套餐额度或点数。"),color=colors.onSurfaceVariant)
        }
        if(linked) {
            Usage()
            if(loading)Text(t("Loading models…","正在获取模型…"),color=colors.onSurfaceVariant)
            else if(choices.isEmpty())TextButton(onClick={error="";refresh++},enabled=!busy){Text(t("Retry loading models","重新获取模型"))}
            else {
                Column(Modifier.fillMaxWidth().selectableGroup()){
                    Text(t("Model","模型"),color=colors.onSurfaceVariant,fontWeight=FontWeight.Medium)
                    choices.forEach { (id,label)->
                        Row(Modifier.fillMaxWidth().selectable(model==id,enabled=!busy,role=Role.RadioButton){model=id}
                            .heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically){
                            Text(label,Modifier.weight(1f))
                            RadioButton(model==id,null,enabled=!busy)
                        }
                    }
                }
            }
            HorizontalDivider()
            Row(Modifier.fillMaxWidth().toggleable(background,enabled=!busy,role=Role.Switch){background=it}
                .heightIn(min=56.dp),horizontalArrangement=Arrangement.spacedBy(14.dp),verticalAlignment=Alignment.CenterVertically){
                Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)){
                    Text(t("Background and scheduled tasks","后台和定时任务"),fontWeight=FontWeight.Medium)
                    Text(t("Allow Vivy to use your plan while you’re away. Turn off and save to withdraw.",
                        "允许 Vivy 在你离开后使用套餐。关闭并保存即可撤回。"),color=colors.onSurfaceVariant,fontSize=14.sp,lineHeight=20.sp)
                }
                Switch(background,null,enabled=!busy)
            }
            Button(onClick=::save,enabled=!busy && (validChoice || withdrawing),
                modifier=Modifier.fillMaxWidth().heightIn(min=50.dp)){
                Text(if(saving)t("Saving…","保存中…") else t("Save connection","保存连接"))
            }
        }
        if(error.isNotBlank())Text(error,color=colors.error)
        if(draft==null){
            if(cfg==null && accounts.isNotEmpty()){
                Column(Modifier.selectableGroup()){
                    Text(t("Sign in again","重新登录"),color=colors.onSurfaceVariant)
                    (accounts+listOf<JSONObject?>(null)).forEach { account->
                        Row(Modifier.fillMaxWidth().selectable(account===chosen,enabled=!busy,role=Role.RadioButton){
                            chosen=account;consent=false;error=""
                        }.heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically){
                            Text(if(account==null)t("Another account","其他账号") else
                                account.optString("label").ifBlank{account.optString("email").ifBlank{"ChatGPT "+(accounts.indexOf(account)+1)}},
                                Modifier.weight(1f))
                            RadioButton(account===chosen,null,enabled=!busy)
                        }
                    }
                }
            }
            if(login!=null){
                Text(t("Finish in your browser, then return here.","请在浏览器完成登录，然后返回。"),color=colors.onSurfaceVariant)
                OutlinedButton(onClick={login?.cancel()},modifier=Modifier.fillMaxWidth().heightIn(min=50.dp)){
                    Text(t("Cancel sign-in","取消登录"))
                }
            } else {
                if(cfg!=null)HorizontalDivider()
                Text(t("OpenAI receives prompts and relevant project content. Credentials stay on this device. Delete the connection to sign out.",
                    "请求内容和相关工程资料会发给 OpenAI。登录凭据仅存于本机，删除连接即可退出。"),
                    color=colors.onSurfaceVariant,fontSize=14.sp,lineHeight=20.sp)
                Button(onClick=::signIn,enabled=!busy,modifier=Modifier.fillMaxWidth().heightIn(min=50.dp),
                    colors=ButtonDefaults.buttonColors(containerColor=Color.Black,contentColor=Color.White)){
                    Text(if(consent || cfg!=null)t("Reauthorize ChatGPT","重新授权 ChatGPT") else "Continue with ChatGPT")
                }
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
