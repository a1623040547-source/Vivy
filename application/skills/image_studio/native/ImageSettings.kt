package app.vivy.android

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

internal class ImageStudio : ImageActions(), ConnectionOptions {
    @Composable override fun Options(host: Main, zh: Boolean) {
        var saved by remember { mutableStateOf(model(host)) }
        var choice by remember(saved) { mutableStateOf(saved) }
        var editing by remember { mutableStateOf(false) }
        if (!editing) {
            TextButton({ editing = true }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(if (zh) "生图模型 · $saved" else "Image model · $saved")
            }
            return
        }
        OutlinedTextField(choice, { choice = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            label = { Text(if (zh) "默认生图模型" else "Default image model") },
            supportingText = { Text(if (zh) "适用于支持图像生成的连接。生成前会提示费用风险。"
                else "For connections that support image generation. You’ll be asked before sending.") })
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton({ choice = saved; editing = false }) { Text(if (zh) "取消" else "Cancel") }
            TextButton({
                saved = choice.trim()
                preferences(host).edit().putString("model", saved).apply()
                editing = false
            }, enabled = modelId.matches(choice.trim())) { Text(if (zh) "保存" else "Save") }
        }
    }
}
