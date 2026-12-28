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

@Composable
internal fun AttachmentPreview(s: ChatScreen) {
    if (s.trial || !s.current()) return
    val attachments = s.host.attachments
    val items = attachments.items()
    val zh = LocalConfiguration.current.locales[0].language == "zh"
    val ink = Color(s.spec.ink)
    if(attachments.progress.isNotEmpty()) {
        Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(20.dp),strokeWidth=2.dp)
            Text(attachments.progress,Modifier.weight(1f).padding(horizontal=8.dp))
            TextButton(onClick=attachments::cancelImport){Text(if(zh)"取消" else "Cancel")}
        }
    }
    if(items.isEmpty())return
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 5.dp),
        horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        for (item in items) key(item) {
            Row(Modifier.clip(RoundedCornerShape(14.dp)).background(Color(s.spec.bubble)),
                verticalAlignment=Alignment.CenterVertically) {
                CardContent(Attachments.Card(item.name, item.label, item.thumbnail), ink, true, zh) { edge ->
                    AttachmentFiles(s.host).decode(item.file,edge)
                }
                val label = if (zh) "移除附件 ${item.name}" else "Remove attachment ${item.name}"
                IconButton({ if (s.current()) attachments.remove(item) },
                    Modifier.semantics { contentDescription = label }) {
                    Glyph("close",ink,Modifier.size(19.dp))
                }
            }
        }
    }
}

@Composable
internal fun MessageAttachments(s: ChatScreen, seq: Int, generated:Boolean=false) {
    if (s.trial || !s.current() || seq <= 0) return
    val thread = s.host.thread
    val cards=s.media[seq].orEmpty().filter{(it.position>=6)==generated}
    if (cards.isEmpty()) return
    val ink = Color(s.spec.ink)
    val zh = LocalConfiguration.current.locales[0].language == "zh"
    if(generated)Text(if(zh)"生成的图像" else "Generated image",Modifier.fillMaxWidth(),style=MaterialTheme.typography.labelLarge)
    LazyRow(Modifier.fillMaxWidth().height(if(cards.any { it.kind=="IMAGE" }) 130.dp else 56.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, if(generated) Alignment.Start else Alignment.End),
        verticalAlignment = Alignment.CenterVertically) {
        items(cards,key={"$thread:$seq:${it.position}:${it.name}"}) { ref ->
            val photo=ref.kind=="IMAGE"
            val hasThumb=photo || ref.kind.startsWith("PDF · ")
            var loaded by remember { mutableStateOf(!hasThumb) }
            val bitmap by produceState<Bitmap?>(null,s,ref) {
                if (hasThumb) value=withContext(Dispatchers.IO) {
                    runCatching { s.host.attachments.thumbnail(thread,seq,ref) }.getOrNull()
                }
                loaded=true
            }
            val name=if(generated) { if(zh)"生成的图像" else "Generated image" } else ref.name
            CardContent(Attachments.Card(name,ref.kind,bitmap),ink,false,zh,loaded) { edge ->
                AttachmentFiles(s.host).original(thread,seq,ref,edge)
            }
        }
    }
}

@Composable
private fun CardContent(card: Attachments.Card, ink: Color, draft: Boolean, zh: Boolean, loaded:Boolean=true, original:(Int)->Bitmap) {
    val shape = RoundedCornerShape(14.dp)
    val bitmap = card.thumbnail
    val file = card.kind != "IMAGE"
    var expanded by remember(card.name) { mutableStateOf(false) }
    val click = if (loaded) Modifier.clickable(role=Role.Button) { expanded = true } else Modifier
    if (!file && bitmap == null) {
        Box(Modifier.size(if(draft) 56.dp else 130.dp).clip(shape).background(ink.copy(alpha=.055f)).then(click),contentAlignment=Alignment.Center) {
            if(loaded) Text(if(zh) "预览不可用" else "Preview unavailable",color=ink,fontSize=13.sp)
        }
    } else if (!file && bitmap != null) {
        val description = if (draft) {
            if (zh) "待发送图片" else "Image ready to send"
        } else card.name
        Image(bitmap.asImageBitmap(), contentDescription = description,
            modifier = Modifier.size(if (draft) 56.dp else 130.dp)
                .clip(shape).background(ink.copy(alpha = .055f)).then(click),
            contentScale = ContentScale.Crop)
    } else {
        Row(Modifier.width(if (draft) 185.dp else 232.dp).height(56.dp)
            .clip(shape).background(if(draft)Color.Transparent else Color(0xfff4f5f6)).then(click)
            .padding(start = 10.dp, end = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                if (bitmap != null) Image(bitmap.asImageBitmap(), null, Modifier.fillMaxSize(),
                    contentScale = ContentScale.Fit)
                else Glyph("file",ink,Modifier.size(20.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(card.name, color = ink, fontWeight = FontWeight.Medium, fontSize = 14.sp,
                    lineHeight = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val suffix = if(card.kind.endsWith(" B"))"" else if (card.kind.startsWith("PDF · ")) {
                    if (zh) " 页" else " pages"
                } else if (zh) " 字符" else " chars"
                Text(card.kind + suffix, color = ink.copy(alpha = .64f), fontSize = 12.sp,
                    lineHeight = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
    if (expanded && (bitmap != null || !file)) ImageDetail(bitmap, card.name, if(file)null else original) { expanded = false }
    else if (expanded) AlertDialog(onDismissRequest={expanded=false},title={Text(card.name)},
        text={SelectionContainer {
            Text(when {
                !file -> if(zh) "图片预览不可用" else "Image preview unavailable"
                draft -> card.kind
                card.kind.endsWith(" B") -> card.kind
                else -> card.kind
            })
        }},
        confirmButton={ TextButton(onClick={expanded=false}) { Text(if(zh) "关闭" else "Close") } })
}

@Composable
private fun ImageDetail(bitmap: Bitmap?, label: String, original:((Int)->Bitmap)?, dismiss: () -> Unit) {
    val zh=LocalConfiguration.current.locales[0].language=="zh"
    Dialog(onDismissRequest = dismiss,properties=DialogProperties(usePlatformDefaultWidth=false)) {
        Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface).safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().padding(8.dp),verticalAlignment=Alignment.CenterVertically){
                IconButton(dismiss,Modifier.semantics { contentDescription=if(zh)"关闭" else "Close" }){
                    Glyph("close",MaterialTheme.colorScheme.onSurface)
                }
                Text(label,Modifier.weight(1f),fontWeight=FontWeight.SemiBold,maxLines=1,
                    overflow=TextOverflow.MiddleEllipsis)
            }
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f).padding(12.dp),contentAlignment=Alignment.Center) {
                val edge=maxOf(constraints.maxWidth,constraints.maxHeight).coerceIn(1,2560)
                val result by produceState<Result<Bitmap>?>(null,edge) {
                    if(original!=null) value=withContext(Dispatchers.IO) { runCatching { original(edge) } }
                }
                val image=result?.getOrNull() ?: bitmap
                if(image!=null) Image(image.asImageBitmap(),label,Modifier.fillMaxSize(),contentScale=ContentScale.Fit)
                if(result?.isFailure==true) Surface(Modifier.align(Alignment.BottomCenter),RoundedCornerShape(12.dp)) {
                    Text(if(zh)"原图不可用" else "Original unavailable",Modifier.padding(12.dp))
                }
            }
        }
    }
}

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
        if (expanded && frame!=null) ImageDetail(frame,caption,null) { expanded=false }
    }
}
