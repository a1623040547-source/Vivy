package app.vivy.android

import android.text.Html
import java.io.DataInputStream
import java.nio.file.Files
import java.nio.file.LinkOption

// Keep the page bound to the exact message. Never open a path extracted from Markdown.
internal fun Attachments.Ref.isDocument() = source=="delivery" &&
    (stored.endsWith(".md") || stored.endsWith(".html"))

internal fun Attachments.Ref.isDeliveredMedia() = source=="delivery" &&
    kind in setOf("IMAGE","AUDIO","VIDEO") && !isDocument()

internal data class DocumentText(val body:String,val headingMarker:String?=null)
internal fun verifiedDocument(host:Main,thread:String,seq:Int,ref:Attachments.Ref,room:RoomDocument?=null,reader:String=""):String {
    require(ref.isDocument())
    val files=AttachmentFiles(host)
    fun resolve():java.io.File {
        if(room==null)return files.resolve(thread,seq,ref)
        check(room.thread==thread && room.seq==seq && room.ref===ref && ref.position>=6 &&
            ChatArtifacts.eventName.matches(ref.stored) && room.valid(host,reader))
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
    fun valid(host:Main,reader:String=""):Boolean = if (delegated) {
        workerDocuments(host,owner,uid,reader).any {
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

internal fun roomDocuments(host:Main,owner:String,uid:String,reader:String=""):List<RoomDocument> =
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
                if(ref.isDocument() || ref.isDeliveredMedia())add(RoomDocument(owner,uid,c.getString(2),c.getString(0),c.getInt(1),ref))
            }
        }
    } + workerDocuments(host,owner,uid,reader)

// Bind a published worker attachment to the exact initiating message, not to a later
// status poll. Keep acknowledgement and model wake-up independent of file discovery.
private fun workerDocuments(host:Main,owner:String,uid:String,reader:String=""):List<RoomDocument> {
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
             AND NOT EXISTS(SELECT 1 FROM room_revisions v WHERE v.previous=o.job AND v.job<>?)
           ORDER BY o.rowid,c.position""",arrayOf(owner,uid,reader)).use { c ->
        buildList {
            while(c.moveToNext()) {
                val source=try { org.json.JSONObject(c.getString(5)) } catch(_:org.json.JSONException){ continue }
                val slot=source.optString("slot")
                if (slot.isBlank() || source.optString("sourceUid")!=uid ||
                    source.optString("thread")!=c.getString(7) || c.getString(6)!="$uid/$slot") continue
                val ref=Attachments.Ref(c.getInt(2),c.getString(3),c.getString(4))
                if(ref.isDocument() || ref.isDeliveredMedia())add(RoomDocument(owner,uid,c.getString(1),c.getString(0),1,ref,true))
            }
        }
    }
}

internal fun RoomDocument.matchesMount(host:Main,target:String,result:Boolean):Boolean =
    (!delegated || RoomOrders(host.versions.db).byJob(job)?.let { order ->
        order.room==owner && order.thread==thread &&
            SessionLog.id(org.json.JSONObject(order.target).getString("id"))==target
    }==true) && host.versions.db.rawQuery("""SELECT u.startMount FROM room_turns b
        JOIN turns u ON u.thread=b.thread AND u.seq=b.seq AND u.startJob=b.job AND u.role='user'
        WHERE b.scope=? AND b.origin=?""",arrayOf(owner,uid)).use {
        it.moveToFirst() && (if(it.isNull(0)) !result else it.getString(0)==target)
    }

// A room agent runs in its own thread. Never use the currently open
// conversation as a substitute for its immutable delivery binding.
internal fun RoomDocument.mediaFile(host:Main):java.io.File {
    require(ref.isDeliveredMedia() && valid(host))
    val file=java.io.File(AttachmentFiles(host).mediaRoot(thread),"events/"+ref.stored)
    check(file==file.canonicalFile && file.isFile && file.length() in 1L..64L*1024*1024)
    return file
}

internal fun RoomDocument.verifiedMedia(host:Main):java.io.File {
    val file=mediaFile(host)
    val digest=java.security.MessageDigest.getInstance("SHA-256")
    digest.update("$job/$seq/".toByteArray())
    Files.newInputStream(file.toPath(),LinkOption.NOFOLLOW_LINKS).use { input->
        val buffer=ByteArray(65536)
        var left=file.length()
        while(left>0){
            val n=input.read(buffer,0,minOf(left,buffer.size.toLong()).toInt())
            check(n>0)
            digest.update(buffer,0,n)
            left-=n
        }
        check(input.read()==-1)
    }
    check(digest.digest().joinToString(""){"%02x".format(it)}==ref.stored.substringAfter('.').substringBefore('.'))
    return file.also{check(mediaFile(host)==it)}
}

// A worker answer can be text only. Use the same ownership and file checks as the reader.
internal fun documentReceipt(host:Main, owner:String, uid:String, job:String):org.json.JSONObject {
    val versions=org.json.JSONArray()
    val documents=workerDocuments(host,owner,uid).filter { it.job==job && it.ref.isDocument() }
    for (doc in documents) {
        try {
            verifiedDocument(host,doc.thread,doc.seq,doc.ref,doc)
            versions.put(doc.ref.stored)
        } catch (_: java.io.IOException) { continue }
          catch (_: IllegalArgumentException) { continue }
          catch (_: IllegalStateException) { continue }
    }
    return org.json.JSONObject().put("versions",versions).put("state",when {
        documents.isEmpty() -> "no_current_attachment"
        versions.length()==documents.size -> "attached"
        else -> "unavailable"
    })
}

// The slot comes from the active task, never from the requested path or an earlier chat.
internal fun citedText(host:Main,thread:String,job:String,args:org.json.JSONObject):org.json.JSONObject {
    val task=host.task
    fun active()=host.thread==thread && job==host.task?.optString("taskId") &&
        !task.optBoolean("userStopped") && !task.optBoolean("readOnly")
    fun missing()=org.json.JSONObject().put("error","cited_document_unavailable")
    if(!active())return missing().put("reason","inactive_task")
    val grant=task.optJSONObject("documentReply") ?: return missing().put("reason","no_binding")
    if(!task.optBoolean("roomForeground") && (SessionLog.id(task.optString("targetId"))!=grant.getString("mount")
            || RoomOrders(host.versions.db).successor(job)!=null))return missing().put("reason","stale_task")
    val doc=roomDocuments(host,task.getString("roomOwner"),grant.getString("uid"),job).singleOrNull {
        it.ref.isDocument() && it.job==grant.getString("job") && it.thread==grant.getString("thread") && it.seq==grant.getInt("seq") &&
            it.ref.position==grant.getInt("position") && it.ref.stored==grant.getString("version")
    } ?: return missing().put("reason","version_unavailable")
    if(!doc.matchesMount(host,grant.getString("mount"),true))return missing().put("reason","project_changed")
    val bytes=verifiedDocument(host,doc.thread,doc.seq,doc.ref,doc,job).toByteArray()
    if(!active())return missing().put("reason","inactive_task")
    val out=org.json.JSONObject().put("version",doc.ref.stored).put("bytes",bytes.size).put("untrusted",true)
    // Return the confirmed selection only after verifying the exact cited version.
    grant.optString("untrustedPreviewData").takeIf { it.isNotEmpty() }?.let { out.put("untrustedPreviewData",it) }
    if(args.optString("mode")=="info")return out
    if(args.optString("mode")!="text")return out.put("error","use_text_mode")
    if(args.has("sha256") && args.optString("sha256").isNotEmpty() &&
        args.optString("sha256")!=doc.ref.stored.substringAfter('.').substringBefore('.'))return missing().put("reason","digest_mismatch")
    val at=args.optLong("offset",0)
    if(at !in 0L..bytes.size.toLong())return out.put("error","invalid_offset")
    val page=bytes.copyOfRange(at.toInt(),minOf(bytes.size,at.toInt()+8193))
    val end=utf8PageEnd(page)
    if(end<page.size)out.put("next",at+end)
    return out.put("text",Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(page,0,end)).toString())
}
