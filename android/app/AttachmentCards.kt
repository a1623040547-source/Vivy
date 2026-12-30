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
import kotlinx.coroutines.launch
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
                val thread = s.host.thread
                CardContent(Attachments.Card(item.name, item.label, item.thumbnail), ink, true, zh) {
                    LocalMediaSource.draft(s.host, thread, item)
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
    val observations = cards.filter { it.observation }
    val visible = cards.filterNot { it.observation || it.isDocument() }
    cards.filter { it.isDocument() }.forEach { ref ->
        key(thread,seq,ref.position) { ReadingEntry(s,thread,seq,zh,ref=ref) }
    }
    if (visible.isNotEmpty()) MediaStrip(s, thread, seq, visible, generated, zh, ink)
    if (observations.isNotEmpty()) {
        var expanded by remember(thread, seq) { mutableStateOf(false) }
        Row(Modifier.fillMaxWidth().semantics {
            stateDescription = if (expanded) (if (zh) "已展开" else "Expanded")
                else (if (zh) "已收起" else "Collapsed")
        }.clickable(role = Role.Button) { expanded = !expanded }
            .heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (zh) "工具媒体 · ${observations.size}" else "Tool media · ${observations.size}",
                color = ink.copy(alpha = .72f), style = MaterialTheme.typography.labelLarge)
            Glyph("arrow", ink, Modifier.padding(start = 6.dp).size(18.dp).disclosureRotation(expanded))
        }
        if (expanded) MediaStrip(s, thread, seq, observations, true, zh, ink)
    }
}

@Composable
internal fun MediaStrip(s: ChatScreen, thread: String, seq: Int, cards: List<Attachments.Ref>,
                       generated: Boolean, zh: Boolean, ink: Color,
                       deliveries:Map<Int,RoomDocument>?=null) {
    LazyRow(Modifier.fillMaxWidth().height(if(cards.any { it.kind=="IMAGE" || it.kind=="VIDEO" }) 130.dp else 56.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, if(generated) Alignment.Start else Alignment.End),
        verticalAlignment = Alignment.CenterVertically) {
        items(cards,key={"$thread:$seq:${it.position}:${it.name}"}) { ref ->
            val hasThumb=ref.kind=="IMAGE" || ref.kind=="VIDEO" || ref.kind.startsWith("PDF · ")
            var loaded by remember(ref) { mutableStateOf(!hasThumb) }
            val bitmap by produceState<Bitmap?>(null,s,ref) {
                if (hasThumb) value=withContext(Dispatchers.IO) {
                    runCatching { s.host.attachments.thumbnail(thread,seq,ref) }.getOrNull()
                }
                loaded=true
            }
            val name=when (ref.source) {
                "generated" -> if(zh)"生成的图像" else "Generated image"
                "view_image" -> if(zh)"工作区图片" else "Workspace image"
                "attachment_read" -> if(zh)"附件预览" else "Attachment preview"
                "delivery" -> when (ref.kind) {
                    "AUDIO" -> if(zh)"音频" else "Audio"
                    "VIDEO" -> if(zh)"视频" else "Video"
                    else -> if(zh)"图片" else "Image"
                }
                "render" -> if(zh)"本次界面预览" else "Rendered preview"
                "frame" -> if(zh)"视频帧" else "Video frame"
                "sheet" -> if(zh)"画面采样" else "Contact sheet"
                "audio" -> if(zh)"音轨" else "Audio track"
                "clip" -> if(zh)"视频片段" else "Video clip"
                else -> ref.name
            }
            CardContent(Attachments.Card(name,ref.kind,bitmap),ink,false,zh,loaded,delivery=ref.source=="delivery") {
                if(deliveries==null)LocalMediaSource.card(s.host,thread,seq,ref)
                else LocalMediaSource.roomDelivery(s.host,deliveries.getValue(ref.position))
            }
        }
    }
}

