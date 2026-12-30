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
    val body=Html.fromHtml(plain,Html.FROM_HTML_MODE_COMPACT).toString().trim().also { check(it.isNotEmpty()) }
    return DocumentText(body,heading)
}

// Resolve through the immutable room message. Never interpret a filename in generated prose.
internal data class RoomDocument(val owner:String,val uid:String,val job:String,val thread:String,val seq:Int,val ref:Attachments.Ref) {
    fun valid(host:Main):Boolean = host.versions.db.rawQuery(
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
    }
