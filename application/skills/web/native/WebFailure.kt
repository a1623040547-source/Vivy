package app.vivy.android

import android.webkit.WebViewClient

/** Only stable codes cross the browser boundary. URLs and WebView error strings can contain secrets. */
internal object WebFailure {
    // The shared Skill contract has a small vocabulary. Preserve the Web-specific
    // diagnosis in data.reason instead of letting the worker discard it.
    fun category(reason:String)=when(reason){
        "dns","connect"->"network"
        "network_timeout"->"timeout"
        "site_denied"->"denied"
        "authentication"->"auth"
        "unsafe","tls"->"protected"
        "http"->"api"
        "protocol","renderer"->"unavailable"
        "response_limit"->"too_large"
        else->reason
    }
    fun transport(code:Int)=when(code){
        WebViewClient.ERROR_HOST_LOOKUP->"dns"
        WebViewClient.ERROR_CONNECT->"connect"
        WebViewClient.ERROR_TIMEOUT->"network_timeout"
        WebViewClient.ERROR_FAILED_SSL_HANDSHAKE->"tls"
        WebViewClient.ERROR_REDIRECT_LOOP->"redirect"
        WebViewClient.ERROR_UNSUPPORTED_AUTH_SCHEME, WebViewClient.ERROR_AUTHENTICATION,
        WebViewClient.ERROR_PROXY_AUTHENTICATION->"authentication"
        WebViewClient.ERROR_UNSAFE_RESOURCE->"unsafe"
        WebViewClient.ERROR_UNSUPPORTED_SCHEME, WebViewClient.ERROR_BAD_URL->"invalid"
        else->"network"
    }
    fun http(status:Int)=when(status){
        401,403,451->"site_denied"
        404,410->"not_found"
        429->"rate_limit"
        else->"http"
    }
    fun label(reason:String,status:Int,zh:Boolean):String {
        fun t(en:String,cn:String)=if(zh)cn else en
        val title=when(reason){
            "site_denied"->t("Site denied access","网站拒绝访问")
            "rate_limit"->t("Site rate limit","网站限流")
            "authentication"->t("Sign-in required","需要身份验证")
            "tls"->t("Secure connection failed","安全连接失败")
            "dns"->t("Address not resolved","域名解析失败")
            "connect","network"->t("Connection failed","网络连接失败")
            "network_timeout","timeout"->t("Timed out","请求超时")
            "redirect"->t("Redirect blocked","页面跳转受阻")
            "unsafe"->t("Unsafe page blocked","已拦截不安全页面")
            "unconfirmed"->t("Result unknown","操作结果待核实")
            "stale"->t("Page changed","页面已变化")
            "protocol","unavailable","renderer"->t("Browser unavailable","浏览器暂不可用")
            else->if(status>0)t("Page unavailable","网页不可用") else t("Action unavailable","操作未完成")
        }
        return if(status>0)"$title · $status" else title
    }
}
