package app.vivy.android

import androidx.compose.runtime.*
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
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
import org.json.JSONObject
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
/** Only compiled modules supply pages. Route IDs are local to their installed binding. */
internal interface SkillPages {
    val routes:Set<String>
    @Composable fun Home(host:Main,item:InstalledSkill, zh:Boolean, open:(String)->Unit) {}
    @Composable fun Page(host:Main, route:String, zh:Boolean,open:(String)->Unit) {}
}

@Composable internal fun SkillTitle(text:String) {
    Text(text, fontSize = 24.sp, lineHeight = 32.sp, fontWeight = FontWeight.Bold)
}

@Composable internal fun SkillNote(text:String) {
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 15.sp, lineHeight = 23.sp)
}

@Composable internal fun Disclosure(label:String, content:@Composable ()->Unit) {
    var expanded by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    HorizontalDivider()
    Row(Modifier.fillMaxWidth().toggleable(expanded, role = Role.Button) { expanded = it }.heightIn(min = 52.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), fontWeight = FontWeight.Medium)
        Glyph("arrow", MaterialTheme.colorScheme.onSurfaceVariant, Modifier.size(20.dp).rotate(if (expanded) 180f else 0f))
    }
    AnimatedVisibility(expanded) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
    }
}

@Composable internal fun SkillField(label: String, value: String) {
    HorizontalDivider()
    Row(Modifier.fillMaxWidth().padding(vertical = 13.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 15.sp)
        Text(value.ifBlank { "—" }, Modifier.weight(1f), textAlign = TextAlign.End,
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
