package app.vivy.android

import android.content.Intent
import android.net.Uri
import android.os.CancellationSignal
import android.content.pm.PackageManager
import androidx.lifecycle.lifecycleScope
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.json.JSONArray
import org.json.JSONObject

/** Streams are copied while the receiving activity owns the temporary grant.
 * The target room claims a draft, never a command. Only a subsequent send binds imports. */
internal object RoomShares {
    private val changes=MutableStateFlow(0L)
    private fun root(h:Main)=File(h.noBackupFilesDir.canonicalFile,"room-inbox")
    private fun folder(h:Main,id:String):File{
        require(UUID.fromString(id).toString()==id)
        return File(root(h),id).also{check(it.canonicalFile==it.absoluteFile)}
    }
    fun receive(screen:ShellActivity,intent:Intent?) {
        if(intent==null || intent.action !in listOf(Intent.ACTION_SEND,Intent.ACTION_SEND_MULTIPLE))return
        screen.intent=Intent()
        val host=screen.host
        screen.lifecycleScope.launch {
            var phase="ready"
            try {
                withTimeout(20000){while(host.live?.checked!=true || !host.visible())delay(50)}
                phase="destination"
                val entry=host.skills.library.installed().singleOrNull {
                    it.visible && it.application && !it.portable && (host.skills.module(it.id) as? SideRoom)?.acceptsShares==true
                } ?: error("destination")
                val target=host.skills.module(entry.id) as SideRoom
                val live=host.live
                val origin=host.thread
                val project=host.space.currentProject()
                phase="identity"
                val id=UUID.randomUUID().toString()
                val dir=folder(host,id)
                val signal=CancellationSignal()
                phase="stage"
                val copy=async(Dispatchers.IO) { runCatching{stage(host,intent,dir,id,entry.id,origin,signal)} }
                try {
                    withTimeout(60000){copy.await().getOrThrow()}
                    phase="attach"
                    check(origin==host.thread && live.current() && host.visible() && project==host.space.currentProject())
                    val port=RoomPort(live,entry.id)
                    host.pages.open(entry.name,scroll=false){port.attach(it);target.Content(host,port,host.outcomes.chinese())}
                }catch(t:Throwable){
                    signal.cancel()
                    withContext(NonCancellable+Dispatchers.IO){copy.join();dir.deleteRecursively()}
                    throw t
                }
            }catch(e:Exception){
                android.util.Log.w("VivyShare",phase+" "+e.javaClass.simpleName+" "+e.stackTrace.firstOrNull()?.lineNumber)
                if(!screen.isDestroyed)host.message(if(host.outcomes.chinese())"无法接收分享，请检查文件授权和目标应用。" else "Could not import this share. Check file access and the destination.")
            }
        }
    }
    @Suppress("DEPRECATION")
    private fun stage(h:Main,i:Intent,dir:File,id:String,target:String,origin:String,signal:CancellationSignal){
        val clips=i.clipData
        val text=(i.getCharSequenceExtra(Intent.EXTRA_TEXT) ?: clips?.takeIf{it.itemCount>0}?.getItemAt(0)?.text)?.toString().orEmpty()
        val uris=linkedSetOf<Uri>()
        if(i.action==Intent.ACTION_SEND_MULTIPLE)uris.addAll(i.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty())
        else i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)?.let{uris.add(it)}
        if(clips!=null)for(k in 0 until clips.itemCount)clips.getItemAt(k).uri?.let{uris.add(it)}
        require(text.isNotBlank() || uris.isNotEmpty())
        require(uris.size+(if(text.length>1600)1 else 0)<=AttachmentFiles.MAX_ITEMS)
        check(dir.mkdirs())
        val files=JSONArray()
        fun add(name:String,mime:String,size:Long,sha:String,format:String){
            files.put(JSONObject().put("name",name).put("mime",mime).put("size",size)
                .put("sha256",sha).put("format",format).put("ref",id+"/"+files.length()))
        }
        if(text.length>1600){
            val bytes=text.toByteArray()
            val hash=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it)}
            File(dir,hash).apply{writeBytes(bytes);check(setReadOnly())}
            add("shared.txt","text/plain",bytes.size.toLong(),hash,"TXT")
        }
        for(uri in uris){
            require(uri.scheme=="content" && uri.authority?.contains('@')==false)
            require(i.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION!=0)
            require(h.checkUriPermission(uri,android.os.Process.myPid(),android.os.Process.myUid(),Intent.FLAG_GRANT_READ_URI_PERMISSION)==PackageManager.PERMISSION_GRANTED)
            require(clips!=null && (0 until clips.itemCount).any{clips.getItemAt(it).uri==uri})
            val provider=checkNotNull(h.packageManager.resolveContentProvider(uri.authority!!,0))
            require(provider.applicationInfo.uid!=android.os.Process.myUid())
            val item=AttachmentFiles(h).read(id,uri,false,signal,dir){_,_->}
            add(item.name,item.mime,item.size,item.sha,item.type)
        }
        val data=JSONObject().put("id",id).put("target",target).put("text",text.takeIf{it.length<=1600}.orEmpty())
            .put("attachments",files).put("source","android.share").put("origin",origin)
        val staged=File(dir,"item.tmp")
        staged.writeText(data.toString())
        check(staged.renameTo(File(dir,"item")))
    }
    // Picker drafts are addressed by owner, never by the ordinary chat or the share inbox.
    // Each edit rotates the id so a stale send cannot pick up different files.
    private val revisions=MutableStateFlow(0L)
    private fun picked(h:Main,owner:String):File {
        val name=UUID.nameUUIDFromBytes(owner.toByteArray()).toString()
        val dir=File(h.noBackupFilesDir.canonicalFile,"room-drafts/$name")
        check(dir.canonicalFile==dir.absoluteFile)
        return dir
    }
    private fun source(h:Main,owner:String,id:String):File =
        folder(h,id).takeIf{it.isDirectory} ?: picked(h,owner)

    @Synchronized private fun readDraft(h:Main,owner:String):JSONObject? {
        val file=File(picked(h,owner),"item")
        if(!file.isFile)return null
        val data=JSONObject(file.readText())
        check(data.getString("owner")==owner)
        // If a window closed between the message transaction and cleanup, verify
        // this exact admission before retiring the draft. Never infer success from a launch.
        val uid=data.optString("admission")
        if(uid.isNotEmpty()){
            val records=sent(h,owner,uid)
            val files=data.getJSONArray("attachments")
            if(records.isNotEmpty() && records.size==files.length() && records.indices.all {
                    records[it].position==it && records[it].sha==files.getJSONObject(it).getString("sha256")
                }) {
                publish(picked(h,owner),owner,JSONArray())
                return null
            }
        }
        data.remove("admission")
        return data
    }
    fun draft(h:Main,owner:String)=revisions.map { readDraft(h,owner) }.flowOn(Dispatchers.IO)

    private fun publish(dir:File,owner:String,files:JSONArray) {
        val id=UUID.randomUUID().toString()
        val keep=mutableSetOf<String>()
        for(n in 0 until files.length()) {
            val row=files.getJSONObject(n)
            row.put("ref","$id/$n")
            keep.add(row.getString("sha256"))
        }
        if(files.length()==0)check(File(dir,"item").delete())
        else {
            val data=JSONObject().put("id",id).put("owner",owner).put("target",owner.substringBefore('/'))
                .put("source","android.picker").put("text","").put("attachments",files)
            val tmp=File(dir,"item.tmp")
            tmp.writeText(data.toString())
            check(tmp.renameTo(File(dir,"item")))
        }
        revisions.value++
        dir.listFiles().orEmpty().filter{it.name.matches(Regex("[a-f0-9]{64}")) && it.name !in keep}.forEach{it.delete()}
    }

    fun add(h:Main,owner:String,uris:Set<Uri>,photos:Boolean,signal:CancellationSignal){
        val prior=readDraft(h,owner)
        val files=prior?.getJSONArray("attachments") ?: JSONArray()
        AttachmentFiles.checkCount(files.length()+uris.size)
        val dir=picked(h,owner)
        check(dir.mkdirs() || dir.isDirectory)
        val stage=File(dir,UUID.randomUUID().toString())
        check(stage.mkdir())
        try {
            for(uri in uris){
                require(uri.scheme=="content" && uri.authority?.contains('@')==false)
                val file=AttachmentFiles(h).read(owner,uri,photos,signal,stage){_,_->}
                if((0 until files.length()).none { files.getJSONObject(it).getString("sha256")==file.sha })
                    files.put(JSONObject().put("name",file.name).put("mime",file.mime).put("size",file.size)
                        .put("format",file.type).put("sha256",file.sha))
            }
            synchronized(this) {
                signal.throwIfCanceled()
                check(readDraft(h,owner)?.getString("id")==prior?.getString("id"))
                for(file in stage.listFiles().orEmpty()){
                    val dest=File(dir,file.name)
                    check(dest.canonicalFile==dest && (dest.exists() || file.renameTo(dest)))
                }
                publish(dir,owner,files)
            }
        } finally {stage.deleteRecursively()}
    }
    @Synchronized fun remove(h:Main,owner:String,id:String,ref:String):Boolean {
        val draft=readDraft(h,owner) ?: return false
        if(draft.getString("id")!=id)return false
        val files=draft.getJSONArray("attachments")
        val n=(0 until files.length()).firstOrNull {files.getJSONObject(it).getString("ref")==ref} ?: return false
        files.remove(n)
        publish(picked(h,owner),owner,files)
        return true
    }

    data class Sent(val thread:String,val position:Int,val name:String,val kind:String,val sha:String)
    fun sent(h:Main,owner:String,uid:String):List<Sent> {
        val files=mutableListOf<Sent>()
        h.versions.db.rawQuery("""SELECT b.thread,c.position,c.name,c.kind,i.sha
            FROM room_turns b JOIN room_agents a ON a.thread=b.thread
            JOIN chat_attachments c ON c.thread=b.thread AND c.seq=b.seq
            JOIN imports i ON i.thread=c.thread AND i.seq=c.seq AND i.position=c.position
            WHERE b.scope=? AND b.origin=? AND (a.scope=b.scope OR a.scope=b.scope||'/concurrent')
            AND c.position BETWEEN 0 AND 5 ORDER BY c.position""",arrayOf(owner,uid)).use { rows ->
            while(rows.moveToNext())files.add(Sent(rows.getString(0),rows.getInt(1),rows.getString(2),
                rows.getString(3),rows.getString(4)))
        }
        return files
    }
    fun sentFile(h:Main,owner:String,uid:String,entry:Sent):File {
        check(entry in sent(h,owner,uid) && entry.sha.matches(Regex("[a-f0-9]{64}")))
        val file=File(AttachmentFiles(h).root(entry.thread),entry.sha)
        check(file.canonicalFile==file && file.isFile)
        return file
    }
    fun sentThumb(h:Main,owner:String,uid:String,entry:Sent):android.graphics.Bitmap? =
        when(entry.kind) {
            "IMAGE" -> AttachmentFiles(h).decode(sentFile(h,owner,uid,entry),256)
            "VIDEO" -> ChatArtifacts.poster(sentFile(h,owner,uid,entry))
            else -> null
        }
    fun thumbnail(h:Main,owner:String,id:String,ref:String,kind:String):android.graphics.Bitmap? =
        when(kind){
            "IMAGE" -> AttachmentFiles(h).decode(preview(h,owner,id,ref),256)
            "VIDEO" -> ChatArtifacts.poster(preview(h,owner,id,ref))
            else -> null
        }

    fun preview(h:Main,owner:String,id:String,ref:String):File {
        val files=item(h,owner,id).getJSONArray("attachments")
        val entry=(0 until files.length()).map { files.getJSONObject(it) }.single{it.getString("ref")==ref}
        val hash=entry.getString("sha256")
        check(hash.matches(Regex("[a-f0-9]{64}")))
        val file=File(source(h,owner,id),hash)
        check(file.canonicalFile==file && file.isFile && file.length()==entry.getLong("size"))
        return file
    }

    @Synchronized private fun item(h:Main,owner:String,id:String,claim:Boolean=false):JSONObject{
        val dir=source(h,owner,id)
        val f=File(dir,"item")
        val data=JSONObject(f.readText())
        check(data.getString("target")==owner.substringBefore('/') && data.getString("id")==id)
        if(claim && !data.has("owner")){
            data.put("owner",owner)
            val temp=File(dir,"assign")
            temp.writeText(data.toString())
            check(temp.renameTo(f))
        }
        check(data.getString("owner")==owner)
        return data
    }
    fun items(h:Main,owner:String,thread:String)=changes.transform<Long,JSONObject>{
        val dirs=root(h).listFiles().orEmpty().sortedBy{it.lastModified()}
        for(dir in dirs){
            if(dir.canonicalFile!=dir || !dir.isDirectory || File(dir,"ack").exists())continue
            val marker=File(dir,"item")
            if(!marker.exists()){
                if(System.currentTimeMillis()-dir.lastModified()>86400000L)dir.deleteRecursively()
                continue
            }
            val row=runCatching{
                val d=JSONObject(marker.readText())
                if(d.optString("owner")==owner || !d.has("owner") && d.optString("origin")==thread)
                    item(h,owner,dir.name,true) else null
            }.getOrNull()
            if(row!=null)emit(row)
        }
    }.flowOn(Dispatchers.IO)
    @Synchronized fun finish(h:Main,owner:String,id:String,discard:Boolean):Boolean {
        val row=item(h,owner,id)
        if(row.optString("source")=="android.picker"){
            if(!discard)return false
            publish(picked(h,owner),owner,JSONArray())
            return true
        }
        val dir=folder(h,id)
        return if(discard)dir.deleteRecursively() else File(dir,"ack").let{it.exists() || it.createNewFile()}
    }
    @Synchronized private fun claim(h:Main,owner:String,id:String,uid:String):JSONArray {
        val row=item(h,owner,id)
        if(row.optString("source")=="android.picker") {
            val dir=picked(h,owner)
            val tmp=File(dir,"item.tmp")
            tmp.writeText(row.put("admission",uid).toString())
            check(tmp.renameTo(File(dir,"item")))
        }
        return row.getJSONArray("attachments")
    }
    fun bind(h:Main,owner:String,id:String,uid:String):List<AttachmentFiles.Item>{
        val files=claim(h,owner,id,uid)
        return List(files.length()){ n->
            val row=files.getJSONObject(n)
            val sha=row.getString("sha256")
            require(sha.matches(Regex("[a-f0-9]{64}")))
            val source=preview(h,owner,id,row.getString("ref"))
            val dest=File(AttachmentFiles(h).root(h.thread),sha)
            check(source.isFile && source.length()==row.getLong("size") && dest.absoluteFile==dest.canonicalFile)
            dest.parentFile!!.mkdirs()
            if(!dest.exists()){
                val copy=File.createTempFile("room",".part",dest.parentFile!!)
                try{
                    source.inputStream().use{input->copy.outputStream().use{output->input.copyTo(output)}}
                    check(copy.length()==source.length() && copy.setReadOnly() && copy.renameTo(dest))
                }finally{copy.delete()}
            }
            check(dest.length()==source.length())
            AttachmentFiles.Item(row.getString("name"),row.getString("format"),dest,row.getString("mime"),sha,source.length(),null,0)
        }
    }
}
