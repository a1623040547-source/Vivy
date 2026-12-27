package app.vivy.android

import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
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
    @Composable fun Page(host:Main, route:String, zh:Boolean,hasDraft: Boolean, startChat: () -> Unit, open:(String)->Unit) {}
}

@Composable internal fun SkillTitle(text:String) {
    Text(text, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
}

@Composable internal fun ChatAction(zh:Boolean, draft:Boolean, label:String, tint:Color, action:()->Unit) {
    Button(action, Modifier.fillMaxWidth().heightIn(min = 52.dp), shape = MaterialTheme.shapes.large,
        colors = ButtonDefaults.buttonColors(containerColor = tint, contentColor = Color.White)) {
        Text(if (draft) (if (zh) "继续草稿" else "Continue draft") else label, textAlign = TextAlign.Center)
    }
}

@Composable internal fun Disclosure(label:String, content:@Composable ()->Unit) {
    var expanded by remember { mutableStateOf(false) }
    HorizontalDivider()
    Row(Modifier.fillMaxWidth().clickable { expanded = !expanded }.heightIn(min = 52.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), fontWeight = FontWeight.Medium)
        Text(if (expanded) "−" else "＋")
    }
    AnimatedVisibility(expanded) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
    }
}

@Composable internal fun SkillField(label: String, value: String) {
    HorizontalDivider()
    Row(Modifier.fillMaxWidth().padding(vertical = 13.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, Modifier.weight(1.2f), fontWeight = FontWeight.Medium)
        Text(value.ifBlank { "—" }, Modifier.weight(1f), textAlign = TextAlign.End,
            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable internal fun skillTarget(host: Main): JSONObject? {
    val revision=host.space.observe()
    val state=remember(host.thread,revision) { mutableStateOf<JSONObject?>(null) }
    LaunchedEffect(state) {
        state.value=withContext(host.workspace.asCoroutineDispatcher()) { host.skills.target() }
    }
    return state.value
}

internal interface ConnectionOptions {
    @Composable fun Options(host: Main, zh: Boolean)
}
