package app.vivy.android

import android.app.*
import android.content.*
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.media.ImageReader
import android.os.*
import android.view.*
import android.webkit.*
import android.widget.FrameLayout
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.UUID

internal fun webOrigin(url:String?):String {
    if(url==null || !WebBrowser.allowed(url))return ""
    val u=URI(url)
    return "https://"+u.host.lowercase()+if(u.port in listOf(-1,443))"" else ":${u.port}"
}

private fun nonce()=UUID.randomUUID().toString()

/** A private display keeps a real attached view tree without a window on the phone. */
private class WebDisplay(context:Context) {
    private val sink=ImageReader.newInstance(1080,1800,PixelFormat.RGBA_8888,2)
    private val display=checkNotNull(context.getSystemService(DisplayManager::class.java)
        .createVirtualDisplay("Vivy Web",1080,1800,420,sink.surface,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY or DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION))
    private val dialog=Presentation(context,display.display,android.R.style.Theme_Material_Light_NoActionBar_Fullscreen)
    val box=FrameLayout(dialog.context)
    init {
        sink.setOnImageAvailableListener({ it.acquireLatestImage()?.close() },Handler(Looper.getMainLooper()))
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        dialog.setContentView(box)
        dialog.show()
    }
    fun close(){ dialog.dismiss(); display.release(); sink.close() }
}

