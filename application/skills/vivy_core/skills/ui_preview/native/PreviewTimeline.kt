package app.vivy.android

import android.graphics.*
import android.os.SystemClock.uptimeMillis
import android.os.SystemClock.elapsedRealtimeNanos
import android.os.Debug
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.*
import org.json.*
import kotlin.math.*

/** Bounded software snapshots of this Compose surface only, never a screen projection. */
internal class PreviewTimeline(
    private val view:ComposeView, private val density:Float, private val index:Int,
    private val spec:JSONObject, private val metrics:JSONObject
) {
    private val tag=spec.getString("tag").also { require(it.isNotBlank() && it.length<=96) }
    private val budget=(if(spec.has("frames")) spec.getInt("frames") else 60).also { require(it in 4..96) }
    private val windows=spec.optString("surface")=="compose_windows"
    private val images=spec.optBoolean("images",false).also {
        require(!windows || !it) { "Window traces use semantics only. Omit images." }
    }
    val observeMs=spec.optInt("observeMs",0).also { require(it in 0..1000) }
    private var maxWindows=0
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
        .put("surface",if(windows)"compose_windows" else "compose_only").put("display",display.displayId).put("clock","uptime_ms")
        .put("images",images).put("bitmapBytes",sheet?.allocationByteCount ?: 0)
        .apply { if(images)put("tilePx",JSONArray(listOf(w,h))).put("columns",columns) }
        .put("roiPx",JSONArray(listOf(region.left,region.top,region.right,region.bottom)))
        .put("events",events)

    companion object {
        // Only this render's non-default virtual display. Never enumerate another display's nodes.
        fun extraWindows(view:ComposeView):List<View> {
            val display=checkNotNull(view.display)
            check(display.displayId!=android.view.Display.DEFAULT_DISPLAY)
            return WindowInspector.getGlobalWindowViews().filter {
                it !== view.rootView && it.display?.displayId==display.displayId && it.isShown
            }
        }

        fun visitWindow(window:View, visit:(View,SemanticsNode)->Unit):Boolean {
            var found=false
            fun collect(v:View) {
                if(!v.isShown)return
                if(v is RootForTest) {
                    found=true
                    visit(v,v.semanticsOwner.rootSemanticsNode)
                } else if(v is ViewGroup) {
                    for(i in 0 until v.childCount)collect(v.getChildAt(i))
                }
            }
            collect(window)
            return found
        }
    }

    fun mark(name:String) {
        events.put(JSONObject().put("event",name).put("ms",uptimeMillis()-time).put("samples",audit.count))
    }

    private fun sample() {
        val start=elapsedRealtimeNanos()
        val cpu=Debug.threadCpuTimeNanos()
        val now=uptimeMillis()
        val extras=extraWindows(view)
        if(!windows && extras.isNotEmpty())audit.incomplete("extra_window")
        maxWindows=maxOf(maxWindows,extras.size)
        var hits=0
        var x=0.0
        var y=0.0
        val item=JSONObject().put("ms",now-time).put("dtMs",now-previous)
        previous=now
        var dx=0
        var dy=0
        fun visit(n:SemanticsNode) {
            if(n.config.getOrNull(SemanticsProperties.TestTag)==tag) {
                val b=n.boundsInRoot.translate(dx.toFloat(),dy.toFloat()).intersect(
                    androidx.compose.ui.geometry.Rect(0f,0f,view.width.toFloat(),view.height.toFloat()))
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
        if(windows) {
            if(hits>0)audit.incomplete("window_tag_on_main")
            item.put("extraWindows",extras.size)
            for(window in extras) {
                if(!visitWindow(window) { root,node ->
                    val location=IntArray(2)
                    root.getLocationOnScreen(location)
                    dx=location[0]
                    dy=location[1]
                    visit(node)
                })audit.incomplete("unsupported_window")
            }
        }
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
        if(!windows && spec.optString("surface")!="compose") audit.incomplete("unsupported_surface")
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
        report.put("maxExtraWindows",maxWindows).put("observeMs",observeMs).put("verdict",verdict).put("count",audit.count).put("estimatedMissed",audit.missed)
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

    fun export(save:(Bitmap?,JSONObject,JSONArray)->Unit) {
        try { save(sheet,report,samples) } finally { sheet?.recycle() }
    }
}
