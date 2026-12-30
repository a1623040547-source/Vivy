package app.vivy.android

import androidx.compose.runtime.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun RoomDocuments(screen:ChatScreen,port:RoomPort,owner:String,uid:String,zh:Boolean,reply:((RoomDocument)->Boolean)?) {
    val host=screen.host
    var attempt by remember(owner,uid){ mutableIntStateOf(0) }
    var failed by remember(owner,uid){ mutableStateOf(false) }
    val entries by produceState<List<RoomDocument>>(emptyList(),owner,uid,screen,attempt) {
        try {
            RoomThreads.revisions.collect {
                value=withContext(Dispatchers.IO) { roomDocuments(host,owner,uid) }
            }
        } catch(e:kotlinx.coroutines.CancellationException){throw e}
        catch(_:Exception){value=emptyList();failed=true}
    }
    if(failed) androidx.compose.material3.TextButton({ failed=false;attempt++ }) {
        androidx.compose.material3.Text(if(zh)"重新加载交付物" else "Retry loading deliveries")
    }
    val media=entries.filter{it.ref.isDeliveredMedia()}
    if(media.isNotEmpty())MediaViewerHost(screen) {
        for((group,items) in media.groupBy { Triple(it.thread,it.seq,it.job) })key(owner,uid,group) {
            MediaStrip(screen,group.first,group.second,items.map{it.ref},true,zh,
                androidx.compose.material3.MaterialTheme.colorScheme.onSurface,items.associateBy{it.ref.position})
        }
    }
    for (item in entries.filter{it.ref.isDocument()}) key(item.job,item.thread,item.seq,item.ref.position,item.ref.stored) {
        ReadingEntry(screen,item.thread,item.seq,zh,ref=item.ref,room=item,port=port,reply=reply)
    }
}