@Composable
private fun CardContent(card: Attachments.Card, ink: Color, draft: Boolean, zh: Boolean, loaded:Boolean=true, sent:Boolean=false, delivery:Boolean=false,
                        original:()->LocalMediaSource) {
    val shape = RoundedCornerShape(14.dp)
    val bitmap = card.thumbnail
    // A delivered proof needs its edges. Keep the row height stable while loading.
    val frame = when {
        draft -> Modifier.size(56.dp)
        delivery && bitmap != null -> Modifier.size((130f * bitmap.width / bitmap.height).coerceIn(64f,232f).dp,130.dp)
        else -> Modifier.size(130.dp)
    }
    val scale = if (delivery) ContentScale.Fit else ContentScale.Crop
    val video = card.kind == "VIDEO"
    val audio = card.kind == "AUDIO"
    val file = card.kind != "IMAGE" && !video && !audio
    var expanded by remember(card.name) { mutableStateOf(false) }
    val show = LocalMediaOpen.current
    val click = Modifier.clickable(role=Role.Button) {
        if (!file) show(MediaRequest(card.name, card.kind, original))
        else if (bitmap != null) show(MediaRequest(card.name, "IMAGE", null, bitmap))
        else expanded = true
    }
    if (audio) {
        Row(Modifier.width(if(draft) 184.dp else 232.dp).height(56.dp).clip(shape)
            .background(ink.copy(alpha=.065f)).then(click).padding(horizontal=12.dp),
            verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)) {
            Text(if(zh)"播放" else "Play",fontWeight=FontWeight.SemiBold,fontSize=14.sp,color=ink)
            Text(card.name,Modifier.weight(1f),color=ink,maxLines=1,overflow=TextOverflow.MiddleEllipsis)
        }
    } else if (video) {
        Box(frame.clip(shape).background(Color(0xff242429))
            .then(click).semantics { contentDescription = card.name }, contentAlignment = Alignment.Center) {
            if (bitmap != null) Image(bitmap.asImageBitmap(),null,Modifier.fillMaxSize(),contentScale=scale)
            Text(if(zh)"播放" else "Play",Modifier.background(Color.Black.copy(alpha=.68f),shape)
                .padding(horizontal=8.dp,vertical=4.dp),fontSize=14.sp,color=Color.White)
        }
    } else if (!file && bitmap == null) {
        Box(Modifier.size(if(draft) 56.dp else 130.dp).clip(shape).background(ink.copy(alpha=.055f)).then(click),contentAlignment=Alignment.Center) {
            if(loaded) Text(if(zh) "预览不可用" else "Preview unavailable",color=ink,fontSize=13.sp)
        }
    } else if (!file && bitmap != null) {
        val description = if (draft && !sent) {
            if (zh) "待发送图片" else "Image ready to send"
        } else card.name
        Image(bitmap.asImageBitmap(), contentDescription = description,
            modifier = frame.clip(shape).background(ink.copy(alpha = .055f)).then(click),
            contentScale = scale)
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
    if (expanded) {
        val close = { expanded = false }
        val colors = MaterialTheme.colorScheme
        AlertDialog(
            onDismissRequest = close,
            containerColor = colors.surface,
            title = { Text(card.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                if (card.kind.substringBefore(" · ") in textFormats) {
                    TextAttachmentPreview(original, zh)
                } else SelectionContainer { Text(card.kind) }
            },
            confirmButton = { TextButton(onClick = close) { Text(if (zh) "关闭" else "Close", color = colors.onSurface) } }
        )
    }
}

private val textFormats = setOf("TXT", "TEXT", "MD", "MARKDOWN", "CSV", "TSV", "LOG", "JSON",
    "JSONL", "XML", "HTML", "HTM", "YAML", "YML", "TOML", "KT", "JAVA", "PY", "JS", "CSS", "SH", "SQL")

@Composable
private fun TextAttachmentPreview(original: () -> LocalMediaSource, zh: Boolean) {
    val result by produceState<Result<TextExcerpt>?>(null) {
        value = withContext(Dispatchers.IO) { runCatching { original().previewText() } }
    }
    val page = result?.getOrNull()
    when {
        result == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
        page == null -> Text(if (zh) "无法读取文本预览。" else "Text preview unavailable.")
        page.body.isBlank() && !page.truncated -> Text(if (zh) "没有可显示的文本。" else "No visible text.")
        else -> Column(Modifier.verticalScroll(rememberScrollState())) {
            SelectionContainer { Text(page.body, color = MaterialTheme.colorScheme.onSurface) }
            if (page.truncated) Text(if (zh) "仅显示开头部分。" else "Showing the beginning of the file.",
                Modifier.padding(top = 12.dp), style = MaterialTheme.typography.labelMedium)
        }
    }
}

// Keep the message thumbnail fixed while a separate viewer resolves the full frame.
@Composable
internal fun RenderEvidence(s:ChatScreen, token:String, zh:Boolean) {
    if (!token.matches(Regex("[0-9a-f-]{36}"))) return
    val caption=if(zh) "本次界面预览" else "Rendered preview"
    val show=LocalMediaOpen.current
    key(s,token) {
        var loaded by remember { mutableStateOf(false) }
        val image by produceState<Bitmap?>(null) {
            value=withContext(Dispatchers.IO) { runCatching { renderFrame(s.host,token,false) }.getOrNull() }
            loaded=true
        }
        val frame=image
        val ink=Color(s.spec.ink)
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(ink.copy(alpha=.045f))
            .clickable(role=Role.Button) { show(MediaRequest(caption,"IMAGE",{LocalMediaSource.render(s.host,token)})) }
            .padding(12.dp),verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(14.dp)) {
            Box(Modifier.size(82.dp,114.dp).clip(RoundedCornerShape(8.dp)),contentAlignment=Alignment.Center) {
                if(frame!=null) Image(frame.asImageBitmap(),null,Modifier.fillMaxSize(),contentScale=ContentScale.Fit)
                else Glyph("photo",ink.copy(alpha=.5f),Modifier.size(24.dp))
            }
            Text(if(frame!=null || !loaded) caption else if(zh)"预览图暂不可用" else "Preview unavailable",
                Modifier.weight(1f),fontWeight=FontWeight.Medium,color=ink)
            Glyph("arrow",ink,Modifier.size(20.dp).rotate(-90f))
        }
    }
}