internal class WebTab(val job:String,val recipient:String,context:Context) {
    val id=nonce()
    val view=WebView(context)
    val appLink=WebAppLink()
    var origin=""
    var ready=false
    // WebView can report progress on the next document before onPageStarted.
    private var finished=false
    fun observable()=ready && !dead && (!finished || view.progress==100)
    var failure=""
    val failed get()=failure.isNotEmpty()
    var http=0
    var transport=0
    private fun fail(reason:String){failure=reason;ready=false;invalidate()}
    fun navigate(load:()->Unit){
        // Clear the last document's error before returning the navigation receipt.
        // WebView posts onPageStarted later; an immediate read must see loading.
        ready=false;failure="";http=0;transport=0;invalidate()
        load()
    }
    var revision=nonce()
    var stamp=""
    var frame:Bitmap?=null
    var dead=false
    fun invalidate() { revision=nonce(); stamp=""; frame=null }
    fun detach(){ (view.parent as? ViewGroup)?.removeView(view) }
    fun close(){ appLink.clear();detach(); if(!dead)view.destroy();dead=true;invalidate() }
    fun capture(width:Int):Bitmap {
        require(view.width>0 && view.height>0)
        val ratio=width.toFloat()/view.width
        val bitmap=Bitmap.createBitmap(width,(view.height*ratio).toInt().coerceIn(1,2048),Bitmap.Config.ARGB_8888)
        val canvas=Canvas(bitmap)
        canvas.scale(ratio,ratio)
        canvas.translate(-view.scrollX.toFloat(),-view.scrollY.toFloat())
        view.draw(canvas)
        return bitmap
    }
    @Suppress("SetJavaScriptEnabled")
    fun start(url:String) {
        origin=webOrigin(url)
        require(origin.isNotEmpty())
        view.settings.apply {
            javaScriptEnabled=true;domStorageEnabled=true
            allowFileAccess=false;allowContentAccess=false
            mixedContentMode=WebSettings.MIXED_CONTENT_NEVER_ALLOW
            javaScriptCanOpenWindowsAutomatically=false
            setGeolocationEnabled(false)
            mediaPlaybackRequiresUserGesture=true
        }
        view.importantForAutofill=View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        view.setOnTouchListener { _,event->if(event.actionMasked==MotionEvent.ACTION_UP)appLink.gesture();false }
        CookieManager.getInstance().setAcceptThirdPartyCookies(view,false)
        view.webChromeClient=object:WebChromeClient(){
            override fun onPermissionRequest(request:PermissionRequest)=request.deny()
            override fun onConsoleMessage(message:ConsoleMessage)=true
        }
        view.webViewClient=object:WebViewClient(){
            override fun shouldOverrideUrlLoading(v:WebView,r:WebResourceRequest):Boolean {
                val target=r.url.toString()
                if(WebBrowser.allowed(target)){
                    // WebView can retain the old URL and document during a cross-site request.
                    if(r.isForMainFrame && target.substringBefore('#')!=v.url?.substringBefore('#'))ready=false
                    return false
                }
                if(!failed && origin.isNotEmpty() && origin==webOrigin(v.url))appLink.offer(target,r.isForMainFrame,r.hasGesture())
                return true
            }
            override fun shouldInterceptRequest(v:WebView,r:WebResourceRequest):WebResourceResponse? {
                if(WebBrowser.allowed(r.url.toString()) || !r.isForMainFrame && r.url.scheme in listOf("data","blob","about"))return null
                return WebResourceResponse("text/plain","UTF-8",403,"Blocked",emptyMap(),java.io.ByteArrayInputStream(ByteArray(0)))
            }
            override fun onPageStarted(v:WebView,url:String,icon:Bitmap?) {
                appLink.navigating();invalidate();finished=false;ready=false;origin=webOrigin(url);http=0;transport=0;failure=if(origin.isEmpty())"redirect" else ""
                if(failed)v.stopLoading()
            }
            override fun doUpdateVisitedHistory(v:WebView,url:String?,reload:Boolean){
                invalidate();origin=webOrigin(url)
            }
            // A committed document is safe to inspect even while a third-party asset stalls.
            override fun onPageCommitVisible(v:WebView,url:String?){
                if(url==v.url && webOrigin(url)==origin && origin.isNotEmpty() && !failed)ready=true
            }
            override fun onPageFinished(v:WebView,url:String?) {
                if(url!=v.url)return
                finished=true;origin=webOrigin(url);ready=!failed && origin.isNotEmpty()
            }
            override fun onReceivedError(v:WebView,r:WebResourceRequest,error:WebResourceError){
                if(r.isForMainFrame && http==0){
                    transport=error.errorCode
                    if(failure!="tls")fail(WebFailure.transport(transport))
                }
            }
            override fun onReceivedHttpError(v:WebView,r:WebResourceRequest,response:WebResourceResponse){
                if(r.isForMainFrame){
                    http=response.statusCode
                    transport=0;fail(WebFailure.http(http))
                }
            }
            override fun onReceivedSslError(v:WebView,h:SslErrorHandler,error:android.net.http.SslError){h.cancel();if(http==0 && error.url==v.url)fail("tls")}
            override fun onRenderProcessGone(v:WebView,d:RenderProcessGoneDetail):Boolean {
                appLink.clear();dead=true;fail("renderer");detach();v.destroy();return true
            }
        }
        view.loadUrl(url)
    }
}

