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

internal class CoreModule : SkillModule, SkillPages {
    override val id = "vivy_core"
    override val actions = emptySet<String>()
    override fun execute(guide: SkillGuide, request: JSONObject) = guide.fail("unavailable")
    override val routes = emptySet<String>()
    @Composable override fun Home(host: Main, item: InstalledSkill, zh: Boolean, open:(String)->Unit) {
        val path = host.skills.target()?.optString("path")?.takeIf { it.isNotBlank() }
        Column(Modifier.padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(if (zh) "当前工作区" else "Current workspace", style = MaterialTheme.typography.labelLarge)
            Text(path ?: if (zh) "目录不可用" else "Folder unavailable", style = MaterialTheme.typography.headlineMedium)
            Text("Build " + host.skills.installedBuild, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

}
