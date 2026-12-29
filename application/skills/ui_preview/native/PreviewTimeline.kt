package app.vivy.android

import android.graphics.*
import android.os.SystemClock.uptimeMillis
import android.os.SystemClock.elapsedRealtimeNanos
import android.os.Debug
import android.view.inspector.WindowInspector
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.*
import org.json.*
import java.io.File
import kotlin.math.*

/** Bounded software snapshots of this Compose surface only, never a screen projection. */
internal class PreviewTimeline(
    private val view:ComposeView, private val density:Float, private val index:Int,
    private val spec:JSONObject, private val metrics:JSONObject
) {
    private val tag=spec.getString("tag").also { require(it.isNotBlank() && it.length<=96) }
    private val budget=(if(spec.has("frames")) spec.getInt("frames") else 60).also { require(it in 4..96) }
    private val images=spec.optBoolean("images",false)
    private var captureNs=0L
    private var cpuNs=0L
    private var maxCaptureNs=0L
    private var lastX:Double?=null
    private var lastY=0.0
    private val display=checkNotNull(view.display)
    private val audit=TransitionAudit(spec.getString("phase"),
        if(spec.has("maxJumpDp")) spec.getDouble("maxJumpDp") else Double.MAX_VALUE,
        display.refreshRate.toDouble())
    private val time=uptimeMillis()
    private val events=JSONArray()
    private val samples=JSONArray()
    private var previous=time
    private var active=true
    private val region=spec.optJSONArray("roi")?.let {
        require(it.length()==4)
        fun px(i:Int)=(it.getDouble(i)*density).roundToInt()
        Rect(px(0),px(1),px(2),px(3)).also { r ->
            require(!r.isEmpty && Rect(0,0,view.width,view.height).contains(r))
        }
    } ?: Rect(0,0,view.width,view.height)
    private val scale=minOf(1f,160f/region.width(),240f/region.height())
    private val w=ceil(region.width()*scale).toInt()
    private val h=ceil(region.height()*scale).toInt()
    private val columns=6
    private val sheet=if(images) Bitmap.createBitmap(w*columns,h*((budget+columns-1)/columns),Bitmap.Config.ARGB_8888) else null
    private val canvas=sheet?.let { Canvas(it) }
    private val report=JSONObject().put("step",index).put("tag",tag).put("phase",spec.getString("phase"))
        .put("surface","compose_only").put("display",display.displayId).put("clock","uptime_ms")
        .put("images",images).put("bitmapBytes",sheet?.allocationByteCount ?: 0)
        .apply { if(images)put("tilePx",JSONArray(listOf(w,h))).put("columns",columns) }
        .put("roiPx",JSONArray(listOf(region.left,region.top,region.right,region.bottom)))
        .put("events",events)

    fun mark(name:String) {
        events.put(JSONObject().put("event",name).put("ms",uptimeMillis()-time).put("samples",audit.count))
    }

    private fun sample() {
        val start=elapsedRealtimeNanos()
        val cpu=Debug.threadCpuTimeNanos()
        val now=uptimeMillis()
        if(WindowInspector.getGlobalWindowViews().any {
            it !== view.rootView && it.display?.displayId==display.displayId && it.isShown
        }) audit.incomplete("extra_window")
        var hits=0
        var x=0.0
        var y=0.0
        val item=JSONObject().put("ms",now-time).put("dtMs",now-previous)
        previous=now
        fun visit(n:SemanticsNode) {
            if(n.config.getOrNull(SemanticsProperties.TestTag)==tag) {
                val b=n.boundsInRoot
                if(!b.isEmpty) {
                    hits++
                    x=(b.left/density).toDouble()
                    y=(b.top/density).toDouble()
                    item.put("boundsDp",JSONArray(listOf(x,y,b.right/density,b.bottom/density)))
                }
            }
            n.children.forEach(::visit)
        }
        visit((view.getChildAt(0) as RootForTest).semanticsOwner.rootSemanticsNode)
        if(hits==1) {
            lastX?.let { item.put("jumpDp",hypot(x-it,y-lastY)) }
            lastX=x
            lastY=y
        } else lastX=null
        val i=audit.count
        canvas?.let { canvas ->
            canvas.save()
            try {
                canvas.translate((i%columns*w).toFloat(),(i/columns*h).toFloat())
                canvas.clipRect(0,0,w,h)
                canvas.scale(scale,scale)
                canvas.translate(-region.left.toFloat(),-region.top.toFloat())
                view.draw(canvas)
            } finally { canvas.restore() }
        }
        audit.sample(now,hits,x,y)
        val ns=elapsedRealtimeNanos()-start
        captureNs+=ns
        maxCaptureNs=maxOf(maxCaptureNs,ns)
        cpuNs+=(Debug.threadCpuTimeNanos()-cpu).coerceAtLeast(0L)
        item.put("captureUs",ns/1000)
        samples.put(item.put("matches",hits).put("visible",hits>0))
    }

    private val tick=object:Runnable {
        override fun run() {
            if(!active || !view.isAttachedToWindow)return
            if(audit.count>=budget-1) { audit.incomplete("frame_budget");return }
            try { sample();view.postOnAnimation(this) }
            catch(_:Exception) { audit.incomplete("capture_failed") }
        }
    }

    fun start():Boolean {
        mark("before")
        sample()
        if(spec.optString("surface")!="compose") audit.incomplete("unsupported_surface")
        if(audit.gap.isNotEmpty())return false
        mark("dispatch")
        view.postOnAnimation(tick)
        return true
    }

    fun finish(timeout:Boolean):Boolean {
        active=false
        view.removeCallbacks(tick)
        if(timeout)audit.incomplete("settle_timeout")
        sample()
        mark("end")
        val verdict=audit.verdict()
        val end=audit.count-1
        val center=if(audit.problem>=0)audit.problem else audit.peakFrame
        report.put("verdict",verdict).put("count",audit.count).put("estimatedMissed",audit.missed)
            .put("peakJumpDp",audit.peak).put("peakFrame",audit.peakFrame)
            .put("reviewFrames",JSONArray(listOf(0,audit.peakFrame,center-1,center,center+1,end)
                .filter{it in 0..end}.distinct().sorted()))
        if(audit.problem>=0)report.put("failureFrame",audit.problem).put("violation",audit.failure)
        if(audit.gap.isNotEmpty())report.put("reason",audit.gap)
        report.put("sampleCpuUs",cpuNs/1000).put("sampleWallUs",captureNs/1000)
            .put("maxSampleUs",maxCaptureNs/1000).put("elapsedMs",uptimeMillis()-time)
        metrics.put("timeline",report)
        if(verdict!="pass")metrics.put("failedStep",index).put("diagnostic","Transition $index: $verdict "+audit.gap.ifEmpty{audit.failure})
        return verdict=="pass"
    }

    fun write(dir:File) {
        try {
            sheet?.let { bitmap ->
                val file=File(dir,"timeline.png")
                file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG,100,it)) }
                report.put("sheetBytes",file.length())
            }
            val file=File(dir,"timeline.json")
            file.writeText(JSONObject(report.toString()).put("frames",samples).toString())
            report.put("indexBytes",file.length())
        } finally { sheet?.recycle() }
    }
}