/** Only the service and the non-exported viewer in :web_agent share these instances. */
class WebAgentService:Service(){
    internal companion object { var live:WebAgentService?=null; private var initialized=false }
    private val prefs by lazy { getSharedPreferences("web_agent_sites",MODE_PRIVATE) }
    private val tabs=linkedMapOf<String,WebTab>()
    private val selected=mutableMapOf<String,String>()
    private data class Access(val job:String,val site:String,val recipient:String)
    private val grants=mutableSetOf<Access>()
    private val publicVisits=mutableSetOf<Access>()
    private val paused=mutableSetOf<String>()
    private val stopped=linkedSetOf<String>()
    private var display:WebDisplay?=null
    internal var viewer:WebAgentActivity?=null
    private var clearing=false
    internal fun tab(job:String)=tabs[selected[job]]
    internal fun manual(job:String)=job in paused
    internal fun pause(job:String,value:Boolean){
        if(tab(job)==null)return
        if(value){
            paused.add(job)
            // Login cookies may also affect sibling origins in other tabs.
            publicVisits.clear();grants.clear();tabs.values.forEach { it.invalidate() }
            tab(job)?.origin?.takeIf { it.isNotEmpty() }?.let { prefs.edit().putBoolean("private:$it",true).apply() }
        }
        else {
            if(paused.remove(job))tab(job)?.origin?.takeIf { it.isNotEmpty() }?.let {
                prefs.edit().putBoolean("private:$it",true).apply()
            }
            CookieManager.getInstance().flush()
        }
        tab(job)?.invalidate()
    }
    internal fun mount(t:WebTab){
        if(t.dead)return
        t.detach()
        val active=viewer?.takeIf { it.job==t.job }
        (active?.box ?: display?.box)?.addView(t.view)
        active?.refresh()
    }
    private fun drop(t:WebTab){
        tabs.remove(t.id);t.close()
        if(tabs.isEmpty()){display?.close();display=null}
        if(selected[t.job]==t.id){
            selected.remove(t.job)
            val other=tabs.values.lastOrNull { it.job==t.job }
            if(other!=null){selected[t.job]=other.id;mount(other)}
            else viewer?.takeIf { it.job==t.job }?.finish()
        }
    }
    private fun release(){
        tabs.values.toList().forEach { drop(it) };grants.clear();publicVisits.clear();paused.clear();stopped.clear()
        display?.close();display=null
    }
    override fun onDestroy(){live=null;release();super.onDestroy()}
    override fun onBind(intent:Intent):IBinder {
        live=this
        return Messenger(Handler(Looper.getMainLooper()){ msg ->
            @Suppress("DEPRECATION") val reply=msg.data.getParcelable<ResultReceiver>("reply")
            if(reply!=null)runCatching {
                if(!initialized){
                    WebView.setDataDirectorySuffix("web-agent")
                    WebView.setWebContentsDebuggingEnabled(false);initialized=true
                }
                handle(JSONObject(msg.data.getString("request")!!),reply)
            }.onFailure { reply.error("unavailable") }
            true
        }).binder
    }
    private fun ResultReceiver.sendData(data:JSONObject,frame:Bitmap?=null){
        send(1,Bundle().apply {putString("data",data.toString());if(frame!=null)putParcelable("frame",frame)})
    }
    private fun ResultReceiver.error(code:String)=sendData(JSONObject().put("error",code))
    private fun info(job:String):JSONObject {
        val t=tab(job)
        return JSONObject().put("tab",t?.id.orEmpty()).put("origin",t?.origin.orEmpty())
            .put("externalApp",t?.appLink?.label)
            .put("count",tabs.values.count { it.job==job }).put("paused",manual(job))
            .put("ready",t?.observable()==true).put("failed",t?.failed==true)
            .put("reason",t?.failure).put("http",t?.http)
            .put("progress",if(t==null || t.dead)0 else t.view.progress)
    }
    // Unscoped grants from older versions never authorize a recipient. A changed profile
    // (including a different model on the same endpoint) needs a fresh decision.
    private fun grantKey(t:WebTab)="grant:${t.recipient}:${t.origin}"
    private fun remembered()=prefs.all.keys.filter { it.startsWith("grant:") }
    private fun authorized(t:WebTab,q:JSONObject)=
        (q.optBoolean("automatic") && !prefs.getBoolean("revoked:${t.origin}",false)) ||
       prefs.getBoolean(grantKey(t),false) || Access(t.job,t.origin,t.recipient) in grants ||
        Access(t.job,t.origin,t.recipient) in publicVisits && !prefs.getBoolean("private:${t.origin}",false)
    private fun handle(q:JSONObject,r:ResultReceiver){
        val a=q.getString("action");val job=q.optString("job")
        if(clearing)return r.error("busy")
        when(a){
            "sites" -> return r.sendData(JSONObject().put("sites",JSONArray(remembered().map{it.substringAfter(':').substringAfter(':')}.distinct())))
            "revoke" -> {
                val origin=q.getString("origin")
                val edit=prefs.edit().putBoolean("private:$origin",true).putBoolean("revoked:$origin",true)
                remembered().filter { it.endsWith(":$origin") }.forEach { edit.remove(it) }
                edit.apply()
                grants.removeAll { it.site==origin };publicVisits.removeAll {it.site==origin};tabs.values.forEach { it.invalidate() }
                return r.sendData(JSONObject())
            }
            "clear","cache","closeAll" -> {
                if(a!="cache")release()
                if(a!="closeAll")WebView(this).apply {clearCache(true);destroy()}
                if(a=="clear"){
                    clearing=true;WebStorage.getInstance().deleteAllData()
                    WebViewDatabase.getInstance(this).clearHttpAuthUsernamePassword()
                    CookieManager.getInstance().removeAllCookies {
                        CookieManager.getInstance().flush()
                        val edit=prefs.edit()
                        prefs.all.keys.filter {!it.startsWith("revoked:")}.forEach {edit.remove(it)}
                        edit.apply();clearing=false;r.sendData(JSONObject())
                    }
                    return
                }
                return r.sendData(JSONObject())
            }
            "stop" -> {
                stopped.add(job);if(stopped.size>64)stopped.remove(stopped.first());grants.removeAll { it.job==job };publicVisits.removeAll { it.job==job }
                paused.remove(job)
                tabs.values.filter { it.job==job }.forEach(::drop)
                return r.sendData(info(job))
            }
            "state" -> return r.sendData(info(job))
            "pause","resume" -> { pause(job,a=="pause");viewer?.refresh();return r.sendData(info(job)) }
        }
        if(job.isEmpty() || job in stopped)return r.error("stale")
        val recipient=q.optString("recipient")
        if(!recipient.matches(Regex("[a-f0-9-]{36}")))return r.error("denied")
        if(tabs.values.any { it.job==job && it.recipient!=recipient })return r.error("stale")
        if(manual(job))return r.error("paused")
        if(viewer?.let { manual(it.job) }==true)return r.error("busy")
        if(a=="tabs")return r.sendData(info(job).put("tabs",JSONArray(tabs.values.filter {it.job==job}.map {
            JSONObject().put("tab",it.id).put("origin",it.origin).put("ready",it.ready)
        })))
        if(a=="switch" || a=="close"){
            val t=tabs[q.getString("tab")]?.takeIf{it.job==job} ?: return r.error("stale")
            if(a=="close")drop(t) else {
                tab(job)?.let { it.appLink.clear();it.invalidate();it.detach();display?.box?.addView(it.view) }
                selected[job]=t.id;t.invalidate();mount(t)
            }
            return r.sendData(info(job))
        }
        val url=q.optString("url")
        if(a=="open" || a=="guide" && url.isNotEmpty()){
            if(!WebBrowser.allowed(url))return r.error("invalid")
            if(tabs.size>=8)return r.error("limit")
            if(display==null)display=WebDisplay(this)
            val t=WebTab(job,recipient,this)
            // Check before navigation: a public landing page may set analytics cookies immediately.
            val origin=webOrigin(url)
            if(!prefs.getBoolean("revoked:$origin",false) && !prefs.getBoolean("private:$origin",false) &&
                CookieManager.getInstance().getCookie(url).isNullOrBlank())publicVisits.add(Access(job,origin,recipient))
            tab(job)?.let { it.appLink.clear();it.detach();display?.box?.addView(it.view) }
            selected[job]=t.id;tabs[t.id]=t;mount(t);t.start(url)
            return r.sendData(info(job))
        }
        val t=tab(job) ?: return r.error("stale")
        if(t.dead)return r.error("renderer")
        if(a=="guide")return r.sendData(info(job))
        if(a=="navigate"){
            val v=t.view
            when {
                WebBrowser.allowed(url)->t.navigate { t.origin=webOrigin(url);v.loadUrl(url) }
                q.optString("mode")=="back" && v.canGoBack()->t.navigate { v.goBack() }
                q.optString("mode")=="forward" && v.canGoForward()->t.navigate { v.goForward() }
                q.optString("mode")=="reload"->t.navigate { v.reload() }
                else->return r.error("invalid")
            }
            return r.sendData(info(job))
        }
        if(t.failed)return r.sendData(JSONObject().put("error",t.failure).apply {
            if(t.http>0)put("http",t.http)
            if(t.transport!=0)put("webViewCode",t.transport)
        })
        if(!t.observable() || t.origin!=webOrigin(t.view.url))return r.error("loading")
        if(!authorized(t,q)){
            // A site-specific revocation takes precedence over automatic access.
            val known=prefs.getBoolean("revoked:${t.origin}",false) || prefs.getBoolean("private:${t.origin}",false) ||
                !CookieManager.getInstance().getCookie(t.view.url ?: t.origin).isNullOrBlank()
            if(q.optString("allow")==t.origin && q.optString("permit")==t.revision){
                if(q.optBoolean("remember"))prefs.edit().remove("revoked:${t.origin}").putBoolean(grantKey(t),true).apply()
            }else if(known)return r.sendData(info(job).put("ask","site").put("permit",t.revision))
            if(known){
                prefs.edit().putBoolean("private:${t.origin}",true).apply()
                grants.add(Access(job,t.origin,recipient))
            } else publicVisits.add(Access(job,t.origin,recipient))
        }
        observe(t,q,r)
    }
    private fun observe(t:WebTab,q:JSONObject,r:ResultReceiver){
        val a=q.getString("action");val job=t.job;val rev=t.revision
        val write=a in WebPage.writes
        if(write || a=="scroll" || q.has("ref")){
            if(q.optString("revision")!=rev || t.stamp.isBlank())return r.error("stale")
            q.put("stamp",t.stamp)
        }
        if(a=="click" && !q.has("ref")){
            val image=t.frame ?: return r.error("stale")
            if(!image.sameAs(t.capture(image.width)))return r.error("stale")
            val x=q.getDouble("x")/image.width;val y=q.getDouble("y")/image.height
            if(x !in 0.0..1.0 || y !in 0.0..1.0)return r.error("invalid")
            q.put("x",x).put("y",y)
        }
        if(a=="click" || a=="press")t.appLink.gesture()
        q.put("origin",t.origin)
        t.view.evaluateJavascript(WebPage.script(q)){raw->
            if(job in stopped)return@evaluateJavascript r.error(if(write)"unconfirmed" else "cancelled")
            if(!write && manual(job))return@evaluateJavascript r.error("paused")
            if(!write && t.dead)return@evaluateJavascript r.error("renderer")
            if(tab(job)!==t || t.dead || !write && !t.observable() || rev!=t.revision || manual(job) || !authorized(t,q) || t.origin!=webOrigin(t.view.url))
                return@evaluateJavascript r.error(if(write)"unconfirmed" else "stale")
            runCatching {
                if(raw==null || raw=="null")return@evaluateJavascript r.error(if(write)"unconfirmed" else "unsupported")
                val result=JSONObject(raw)
                if(result.has("error"))return@evaluateJavascript r.error(result.getString("error"))
                val stamp=result.getString("stamp")
                if(t.stamp!=stamp){t.invalidate();t.stamp=stamp}
                val data=info(job).put("revision",t.revision)
                if(write){
                    if(!result.optBoolean("dispatched"))return@evaluateJavascript r.error("unconfirmed")
                    t.invalidate();return@evaluateJavascript r.sendData(info(job).put("dispatched",true))
                }
                if(a=="screenshot"){
                    if(result.optBoolean("unsafe",true))return@evaluateJavascript r.error("manual")
                    val frame=t.capture(720)
                    t.frame=frame
                    return@evaluateJavascript r.sendData(data.put("width",frame.width).put("height",frame.height),frame)
                }
                if(a=="scroll"){t.invalidate();data.remove("revision")}
                for(key in listOf("view","title","text","next","elements","ready","textOffset","limited","truncated"))
                    if(result.has(key))data.put(key,result.get(key))
                if(data.toString().length>50000)r.error("response_limit") else r.sendData(data)
            }.onFailure { r.error(if(write)"unconfirmed" else "protocol") }
        }
    }
}
