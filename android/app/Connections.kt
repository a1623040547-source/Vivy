package app.vivy.android

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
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
import androidx.compose.ui.graphics.Color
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

    fun returned(code: Int, result: Int, intent: Intent?): Boolean {
        if (code != 29471) return false
        val callback = picked
        picked = null
        if (result == android.app.Activity.RESULT_OK) intent?.data?.let { callback?.invoke(it) }
        return true
    }

    @Composable private fun Folder(page: AppPage, next: Runnable?) {
        val enabled = host.gateway.folderEnabled()
        val title = t("Connection folder", "连接文件夹")
        OutlinedButton(onClick = {
            picked = { uri -> if (page.isShowing) unlock(uri, page, next, title) }
            try {
                host.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).addFlags(
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION), 29471)
            } catch (_: Exception) { picked = null; host.message(unavailable) }
        }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(if (enabled) t("Reopen encrypted folder", "重新选择并解锁文件夹") else title)
        }
        Text(if (enabled) t("The selected encrypted folder is the primary store. Changes and deletion affect it.",
            "已使用选定的加密文件夹作为主存储，修改和删除会同步写入。")
            else t("Optional · Save here or restore after reinstall with a passphrase.",
                "可选。选择目录加密保存，重装后用同一目录和口令恢复。"),
            style = MaterialTheme.typography.bodySmall)
    }

    private fun unlock(uri: Uri, origin: AppPage, next: Runnable?, title: String) {
        host.pages.open(title, secure = true) { page ->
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
                Text(if (create) t("Use this folder for the current connection and future changes. Keep the passphrase safe. It cannot be reset.",
                    "此目录将保存当前连接及后续更改。请妥善保管口令，遗忘后无法重置。")
                    else t("Unlock to use the saved connection in place of local settings. An empty record clears the local connection.",
                        "解锁后以文件夹中的连接替换本机配置。空记录将清除本机连接。"))
                val first = remember { FocusRequester() }
                val second = remember { FocusRequester() }
                Field(t("Passphrase", "恢复口令"), password, first, KeyboardType.Password, null,
                    if (create) second else null) { password = it; error = "" }
                if (create) Field(t("Confirm passphrase", "确认口令"), confirm, second, KeyboardType.Password,
                    null, null) { confirm = it; error = "" }
                Button(enabled = !busy, modifier = Modifier.fillMaxWidth(), onClick = {
                    if (password.isBlank() || (create && (password.length < 12 || password != confirm))) {
                        error = t("Enter matching passphrases of at least 12 characters.", "请输入两次一致且至少 12 字符的口令。")
                        return@Button
                    }
                    val secret = password.toCharArray()
                    busy = true
                    error = ""
                    scope.launch {
                        try {
                            val ready = withContext(Dispatchers.IO) { ConnectionFolder.bind(host.gateway, uri, secret, create) }
                            if (page.isShowing) {
                                password = ""; confirm = ""
                                host.requests.disconnect()
                                host.authorized = false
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

    fun show(next: Runnable?) {
        val title = t("Connection", "模型连接")
        if (!host.gateway.ready()) {
            edit(title, false, null, next)
            return
        }

        // The provider exposes display-safe metadata, never the endpoint or credentials.
        val info = runCatching { host.providers.inspect() }.getOrNull()
        val family = info?.optString("family")
        val service = when (family) {
            "deepseek" -> "DeepSeek"
            "gemini" -> "Gemini"
            "openai" -> "OpenAI"
            else -> t("Custom service", "自定义服务")
        }
        val model = info?.takeUnless { it.isNull("model") }?.optString("model")
        host.pages.open(title, secure = true) { page ->
            val colors = MaterialTheme.colorScheme
            Folder(page, next)
            val scope = rememberCoroutineScope()
            val expected = remember { host.gateway.defaultRevision() }
            var confirming by remember { mutableStateOf(false) }
            Text(t("Current service", "当前服务"), fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
            Row(Modifier.fillMaxWidth().background(colors.onSurface.copy(alpha = .045f), RoundedCornerShape(20.dp))
                .padding(18.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Glyph("connection", colors.onSurface)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(service, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    if (!model.isNullOrBlank()) Text(model, color = colors.onSurfaceVariant, fontSize = 14.sp)
                }
                Text(t("Saved", "已保存"), fontSize = 13.sp, color = colors.onSurfaceVariant)
            }
            host.skills.library.installed().forEach { item ->
                (host.skills.module(item.id) as? ConnectionOptions)?.Options(host, zh)
            }
            val folder = host.gateway.folderEnabled()
            val change = if (folder) t("Edit connection", "编辑当前连接") else t("Change connection", "更换连接")
            Button(onClick = {
                confirming = false
                edit(change, family != "deepseek", page, next)
            }, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(change) }
            if (folder) {
                var others by remember { mutableStateOf<Map<String,String>>(emptyMap()) }
                var failed by remember { mutableStateOf(false) }
                LaunchedEffect(expected) {
                    try { others = withContext(Dispatchers.IO) { ConnectionFolder.alternatives(host.gateway) } }
                    catch (_: Exception) { failed = true }
                }
                val add = t("Add connection", "新增连接")
                OutlinedButton(onClick = { edit(add, false, page, next, true) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(add) }
                if (failed) Text(unavailable, color = colors.error)
                if (others.isNotEmpty()) Text(t("Switch to", "切换到"), fontWeight = FontWeight.SemiBold)
                others.forEach { (id, name) ->
                    TextButton(onClick = {
                        scope.launch {
                            try {
                                withContext(Dispatchers.IO) { ConnectionFolder.store(host.gateway, expected, "", false, id) }
                                if (page.isShowing) { page.dismiss(); show(next) }
                            } catch (_: Exception) { host.message(unavailable) }
                        }
                    }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(name) }
                }
            }
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                val disconnect = if (folder) t("Delete current connection", "删除当前连接") else t("Disconnect", "断开连接")
                if (!confirming) {
                    TextButton(onClick = { confirming = true }) {
                        Text(disconnect, color = colors.onSurfaceVariant)
                    }
                } else {
                    Text(t("Remove the saved connection, including in the selected folder, and stop active requests?",
                        "将删除保存的连接（包括已选目录中的连接）并停止正在进行的模型请求。"),
                        color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = { confirming = false }) { Text(t("Cancel", "取消")) }
                        TextButton(onClick = {
                            if (!page.isShowing) return@TextButton
                            confirming = false
                            scope.launch {
                                try { withContext(Dispatchers.IO) { host.gateway.disconnect(expected) } }
                                catch (_: Exception) { host.message(unavailable); return@launch }
                                host.requests.disconnect()
                                host.authorized = false
                                page.dismiss()
                                if (folder) show(next) else host.message(t("Disconnected", "已断开连接"))
                            }
                        }) { Text(disconnect, color = colors.error) }
                    }
                }
            }
        }
    }

    private fun edit(title: String, initiallyCustom: Boolean, parent: AppPage?, next: Runnable?, add: Boolean = false) {
        host.pages.open(title, secure = true) { page ->
            // Only keep input in this composition. Never restore a password via saved state.
            val focus = LocalFocusManager.current
            var custom by remember { mutableStateOf(initiallyCustom) }
            var token by remember(custom) { mutableStateOf("") }
            var url by remember { mutableStateOf("") }
            var name by remember { mutableStateOf("") }
            var pin by remember { mutableStateOf("") }
            var advanced by remember { mutableStateOf(false) }
            val address = remember { FocusRequester() }
            val model = remember { FocusRequester() }
            val credential = remember { FocusRequester() }
            val certificate = remember { FocusRequester() }
            var error by remember(custom) { mutableStateOf<String?>(null) }
            var failed by remember(custom) { mutableStateOf<FocusRequester?>(null) }
            // An invalid fingerprint can reopen a collapsed field. Wait for
            // that field to attach before asking Compose to scroll to it.
            LaunchedEffect(failed, error, advanced) {
                if (failed === certificate && custom && advanced && error != null)
                    certificate.requestFocus()
            }

            fun invalid(field: FocusRequester?, message: String) {
                error = message
                failed = field
                field?.requestFocus()
            }
            val scope = rememberCoroutineScope()
            val expected = remember { host.gateway.defaultRevision() }
            var saving by remember { mutableStateOf(false) }
            fun save() {
                if (saving) return
                if (!page.isShowing) return
                if (custom && url.isBlank())
                    return invalid(address, t("Enter a full HTTPS URL.", "请填写完整的 HTTPS 地址"))
                if (token.isBlank())
                    return invalid(credential, t("Enter your service credential.", "请填写模型服务密钥"))
                saving = true
                val endpoint = if (custom) url.trim() else ""
                val secret = token.trim()
                val selected = if (custom) name.trim() else ""
                val fingerprint = if (custom) pin.trim() else ""
                scope.launch {
                    try {
                        withContext(Dispatchers.IO) { host.gateway.configure(expected, add, endpoint, secret, selected, fingerprint) }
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
                            e is ModelFailure -> invalid(null, unavailable)
                            else -> invalid(null, t("Could not save the connection.", "无法保存连接，请检查配置"))
                        }
                        return@launch
                    } finally { saving = false }
                    token = ""
                    if (!host.running) host.authorized = false
                    (parent ?: page).dismiss()
                    if (next != null) next.run() else host.message(
                        if (host.running) t("Saved for new requests", "已保存，新任务将使用此连接")
                        else t("Connection saved", "已保存连接"))
                }
            }

            Text(t("Choose a service", "选择服务"), fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
            ProviderChoice(custom, zh) {
                if (it != custom) {
                    focus.clearFocus()
                    custom = it
                }
            }
            if (custom) {
                Field(t("HTTPS endpoint", "HTTPS 接口地址"), url, address, KeyboardType.Uri,
                    error.takeIf { failed === address }, model) { url = it; error = null }
                Field(t("Model name", "模型名称"), name, model, KeyboardType.Ascii,
                    null, credential) { name = it; error = null }
            }
            val keyLabel = if (custom) t("Provider token", "模型服务密钥") else t("DeepSeek API key", "DeepSeek API 密钥")
            Field(keyLabel, token, credential, KeyboardType.Password, error.takeIf { failed === credential },
                if (custom && advanced) certificate else null, ::save) { token = it; error = null }
            if (custom) {
                val colors = MaterialTheme.colorScheme
                Row(Modifier.fillMaxWidth().clickable(role = Role.Button) {
                    focus.clearFocus()
                    advanced = !advanced
                }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(t("Advanced", "高级设置"), Modifier.weight(1f), color = colors.onSurfaceVariant)
                    Glyph("arrow", colors.onSurfaceVariant, Modifier.size(18.dp).rotate(if (advanced) 180f else 0f))
                }
                if (advanced) Field(t("Certificate SHA-256 (optional)", "证书 SHA-256 指纹（可选）"), pin,
                    certificate, KeyboardType.Ascii, error.takeIf { failed === certificate }, null, ::save) { pin = it; error = null }
            }
            error?.takeIf { failed == null }?.let {
                Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            }
            Button(enabled = !saving, onClick = ::save, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp).testTag("saveConnection")) {
                Text(if (next == null) t("Save connection", "保存连接") else t("Save and continue", "保存并继续"))
            }
            if (parent == null) Folder(page, next)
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
    OutlinedTextField(
        value, onEdit, Modifier.fillMaxWidth().focusRequester(requester),
        label = { Text(label) },
        singleLine = true,
        shape = RoundedCornerShape(16.dp),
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
