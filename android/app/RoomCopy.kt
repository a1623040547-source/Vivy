package app.vivy.android

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import android.widget.Toast
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt

/** Copy the original message only on a gesture. Never inspect existing clipboard contents. */
internal fun copyRoomText(context: Context, text: String, zh: Boolean): Boolean {
    if (text.isBlank()) return false
    return try {
        val clip = ClipData.newPlainText(if (zh) "回复" else "Reply", text)
        if (Build.VERSION.SDK_INT >= 24) clip.description.extras = PersistableBundle().apply {
            putBoolean("android.content.extra.IS_SENSITIVE", true)
        }
        checkNotNull(context.getSystemService(ClipboardManager::class.java)).setPrimaryClip(clip)
        true
    } catch (_: RuntimeException) {
        Toast.makeText(context, if (zh) "复制失败，请重试" else "Couldn’t copy. Try again.", Toast.LENGTH_SHORT).show()
        false
    }
}

@Composable
internal fun RoomReplyActions(
    text: String?, zh: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit
) {
    if (text.isNullOrBlank()) {
        Box(modifier) { content() }
        return
    }
    val context = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val label = if (zh) "复制回复" else "Copy reply"
    var anchor by remember(text) { mutableStateOf<Offset?>(null) }
    fun copy(): Boolean {
        anchor = null
        val copied = copyRoomText(context, text, zh)
        if (copied && Build.VERSION.SDK_INT < 33) {
            Toast.makeText(context, if (zh) "已复制" else "Copied", Toast.LENGTH_SHORT).show()
        }
        return copied
    }
    Box(modifier.semantics {
        customActions = listOf(CustomAccessibilityAction(label, ::copy))
    }) {
        // A sibling behind the text receives only hits outside the native selection surface.
        Box(Modifier.matchParentSize().pointerInput(text) {
            detectTapGestures(onLongPress = {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                anchor = it
            })
        })
        SelectionActions(listOf(SelectionAction(label) { copy() }), content)
        anchor?.let { point ->
            Box(Modifier.offset { IntOffset(point.x.roundToInt(), point.y.roundToInt()) }) {
                DropdownMenu(expanded = true, onDismissRequest = { anchor = null }) {
                    DropdownMenuItem(text = { Text(label) }, onClick = { copy() })
                }
            }
        }
    }
}
