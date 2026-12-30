package app.vivy.android

import android.content.Context
import android.content.res.Configuration
import android.graphics.*
import android.os.SystemClock.uptimeMillis
import android.view.ViewTreeObserver
import android.view.MotionEvent
import android.view.InputDevice
import android.widget.FrameLayout
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.*
import androidx.compose.ui.node.RootForTest
import androidx.core.view.doOnPreDraw
import org.json.*
import kotlin.math.roundToInt

internal object PreviewFrame {
    fun mount(host:FrameLayout, ctx:Context, config:Configuration, entry:Any, ink:Int, palette:JSONObject?, data:JSONObject?, metrics:JSONObject, steps:JSONArray?, fail:(Throwable)->Unit, capture:(Bitmap,PreviewTimeline?)->Unit) {
        val density=ctx.resources.displayMetrics.density
        val width=(config.screenWidthDp*density).roundToInt()
        val height=(config.screenHeightDp*density).roundToInt()
        require(width.toLong()*height<=12000000)
        val view=ComposeView(ctx)
        view.setBackgroundColor(palette?.getInt("surface") ?: Color.WHITE)
        val scheme=palette?.let { pageScheme(ink,it.getInt("surface"),it.getInt("accent")) }
        entry.javaClass.getMethod("show",ComposeView::class.java,String::class.java,Int::class.javaPrimitiveType,androidx.compose.material3.ColorScheme::class.java).invoke(entry,view,data?.toString()?:"{}",ink,scheme)
        host.addView(view,FrameLayout.LayoutParams(width,height))
        val count=steps?.length() ?: 0
        require(count<=16)
        require((0 until count).count { steps?.optJSONObject(it)?.has("timeline")==true }<=1) { "Trace one action per render" }
        var timeline:PreviewTimeline?=null
        val receipts=JSONArray()
        fun snapshot(nodes:JSONArray) {
            metrics.put("width",view.width).put("height",view.height).put("density",density.toDouble())
                .put("font",config.fontScale.toDouble()).put("nodes",nodes).put("steps",receipts)
                .put("renderer","private_display")
            val image=Bitmap.createBitmap(view.width,view.height,Bitmap.Config.ARGB_8888)
            view.draw(Canvas(image))
            capture(image,timeline)
        }
        fun frame(index:Int, stop:Boolean=false) {
            try {
                check(view.width==width && view.height==height) { "Unexpected preview bounds" }
                val root=(view.getChildAt(0) as RootForTest).semanticsOwner.rootSemanticsNode
                val nodes=JSONArray()
                val targets=mutableListOf<SemanticsNode>()
                val step=steps?.optJSONObject(index)
                val tag=step?.optString("tag").orEmpty()
                val label=step?.optString("label").orEmpty()
                fun append(n:SemanticsNode) {
                    val c=n.config
                    val parts=c.getOrNull(SemanticsProperties.Text)?.map { it.text }
                        ?:c.getOrNull(SemanticsProperties.ContentDescription)
                    val text=parts?.joinToString(" ")
                    val id=c.getOrNull(SemanticsProperties.TestTag)
                    val b=n.boundsInRoot
                    if(!b.isEmpty && (text!=null || id!=null)) {
                        if(nodes.length()<100) nodes.put(JSONObject().put("label",text?.take(96)).put("tag",id?.take(96))
                            .put("px",JSONArray(listOf(b.left,b.top,b.right,b.bottom))))
                        if(if(tag.isNotEmpty()) tag==id else label.isNotEmpty() && (label==text || parts?.contains(label)==true)) targets.add(n)
                    }
                    n.children.forEach(::append)
                }
                append(root)
                if(step?.optJSONObject("timeline")?.optString("surface")=="compose_windows") {
                    for(window in PreviewTimeline.extraWindows(view))
                        PreviewTimeline.visitWindow(window) { _,node -> append(node) }
                }
                if(!stop && index<count) {
                    val op=requireNotNull(step).getString("action")
                    val trace=if(step.has("timeline")) {
                        require(op in setOf("tap","drag","input","scroll"))
                        PreviewTimeline(view,density,index,step.getJSONObject("timeline"),metrics).also { timeline=it }
                    } else null
                    if(trace!=null && !trace.start()) {
                        trace.finish(false)
                        return snapshot(nodes)
                    }
                    fun afterAction() {
                        trace?.mark("accepted")
                        settle(view,metrics,trace?.observeMs ?: 0) {
                            try { frame(index+1,trace?.finish(metrics.optBoolean("settle_timeout"))==false) }
                            catch(t:Throwable){fail(t)}
                        }
                    }
                    if(op=="drag") {
                        drag(view,step,density,fail) { moves ->
                            receipts.put(JSONObject().put("action",op).put("moves",moves).put("accepted",true))
                            afterAction()
                        }
                        return
                    }
                    require(op in listOf("tap","input","scroll","expect")) { "Use tap, input, scroll, drag or expect" }
                    if(op=="expect" && (tag.isNotEmpty() || label.isNotEmpty()) && targets.size!=1) {
                        // Stop at the first failed assertion, before subsequent actions can obscure it.
                        receipts.put(JSONObject().put("action",op).put("accepted",false)
                            .put("target",tag.ifEmpty{label}.take(96)).put("matches",targets.size))
                        metrics.put("diagnostic","Step $index needs one visible tag or label; found ${targets.size}. Visible: ${nodes.toString().take(720)}")
                            .put("failedStep",index)
                        return snapshot(nodes)
                    }
                    val target=targets.singleOrNull() ?: error("Step $index needs one visible tag or label; found ${targets.size}. Visible: ${nodes.toString().take(720)}")
                    val c=target.config
                    require(op=="expect" || !c.contains(SemanticsProperties.Disabled)) { "Disabled target at step $index" }
                    val accepted=when(op) {
                        "expect" -> true
                        "tap" -> c.getOrNull(SemanticsActions.OnClick)?.action?.invoke()
                        "input" -> c.getOrNull(SemanticsActions.SetText)?.action?.invoke(
                            androidx.compose.ui.text.AnnotatedString(step.getString("text").also { require(it.length<=4096) }))
                        "scroll" -> c.getOrNull(SemanticsActions.ScrollBy)?.action?.invoke(0f,
                            step.getDouble("dy").toFloat().also { require(it in -5000f..5000f) }*density)
                        else -> error("Unknown action at step $index")
                    }
                    check(accepted==true) { "Step $index ($op) was not accepted" }
                    receipts.put(JSONObject().put("action",op).put("accepted",true).put("target",tag.ifEmpty{label}.take(96)))
                    afterAction()
                    return
                }
                snapshot(nodes)
            } catch(t:Throwable) { fail(t) }
        }
        view.doOnPreDraw { settle(view,metrics) { frame(0) } }
    }

