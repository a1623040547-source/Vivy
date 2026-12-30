package app.vivy.android

import android.text.Html
import java.io.DataInputStream
import java.nio.file.Files
import java.nio.file.LinkOption

// Keep the page bound to the exact message. Never open a path extracted from Markdown.
internal fun Attachments.Ref.isDocument() = source=="delivery" &&
    (stored.endsWith(".md") || stored.endsWith(".html"))

internal data class DocumentText(val body:String,val headingMarker:String?=null)
internal fun verifiedDocument(host:Main,thread:String,seq:Int,ref:Attachments.Ref,room:RoomDocument?=null):String {
    require(ref.isDocument())
    val files=AttachmentFiles(host)
    fun resolve():java.io.File {
        if(room==null)return files.resolve(thread,seq,ref)
        check(room.thread==thread && room.seq==seq && room.ref===ref && ref.position>=6 &&
            ChatArtifacts.eventName.matches(ref.stored) && room.valid(host))
        val file=java.io.File(files.mediaRoot(thread),"events/"+ref.stored)
        check(file.isFile && file.canonicalFile==file)
        return file
    }
    val file=resolve()
    val length=file.length()
    require(length in 1..DeliveredDocument.MAX.toLong())
    val bytes=ByteArray(length.toInt())
    DataInputStream(Files.newInputStream(file.toPath(),LinkOption.NOFOLLOW_LINKS)).use {
        it.readFully(bytes)
        check(it.read()==-1)
    }
    val text=DeliveredDocument.verified(bytes,thread,seq,ref.stored)
    check(resolve()==file)
    return text
}
internal fun readDocument(host:Main,thread:String,seq:Int,ref:Attachments.Ref,room:RoomDocument?=null):DocumentText {
    val text=verifiedDocument(host,thread,seq,ref,room)
    if(ref.stored.endsWith(".md")) return DocumentText(text)
    val heading=java.util.UUID.randomUUID().toString()
    val plain=PublicSource.stripMarkup(text,true,heading).replace("\n","<br>")
    val body=Html.fromHtml(plain,Html.FROM_HTML_MODE_COMPACT).toString().trim()
    return DocumentText(body,heading)
}

// Resolve through the immutable room message. Never interpret a filename in generated prose.
internal data class RoomDocument(val owner:String,val uid:String,val job:String,val thread:String,val seq:Int,val ref:Attachments.Ref,val delegated:Boolean=false,
    val previewResult:String="") {
    init { require(previewResult.isEmpty() || (ref.stored.endsWith(".html") && PreviewResult.valid(previewResult))) }
    fun valid(host:Main):Boolean = if (delegated) {
        workerDocuments(host,owner,uid).any {
            it.job==job && it.thread==thread && it.seq==seq && it.ref.position==ref.position &&
                it.ref.stored==ref.stored && it.ref.kind==ref.kind
        }
    } else host.versions.db.rawQuery(
        """SELECT 1 FROM room_turns b JOIN room_agents a ON (a.scope=b.scope OR a.scope=b.scope||'/concurrent')
            AND a.thread=b.thread JOIN turn_runs r ON r.thread=b.thread AND r.seq=b.seq AND r.job=b.job
            JOIN chat_attachments c ON c.thread=b.thread AND c.seq=b.seq
            WHERE b.scope=? AND b.origin=? AND b.job=? AND b.thread=? AND b.seq=? AND c.position=? AND c.name=? AND c.kind=?""",
        arrayOf(owner,uid,job,thread,seq.toString(),ref.position.toString(),ref.stored,ref.kind)).use { it.moveToFirst() }
}

internal fun roomDocuments(host:Main,owner:String,uid:String):List<RoomDocument> =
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
    } + workerDocuments(host,owner,uid)

// Bind a published worker attachment to the exact initiating message, not to a later
// status poll. Keep acknowledgement and model wake-up independent of file discovery.
private fun workerDocuments(host:Main,owner:String,uid:String):List<RoomDocument> {
    if (!host.access.full()) return emptyList()
    val db=host.versions.db
    return db.rawQuery(
        """SELECT o.thread,o.job,c.position,c.name,c.kind,o.source,o.origin,b.thread
           FROM room_turns b JOIN room_agents a ON a.thread=b.thread
             AND (a.scope=b.scope OR a.scope=b.scope||'/concurrent')
           JOIN turn_runs f ON f.thread=b.thread AND f.seq=b.seq AND f.job=b.job
           JOIN room_orders o ON o.room=b.scope AND o.state='accepted'
             AND o.origin>=b.origin||'/' AND o.origin<b.origin||'0'
           JOIN turns t ON t.thread=o.thread AND t.seq=1 AND t.role='user' AND t.body=o.goal
           JOIN turn_runs r ON r.thread=o.thread AND r.seq=1 AND r.job=o.job
           JOIN chat_attachments c ON c.thread=r.thread AND c.seq=r.seq
           WHERE b.scope=? AND b.origin=? AND c.position>=6 AND c.name LIKE 'delivery.%'
             AND NOT EXISTS(SELECT 1 FROM room_revisions v WHERE v.previous=o.job)
           ORDER BY o.rowid,c.position""",arrayOf(owner,uid)).use { c ->
        buildList {
            while(c.moveToNext()) {
                val source=try { org.json.JSONObject(c.getString(5)) } catch(_:org.json.JSONException){ continue }
                val slot=source.optString("slot")
                if (slot.isBlank() || source.optString("sourceUid")!=uid ||
                    source.optString("thread")!=c.getString(7) || c.getString(6)!="$uid/$slot") continue
                val ref=Attachments.Ref(c.getInt(2),c.getString(3),c.getString(4))
                if(ref.isDocument())add(RoomDocument(owner,uid,c.getString(1),c.getString(0),1,ref,true))
            }
        }
    }
}

internal fun RoomDocument.matchesMount(host:Main,target:String,result:Boolean):Boolean =
    host.versions.db.rawQuery("""SELECT u.startMount FROM room_turns b
        JOIN turns u ON u.thread=b.thread AND u.seq=b.seq AND u.startJob=b.job AND u.role='user'
        WHERE b.scope=? AND b.origin=?""",arrayOf(owner,uid)).use {
        it.moveToFirst() && (if(it.isNull(0)) !result else it.getString(0)==target)
    }