@Composable
internal fun RoomAttachmentButton(port:RoomPort,roomId:String,zh:Boolean,enabled:Boolean) {
    val ink=MaterialTheme.colorScheme.onSurface
    var open by remember(port,roomId){mutableStateOf(false)}
    val focus=androidx.compose.ui.platform.LocalFocusManager.current
    val ready=enabled && !port.pickingAttachments(roomId)
    Box {
        IconButton({open=true},enabled=ready,modifier=Modifier.semantics {
            contentDescription=if(zh)"添加附件" else "Add attachments"
        }) { Glyph("add",if(ready)ink else ink.copy(alpha=.4f),Modifier.size(20.dp)) }
        ActionMenu(open && ready,{open=false},MaterialTheme.colorScheme.surface,200) {
            for(photo in listOf(true,false)) DropdownMenuItem(
                text={Text(if(photo){if(zh)"照片" else "Photos"} else if(zh)"文件" else "Files")},
                leadingIcon={Glyph(if(photo)"photo" else "file",ink,Modifier.size(21.dp))},
                onClick={open=false;focus.clearFocus();port.pickAttachments(roomId,photo)})
        }
    }
}

@Composable
internal fun RoomAttachmentStrip(screen:ChatScreen,port:RoomPort,roomId:String,owner:String,
                                draft:org.json.JSONObject?,zh:Boolean,enabled:Boolean) {
    val busy=port.pickingAttachments(roomId)
    val id=draft?.optString("id").orEmpty()
    val rows=draft?.optJSONArray("attachments")
    val ink=MaterialTheme.colorScheme.onSurface
    val scope=rememberCoroutineScope()
    var removing by remember(id){mutableStateOf(false)}
    if(busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    if(rows==null || rows.length()==0 || draft.optString("owner")!=owner)return
    MediaViewerHost(screen) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical=5.dp),
            horizontalArrangement=Arrangement.spacedBy(6.dp)) {
            for(n in 0 until rows.length()) {
                val row=rows.getJSONObject(n)
                val ref=row.getString("ref")
                val name=row.getString("name")
                val kind=row.getString("format")
                key(owner,id,ref) {
                    var loaded by remember {mutableStateOf(false)}
                    var bitmap by remember {mutableStateOf<Bitmap?>(null)}
                    LaunchedEffect(id,ref) {
                        bitmap=withContext(Dispatchers.IO) {
                            runCatching { RoomShares.thumbnail(screen.host,owner,id,ref,kind) }.getOrNull()
                        }
                        loaded=true
                    }
                    val label=if(kind in setOf("IMAGE","AUDIO","VIDEO"))kind else kind+" · "+row.getLong("size")+" B"
                    Row(Modifier.clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
                        verticalAlignment=Alignment.CenterVertically) {
                        CardContent(Attachments.Card(name,label,bitmap),ink,true,zh,loaded) {
                            LocalMediaSource.room(screen.host,owner,id,ref)
                        }
                        IconButton(onClick={
                            removing=true
                            scope.launch {
                                try {
                                    if(!port.removeAttachment(roomId,id,ref) && port.attachedHere())
                                        screen.host.message(if(zh)"未能移除附件。" else "Couldn't remove attachment.")
                                } finally {removing=false}
                            }
                        },enabled=enabled && !busy && !removing,modifier=Modifier.semantics {
                            contentDescription=if(zh)"移除附件 $name" else "Remove attachment $name"
                        }) { Glyph("close",ink,Modifier.size(19.dp)) }
                    }
                }
            }
        }
    }
}

