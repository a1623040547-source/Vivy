package app.vivy.android

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONObject
import java.io.*
import java.security.MessageDigest
import java.util.UUID
import kotlin.concurrent.thread

internal open class ImageActions:SkillModule {
    override val id="image_studio"
    override val actions=setOf("generate","inspect")

    private val jobs=mutableMapOf<String,SkillGuide.ImageRequest>()
    protected val modelId=Regex("[a-zA-Z0-9._:/-]{1,120}")
    protected fun preferences(host:Main)=host.getSharedPreferences(id,0)
    protected fun model(host:Main)=preferences(host).getString("model",null)?:"gpt-image-1"

    override fun cancel(thread:String) {
        val job=jobs.remove(thread)?:return
        job.stop()
    }

    protected fun directory(host:Main,owner:String,path:String):File {
        val session=NativeCodex.chatDirectory(host,owner)
        val base=File(host.noBackupFilesDir.canonicalFile,"codex/"+session.name+"/media/"+EnvironmentStore.hash(path))
        check(base.absoluteFile==base.canonicalFile)
        return base
    }
    protected fun digest(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString(""){"%02x".format(it)}
    protected fun inspect(root:File,key:String):JSONObject {
        require(UUID.fromString(key).toString()==key)
        val png=File(root,"$key.png")
        val info=File(root,"$key.json")
        check(info.canonicalFile==info && png.canonicalFile==png && info.length() in 1..4096)
        val meta=JSONObject(info.readText())
        check(png.length() in 1..12582912 && meta.getString("sha256")==digest(png.readBytes()))
        return meta.put("path",png.path)
    }
    protected fun preview(bytes:ByteArray):Pair<Bitmap,JSONObject> {
        val opts=BitmapFactory.Options().apply{inJustDecodeBounds=true}
        BitmapFactory.decodeByteArray(bytes,0,bytes.size,opts)
        val w=opts.outWidth
        val h=opts.outHeight
        require(opts.outMimeType=="image/png" && w in 1..4096 && h in 1..4096)
        opts.inJustDecodeBounds=false
        opts.inSampleSize=1
        while(maxOf(w,h)>320*opts.inSampleSize)opts.inSampleSize*=2
        val bitmap=BitmapFactory.decodeByteArray(bytes,0,bytes.size,opts)?:error("decode")
        return bitmap to JSONObject().put("width",w).put("height",h)
    }
    override fun execute(guide:SkillGuide,request:JSONObject) {
        val host=guide.host
        val owner=host.thread
        val seq=guide.messageSeq
        val path=guide.workspacePath
        val create=request.optString("action")=="generate"
        val prompt=request.optString("prompt").trim()
        val selected=request.optString("model").ifBlank{model(host)}
        if(create && (prompt.isBlank() || !modelId.matches(selected)))return guide.fail("invalid")
        fun run() {
            if(owner in jobs)return guide.fail("busy")
            val job=guide.imageRequest()
            jobs[owner]=job
            guide.phase(if(create)"image_generate" else "image_inspect")
            thread {
                var ref:Attachments.Ref?=null
                var stage="directory"
                val result=try {
                    val root=directory(host,owner,path)
                    if(!create) JSONObject().put("ok",true).put("data",inspect(root,request.getString("id")))
                    else {
                        stage="provider"
                        val raw=job.generate(prompt,selected)
                        check(!job.cancelled)
                        stage="decode"
                        val (image,meta)=preview(raw)
                        val thumb=ByteArrayOutputStream().use{check(image.compress(Bitmap.CompressFormat.JPEG,90,it));it.toByteArray()}
                        image.recycle()
                        val key=UUID.randomUUID().toString()
                        meta.put("id",key).put("model",selected).put("created",System.currentTimeMillis())
                            .put("bytes",raw.size).put("sha256",digest(raw))
                        stage="storage"
                        check(!job.cancelled && (root.mkdirs() || root.isDirectory))
                        val png=File(root,"$key.png")
                        val info=File(root,"$key.json")
                        try {
                            check(png.createNewFile())
                            png.writeBytes(raw)
                            check(info.createNewFile())
                            info.writeText(meta.toString())
                            val data=inspect(root,key)
                            check(!job.cancelled)
                            ref=host.attachments.generated(owner,seq,"$key.png",thumb)
                            JSONObject().put("ok",true).put("status","saved").put("verified",true)
                                .put("id",key).put("data",data)
                        } catch(e:Exception){png.delete();info.delete();throw e}
                    }
                } catch(e:ModelFailure){
                    SkillSpace.failure(if(e.http>0)"api" else e.code).put("http",e.http)
                } catch(_:java.net.SocketTimeoutException){SkillSpace.failure("timeout")}
                catch(e:Exception){
                    val cause=when(e) {
                        is javax.net.ssl.SSLException -> "tls"
                        is java.io.IOException -> "io"
                        is IllegalStateException -> "state"
                        is IllegalArgumentException -> "format"
                        is org.json.JSONException -> "response"
                        else -> "unknown"
                    }
                    SkillSpace.failure(if(!create)"not_found" else "unconfirmed")
                        .put("data",JSONObject().put("stage",stage).put("reason",cause))
                }
                host.runOnUiThread {
                    if(jobs[owner]===job){
                        jobs.remove(owner)
                        if(guide.current()){
                            ref?.let(guide::present)
                            guide.finish(result)
                        }
                    }
                }
            }
        }
        if(!create)run() else guide.confirm(guide.t("Generate an image?","生成一张图片？"),
            guide.t("Send the description to $selected. Provider charges may apply.","将描述发送给 $selected，提供方可能收费。"),guide.t("Generate","生成")){run()}
    }


    protected fun recent(host:Main,owner:String,path:String)=directory(host,owner,path).listFiles()
        .orEmpty().filter{it.extension=="json"}.sortedByDescending{it.lastModified()}.take(6).map{it.nameWithoutExtension}
    protected fun picture(host:Main,owner:String,path:String,key:String):Pair<Bitmap,JSONObject> {
        val info=inspect(directory(host,owner,path),key)
        return preview(File(info.getString("path")).readBytes()).first to info
    }
}
