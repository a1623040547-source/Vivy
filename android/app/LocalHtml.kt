package app.vivy.android

import android.annotation.SuppressLint
import android.webkit.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView

// Untrusted bytes stay in a sandboxed opaque frame. No file origin, native bridge,
// navigation or ambient browser session is needed for a self-contained prototype.
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun LocalHtml(body:String,zh:Boolean,read:()->Unit) {
    var failed by remember(body){ mutableStateOf(false) }
    var attempt by remember(body){ mutableIntStateOf(0) }
    var ready by remember(body,attempt){ mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.End) {
        TextButton(onClick=read){ Text(if(zh)"阅读文字" else "Read text") }
    }
    if(failed) {
        Text(if(zh)"无法打开预览" else "Preview unavailable")
        TextButton({failed=false;attempt++}){Text(if(zh)"重试" else "Retry")}
        return
    }
    if(!ready) {
        var waiting by remember { mutableStateOf(false) }
        LaunchedEffect(attempt){kotlinx.coroutines.delay(200);waiting=true}
        if(waiting)LinearProgressIndicator(Modifier.fillMaxWidth())
    }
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
            view.webViewClient=object:WebViewClient() {
                override fun shouldOverrideUrlLoading(v:WebView,r:WebResourceRequest)=true
                override fun shouldInterceptRequest(v:WebView,r:WebResourceRequest)=
                    WebResourceResponse("text/plain","utf-8",java.io.ByteArrayInputStream(byteArrayOf()))
                override fun onPageFinished(v:WebView,url:String){ready=true}
                override fun onRenderProcessGone(v:WebView,d:RenderProcessGoneDetail):Boolean { failed=true;return true }
            }
            val policy="default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; img-src data:; media-src data:; font-src data:; frame-src 'self' about:; form-action 'none'; base-uri 'none'"
            val child="<meta http-equiv=\"Content-Security-Policy\" content=\"frame-src 'none'\">"+body
            val html="""<!doctype html><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><meta http-equiv="Content-Security-Policy" content="$policy"><style>body{margin:0}iframe{position:fixed;inset:0;width:100%;height:100%;border:0}</style><iframe sandbox="allow-scripts" srcdoc="${android.text.TextUtils.htmlEncode(child)}"></iframe>"""
            view.loadData(android.util.Base64.encodeToString(html.toByteArray(),android.util.Base64.NO_WRAP),"text/html","base64")
            view
        },modifier=Modifier.fillMaxSize(),onRelease={ (it as? WebView)?.destroy() },update={})
    }
}
