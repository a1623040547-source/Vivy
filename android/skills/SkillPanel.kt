package app.vivy.android

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal data class SkillChoice(val value: String, val detail: String)

internal class SkillStep(
    val taskId: String,
    val title: String,
    val detail: String,
    val button: String,
    val options: List<SkillChoice>,
    val next: Boolean,
    val previous: Boolean,
    val choose: (String) -> Unit
) {
    var opening by mutableStateOf(false)
}

@Composable
internal fun SkillPanel(s: ChatScreen, step: SkillStep, zh: Boolean) {
    val ink = Color(s.spec.ink)
    val muted = ink.copy(alpha = .66f)
    val shape = RoundedCornerShape(16.dp)
    fun select(choice: String) {
        if (s.current() && !s.trial && !step.opening) s.host.skills.choose(step, choice)
    }
    Surface(Modifier.fillMaxWidth(), shape = shape, color = Color.White,
        border = BorderStroke(1.dp, ink.copy(alpha = .12f))) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(step.title, fontSize = 16.sp, color = ink, fontWeight = FontWeight.SemiBold)
            Text(step.detail, fontSize = 14.sp, lineHeight = 21.sp, color = muted)
            if (step.opening) {
                LinearProgressIndicator(Modifier.fillMaxWidth(), color = ink)
            } else {
                var query by remember(step) { mutableStateOf("") }
                if (step.options.size > 5) {
                    OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                        placeholder = { Text(if (zh) "筛选本页选项" else "Filter options") }, shape = shape)
                }
                val visible = step.options.filter { it.value.contains(query.trim(), true) }
                var offset by remember(step,query) { mutableIntStateOf(0) }
                for (option in visible.drop(offset).take(5)) {
                    HorizontalDivider(color = ink.copy(alpha = .09f))
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                        .clickable(role = Role.Button) { select(option.value) }.heightIn(min = 44.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(option.value, Modifier.weight(1f), fontSize = 15.sp, color = ink)
                        Text(option.detail, color = muted, fontSize = 13.sp)
                    }
                }
                if (offset > 0 || step.previous || visible.size > offset + 5 || step.next) {
                    Row(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(onClick = { if (offset > 0) offset -= 5 else select(":back") },
                            enabled = offset > 0 || step.previous) { Text(if (zh) "上一页" else "Previous",color = muted) }
                        TextButton(onClick = { if (offset + 5 < visible.size) offset += 5 else select(":more") },
                            enabled = offset + 5 < visible.size || step.next) { Text(if (zh) "下一页" else "Next",color = muted) }
                    }
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (step.button.isNotBlank()) {
                        Button(onClick = { select(":action") }, colors = ButtonDefaults.buttonColors(
                            containerColor = ink, contentColor = Color.White)) { Text(step.button) }
                    }
                    TextButton(onClick = { select(":cancel") }) {
                        Text(if (zh) "取消" else "Cancel", color = muted)
                    }
                }
            }
        }
    }
}
