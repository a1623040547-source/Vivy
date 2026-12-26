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
            val revision = host.skills.target()?.optString("revision").orEmpty()
            if (revision.isNotBlank()) Text((if(zh)"修订 " else "Revision ") + revision.take(12), color = MaterialTheme.colorScheme.onSurfaceVariant)
            val info = host.skills.buildInfo()
            Text(listOf(
                if(host.skills.fullAccess) (if(zh)"完全访问" else "Full access") else (if(zh)"受限" else "Limited"),
                if(host.skills.connectionConfigured) (if(zh)"连接已配置" else "Configured") else (if(zh)"未配置连接" else "Not configured")
            ).joinToString("  ·  "),style=MaterialTheme.typography.bodyMedium)
            Text("Vivy  ·  " + host.skills.installedBuild + if(info.optBoolean("canCompile")) " → " + info.optString("nextBuild") else "",
                style=MaterialTheme.typography.labelLarge)
        }
    }

}
