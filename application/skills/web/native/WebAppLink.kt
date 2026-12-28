package app.vivy.android

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import android.widget.Toast

/** Keep the destination in the WebView process. Never forward a site's Intent extras or flags. */
internal class WebAppLink {
    private var deadline=0L
    private var pending:Intent?=null
    private var dialog:AlertDialog?=null
    fun gesture(){deadline=SystemClock.elapsedRealtime()+10000}
    fun navigating(){if(pending!=null)clear()}
    fun clear(){deadline=0;pending=null;dialog?.dismiss();dialog=null}
    val label:String? get(){
        if(SystemClock.elapsedRealtime()>deadline)clear()
        return pending?.data?.scheme
    }
    fun offer(url:String,main:Boolean,touched:Boolean){
        if(touched && main)gesture()
        if(label!=null || deadline==0L)return
        val target=externalTarget(url) ?: return
        if(!main && target.data?.scheme !in wallets.keys)return
        pending=target;deadline=SystemClock.elapsedRealtime()+90000
    }
    fun show(host:Activity,origin:String){
        val scheme=label ?: return
        val intent=pending ?: return
        if(dialog!=null || host.isFinishing || host.isDestroyed || !host.hasWindowFocus() || !origin.startsWith("https://"))return
        val zh=host.resources.configuration.locales[0].language=="zh"
        val name=when(scheme){
            "alipay","alipays"->if(zh)"支付宝" else "Alipay"
            "weixin"->if(zh)"微信" else "WeChat"
            else->"$scheme://"
        }
        dialog=AlertDialog.Builder(host)
            .setTitle(if(zh)"打开外部应用？" else "Open external app?")
            .setMessage(if(zh)"$origin 请求打开 $name" else "$origin wants to open $name")
            .setNegativeButton(if(zh)"取消" else "Cancel"){_,_->clear()}
            .setOnCancelListener { clear() }
            .setPositiveButton(if(zh)"打开" else "Open"){_,_->
                if(label==null || pending!==intent)return@setPositiveButton
                clear()
                runCatching { host.startActivity(intent) }.onFailure {
                    Toast.makeText(host,if(zh)"未安装对应应用或无法打开" else "No available app for this link",Toast.LENGTH_LONG).show()
                }
            }.show()
    }
    fun detach(){dialog?.dismiss();dialog=null}
}

private val wallets=mapOf("alipays" to "com.eg.android.AlipayGphone","alipay" to "com.eg.android.AlipayGphone","weixin" to "com.tencent.mm")

internal fun externalTarget(url:String):Intent?=runCatching {
    if(url.length !in 3..32768 || url.any { it<' ' || it=='\\' })return null
    val parsed=if(url.startsWith("intent://"))Intent.parseUri(url,Intent.URI_INTENT_SCHEME) else null
    val uri=(if(parsed==null)Uri.parse(url) else parsed.data ?: return null).normalizeScheme()
    val scheme=uri.scheme ?: return null
    if(!scheme.matches(Regex("[a-z][a-z0-9+.\\-]{1,63}")) || scheme in setOf("http","https","intent","android-app","android.resource","file","content","data","blob","about","javascript","jar","market-internal","tel","sms","smsto","mailto","mms","mmsto"))return null
    if(!uri.isHierarchical || uri.host.isNullOrBlank() || uri.userInfo!=null)return null
    val pkg=wallets[scheme] ?: parsed?.`package`
    if(pkg!=null && !pkg.matches(Regex("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+")))return null
    Intent(Intent.ACTION_VIEW,uri).addCategory(Intent.CATEGORY_BROWSABLE).setPackage(pkg)
}.getOrNull()

fun webAppLinkCheck():Boolean {
    val wallet=externalTarget("intent://platformapi/startapp#Intent;scheme=alipays;package=wrong.app;S.secret=test;launchFlags=0x1;end") ?: return false
    check(wallet.`package`==wallets["alipays"] && wallet.flags==0 && wallet.extras==null && wallet.component==null)
    check(wallet.hasCategory(Intent.CATEGORY_BROWSABLE) && wallet.action==Intent.ACTION_VIEW)
    check(externalTarget("weixin://wap/pay?test=1")?.`package`=="com.tencent.mm")
    check(externalTarget("amapuri://route/plan")?.data?.scheme=="amapuri")
    val link=WebAppLink();link.offer("example://open",true,false);check(link.label==null)
    link.gesture();link.offer("example://open",false,false);check(link.label==null)
    link.offer("example://open",true,false);check(link.label=="example");link.clear();check(link.label==null)
    return listOf("javascript://bad","file://bad","content://bad","https://example.org","intent://bad#Intent;scheme=file;end").all { externalTarget(it)==null }
}
