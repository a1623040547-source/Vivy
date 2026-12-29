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
    @Synchronized private fun item(h:Main,owner:String,id:String,claim:Boolean=false):JSONObject{
        val dir=folder(h,id)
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
        item(h,owner,id)
        val dir=folder(h,id)
        return if(discard)dir.deleteRecursively() else File(dir,"ack").let{it.exists() || it.createNewFile()}
    }
    fun bind(h:Main,owner:String,id:String):List<AttachmentFiles.Item>{
        val files=item(h,owner,id).getJSONArray("attachments")
        return List(files.length()){ n->
            val row=files.getJSONObject(n)
            val sha=row.getString("sha256")
            require(sha.matches(Regex("[a-f0-9]{64}")))
            val source=File(folder(h,id),sha)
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
