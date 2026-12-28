package app.vivy.android

import android.webkit.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay
import org.json.JSONObject

/** Local, network-disabled WebView fixture for ui_preview; never runs in a browser profile. */
@Composable fun WebPageCheck(){
    var result by remember { mutableStateOf("pending") }
    var ticks by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit){while(result=="pending" && ticks<50){delay(30);ticks++}}
    Column {
        Text("$result $ticks")
        AndroidView(modifier=Modifier.fillMaxWidth().height(180.dp),factory={ctx->
            check(android.app.Application.getProcessName().endsWith(":preview"))
            WebView.setDataDirectorySuffix("web-fixture")
            WebView(ctx).apply {
                settings.blockNetworkLoads=true;settings.javaScriptEnabled=true
                webViewClient=object:WebViewClient(){
                    override fun shouldOverrideUrlLoading(v:WebView,r:WebResourceRequest):Boolean {
                        if(r.isForMainFrame && r.url.toString()=="weixin://wap/pay?fixture=1")
                            result="shop submit POST search auto stale protected app link OK"
                        return true
                    }
                    override fun onPageFinished(v:WebView,url:String?){
                        fun eval(q:JSONObject,next:(JSONObject)->Unit){
                            v.evaluateJavascript(WebPage.script(q)){raw->
                                runCatching { next(JSONObject(raw)) }.onFailure { result="failed: ${q.optString("action")}" }
                            }
                        }
                        eval(JSONObject().put("action","snapshot")){snap->
                            val button=snap.getJSONArray("elements").getJSONObject(0)
                            check(button.getString("label")=="提交订单")
                            val q=JSONObject().put("action","click").put("ref",button.getString("ref")).put("stamp",snap.getString("stamp"))
                            val shop=snap.getJSONArray("elements").getJSONObject(5)
                            check(shop.getString("role")=="img" && shop.getString("label")=="早餐店")
                            fun dispatch(refs:List<String>,done:()->Unit){
                                if(refs.isEmpty())return done()
                                eval(JSONObject(q.toString()).put("ref",refs.first())){
                                    check(it.optBoolean("dispatched"))
                                    dispatch(refs.drop(1),done)
                                }
                            }
                            dispatch(listOf(shop.getString("ref"),"e1","e4")){
                                val search=JSONObject(q.toString()).put("ref","e2")
                                eval(search){check(it.getBoolean("dispatched"))
                                    eval(q){check(it.optString("error")=="stale")
                                        eval(JSONObject().put("action","read")){
                                            check(it.getString("text").contains("Changed123"))
                                            v.evaluateJavascript("document.body.innerHTML='<input type=password>'"){
                                                eval(JSONObject().put("action","screenshot")){
                                                    check(it.optString("error")=="manual")
                                                    v.evaluateJavascript("document.body.innerHTML='<a href=\"weixin://wap/pay?fixture=1\">Open</a>'"){
                                                        eval(JSONObject().put("action","click").put("ref","e1")){ check(it.optBoolean("dispatched")) }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                loadDataWithBaseURL("https://example.org/","""<html><body>
                    <script>var log=''</script>
                    <button onclick="log+='2'">提交订单</button>
                    <button onclick="this.textContent='Changed'+log">搜索</button>
                    <form method="get" onsubmit="log+='3';return false"><input type="search"><button formmethod="post">搜索</button></form>
                    <section onclick="log+='1'"><div role="img" id="shop-card" style="width:60px;height:60px"></div><span>早餐店</span></section></body></html>""","text/html","UTF-8",null)
            }
        })
    }
}
