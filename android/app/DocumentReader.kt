package app.vivy.android

import androidx.compose.ui.draw.rotate

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

// A single long line, table or code fence can exceed the normal chat block budget.
// Show that block literally in bounded chunks, without treating its middle as fresh Markdown.
private data class ReadingBlock(val text:String,val literal:Boolean,val heading:Int=0)

private fun readingBlocks(body:String,marker:String?) = buildList {
    val plain=marker!=null
    val blocks=if(plain)body.lineSequence().map{it.trim()}.filter{it.isNotEmpty()} else AnswerBlocks().split(body).asSequence()
    for (line in blocks) {
        val heading=if(marker!=null && line.startsWith(marker))line.getOrNull(marker.length)?.digitToIntOrNull() ?: 0 else 0
        val block=if(heading>0)line.drop(requireNotNull(marker).length+1).trimStart() else line
        if(block.length<=8192) add(ReadingBlock(block,plain,heading))
        else {
            var start=0
            while(start<block.length) {
                var end=minOf(block.length,start+4096)
                if(end<block.length && block[end-1].isHighSurrogate()) end--
                add(ReadingBlock(block.substring(start,end),true))
                start=end
            }
        }
    }
}

@Composable internal fun ReadingEntry(s:ChatScreen,thread:String,seq:Int,zh:Boolean,
                                     plan:String?=null,ref:Attachments.Ref?=null,room:RoomDocument?=null,port:RoomPort?=null,reply:((RoomDocument)->Boolean)?=null) {
    fun bound()=s.current() && (if(room==null) s.host.thread==thread else port?.current()==true)
    val html=ref?.stored?.endsWith(".html")==true
    require((plan!=null) != (ref!=null))
    val ink=Color(s.spec.ink)
    val title=if(ref!=null) ref.kind.substringAfter(" · ") else
        plan!!.trimStart().lineSequence().first().trimStart('#',' ').take(110).ifBlank { if(zh)"计划" else "Plan" }
    val format=when {
        ref==null -> if(zh)"计划" else "Plan"
        ref.stored.endsWith(".md") -> "Markdown"
        else -> if(zh)"HTML · 本地预览" else "HTML · Local preview"
    }
    Surface(color=ink.copy(alpha=.05f),shape=MaterialTheme.shapes.large) {
        Row(Modifier.fillMaxWidth().semantics { testTag=if(ref==null)"readPlan" else "readDocument" }
            .clickable(role=Role.Button) {
                val host=s.host
                if(bound() && (if(room!=null) port?.attachedHere()==true else !host.pages.active)) {
                    host.pages.open(if(plan==null)title else format,scroll=false,privateInput=true) { page ->
                        var attempt by remember { mutableIntStateOf(0) }
                        var preview by remember { mutableStateOf(html) }
                        var textOnlyEmpty by remember { mutableStateOf(false) }
                        var source by remember { mutableStateOf<String?>(null) }
                        val parts by produceState<List<ReadingBlock>?>(null,page,attempt,preview) {
                            value=null
                            source=null
                            textOnlyEmpty=false
                            var readFailed=false
                            val result=try {
                                withContext(Dispatchers.IO) {
                                    if(preview) return@withContext listOf(ReadingBlock(
                                        verifiedDocument(host,thread,seq,requireNotNull(ref),room),true))
                                    val doc=plan?.let{DocumentText(it)} ?: readDocument(host,thread,seq,requireNotNull(ref),room)
                                    readingBlocks(doc.body,doc.headingMarker)
                                }
                            } catch(cancel:CancellationException) { throw cancel }
                            catch(_:Exception) { readFailed=true; emptyList() }
                            textOnlyEmpty=html && !preview && result.isEmpty() && bound() && !readFailed
                            value=if(bound())result else emptyList()
                            if(preview && bound())source=result.singleOrNull()?.text
                        }
                        val reader=remember(page,attempt,preview){ PreviewReader() }
                        val scope=rememberCoroutineScope()
                        var reading by remember { mutableStateOf(false) }
                        var snapshot by remember(reader){ mutableStateOf<String?>(null) }
                        val content=parts
                        val cite=content?.isNotEmpty()==true && room!=null && reply!=null
                        if(bound() && (cite || html && (content?.isNotEmpty()==true || !preview))) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement=Arrangement.SpaceBetween) {
                                if(cite && reply!=null && room!=null) TextButton({
                                    if(!reading && page.isShowing && bound()) {
                                        reading=true
                                        scope.launch {
                                            try {
                                                if(!port!!.canCite(room,false)){
                                                    host.message(if(zh)"请在原工程中引用这份文件。" else "Reply from the original project.")
                                                    return@launch
                                                }
                                                val value=if(preview) reader.result() else null
                                                if(page.isShowing && bound()) {
                                                    if(value!=null)snapshot=if(port.canCite(room,true))value else ""
                                                    else if(reply(room))page.dismiss()
                                                }
                                            } catch(cancel:CancellationException){throw cancel}
                                            catch(_:Exception){host.message(if(zh)"当前无法引用。" else "Reference unavailable.")}
                                            finally { reading=false }
                                        }
                                    }
                                },enabled=!reading) { Text(if(zh)"在对话中引用" else "Reply in chat") }
                                if(html) TextButton({ preview=!preview },enabled=!reading) {
                                    Text(if(preview) { if(zh)"阅读文字" else "Read text" }
                                        else if(zh)"返回预览" else "Back to preview")
                                }
                            }
                        }
                        if(cite && room!=null && reply!=null) snapshot?.let { value ->
                            fun attach(result:String) {
                                snapshot=null
                                if(page.isShowing && bound() && reply(room.copy(previewResult=result)))page.dismiss()
                            }
                            if(value.isEmpty())AlertDialog(onDismissRequest={snapshot=null},
                                title={Text(if(zh)"无法读取结果" else "Result unavailable")},
                                text={Text(if(zh)"检查预览和来源工程，或仅引用文件。" else "Check the preview and its source project, or attach just the file.")},
                                confirmButton={TextButton({snapshot=null}){Text(if(zh)"返回预览" else "Back to preview")}},
                                dismissButton={TextButton({attach("")}){Text(if(zh)"仅引用文件" else "File only")}})
                            else AlertDialog(onDismissRequest={snapshot=null},
                                title={Text(if(zh)"将结果带入草稿？" else "Include this result in your draft?")},
                                text={Text(value)},
                                confirmButton={TextButton({attach(value)}){Text(if(zh)"附上结果" else "Include result")}},
                                dismissButton={TextButton({attach("")}){Text(if(zh)"仅引用文件" else "File only")}})
                        }
                        when {
                            textOnlyEmpty -> Text(if(zh)"这个预览没有可提取的文字。" else "This preview has no readable text.")
                            content==null -> {
                                var waiting by remember { mutableStateOf(false) }
                                LaunchedEffect(Unit){delay(200);waiting=true}
                                if(waiting) LinearProgressIndicator(Modifier.fillMaxWidth())
                            }
                            content.isEmpty() || !bound() -> {
                                Text(if(zh)"无法读取此文档。" else "This document is unavailable.")
                                TextButton({ attempt++ },enabled=bound()) { Text(if(zh)"重试" else "Retry") }
                            }
                            preview -> source?.let { body -> LocalHtml(body,zh,reader) }
                            else -> SelectionContainer {
                                LazyColumn(Modifier.fillMaxSize(),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                                    items(content) { part ->
                                        if(part.heading>0) Text(part.text,Modifier.semantics{heading()},style=when(part.heading) {
                                            1 -> MaterialTheme.typography.headlineSmall
                                            2 -> MaterialTheme.typography.titleLarge
                                            else -> MaterialTheme.typography.titleMedium
                                        })
                                        else if(part.literal) Text(part.text)
                                        else AssistantMessage(part.text,s.spec)
                                    }
                                }
                            }
                        }
                    }
                }
            }.padding(14.dp),verticalAlignment=Alignment.CenterVertically,
            horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            Glyph(if(plan==null)"file" else "plan",ink,Modifier.size(22.dp))
            Column(Modifier.weight(1f)) {
                Text(title,color=ink,maxLines=2,overflow=TextOverflow.Ellipsis,style=MaterialTheme.typography.titleSmall)
                Text(format,color=ink.copy(alpha=.68f),style=MaterialTheme.typography.bodySmall)
            }
            Glyph("arrow",ink,Modifier.size(18.dp).rotate(-90f))
        }
    }
}
