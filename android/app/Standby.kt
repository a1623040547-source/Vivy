package app.vivy.android

import android.graphics.Color
import android.view.*
import android.widget.*
import androidx.core.view.*

/** A dim window, never a replacement for locking Android. Keep normal display timeout. */
internal class Standby(private val host:Main) {
    private var shade:TextView?=null
    private var previous=-1f
    private var bars=0
    private var accessibility=0
    fun enter(){
        if(!host.visible() || shade!=null)return
        val window=host.window
        previous=window.attributes.screenBrightness
        window.attributes=window.attributes.apply{screenBrightness=1f/255f}
        val inset=ViewCompat.getRootWindowInsets(host.frame)
        val control=WindowCompat.getInsetsController(window,host.frame)
        bars=0
        for(mask in intArrayOf(WindowInsetsCompat.Type.statusBars(),WindowInsetsCompat.Type.navigationBars()))
            if(inset?.isVisible(mask)!=false)bars=bars or mask
        control.hide(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.ime())
        accessibility=host.frame.importantForAccessibility
        host.frame.importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        val hint=if(host.outcomes.chinese())"长按返回会话" else "Press and hold to return"
        val view=TextView(host).apply {
            setBackgroundColor(Color.BLACK)
            textSize=17f
            gravity=Gravity.CENTER
            contentDescription=hint
            val hide=Runnable { text="" }
            fun guide(){
                text=hint
                setTextColor(Color.LTGRAY)
                removeCallbacks(hide)
                postDelayed(hide,2000)
            }
            guide()
            setOnClickListener { guide() }
            setOnLongClickListener { exit() }
        }
        shade=view
        window.addContentView(view,ViewGroup.LayoutParams(-1,-1))
    }
    fun exit():Boolean {
        val view=shade ?: return false
        shade=null
        (view.parent as? ViewGroup)?.removeView(view)
        host.frame.importantForAccessibility=accessibility
        val w=host.window
        w.attributes=w.attributes.apply{screenBrightness=previous}
        WindowCompat.getInsetsController(w,host.frame).show(bars)
        return true
    }
}
