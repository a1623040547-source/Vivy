package app.vivy.android

import android.content.Context
import android.content.res.Configuration
import android.graphics.*
import android.os.SystemClock.uptimeMillis
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.*
import androidx.compose.ui.node.RootForTest
import androidx.core.view.doOnPreDraw
import org.json.*
import kotlin.math.roundToInt

internal object PreviewFrame {
    fun mount(host:FrameLayout, ctx:Context, config:Configuration, entry:Any, ink:Int, palette:JSONObject?, data:JSONObject?, metrics:JSONObject, steps:JSONArray?, fail:(Throwable)->Unit, capture:(Bitmap)->Unit) {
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
        val receipts=JSONArray()
        fun frame(index:Int) {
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
                    val text=c.getOrNull(SemanticsProperties.Text)?.joinToString(" "){it.text}
                        ?:c.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()
                    val id=c.getOrNull(SemanticsProperties.TestTag)
                    val b=n.boundsInRoot
                    if(!b.isEmpty && (text!=null || id!=null)) {
                        if(nodes.length()<100) nodes.put(JSONObject().put("label",text?.take(96)).put("tag",id?.take(96))
                            .put("px",JSONArray(listOf(b.left,b.top,b.right,b.bottom))))
                        if(if(tag.isNotEmpty()) tag==id else label.isNotEmpty() && label==text) targets.add(n)
                    }
                    n.children.forEach(::append)
                }
                append(root)
                if(index<count) {
                    val op=requireNotNull(step).getString("action")
                    val target=targets.singleOrNull() ?: error("Step $index needs one visible target, found ${targets.size}")
                    val c=target.config
                    require(!c.contains(SemanticsProperties.Disabled)) { "Disabled target at step $index" }
                    val accepted=when(op) {
                        "tap" -> c.getOrNull(SemanticsActions.OnClick)?.action?.invoke()
                        "input" -> c.getOrNull(SemanticsActions.SetText)?.action?.invoke(
                            androidx.compose.ui.text.AnnotatedString(step.getString("text").also { require(it.length<=4096) }))
                        "scroll" -> c.getOrNull(SemanticsActions.ScrollBy)?.action?.invoke(0f,
                            step.getDouble("dy").toFloat().also { require(it in -5000f..5000f) }*density)
                        else -> error("Unknown action at step $index")
                    }
                    check(accepted==true) { "Step $index ($op) was not accepted" }
                    receipts.put(JSONObject().put("action",op).put("accepted",true).put("target",tag.ifEmpty{label}.take(96)))
                    settle(view,metrics) { frame(index+1) }
                    return
                }
                metrics.put("width",view.width).put("height",view.height).put("density",density.toDouble())
                    .put("font",config.fontScale.toDouble()).put("nodes",nodes).put("steps",receipts)
                    .put("renderer","private_display")
                val image=Bitmap.createBitmap(view.width,view.height,Bitmap.Config.ARGB_8888)
                view.draw(Canvas(image))
                capture(image)
            } catch(t:Throwable) { fail(t) }
        }
        view.doOnPreDraw { settle(view,metrics) { frame(0) } }
    }

    // Wait for redraws (e.g. AnimatedVisibility) to settle without blocking either UI thread.
    // Infinite animations get a bounded sample, never a claim of a stable frame.
    private fun settle(view:ComposeView, metrics:JSONObject, ready:()->Unit) {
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
                val quiet=idleFrames>=5 && now-last>=120 && !view.isLayoutRequested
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
