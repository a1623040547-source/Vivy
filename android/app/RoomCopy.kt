package app.vivy.android

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import android.widget.Toast
import androidx.compose.foundation.layout.size
import androidx.compose.material3.IconButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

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
internal fun RoomReplyCopy(text: String, zh: Boolean, tint: Color, modifier: Modifier = Modifier) {
    if (text.isBlank()) return
    val context = LocalContext.current
    var taps by remember(text) { mutableIntStateOf(0) }
    if (taps != 0) LaunchedEffect(taps, text) { delay(1400); taps = 0 }
    IconButton(onClick = { taps = if (copyRoomText(context, text, zh)) taps + 1 else 0 },
        modifier = modifier.size(48.dp).semantics {
            contentDescription = if (zh) "复制回复" else "Copy reply"
        }) {
        Glyph(if (taps == 0) "copy" else "check", tint, Modifier.size(19.dp))
    }
}
