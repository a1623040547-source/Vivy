package app.vivy.android

import androidx.compose.foundation.background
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
            val service=cfg.optString("displayName").ifBlank {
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
            if(cfg.optBoolean("manualAllowed") && model.isNotBlank()){
                val saved=cfg.getJSONArray("efforts")
                EffortFallback(model,List(saved.length()){saved.getString(it)},!switching){levels->
                    update { host.gateway.saveEfforts(expected,levels) }
                }
            }
            host.skills.library.installed().forEach { item ->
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
                    Text(if(folder)t("Delete $service from the encrypted folder and stop active requests?",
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
                                try { commit(stopRequests=true) { host.gateway.disconnect(expected) } }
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
        host.pages.open(title, privateInput = true) { page ->
            // Only keep input in this composition. Never restore a password via saved state.
            val focus = LocalFocusManager.current
            val add=parent!=null && cfg==null
            var custom by remember { mutableStateOf(cfg!=null&&!cfg.optBoolean("preset")) }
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

            var saving by remember { mutableStateOf(false) }
            fun save() {
                if (saving) return
                if (!page.isShowing) return
                if (custom && url.isBlank())
                    return invalid(address, t("Enter a full HTTPS URL.", "请填写完整的 HTTPS 地址"))
                if(displayName.trim().length>100)return invalid(label,t("Use up to 100 characters.","连接名称最多 100 个字符。"))
                if (token.isBlank() && cfg==null)
                    return invalid(credential, t("Enter your service credential.", "请填写模型服务密钥"))
                saving = true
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
                    } finally { saving = false }
                    token = ""
                    if(!page.isShowing)return@launch
                    (parent ?: page).dismiss()
                    if (next != null) next.run() else { show(null); host.message(
                        if (host.running) t("Saved for new requests", "已保存，新任务将使用此连接")
                        else t("Connection saved", "已保存连接")) }
                }
            }

            Field(t("Connection name (optional)","连接名称（可选）"),displayName,label,KeyboardType.Text,
                error.takeIf{failed===label},if(custom)address else model){displayName=it;error=null}
            ProviderChoice(custom, zh) {
                if (!saving && it != custom) {
                    focus.clearFocus()
                    custom = it
                }
            }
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
            if (parent == null) Folder(page, next,!saving)
        }
    }
}

@Composable
private fun ProviderChoice(custom: Boolean, zh: Boolean, change: (Boolean) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val pill = RoundedCornerShape(28.dp)
    Row(
        Modifier.fillMaxWidth().selectableGroup()
            .background(colors.onSurface.copy(alpha = .06f), pill).padding(4.dp)
    ) {
        listOf("DeepSeek", if (zh) "自定义" else "Custom").forEachIndexed { index, label ->
            val selected = custom == (index == 1)
            Box(
                Modifier.weight(1f).clip(pill)
                    .background(if (selected) colors.surface else Color.Transparent)
                    .selectable(selected, role = Role.RadioButton) { change(index == 1) }
                    .heightIn(min = 44.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    label, style = MaterialTheme.typography.labelLarge,
                    color = if (selected) colors.onSurface else colors.onSurfaceVariant,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                )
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
