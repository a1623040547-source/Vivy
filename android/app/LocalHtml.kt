package app.vivy.android

import android.annotation.SuppressLint
import android.webkit.*
import android.widget.FrameLayout
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.viewinterop.AndroidView

// Pull a bounded, reviewable snapshot only on a native gesture. No JS bridge.
internal class PreviewReader {
    var browser:WebView?=null
    suspend fun result():String? {
        val page=browser ?: return ""
        val raw=kotlinx.coroutines.withTimeoutOrNull(750) {
            kotlinx.coroutines.suspendCancellableCoroutine<String?> { c ->
                page.evaluateJavascript(PreviewResult.query) { value ->
                    if(c.isActive)c.resumeWith(Result.success(value))
                }
            }
        }
        if(browser!==page || raw==null)return ""
        return if(raw=="null")null else PreviewResult.decode(raw).orEmpty()
    }
}

// Untrusted bytes stay in a sandboxed opaque frame. No file origin, native bridge,
// navigation or ambient browser session is needed for a self-contained prototype.
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun LocalHtml(body:String,zh:Boolean,reader:PreviewReader,saveFlags:((Int)->Unit)?=null) {
    var failed by remember(body){ mutableStateOf(false) }
    var attempt by remember(body){ mutableIntStateOf(0) }
    var ready by remember(body,attempt){ mutableStateOf(false) }
    if(failed) {
        Text(if(zh)"无法打开预览" else "Preview unavailable")
        TextButton({failed=false;attempt++}){Text(if(zh)"重试" else "Retry")}
        return
    }
    Box(Modifier.fillMaxSize().clipToBounds()) {
        key(body,attempt) {
            AndroidView(factory={ context ->
                val view=try { WebView(context) } catch(_:Exception) {
                    failed=true
                    return@AndroidView android.view.View(context)
                }
                view.settings.apply {
                    allowFileAccess=false
                    allowContentAccess=false
                    blockNetworkLoads=true
                    domStorageEnabled=false
                    javaScriptCanOpenWindowsAutomatically=false
                    setSupportMultipleWindows(true)
                    mediaPlaybackRequiresUserGesture=true
                    javaScriptEnabled=true
                }
                view.isSaveEnabled=false
                view.setDownloadListener { _,_,_,_,_ -> }
                val address="https://appassets.androidplatform.net/"+java.util.UUID.randomUUID()+"/preview"
                val headers=mapOf(
                    "Content-Security-Policy" to "sandbox allow-scripts; default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src data:; media-src data:; font-src data:; form-action 'none'; base-uri 'none'",
                    "Cache-Control" to "no-store", "Referrer-Policy" to "no-referrer",
                    "Permissions-Policy" to "camera=(), microphone=(), geolocation=(), payment=()")
                view.webViewClient=object:WebViewClient() {
                    override fun shouldOverrideUrlLoading(v:WebView,r:WebResourceRequest):Boolean {
                        if(saveFlags!=null && r.isForMainFrame && r.hasGesture() && r.url.scheme=="vivy-flags")
                            r.url.schemeSpecificPart?.toIntOrNull()?.takeIf { it>=0 }?.let(saveFlags)
                        return true
                    }
                    override fun shouldInterceptRequest(v:WebView,r:WebResourceRequest):WebResourceResponse? {
                        if(r.isForMainFrame && r.method=="GET" && r.url.toString()==address)
                            return WebResourceResponse("text/html","utf-8",200,"OK",headers,body.byteInputStream())
                        if(!r.isForMainFrame && r.url.scheme=="data")return null
                        return WebResourceResponse("text/plain","utf-8",403,"Blocked",emptyMap(),byteArrayOf().inputStream())
                    }
                    override fun onReceivedError(v:WebView,r:WebResourceRequest,e:WebResourceError){
                        if(r.isForMainFrame)failed=true
                    }
                    override fun onPageFinished(v:WebView,url:String){
                        if(url==address)android.util.Log.i("PreviewStage","finished width="+v.width+" height="+v.height+" content="+v.contentHeight)
                    }
                    override fun onPageCommitVisible(v:WebView,url:String){if(url==address){ready=true;android.util.Log.i("PreviewStage","visible")}}
                    override fun onRenderProcessGone(v:WebView,d:RenderProcessGoneDetail):Boolean { failed=true;return true }
                }
                // Keep the browser in a native parent with a bounded layout throughout page transitions.
                FrameLayout(context).apply {
                    addView(view, FrameLayout.LayoutParams(-1,-1))
                    reader.browser=view
                    view.loadUrl(address)
                }
            },modifier=Modifier.fillMaxSize().clipToBounds(),onRelease={ (it as? FrameLayout)?.let { parent ->
                val browser = parent.getChildAt(0) as? WebView
                if(reader.browser===browser)reader.browser=null
                parent.removeAllViews()
                browser?.destroy()
            } },update={})
        }
        if (!ready) LinearProgressIndicator(Modifier.fillMaxWidth())
    }
}
