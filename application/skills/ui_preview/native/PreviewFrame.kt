package app.vivy.android

import android.content.Context
import android.content.res.Configuration
import android.graphics.*
import android.widget.FrameLayout
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.*
import androidx.compose.ui.node.RootForTest
import androidx.core.view.doOnPreDraw
import org.json.*
import kotlin.math.roundToInt

internal object PreviewFrame {
    fun mount(host:FrameLayout, ctx:Context, config:Configuration, entry:Any, ink:Int, palette:JSONObject?, data:JSONObject?, metrics:JSONObject, capture:(Bitmap)->Unit) {
        val density=ctx.resources.displayMetrics.density
        val width=(config.screenWidthDp*density).roundToInt()
        val height=(config.screenHeightDp*density).roundToInt()
        require(width.toLong()*height<=12000000)
        val view=ComposeView(ctx)
        view.setBackgroundColor(palette?.getInt("surface") ?: Color.WHITE)
        val scheme=palette?.let { pageScheme(ink,it.getInt("surface"),it.getInt("accent")) }
        entry.javaClass.getMethod("show",ComposeView::class.java,String::class.java,Int::class.javaPrimitiveType,androidx.compose.material3.ColorScheme::class.java).invoke(entry,view,data?.toString()?:"{}",ink,scheme)
        host.addView(view,FrameLayout.LayoutParams(width,height))
        view.doOnPreDraw {
            val image=Bitmap.createBitmap(view.width,view.height,Bitmap.Config.ARGB_8888)
            view.draw(Canvas(image))
            val nodes=JSONArray()
            fun append(n:SemanticsNode){
                if(nodes.length()>=100)return
                val text=n.config.getOrNull(SemanticsProperties.Text)?.joinToString(" "){it.text}
                    ?:n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString()
                val b=n.boundsInRoot
                if(text!=null)nodes.put(JSONObject().put("label",text.take(96)).put("px",JSONArray(listOf(b.left,b.top,b.right,b.bottom))))
                n.children.forEach(::append)
            }
            (view.getChildAt(0) as? RootForTest)?.semanticsOwner?.rootSemanticsNode?.let(::append)
            metrics.put("width",view.width).put("height",view.height).put("density",density.toDouble()).put("font",config.fontScale.toDouble()).put("nodes",nodes)
            capture(image)
        }
    }
}