    // Only the in-process offscreen ComposeView receives this pointer stream.
    private fun drag(view:ComposeView, step:JSONObject, density:Float, fail:(Throwable)->Unit, done:(Int)->Unit) {
        fun point(key:String,limit:Int)=(step.getDouble(key).toFloat()*density).also {
            require(it>=0 && it<limit) { "$key outside preview (use dp)" }
        }
        val x=point("x",view.width)
        val y=point("y",view.height)
        val dx=point("toX",view.width)-x
        val dy=point("toY",view.height)-y
        val ms=if(step.has("durationMs")) step.getInt("durationMs") else 240
        require(ms in 64..1500 && (dx!=0f || dy!=0f)) { "Drag needs distinct points and 64..1500 ms" }
        val start=uptimeMillis()
        fun dispatch(action:Int, fraction:Float) {
            val e=MotionEvent.obtain(start,uptimeMillis(),action,x+dx*fraction,y+dy*fraction,0)
            e.source=InputDevice.SOURCE_TOUCHSCREEN
            try { check(view.dispatchTouchEvent(e)) { "Pointer not handled; check target and bounds" } }
            finally { e.recycle() }
        }
        dispatch(MotionEvent.ACTION_DOWN,0f)
        view.postOnAnimation(object:Runnable {
            var moves=0
            override fun run() {
                if(!view.isAttachedToWindow)return
                try {
                    val t=((uptimeMillis()-start).toFloat()/ms).coerceAtMost(1f)
                    dispatch(MotionEvent.ACTION_MOVE,t)
                    moves++
                    if(t<1f) view.postOnAnimation(this)
                    else {
                        dispatch(MotionEvent.ACTION_UP,1f)
                        done(moves)
                    }
                } catch(t:Throwable) { fail(t) }
            }
        })
    }

    // Wait for redraws (e.g. AnimatedVisibility) to settle without blocking either UI thread.
    // Infinite animations get a bounded sample, never a claim of a stable frame.
    private fun settle(view:ComposeView, metrics:JSONObject, observeMs:Int=0, ready:()->Unit) {
        val started=uptimeMillis()
        var last=started
        var idleFrames=0
        val observer=view.viewTreeObserver
        val draw=ViewTreeObserver.OnDrawListener { last=uptimeMillis(); idleFrames=0 }
        observer.addOnDrawListener(draw)
        view.postOnAnimation(object:Runnable {
            override fun run() {
                val now=uptimeMillis()
                // One delayed vsync (common on an asleep display) is not
                // evidence of a settled animation. Require undisturbed frame
                // opportunities as well as elapsed time since the last draw.
                idleFrames++
                val quiet=now-started>=observeMs && idleFrames>=5 && now-last>=120 && !view.isLayoutRequested
                if(view.isAttachedToWindow && !quiet && now-started<2500) {
                    view.postOnAnimation(this)
                    return
                }
                if(observer.isAlive) observer.removeOnDrawListener(draw)
                if(!view.isAttachedToWindow) return
                if(!quiet) metrics.put("settle_timeout",true)
                view.doOnPreDraw { ready() }
                view.invalidate()
            }
        })
    }
}
