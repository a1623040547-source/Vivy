package app.vivy.android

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
import org.json.JSONObject
/** Only compiled modules supply pages. Route IDs are local to their installed binding. */
internal interface SkillPages {
    val routes:Set<String>
    val inlineInGroup: Boolean get() = false
    @Composable fun Home(host:Main,item:InstalledSkill, zh:Boolean, open:(String)->Unit) {}
    @Composable fun Page(host:Main, route:String, zh:Boolean,hasDraft: Boolean, startChat: () -> Unit, open:(String)->Unit) {}
}

@Composable internal fun SkillHeading(label: String, value: String) {
    Text(label, style = MaterialTheme.typography.labelLarge)
    Text(value, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.SemiBold)
}

@Composable internal fun SkillField(label: String, value: String) {
    HorizontalDivider()
    Row(Modifier.fillMaxWidth().padding(vertical = 13.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, Modifier.weight(1.2f), fontWeight = FontWeight.Medium)
        Text(value.ifBlank { "—" }, Modifier.weight(1f), textAlign = TextAlign.End,
            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
    }
}
