package app.vivy.android

import androidx.compose.foundation.background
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import java.io.IOException
import java.net.MalformedURLException

internal class Connections(private val host: Main) {
    fun show(next: Runnable?) {
        val zh = host.resources.configuration.locales[0].language == "zh"
        fun label(en: String, cn: String) = if (zh) cn else en
        val connected = host.gateway.ready()
        val modal = DialogStyle.builder(host).setTitle(label("Connect to Vivy", "连接模型"))
        modal.present(secure = true) { dialog ->
            var custom by remember { mutableStateOf(false) }
            var token by remember(custom) { mutableStateOf("") }
            var url by remember { mutableStateOf("") }
            var name by remember { mutableStateOf("") }
            var pin by remember { mutableStateOf("") }
            var error by remember(custom) { mutableStateOf<String?>(null) }

            fun connect() {
                if (!dialog.isShowing) return
                if (custom && url.isBlank()) {
                    error = label("Enter the service URL", "请填写服务地址")
                    return
                }
                try {
                    host.gateway.configure(
                        if (custom) url.trim() else "",
                        token.trim(),
                        if (custom) name.trim() else "",
                        if (custom) pin.trim() else ""
                    )
                } catch (e: Exception) {
                    error = when (e) {
                        is MalformedURLException -> label("Enter a full HTTPS URL", "请填写完整的 HTTPS 地址")
                        is IOException -> if (!zh) e.message ?: "Check your connection details" else when (e.message) {
                            "Use a SHA-256 certificate fingerprint" -> "请填写 64 位十六进制的证书指纹"
                            "A credential is required" -> "请填写密钥或令牌"
                            "Enter a full HTTPS URL without credentials or query" -> "请填写完整的 HTTPS 地址，不要包含凭据或查询参数"
                            else -> "无法保存连接，请检查配置"
                        }
                        else -> label("Could not save connection", "无法保存连接")
                    }
                    return
                }
                token = ""
                if (!host.running) host.authorized = false
                if (next != null) next.run() else host.message(
                    if (host.running) label("Saved for new requests", "已保存，新任务将使用此连接")
                    else label("Connection saved", "已保存连接"))
                dialog.dismiss()
            }

            ProviderChoice(custom, zh) { custom = it }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val credentialLabel = if (custom) label("Provider token", "模型服务密钥")
                    else label("DeepSeek API key", "DeepSeek API 密钥")
                Field(credentialLabel, token, KeyboardType.Password, if (custom) null else ::connect) {
                    token = it
                    error = null
                }
                if (custom) {
                    Field(label("HTTPS endpoint", "HTTPS 接口地址"), url, KeyboardType.Uri) {
                        url = it
                        error = null
                    }
                    Field(label("Model name", "模型名称"), name) {
                        name = it
                        error = null
                    }
                    Field(label("Certificate SHA-256 (optional)", "证书 SHA-256 指纹（可选）"), pin, onDone = ::connect) {
                        pin = it
                        error = null
                    }
                }
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                }
            }
            Column {
                modal.Actions(label("Cancel", "取消"), label("Connect", "连接"), dialog::cancel, ::connect)
                if (connected) {
                    TextButton(
                        onClick = {
                            token = ""
                            host.gateway.disconnect()
                            host.requests.disconnect()
                            host.authorized = false
                            host.message(label("Disconnected", "已断开连接"))
                            dialog.dismiss()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(label("Disconnect", "断开连接"), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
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
    keyboard: KeyboardType = KeyboardType.Ascii,
    onDone: (() -> Unit)? = null,
    onEdit: (String) -> Unit
) {
    OutlinedTextField(
        value, onEdit, Modifier.fillMaxWidth(),
        label = { Text(label) },
        singleLine = true,
        shape = RoundedCornerShape(16.dp),
        visualTransformation = if (keyboard == KeyboardType.Password) {
            PasswordVisualTransformation()
        } else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(
            keyboardType = keyboard, autoCorrectEnabled = false,
            imeAction = if (onDone == null) ImeAction.Next else ImeAction.Done
        ),
        keyboardActions = KeyboardActions(onDone = { onDone?.invoke() })
    )
}
