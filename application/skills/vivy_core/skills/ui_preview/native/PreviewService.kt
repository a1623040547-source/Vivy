package app.vivy.android

import android.app.Service
import android.content.Intent
import android.graphics.Bitmap
import android.os.*
import android.os.SystemClock.elapsedRealtime
import android.content.res.Configuration
import android.content.res.loader.*
import dalvik.system.DelegateLastClassLoader
import org.json.JSONObject
import java.io.File
import kotlin.concurrent.thread

/** Bound for one render. Control stays responsive even if a project's composable hangs. */
class PreviewService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private val control = HandlerThread("preview-control").apply { start() }
    private val display = PreviewDisplay()
    @Volatile private var compiler: PreviewCompiler? = null
    @Volatile private var closed = false
    private lateinit var working: File
    private lateinit var receiver: ResultReceiver
    private var resourcesLoader: ResourcesLoader? = null
    private var provider: ResourcesProvider? = null
    private var renderContext: android.content.Context? = null
    @Volatile private var metrics: PreviewMetrics? = null
    private val terminal = java.util.concurrent.atomic.AtomicBoolean()

    private val commands: Handler = Handler(control.looper) {
        commandsTimeout()
        compiler?.cancel()
        main.post { close() }
        true
    }
    private fun commandsTimeout() { commands.postDelayed({ terminate() },1500) }
    @Suppress("DEPRECATION")
    override fun onBind(intent: Intent): IBinder? {
        if (Build.VERSION.SDK_INT < 30 || ::working.isInitialized) return null
        val token = intent.action ?: return null
        require(token.matches(Regex("[0-9a-f-]{36}")))
        receiver = intent.getParcelableExtra("response") ?: return null
        working = File(cacheDir,"ui-preview/$token")
        check(android.app.Application.getProcessName() == "$packageName:preview")
        // A stuck composition cannot run lifecycle callbacks. Reap only this worker.
        commands.postDelayed({ terminate() }, 130000)
        thread(name="preview-compile") {
            try {
                java.io.RandomAccessFile(File(working.parentFile,"preview.lock"),"rw").use { file ->
                    val lock = file.channel.tryLock() ?: error("Previous preview still running")
                    lock.use { prepare() }
                }
            } catch (t: Throwable) { failed(t) }
        }
        return Messenger(commands).binder
    }
    @androidx.annotation.RequiresApi(30)
    private fun prepare() {
        val file=File(working,"input")
        val input=JSONObject(file.readText())
        file.delete()
        val dir=File(working.parentFile,"cache")
        val engine=PreviewCompiler(this,dir)
        compiler=engine
        if (closed) return
        val options=PreviewFixture.options(input)
        val fixture=if(options?.has("faults")==true) PreviewFixture(options.getJSONArray("faults"), ModelStreamFixture()) else null
        val sample=options?.optBoolean("sample")==true
        val meta=engine.prepare(input)
        val started=elapsedRealtime()
        val loader=DelegateLastClassLoader(File(dir,"preview.dex").path,classLoader)
        val entry=loader.loadClass("app.vivy.preview.Entry").getConstructor().newInstance()
        if(fixture!=null) entry.javaClass.getMethod("bind",java.util.function.Function::class.java).invoke(entry,fixture)
        fun finishCase():Boolean {
            metrics?.let { meta.put("sample",it.finish()); metrics=null }
            val report=fixture?.report() ?: return true
            meta.put("fixture",report)
            return report.getBoolean("matched")
        }
        if(input.has("function")) {
            if(sample) metrics=PreviewMetrics(false)
            val payload=input.optJSONObject("data")?.toString() ?: "{}"
            val returned=try {
                entry.javaClass.getMethod("runCase",String::class.java).invoke(entry,payload)==true
            } catch (error:java.lang.reflect.InvocationTargetException) {
                if(options==null) throw error
                meta.put("exception",error.targetException.javaClass.name)
                false
            }
            val passed=finishCase() && returned
            meta.put("passed",passed).put("function",input.getString("function")).put("run_ms",elapsedRealtime()-started)
            complete(JSONObject().put("ok",passed).put("data",meta).also {
                if(!passed) it.put("code","check_failed").put("error","check_failed")
            })
            return
        }
        val config=Configuration(resources.configuration).apply {
            fontScale=input.optDouble("font",fontScale.toDouble()).toFloat()
            screenWidthDp=input.optInt("width",screenWidthDp)
            screenHeightDp=input.optInt("height",screenHeightDp)
            require(fontScale in 0.5f..3f && screenWidthDp in 64..1440 && screenHeightDp in 64..1800)
        }
        val provider=ParcelFileDescriptor.open(File(dir,"resources.apk"),ParcelFileDescriptor.MODE_READ_ONLY).use { ResourcesProvider.loadFromApk(it) }
        main.post {
            if(closed) { provider.close(); return@post }
            try {
                this.provider=provider
                val box=display.open(this,config)
                val ctx=box.context.createConfigurationContext(config)
                renderContext=ctx
                val loader=ResourcesLoader()
                resourcesLoader=loader
                loader.addProvider(provider)
                ctx.resources.addLoaders(loader)
                meta.put("load_ms",elapsedRealtime()-started)
                val begin=elapsedRealtime()
                if(sample) metrics=PreviewMetrics(true)
                PreviewFrame.mount(box,ctx,config,entry,input.getInt("ink"),input.optJSONObject("hostPalette"),input.optJSONObject("data"),meta,input.optJSONArray("steps"),::failed) { bitmap,timeline ->
                    val matched=finishCase()
                    meta.put("render_ms",elapsedRealtime()-begin)
                    thread(name="preview-image") {
                        try {
                            timeline?.export { image,report,samples -> saveTimeline(image,report,samples) }
                            File(working,"frame.png").outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG,100,it)) }

                            meta.put("capture_ms",elapsedRealtime()-begin-meta.getLong("render_ms"))
                            val receipt=JSONObject().put("ok",matched && !meta.has("failedStep")).put("data",meta)
                            if(!matched || meta.has("failedStep")) {
                                val code=if(meta.optJSONObject("timeline")?.optString("verdict")=="inconclusive")
                                    "inconclusive" else "check_failed"
                                receipt.put("code",code).put("error",code)
                            }
                            complete(receipt)
                        } catch(t:Throwable){ failed(t) } finally { bitmap.recycle() }
                    }
                }
            } catch(t:Throwable){ failed(t) }
        }
    }
    private fun saveTimeline(sheet:Bitmap?,report:JSONObject,samples:org.json.JSONArray) {
        sheet?.let { bitmap ->
            val file=File(working,"timeline.png")
            file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG,100,it)) }
            report.put("sheetBytes",file.length())
        }
        val file=File(working,"timeline.json")
        file.writeText(JSONObject(report.toString()).put("frames",samples).toString())
        report.put("indexBytes",file.length())
    }

    private fun failed(t: Throwable) {
        complete(JSONObject().put("ok",false).put("code","invalid").put("data",JSONObject()
            .put("stale",true).put("diagnostic",(t.cause?:t).toString().take(1500))))
    }
    private fun complete(out: JSONObject) {
        if (!terminal.compareAndSet(false,true)) return
        thread(name="preview-receipt") {
            val ok = runCatching { File(working,"result").writeText(out.toString()) }.isSuccess
            main.post {
                if (!closed) {
                    close()
                    receiver.send(if(ok) 1 else 0,null)
                }
            }
        }
    }
    private fun close() {
        if(closed) return
        closed=true
        compiler?.cancel()
        metrics?.close()
        display.close()
        if (Build.VERSION.SDK_INT >= 30) releaseResources()
    }
    @androidx.annotation.RequiresApi(30)
    private fun releaseResources() {
        resourcesLoader?.let { loader ->
            runCatching { renderContext?.resources?.removeLoaders(loader) }
            runCatching { loader.clearProviders() }
        }
        runCatching { provider?.close() }
    }
    private fun terminate() {
        compiler?.cancel()
        if (android.app.Application.getProcessName() == "$packageName:preview")
            android.os.Process.killProcess(android.os.Process.myPid())
    }
    override fun onDestroy() {
        close()
        super.onDestroy()
        terminate()
    }
}
