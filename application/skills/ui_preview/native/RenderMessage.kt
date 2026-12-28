package app.vivy.android

import android.graphics.Bitmap
import androidx.compose.foundation.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
// Scoped cache receipt, never resolved as a user-selected attachment or resent in history.
@Composable
internal fun RenderEvidence(s:ChatScreen, token:String, zh:Boolean) {
    if (!token.matches(Regex("[0-9a-f-]{36}"))) return
    var expanded by remember(token) { mutableStateOf(false) }
    val caption=if(zh) "本次界面预览" else "Rendered preview"
    var loaded by remember(token) { mutableStateOf(false) }
    val image by produceState<Bitmap?>(null,token,expanded) {
        value=withContext(Dispatchers.IO) { renderFrame(s.host,token,expanded) }
        loaded=true
    }
    key(token) {
        val frame=image
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .background(Color(s.spec.ink).copy(alpha=.045f))
            .clickable(enabled=frame!=null) { expanded=true }.padding(12.dp),
            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(14.dp)) {
            if(frame!=null) Image(frame.asImageBitmap(),null,Modifier.size(82.dp,114.dp)
                .clip(RoundedCornerShape(8.dp)),contentScale=ContentScale.Fit)
            if(!loaded) Spacer(Modifier.size(82.dp,114.dp))
            Text(if(frame!=null || !loaded) caption else if(zh)"预览图暂不可用" else "Preview unavailable",
                Modifier.weight(1f),fontWeight=FontWeight.Medium,color=Color(s.spec.ink))
            if(frame==null && expanded) LaunchedEffect(frame) { expanded=false }
            if(frame!=null) Glyph("arrow",Color(s.spec.ink), Modifier.size(20.dp).rotate(-90f))
        }
        if (expanded && frame!=null) ImageDetail(frame,caption) { expanded=false }
    }
}
