package app.vivy.android

import androidx.compose.ui.draw.rotate
import org.json.JSONObject

import androidx.compose.runtime.*
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.material3.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription

@Composable internal fun DesignExample() {
        val zh=androidx.compose.ui.platform.LocalConfiguration.current.locales[0].language=="zh"
        fun t(en:String,cn:String)=if(zh)cn else en
        val muted=MaterialTheme.colorScheme.onSurfaceVariant
        val field=MaterialTheme.colorScheme.surfaceVariant
        Column(Modifier.fillMaxWidth().background(field,MaterialTheme.shapes.large).padding(16.dp),
                verticalArrangement=Arrangement.spacedBy(12.dp)) {
                Text(androidx.compose.ui.res.stringResource(R.string.design_example),color=muted,style=MaterialTheme.typography.labelLarge)
                Column(Modifier.fillMaxWidth().background(androidx.compose.ui.graphics.Color.White,MaterialTheme.shapes.medium).padding(14.dp)) {
                    Text(t("Build and install","构建与安装"),style=MaterialTheme.typography.titleLarge,modifier=Modifier.padding(bottom=14.dp))
                    HorizontalDivider()
                    Disclosure(zh,t("Before installing","安装前要确认什么？"),t("Export saves the APK. To install it, confirm the system prompt.","导出只保存安装包。安装时，仍需在系统提示中确认。"))
                }
            }
}

    @Composable private fun Disclosure(zh:Boolean,label:String,body:String) {
        var shown by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
        Column(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().semantics { stateDescription=if(shown) (if(zh)"已展开" else "Expanded") else (if(zh)"已收起" else "Collapsed") }.clickable(role=androidx.compose.ui.semantics.Role.Button){shown=!shown}
                .heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically) {
                Text(label,Modifier.weight(1f),fontWeight=FontWeight.Medium)
                Glyph("arrow", MaterialTheme.colorScheme.onSurfaceVariant, Modifier.size(20.dp).rotate(if(shown)180f else 0f))
            }
            AnimatedVisibility(shown) { Text(body,Modifier.padding(bottom=12.dp)) }
        }
    }