@Composable
internal fun RoomSentAttachments(screen:ChatScreen,owner:String,uid:String,zh:Boolean,pending:(@Composable () -> Unit)?=null) {
    if(!screen.current() || screen.trial || uid.isBlank())return
    val host=screen.host
    val result = key(host,owner,uid) {
        produceState<Result<List<RoomShares.Sent>>?>(null) {
            value=withContext(Dispatchers.IO) { runCatching{RoomShares.sent(host,owner,uid)} }
        }.value
    }
    if(result==null){ pending?.invoke();return }
    val rows=result.getOrElse {
        Box(Modifier.fillMaxWidth(),contentAlignment=Alignment.CenterEnd) {
            Text(if(zh)"无法读取附件" else "Attachments unavailable", color=MaterialTheme.colorScheme.error)
        }
        return
    }
    if(rows.isEmpty())return
    MediaViewerHost(screen) {
        LazyRow(Modifier.fillMaxWidth().padding(vertical=5.dp), horizontalArrangement=Arrangement.spacedBy(6.dp, Alignment.End)) {
            items(rows,key={"$owner:$uid:${it.position}:${it.sha}"}) { entry ->
                var loaded by remember(entry){mutableStateOf(false)}
                var bitmap by remember(entry){mutableStateOf<Bitmap?>(null)}
                LaunchedEffect(entry) {
                    bitmap=withContext(Dispatchers.IO){
                        runCatching { RoomShares.sentThumb(host,owner,uid,entry) }.getOrNull()
                    }
                    loaded=true
                }
                CardContent(Attachments.Card(entry.name,entry.kind,bitmap),MaterialTheme.colorScheme.onSurface,true,zh,loaded,sent=true) {
                    LocalMediaSource.roomSent(host,owner,uid,entry)
                }
            }
        }
    }
}
