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
    fun launchActivity(host: Main, route: String) = false
    fun ownsScroll(route:String) = false
    fun usesPageTabs(route:String) = false
    fun memberGroup(id:String, zh:Boolean):String? = null
    @Composable fun Home(host:Main,item:InstalledSkill, zh:Boolean, open:(String)->Unit) {}
    @Composable fun Page(host:Main, route:String, zh:Boolean,open:(String)->Unit) {}
}

@Composable internal fun SkillTitle(text:String) {
    Text(text, fontSize = 24.sp, lineHeight = 32.sp, fontWeight = FontWeight.Bold)
}

// Keep the secondary action with its subject, even when either label wraps.
@Composable internal fun SkillHeadingAction(label:String,enabled:Boolean,onClick:()->Unit,
                                          heading:@Composable ()->Unit) {
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically,
        horizontalArrangement=Arrangement.spacedBy(8.dp)) {
        Box(Modifier.weight(1f)){heading()}
        TextButton(onClick,Modifier.widthIn(max=124.dp).heightIn(min=48.dp),enabled=enabled) {
            Text(label,color=if(enabled) MaterialTheme.colorScheme.onSurface else
                MaterialTheme.colorScheme.onSurface.copy(alpha=.38f))
        }
    }
}

@Composable internal fun SkillNote(text:String) {
    Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 15.sp, lineHeight = 23.sp)
}

@Composable internal fun Disclosure(label:String,
    state:androidx.compose.runtime.MutableState<Boolean> = androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) },
    content:@Composable ()->Unit) {
    var expanded by state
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
    @Composable fun Options(zh: Boolean, enabled: Boolean, load: () -> org.json.JSONObject, save: (String,String) -> Unit)
}
