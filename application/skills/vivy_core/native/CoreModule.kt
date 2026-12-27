package app.vivy.android

import androidx.compose.ui.graphics.Color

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
        fun t(en:String,cn:String) = if (zh) cn else en
        SkillTitle(t("Build apps on the phone you use.", "在手机上，开发自己的应用。"))
        Box(Modifier.fillMaxWidth(), contentAlignment=Alignment.Center) {
            Box(Modifier.widthIn(max=266.dp)) { SkillIllustration(host.skills.artwork(id,"workbench")) }
        }
        Text(t("Describe a change, edit the source with your agent, then build and install it here. You can change Vivy itself.",
            "在对话里说明改动，和助手一起改源码、构建，再装回这台手机。Vivy 自己也能改。"))
    }
}
