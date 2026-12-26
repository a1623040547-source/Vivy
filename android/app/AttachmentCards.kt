package app.vivy.android

import android.graphics.Bitmap
import androidx.compose.foundation.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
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
            Box {
                Box(Modifier.padding(top = 6.dp, end = 6.dp, bottom = 6.dp)) {
                    CardContent(Attachments.Card(item.name, item.label, item.thumbnail), ink, true, zh)
                }
                val label = if (item.type == "IMAGE") {
                    if (zh) "移除图片" else "Remove image"
                } else if (zh) "移除文件 " + item.name else "Remove file " + item.name
                Box(Modifier.align(Alignment.TopEnd).size(32.dp).clip(CircleShape)
                    .semantics { contentDescription = label }
                    .clickable(role = Role.Button) { if (s.current()) attachments.remove(item) },
                    contentAlignment = Alignment.Center) {
                    Canvas(Modifier.size(21.dp)) {
                        drawCircle(Color.White)
                        drawCircle(Color(0xff232323), size.width * .43f)
                        val a = size.width * .33f
                        val b = size.width - a
                        drawLine(Color.White, Offset(a, a), Offset(b, b), 1.5.dp.toPx(), StrokeCap.Round)
                        drawLine(Color.White, Offset(b, a), Offset(a, b), 1.5.dp.toPx(), StrokeCap.Round)
                    }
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
        items(cards,key={it.position}) { ref ->
            val photo=ref.kind=="IMAGE"
            val hasThumb=photo || ref.kind.startsWith("PDF · ")
            var loaded by remember { mutableStateOf(!hasThumb) }
            val bitmap by produceState<Bitmap?>(null,s,ref) {
                if (hasThumb) value=withContext(Dispatchers.IO) {
                    runCatching { s.host.attachments.thumbnail(thread,seq,ref) }.getOrNull()
                }
                loaded=true
            }
            CardContent(Attachments.Card(ref.name,ref.kind,bitmap),ink,false,zh,loaded)
        }
    }
}

@Composable
private fun CardContent(card: Attachments.Card, ink: Color, draft: Boolean, zh: Boolean, loaded:Boolean=true) {
    val shape = RoundedCornerShape(14.dp)
    val bitmap = card.thumbnail
    val file = card.kind != "IMAGE"
    var expanded by remember(card.name) { mutableStateOf(false) }
    val click = if (loaded) Modifier.clickable { expanded = true } else Modifier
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
            .clip(shape).background(ink.copy(alpha = .04f))
            .border(1.dp, ink.copy(alpha = .09f), shape).then(click)
            .padding(start = 10.dp, end = if (draft) 24.dp else 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(34.dp).clip(RoundedCornerShape(8.dp))
                .background(ink.copy(alpha = .075f)), contentAlignment = Alignment.Center) {
                if (bitmap != null) Image(bitmap.asImageBitmap(), null, Modifier.fillMaxSize(),
                    contentScale = ContentScale.Fit)
                else PageIcon(ink)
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
    if (expanded && bitmap != null) ImageDetail(bitmap, card.name) { expanded = false }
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
private fun ImageDetail(bitmap: Bitmap, label: String, dismiss: () -> Unit) {
    Dialog(onDismissRequest = dismiss) {
        Image(bitmap.asImageBitmap(), contentDescription = label, contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxWidth().heightIn(max = 480.dp)
                .aspectRatio(bitmap.width.toFloat() / bitmap.height)
                .clip(RoundedCornerShape(16.dp)).clickable { dismiss() })
    }
}

@Composable
private fun PageIcon(color: Color) {
    Canvas(Modifier.size(20.dp)) {
        val u = size.width / 20f
        fun line(x: Int, y: Int, a: Int, b: Int) = drawLine(color,
            Offset(x*u, y*u), Offset(a*u, b*u), 1.45f*u, StrokeCap.Round)
        line(4,2,11,2)
        line(11,2,16,7)
        line(16,7,16,18)
        line(16,18,4,18)
        line(4,18,4,2)
        line(11,2,11,7)
        line(11,7,16,7)
        line(7,11,13,11)
        line(7,14,11,14)
    }
}
