package app.vivy.android

import androidx.compose.ui.draw.rotate

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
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
    val host=s.host
    val html=ref?.stored?.endsWith(".html")==true
    require((plan!=null) != (ref!=null))
    val ink=Color(s.spec.ink)
    val title=if(ref!=null) ref.kind.substringAfter(" · ") else
        plan!!.trimStart().lineSequence().first().trimStart('#',' ').take(110).ifBlank { host.getString(R.string.vi_document_plan) }
    val format=when {
        ref==null -> host.getString(R.string.vi_document_plan)
        ref.stored.endsWith(".md") -> "Markdown"
        else -> host.getString(R.string.vi_document_local)
    }
    Surface(color=ink.copy(alpha=.05f),shape=MaterialTheme.shapes.large) {
        Row(Modifier.fillMaxWidth().semantics { testTag=if(ref==null)"readPlan" else "readDocument" }
            .clickable(role=Role.Button) {
                if(bound() && (if(room!=null) port?.attachedHere()==true else !host.pages.active)) {
                    // The preview stays mounted under the text page, including its scroll and local state.
                    var index=0
                    var offset=0
                    fun show(preview:Boolean,parent:AppPage?=null) {
                        val reader=PreviewReader()
                        var parts by mutableStateOf<List<ReadingBlock>?>(null)
                        var snapshot by mutableStateOf<String?>(null)
                        var reading by mutableStateOf(false)
                        fun closeReader(page:AppPage) { (parent ?: page).dismiss() }
                        host.pages.open(if(plan==null)title else format,scroll=false,privateInput=true,action={ page ->
                            val available=parts?.isNotEmpty()==true
                            val cite=available && reply!=null && room!=null
                            val mode=html && (available || !preview)
                            if(bound() && (cite || mode)){
                                val scope=rememberCoroutineScope()
                                var menu by remember { mutableStateOf(false) }
                                IconButton({menu=true},Modifier.semantics {
                                    contentDescription=host.getString(R.string.vi_document_options)
                                },enabled=!reading){Glyph("options",MaterialTheme.colorScheme.onSurface)}
                                AnchoredMenu(menu,{menu=false}){
                                    if(mode) DropdownMenuItem(text={
                                        Text(host.getString(if(preview) R.string.vi_document_read_text else R.string.vi_document_preview))
                                    },onClick={
                                        menu=false
                                        if(!reading && page.isShowing && bound()){
                                            if(preview)show(false,page) else page.back()
                                        }
                                    })
                                    if(cite) DropdownMenuItem(
                                        text={Text(host.getString(R.string.vi_document_reply))},onClick={
                                            menu=false
                                            if(!reading && page.isShowing && bound()) {
                                                reading=true
                                                scope.launch {
                                                    try {
                                                        if(!port!!.canCite(room,false)){
                                                            host.message(host.getString(R.string.vi_document_original_project))
                                                            return@launch
                                                        }
                                                        val value=if(preview) reader.result() else null
                                                        if(page.isShowing && bound()) {
                                                            if(value!=null)snapshot=if(port.canCite(room,true))value else ""
                                                            else if(reply(room))closeReader(page)
                                                        }
                                                    } catch(cancel:CancellationException){throw cancel}
                                                    catch(_:Exception){host.message(host.getString(R.string.vi_document_reference_failed))}
                                                    finally { reading=false }
                                                }
                                            }
                                        })
                                }
                            }
                        }) { page ->
                            var attempt by remember { mutableIntStateOf(0) }
                            var textOnlyEmpty by remember { mutableStateOf(false) }
                            var source by remember { mutableStateOf<String?>(null) }
                            LaunchedEffect(page,attempt) {
                                parts=null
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
                                parts=if(bound())result else emptyList()
                                if(preview && bound())source=result.singleOrNull()?.text
                            }
                            val content=parts
                            if(content?.isNotEmpty()==true && room!=null && reply!=null) snapshot?.let { value ->
                                fun attach(result:String) {
                                    snapshot=null
                                    if(page.isShowing && bound() && reply(room.copy(previewResult=result)))closeReader(page)
                                }
                                if(value.isEmpty())AlertDialog(onDismissRequest={snapshot=null},
                                    title={Text(host.getString(R.string.vi_document_result_unavailable))},
                                    text={Text(host.getString(R.string.vi_document_check_source))},
                                    confirmButton={TextButton({snapshot=null}){Text(host.getString(R.string.vi_document_preview))}},
                                    dismissButton={TextButton({attach("")}){Text(host.getString(R.string.vi_document_file_only))}})
                                else AlertDialog(onDismissRequest={snapshot=null},
                                    title={Text(host.getString(R.string.vi_document_include_question))},
                                    text={Text(value)},
                                    confirmButton={TextButton({attach(value)}){Text(host.getString(R.string.vi_document_include))}},
                                    dismissButton={TextButton({attach("")}){Text(host.getString(R.string.vi_document_file_only))}})
                            }
                            when {
                                textOnlyEmpty -> Text(host.getString(R.string.vi_document_empty))
                                content==null -> {
                                    var waiting by remember { mutableStateOf(false) }
                                    LaunchedEffect(Unit){delay(200);waiting=true}
                                    if(waiting) LinearProgressIndicator(Modifier.fillMaxWidth())
                                }
                                content.isEmpty() || !bound() -> {
                                    Text(host.getString(R.string.vi_document_unavailable))
                                    TextButton({ attempt++ },enabled=bound()) { Text(host.getString(R.string.vi_document_retry)) }
                                }
                                preview -> source?.let { body -> LocalHtml(body,zh,reader) }
                                else -> SelectionContainer {
                                    val list=rememberLazyListState(index,offset)
                                    LaunchedEffect(list){
                                        snapshotFlow { list.firstVisibleItemIndex to list.firstVisibleItemScrollOffset }
                                            .collect { (i,y) -> if(page.isShowing){index=i;offset=y} }
                                    }
                                    LazyColumn(Modifier.fillMaxSize(),state=list,verticalArrangement=Arrangement.spacedBy(12.dp)) {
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
                    show(html)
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
