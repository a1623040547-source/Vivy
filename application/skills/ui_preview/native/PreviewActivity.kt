package app.vivy.android

import android.app.Activity
import android.graphics.Bitmap
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.SystemClock.elapsedRealtime
import android.content.res.Configuration
import android.content.res.loader.*
import android.view.*
import android.widget.*
import androidx.activity.ComponentActivity
import dalvik.system.DelegateLastClassLoader
import org.json.JSONObject
import java.io.File
import kotlin.concurrent.thread

class PreviewActivity: ComponentActivity() {
    private lateinit var compiler:PreviewCompiler
    private lateinit var working:File
    private var closed=false
    override fun onCreate(state:Bundle?) {
        super.onCreate(state)
        val token=intent.getStringExtra("request")!!
        require(token.matches(Regex("[0-9a-f-]{36}")))
        working=File(cacheDir,"ui-preview/$token")
        val message=TextView(this).apply {
            text=if(resources.configuration.locales[0].language=="zh")"正在渲染原生界面…" else "Rendering Android preview…"
            gravity=Gravity.CENTER
        }
        setContentView(message)
        thread(name="preview-compile"){
            if (android.os.Build.VERSION.SDK_INT < 30) { runOnUiThread { finish() }; return@thread }
            try {
                val file=File(working,"input")
                val input=JSONObject(file.readText())
                file.delete()
                val dir=File(working.parentFile,"cache")
                compiler=PreviewCompiler(this,dir)
                val meta=java.io.RandomAccessFile(File(working.parentFile,"preview.lock"),"rw").use { file->
                    val lock=file.channel.tryLock()?:error("Previous preview still running")
                    lock.use { compiler.prepare(input) }
                }
                val started=elapsedRealtime()
                val loader=DelegateLastClassLoader(File(dir,"preview.dex").path,classLoader)
                val entry=loader.loadClass("app.vivy.preview.Entry").getConstructor().newInstance()
                val provider=ParcelFileDescriptor.open(File(dir,"resources.apk"),ParcelFileDescriptor.MODE_READ_ONLY).use { ResourcesProvider.loadFromApk(it) }
                val config=Configuration(resources.configuration).apply {
                    fontScale=input.optDouble("font",fontScale.toDouble()).toFloat()
                    screenWidthDp=input.optInt("width",screenWidthDp)
                    screenHeightDp=input.optInt("height",screenHeightDp)
                    require(fontScale in 0.5f..3f && screenWidthDp in 64..1440 && screenHeightDp in 64..1800)
                }
                val ctx=createConfigurationContext(config)
                ctx.resources.addLoaders(ResourcesLoader().apply { addProvider(provider) })
                meta.put("load_ms",elapsedRealtime()-started)
                runOnUiThread {
                    if(isDestroyed || isFinishing)return@runOnUiThread
                    try {
                        val begin=elapsedRealtime()
                        val box=FrameLayout(this)
                        setContentView(box)
                        PreviewFrame.mount(box,ctx,config,entry,input.getInt("ink"),input.optJSONObject("hostPalette"),input.optJSONObject("data"),meta) { bitmap ->
                            meta.put("render_ms",elapsedRealtime()-begin)
                            thread(name="preview-image") {
                                try {
                                    File(working,"frame.png").outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG,100,it)) }
                                    bitmap.recycle()
                                    meta.put("capture_ms",elapsedRealtime()-begin-meta.getLong("render_ms"))
                                    complete(JSONObject().put("ok",true).put("data",meta))
                                } catch(t:Exception){ failed(t) }
                            }
                        }
                    } catch(t:Throwable){ thread { failed(t) } }
                }
            }catch(t:Throwable){failed(t)}
        }
    }
    private fun failed(t:Throwable) {
        complete(JSONObject().put("ok",false).put("code","invalid").put("data",JSONObject()
            .put("stale",true).put("diagnostic",(t.cause?:t).toString().take(1500))))
    }
    private fun complete(out:JSONObject) {
        File(working,"result").writeText(out.toString())
        runOnUiThread {
            if(!closed && !isFinishing && !isDestroyed){closed=true;setResult(Activity.RESULT_OK);finish()}
        }
    }
    override fun onDestroy(){
        closed=true
        if(::compiler.isInitialized)compiler.cancel()
        super.onDestroy()
    }
}
