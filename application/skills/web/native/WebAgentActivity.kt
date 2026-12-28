package app.vivy.android

import android.os.Bundle
import android.view.*
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat

/** Show the same tab; never reload on handoff or treat Back as "done". */
class WebAgentActivity:ComponentActivity(){
    internal lateinit var job:String
    internal lateinit var box:FrameLayout
    private var origin by mutableStateOf("")
    private var manual by mutableStateOf(false)
    private var failure by mutableStateOf("")
    private val runtime get()=WebAgentService.live
    private fun t(en:String,zh:String)=if(resources.configuration.locales[0].language=="zh")zh else en
    private val update=object:Runnable {
        override fun run(){ refresh();if(!isFinishing)box.postDelayed(this,500) }
    }
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        job=intent.getStringExtra("job").orEmpty()
        val service=runtime ?: return finish()
        val tab=service.tab(job)?.takeUnless { it.dead } ?: return finish()
        if(service.viewer!=null)return finish()
        WindowCompat.setDecorFitsSystemWindows(window,false)
        WindowCompat.getInsetsController(window,window.decorView).apply {
            isAppearanceLightStatusBars=true
            isAppearanceLightNavigationBars=true
        }
        @Suppress("DEPRECATION")
        val handoff=intent.getParcelableExtra<android.os.ResultReceiver>("handoff")
        box=object:FrameLayout(this){
            override fun onInterceptTouchEvent(e:MotionEvent)=!service.manual(job) || super.onInterceptTouchEvent(e)
            override fun dispatchKeyEvent(e:KeyEvent)=service.manual(job) && super.dispatchKeyEvent(e)
        }
        service.viewer=this
        tab.view.onResume()
        if(intent.getBooleanExtra("take",false))service.pause(job,true)
        service.mount(tab)
        setContent {
            val ink=Color(0xff191919)
            MaterialTheme(colorScheme=lightColorScheme(primary=ink,surface=Color.White,onSurface=ink)){
                Surface(Modifier.fillMaxSize()){
                    Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing)){
                        Row(Modifier.fillMaxWidth().heightIn(min=60.dp).padding(end=8.dp),
                            verticalAlignment=Alignment.CenterVertically){
                            IconButton({finish()},Modifier.semantics{contentDescription=t("Close","关闭")}){
                                Glyph("close",ink)
                            }
                            Column(Modifier.weight(1f).padding(vertical=6.dp)){
                                Text(origin.removePrefix("https://"),fontSize=15.sp,lineHeight=20.sp)
                                Text(when {
                                    failure.isNotEmpty()->failure
                                    manual->t("You have control","由你操作")
                                    else->t("Viewing only","仅查看")
                                },fontSize=12.sp,lineHeight=17.sp,color=ink.copy(alpha=.68f))
                            }
                            TextButton({
                                val returning=service.manual(job)
                                service.pause(job,!returning)
                                if(returning && handoff!=null){
                                    handoff.send(1,null)
                                    finish()
                                }else refresh()
                            },enabled=failure.isEmpty() || !manual || handoff==null) {
                                Text(if(manual)t("Hand back","交还") else t("Take over","接管"))
                            }
                        }
                        HorizontalDivider(color=ink.copy(alpha=.09f))
                        AndroidView({box},Modifier.weight(1f).fillMaxWidth())
                    }
                }
            }
        }
    }
    override fun onResume(){
        super.onResume()
        if(::box.isInitialized)update.run()
    }
    override fun onPause(){
        if(::box.isInitialized)box.removeCallbacks(update)
        super.onPause()
    }
    internal fun refresh(){
        val tab=runtime?.tab(job)?.takeUnless {it.dead} ?: return finish()
        origin=tab.origin
        failure=if(tab.failed)WebFailure.label(tab.failure,tab.http,resources.configuration.locales[0].language=="zh") else ""
        tab.appLink.show(this,origin)
        manual=runtime?.manual(job)==true
        if(manual)window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        box.descendantFocusability=if(manual)ViewGroup.FOCUS_AFTER_DESCENDANTS else ViewGroup.FOCUS_BLOCK_DESCENDANTS
        box.importantForAccessibility=if(manual)View.IMPORTANT_FOR_ACCESSIBILITY_AUTO else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }
    override fun onDestroy(){
        runtime?.takeIf { it.viewer===this }?.let { service ->
            service.viewer=null
            service.tab(job)?.let { it.appLink.detach();service.mount(it) }
        }
        super.onDestroy()
    }
}
