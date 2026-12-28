package app.vivy.android

import androidx.compose.runtime.*
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.material3.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.json.JSONObject
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
/** Only compiled modules supply pages. Route IDs are local to their installed binding. */
internal interface SkillPages {
    val routes:Set<String>
    val drawsSurface:Boolean get() = false
    fun ownsScroll(route:String) = false
    fun launchActivity(host: Main, route: String): Boolean = false
    @Composable fun Home(host:Main,item:InstalledSkill, zh:Boolean, open:(String)->Unit) {}
    @Composable fun Page(host:Main, route:String, zh:Boolean,open:(String)->Unit) {}
}

// Native skill screens can supply their own dark labels and graphics.
@Composable internal fun SkillPaper(content: @Composable () -> Unit) {
    val scheme = lightColorScheme(
        surfaceVariant=Color(0xffdfedf7), surface = Color(0xfff3f9ff), onSurface = Color(0xff112238),
        onSurfaceVariant = Color(0xff405974), primary = Color(0xff006580),
        secondary = Color(0xff295778), primaryContainer = Color(0xffcfedff),
        outlineVariant = Color(0xffc2d9e9), error = Color(0xffa12b44)
    )
    MaterialTheme(colorScheme = scheme, shapes=MaterialTheme.shapes.copy(large=FluoriteCut)) {
        Surface(modifier = Modifier.fillMaxWidth(), shape = FluoriteCut, color = scheme.surface,
            contentColor = scheme.onSurface) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)) { content() }
        }
    }
}

@Composable internal fun SkillTitle(text:String) {
    Text(text, fontSize = 24.sp, lineHeight = 32.sp, fontWeight = FontWeight.Bold)
}

@Composable internal fun SkillNote(text:String) {
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 15.sp, lineHeight = 23.sp)
}

@Composable internal fun Disclosure(label:String, content:@Composable ()->Unit) {
    var expanded by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val zh = LocalConfiguration.current.locales[0].language == "zh"
    // AppPages spaces its children. The divider, trigger and body are one layout item.
    Column(Modifier.fillMaxWidth()) {
        HorizontalDivider()
        Row(Modifier.fillMaxWidth().semantics {
            stateDescription = if (expanded) (if (zh) "已展开" else "Expanded")
                else (if (zh) "已收起" else "Collapsed")
        }.toggleable(expanded, role = Role.Button) { expanded = it }.heightIn(min = 52.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), fontWeight = FontWeight.Medium)
            Glyph("arrow", MaterialTheme.colorScheme.onSurfaceVariant,
                Modifier.size(20.dp).disclosureRotation(expanded))
        }
        CollapseBody(expanded) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
        }
    }
}

@Composable internal fun SkillField(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical=3.dp).background(androidx.compose.ui.graphics.Brush.horizontalGradient(
        listOf(Color(0xff142942),Color(0xff0d1d36))), FluoriteCut).padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, Modifier.weight(1f), color = Color(0xffa7dff3), fontSize = 15.sp)
        Text(value.ifBlank { "—" }, Modifier.weight(1f), color=Color.White, textAlign = TextAlign.End,
            fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
    }
}

@Composable internal fun skillTarget(host: Main): JSONObject? {
    val revision=host.space.observe()
    val state=remember(host.thread,revision) { mutableStateOf<JSONObject?>(null) }
    LaunchedEffect(state) {
        state.value=withContext(host.workspace.asCoroutineDispatcher()) { host.skills.target() }
    }
    if (state.value == null) LinearProgressIndicator(Modifier.fillMaxWidth())
    return state.value
}

internal interface ConnectionOptions {
    @Composable fun Options(host: Main, zh: Boolean, saved: String, enabled: Boolean, save: (String) -> Unit)
}
