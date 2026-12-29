package app.vivy.android

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import java.nio.ByteBuffer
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
    override fun cancel(thread:String) {
        val job=jobs.remove(thread)?:return
        job.stop()
    }

    private fun directory(host:Main,owner:String,path:String):File {
        val base=File(AttachmentFiles(host).mediaRoot(owner),EnvironmentStore.hash(path))
        check(base.absoluteFile==base.canonicalFile)
        return base
    }
    private fun digest(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString(""){"%02x".format(it)}
    private fun inspect(root:File,key:String):JSONObject {
        require(UUID.fromString(key).toString()==key)
        val info=File(root,"$key.json")
        check(info.canonicalFile==info && info.isFile && info.length() in 1..4096)
        val meta=JSONObject(info.readText())
        val format=ImageGeneration.Format.named(meta.optString("format","png"))
        val original=File(root,"$key.${format.extension}")
        check(original.canonicalFile==original && original.isFile && original.length() in 1L..ImageGeneration.MAX_IMAGE.toLong())
        val bytes=original.readBytes()
        check(meta.getString("id")==key && meta.getLong("bytes")==bytes.size.toLong() &&
            meta.getString("sha256")==digest(bytes) && ImageGeneration.identify(bytes)==format &&
            meta.optString("mime",format.mime)==format.mime)
        return meta.put("format",format.format).put("mime",format.mime).put("path",original.path)
    }
    private fun preview(bytes:ByteArray,format:ImageGeneration.Format):Pair<Bitmap,JSONObject> {
        val meta=JSONObject().put("format",format.format).put("mime",format.mime)
        val bitmap=ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder,info,_ ->
            val w=info.size.width
            val h=info.size.height
            require(!info.isAnimated && info.mimeType==format.mime && w in 1..4096 && h in 1..4096)
            meta.put("width",w).put("height",h)
            decoder.allocator=ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetSampleSize((maxOf(w,h)+319)/320)
            decoder.setOnPartialImageListener { false }
        }
        return bitmap to meta
    }
    override fun execute(guide:SkillGuide,request:JSONObject) {
        val host=guide.host
        val owner=host.thread
        val seq=guide.messageSeq
        val path=guide.workspacePath
        val create=request.optString("action")=="generate"
        val prompt=request.optString("prompt").trim()
        val selected=if(create) request.optString("model").ifBlank{guide.defaultImageModel()} else ""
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
                        val format=ImageGeneration.identify(raw)
                        val (image,meta)=preview(raw,format)
                        val thumb=try {
                            ByteArrayOutputStream().use{check(image.compress(Bitmap.CompressFormat.JPEG,90,it));it.toByteArray()}
                        }finally{image.recycle()}
                        val key=UUID.randomUUID().toString()
                        meta.put("id",key).put("model",selected).put("created",System.currentTimeMillis())
                            .put("bytes",raw.size).put("sha256",digest(raw))
                        stage="storage"
                        check(!job.cancelled && (root.mkdirs() || root.isDirectory))
                        val original=File(root,"$key.${format.extension}")
                        val info=File(root,"$key.json")
                        try {
                            check(original.createNewFile())
                            original.writeBytes(raw)
                            check(info.createNewFile())
                            info.writeText(meta.toString())
                            val data=inspect(root,key)
                            check(!job.cancelled)
                            ref=host.attachments.generated(owner,seq,original.name,thumb)
                            JSONObject().put("ok",true).put("status","saved").put("verified",true)
                                .put("id",key).put("data",data)
                        } catch(e:Exception){original.delete();info.delete();throw e}
                    }
                } catch(e:ImageGeneration.Unconfirmed){
                    SkillSpace.failure(if(create)"unconfirmed" else "not_found").put("http",e.http)
                        .put("data",JSONObject().put("stage","provider").put("reason",e.message))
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
}
