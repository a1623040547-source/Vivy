package app.vivy.android

import android.app.Activity
import android.os.Bundle
import android.view.*
import android.widget.*

class WebAgentActivity:Activity(){
    internal lateinit var job:String
    internal lateinit var box:FrameLayout
    private lateinit var label:TextView
    private lateinit var toggle:Button
    private val runtime get()=WebAgentService.live
    private val zh get()=resources.configuration.locales[0].language=="zh"
    private val update=object:Runnable {
        override fun run(){ refresh();if(!isFinishing)box.postDelayed(this,500) }
    }
    override fun onCreate(state:Bundle?){
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        job=intent.getStringExtra("job").orEmpty()
        val service=runtime ?: return finish()
        val tab=service.tab(job)?.takeUnless { it.dead } ?: return finish()
        if(service.viewer!=null)return finish()
        val root=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
        root.setOnApplyWindowInsetsListener { v,ins ->
            @Suppress("DEPRECATION")
            v.setPadding(ins.systemWindowInsetLeft,ins.systemWindowInsetTop,ins.systemWindowInsetRight,ins.systemWindowInsetBottom)
            ins
        }
        val bar=LinearLayout(this).apply { gravity=Gravity.CENTER_VERTICAL }
        bar.addView(Button(this).apply { text=if(zh)"返回" else "Back";setOnClickListener {finish()} })
        label=TextView(this).apply { maxLines=3;setTextIsSelectable(true) }
        bar.addView(label,LinearLayout.LayoutParams(0,-2,1f))
        @Suppress("DEPRECATION")
        val handoff=intent.getParcelableExtra<android.os.ResultReceiver>("handoff")
        toggle=Button(this).apply { setOnClickListener {
            val returning=service.manual(job)
            service.pause(job,!returning)
            if(returning && handoff!=null){
                isEnabled=false
                handoff.send(1,null)
                finish()
            }else refresh()
        } }
        bar.addView(toggle);root.addView(bar)
        box=object:FrameLayout(this){
            override fun onInterceptTouchEvent(e:MotionEvent)=!service.manual(job) || super.onInterceptTouchEvent(e)
            override fun dispatchKeyEvent(e:KeyEvent)=service.manual(job) && super.dispatchKeyEvent(e)
        }
        root.addView(box,LinearLayout.LayoutParams(-1,0,1f));setContentView(root)
        service.viewer=this;tab.invalidate();tab.view.onResume();service.mount(tab)
        if(intent.getBooleanExtra("take",false))service.pause(job,true)
        update.run()
    }
    internal fun refresh(){
        val t=runtime?.tab(job)?.takeUnless {it.dead} ?: return finish()
        label.text=t.origin
        t.appLink.show(this,t.origin)
        val manual=runtime?.manual(job)==true
        box.descendantFocusability=if(manual)ViewGroup.FOCUS_AFTER_DESCENDANTS else ViewGroup.FOCUS_BLOCK_DESCENDANTS
        box.importantForAccessibility=if(manual)View.IMPORTANT_FOR_ACCESSIBILITY_AUTO else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        toggle.text=if(manual){if(zh)"交还" else "Return control"}else if(zh)"接管" else "Take over"
    }
    override fun onDestroy(){
        if(::box.isInitialized)box.removeCallbacks(update)
        runtime?.takeIf { it.viewer===this }?.let { service ->
            service.viewer=null
            service.tab(job)?.let { it.appLink.detach();it.invalidate();service.mount(it) }
        }
        super.onDestroy()
    }
}
