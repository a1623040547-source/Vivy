package probe

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import org.json.JSONObject

/** A positive control and two transient failures with identical settled layouts. */
@Composable fun TransitionProbe(data: JSONObject) {
    var tapped by remember { mutableStateOf(false) }
    var transient by remember { mutableStateOf(false) }
    LaunchedEffect(tapped) {
        if (tapped) {
            transient = true
            repeat(4) { withFrameNanos { } }
            transient = false
        }
    }
    val mode = data.optString("mode")
    Column {
        Button(onClick = { tapped = true }, modifier = Modifier.testTag("action")) {
            Text(if (tapped) "Unpin" else "Pin")
        }
        if (!(transient && mode == "blink")) {
            val x = if (transient && mode == "jump") 32.dp else 0.dp
            Text("Conversation", Modifier.offset(x = x).testTag("row"))
        }
    }
}

// Both variants finish closed. Only the faulty one briefly remounts the popup after idle.
@Composable fun MenuProbe(data: JSONObject) {
    var show by remember { mutableStateOf(true) }
    var tapped by remember { mutableStateOf(false) }
    var pinned by remember { mutableStateOf(false) }
    LaunchedEffect(tapped) {
        if (tapped) {
            if (data.optBoolean("blink")) {
                kotlinx.coroutines.delay(200)
                show = true
                repeat(4) { withFrameNanos { } }
                show = false
            }
            pinned = true
        }
    }
    Text(if (pinned) "Pinned" else "Conversation", Modifier.testTag("row"))
    if (show) androidx.compose.ui.window.Popup {
        Button(onClick = { show = false; tapped = true }, modifier = Modifier.testTag("pin")) {
            Text("Pin")
        }
    }
}
