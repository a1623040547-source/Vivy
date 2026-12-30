package app.vivy.android

import androidx.compose.runtime.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Resolve through the immutable room message. Never interpret a filename in generated prose.
internal data class RoomDocument(val owner:String,val uid:String,val job:String,val thread:String,val seq:Int,val ref:Attachments.Ref) {
    fun valid(host:Main):Boolean = host.versions.db.rawQuery(
        """SELECT 1 FROM room_turns b JOIN room_agents a ON (a.scope=b.scope OR a.scope=b.scope||'/concurrent')
            AND a.thread=b.thread JOIN turn_runs r ON r.thread=b.thread AND r.seq=b.seq AND r.job=b.job
            JOIN chat_attachments c ON c.thread=b.thread AND c.seq=b.seq
            WHERE b.scope=? AND b.origin=? AND b.job=? AND b.thread=? AND b.seq=? AND c.position=? AND c.name=?""",
        arrayOf(owner,uid,job,thread,seq.toString(),ref.position.toString(),ref.stored)).use { it.moveToFirst() }
}

@Composable
internal fun RoomDocuments(screen:ChatScreen,port:RoomPort,owner:String,uid:String,zh:Boolean) {
    val host=screen.host
    var attempt by remember(owner,uid){ mutableIntStateOf(0) }
    var failed by remember(owner,uid){ mutableStateOf(false) }
    val entries by produceState<List<RoomDocument>>(emptyList(),owner,uid,screen,attempt) {
        try {
        value=withContext(Dispatchers.IO) {
            host.versions.db.rawQuery(
                """SELECT b.thread,b.seq,b.job,c.position,c.name,c.kind FROM room_turns b
                   JOIN room_agents a ON (a.scope=b.scope OR a.scope=b.scope||'/concurrent') AND a.thread=b.thread
                   JOIN turn_runs r ON r.thread=b.thread AND r.seq=b.seq AND r.job=b.job
                   JOIN chat_attachments c ON c.thread=b.thread AND c.seq=b.seq
                   WHERE b.scope=? AND b.origin=? AND c.position>=6 AND c.name LIKE 'delivery.%' ORDER BY c.position""",
                arrayOf(owner,uid)).use { c ->
                buildList {
                    while(c.moveToNext()) {
                        val ref=Attachments.Ref(c.getInt(3),c.getString(4),c.getString(5))
                        if(ref.isDocument())add(RoomDocument(owner,uid,c.getString(2),c.getString(0),c.getInt(1),ref))
                    }
                }
            }
        }
        } catch(e:kotlinx.coroutines.CancellationException){throw e}
        catch(_:Exception){failed=true}
    }
    if(failed) androidx.compose.material3.TextButton({ failed=false;attempt++ }) {
        androidx.compose.material3.Text(if(zh)"重新加载交付物" else "Retry loading deliveries")
    }
    for (item in entries) key(item) {
        ReadingEntry(screen,item.thread,item.seq,zh,ref=item.ref,room=item,port=port)
    }
}
