package app.vivy.android

import android.annotation.SuppressLint
import android.app.Application
import android.content.Intent
import android.net.http.SslError
import android.os.Bundle
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.*
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import java.net.URI
import java.util.function.Consumer

object WebBrowser {
    private val route = ReturnToChat(49)
    internal fun allowed(url: String): Boolean = runCatching {
        val uri = URI(url)
        uri.scheme.equals("https", true) && !uri.host.isNullOrEmpty() &&
            uri.rawUserInfo == null && (uri.port == -1 || uri.port in 1..65535)
    }.getOrDefault(false)

    fun open(host: Main, url: String): Boolean {
        val target = url.trim()
        if (route.pending || host.isDestroyed || host.isFinishing || !allowed(target)) return false
        return runCatching {
            host.startActivity(Intent(host, WebBrowserActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra("start", target))
            true
        }.getOrDefault(false)
    }

    fun guidedIntent(host: Main, url: String, brief: String): Intent? {
        val target = url.trim()
        if (!allowed(target) || brief.isBlank()) return null
        return Intent(host, WebBrowserActivity::class.java)
            .putExtra("start", target).putExtra("guided", true).putExtra("brief", brief.take(240))
    }

    fun guide(host: Main, url: String, brief: String, done: Consumer<Boolean>): Boolean {
        val intent = guidedIntent(host, url, brief) ?: return false
        return route.launch(host, intent, done)
    }

    @JvmStatic fun result(host: Main, code: Int, result: Int): Boolean = route.result(host, code, result)
}

/** This process owns a separate WebView data directory and has no bridge to the worker. */
class WebBrowserActivity : ComponentActivity() {
    private companion object { var initialized = false }
    private var page by mutableStateOf<WebView?>(null)
    private var starting by mutableStateOf(true)
    private val appLink=WebAppLink()
    private var guided = false
    private var brief = ""
    private var origin by mutableStateOf("")
    private var loaded by mutableStateOf(false)
    private var pageProgress by mutableIntStateOf(0)
    private var back by mutableStateOf(false)
    private var forward by mutableStateOf(false)
    private var problem by mutableStateOf("")
    private var transportFailure by mutableStateOf(false)
    private var clearing by mutableStateOf(false)
    private val ink = Color(0xff191919)
    private val chinese get()=resources.configuration.locales[0].language == "zh"
    private fun t(en: String, zh: String) = if (chinese) zh else en

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        if (Application.getProcessName() != "$packageName:browser") return finish()
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = true
            isAppearanceLightNavigationBars = true
        }
        guided = intent.getBooleanExtra("guided", false)
        if (guided) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        brief = intent.getStringExtra("brief").orEmpty()
        // This activity starts in a cold process. Let a platform view draw
        // before initializing Compose and Chromium on the same main thread.
        val opening = android.widget.TextView(this).apply {
            text = t("Opening browser…", "正在打开浏览器…")
            gravity = android.view.Gravity.CENTER
            setTextColor(0xff191919.toInt())
            setBackgroundColor(android.graphics.Color.WHITE)
            textSize = 16f
        }
        setContentView(opening)
        opening.postOnAnimation {
            opening.post {
                if (!isDestroyed && !isFinishing) setContent { Browser() }
            }
        }
    }

    // WebView initialization needs the main thread. Draw the browser controls first.
    private fun openPage() {
        if (!starting || isFinishing || isDestroyed) return
        try {
            if (!initialized) {
                WebView.setDataDirectorySuffix("skills-browser")
                WebView.setWebContentsDebuggingEnabled(false)
                initialized = true
            }
            page = createBrowser()
            starting = false
            visit(intent)
        } catch (_: Exception) {
            android.widget.Toast.makeText(this, t("WebView unavailable", "浏览器不可用"),
                android.widget.Toast.LENGTH_SHORT).show()
            finish()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (!clearing && !guided) {
            if (starting) setIntent(intent) else visit(intent)
        }
    }

    private fun visit(request: Intent) {
        val url = request.getStringExtra("start") ?: return
        request.removeExtra("start")
        navigate(url)
    }

    private fun navigate(url: String) {
        if (!WebBrowser.allowed(url)) {
            problem = t("Enter a valid HTTPS address.", "请输入有效的 HTTPS 地址。")
            return
        }
        problem = ""
        loaded = false
        origin = URI(url).rawAuthority
        page?.loadUrl(url)
    }

    private fun location(view: WebView, url: String?) {
        if (url != null && WebBrowser.allowed(url)) origin = URI(url).rawAuthority
        back = view.canGoBack()
        forward = view.canGoForward()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun createBrowser() = WebView(this).apply {
        setOnTouchListener { _,e->if(e.actionMasked==android.view.MotionEvent.ACTION_UP)appLink.gesture();false }
        isSaveEnabled = false
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowContentAccess = false
            allowFileAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            javaScriptCanOpenWindowsAutomatically = false
            setGeolocationEnabled(false)
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
        webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, value: Int) { this@WebBrowserActivity.pageProgress = value }
            override fun onPermissionRequest(request: PermissionRequest) = request.deny()
            override fun onConsoleMessage(message: ConsoleMessage) = true
        }
        webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val target=request.url.toString()
                if(WebBrowser.allowed(target))return false
                val source=webOrigin(view.url)
                if(source.isNotEmpty() && problem.isBlank()){
                    appLink.offer(target,request.isForMainFrame,request.hasGesture())
                    appLink.show(this@WebBrowserActivity,source)
                }
                return true
            }

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val scheme = request.url.scheme
                if (scheme == "https" && request.url.userInfo == null) return null
                if (!request.isForMainFrame && (scheme == "data" || scheme == "blob" || scheme == "about")) return null
                return WebResourceResponse("text/plain", "UTF-8", 403, "Blocked", emptyMap(),
                    java.io.ByteArrayInputStream(ByteArray(0)))
            }

            override fun onPageStarted(view: WebView, url: String, icon: android.graphics.Bitmap?) {
                transportFailure = false
                appLink.navigating()
                loaded = false
                if (!WebBrowser.allowed(url)) { view.stopLoading(); return }
                problem = ""
                location(view, url)
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String?, reload: Boolean) =
                location(view, url)

            override fun onPageFinished(view: WebView, url: String?) {
                location(view, view.url)
                loaded = url != null && url == view.url && WebBrowser.allowed(url) && problem.isBlank()
            }

            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                if (request.isForMainFrame) {
                    loaded = false
                    problem = WebFailure.label(WebFailure.http(response.statusCode),response.statusCode,chinese)
                }
            }

            override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                handler.cancel()
                if(error.url==view.url)problem=WebFailure.label("tls",0,chinese)
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) {
                    transportFailure = true
                    loaded = false
                    if (problem.isEmpty()) problem = WebFailure.label(WebFailure.transport(error.errorCode),0,chinese)
                }
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                release(crashed = true)
                finish()
                return true
            }
        }
    }

    private fun release(crashed: Boolean = false) {
        val view = page ?: return
        page = null
        (view.parent as? ViewGroup)?.removeView(view)
        if (!crashed) {
            view.stopLoading()
            if (clearing) {
                view.clearHistory()
                view.clearCache(true)
            }
        }
        view.destroy()
    }

    private fun clearSites() {
        if (clearing) return
        clearing = true
        release()
        WebStorage.getInstance().deleteAllData()
        WebViewDatabase.getInstance(this).clearHttpAuthUsernamePassword()
        CookieManager.getInstance().removeAllCookies {
            CookieManager.getInstance().flush()
            finish()
        }
    }

    override fun onResume() { super.onResume(); page?.onResume() }
    override fun onPause() { page?.onPause(); super.onPause() }
    override fun onDestroy() { appLink.clear(); release(); super.onDestroy() }

    @Composable
    private fun Browser() {
        LaunchedEffect(Unit) {
            withFrameNanos { }
            withFrameNanos { }
            openPage()
        }
        var editing by remember { mutableStateOf(false) }
        var address by remember { mutableStateOf("") }
        var confirm by remember { mutableStateOf(false) }
        val focus = remember { FocusRequester() }
        BackHandler {
            when {
                clearing -> Unit
                editing -> editing = false
                back -> page?.goBack()
                else -> finish()
            }
        }
        fun go() {
            val input = address.trim()
            val target = if ("://" in input) input else "https://$input"
            navigate(target)
            if (WebBrowser.allowed(target)) editing = false
        }
        MaterialTheme(colorScheme = lightColorScheme(primary = ink, surface = Color.White)) {
            Surface(Modifier.fillMaxSize(), color = Color.White) {
                Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing).imePadding()) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { if (editing) editing = false else finish() },
                            modifier = Modifier.semantics {
                                contentDescription = if (guided) t("Cancel", "取消") else t("Close", "关闭")
                            }) {
                            Glyph("close", ink)
                        }
                        Box(Modifier.weight(1f).clip(CircleShape).background(ink.copy(alpha = .055f))
                            .heightIn(min = 40.dp).padding(horizontal = 14.dp), contentAlignment = Alignment.CenterStart) {
                            if (editing) {
                                BasicTextField(address, { if (it.length <= 8192) address = it },
                                    Modifier.fillMaxWidth().focusRequester(focus).semantics {
                                        contentDescription = t("Website address", "网站地址")
                                    }, singleLine = true, textStyle = TextStyle(fontSize = 15.sp, color = ink),
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri,
                                        autoCorrectEnabled = false, imeAction = ImeAction.Go),
                                    keyboardActions = KeyboardActions(onGo = { go() }))
                                LaunchedEffect(Unit) { focus.requestFocus() }
                            } else Text(if (starting) t("Opening browser…", "正在打开浏览器…") else origin, Modifier.fillMaxWidth().clickable(enabled = !starting) {
                                address = "https://$origin"
                                editing = true
                            }.padding(vertical = 8.dp), fontSize = 15.sp, maxLines = 1,
                                overflow = TextOverflow.Ellipsis)
                        }
                        TextButton(enabled = !starting, onClick = { if (editing) go() else page?.reload() }) {
                            Text(if (editing) t("Go", "前往") else t("Reload", "刷新"))
                        }
                    }
                    if (starting) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp))
                    else if (pageProgress in 1..99) LinearProgressIndicator({ pageProgress / 100f },
                        Modifier.fillMaxWidth().height(2.dp))
                    else HorizontalDivider(color = ink.copy(alpha = .08f))
                    if (guided && brief.isNotBlank()) {
                        Text(brief, Modifier.fillMaxWidth().padding(horizontal = 16.dp,vertical = 10.dp),
                            fontSize = 14.sp, lineHeight = 19.sp, color = ink)
                        HorizontalDivider(color = ink.copy(alpha = .08f))
                    }
                    if (!transportFailure && problem.isNotBlank()) Text(problem, Modifier.padding(14.dp),
                        color = MaterialTheme.colorScheme.error, fontSize = 14.sp)
                    val web = page
                    if (transportFailure && !clearing) {
                        Box(Modifier.fillMaxWidth().weight(1f).padding(24.dp), contentAlignment = Alignment.Center) {
                            Text(problem, color = ink, fontSize = 16.sp)
                        }
                    } else if (web != null && !clearing)
                        AndroidView({ web }, Modifier.fillMaxWidth().weight(1f).clipToBounds())
                    else Spacer(Modifier.weight(1f))
                    HorizontalDivider(color = ink.copy(alpha = .08f))
                    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { page?.goBack() }, enabled = back, modifier = Modifier.semantics {
                            contentDescription = t("Back", "后退")
                        }) { Glyph("arrow", LocalContentColor.current, Modifier.rotate(90f)) }
                        IconButton(onClick = { page?.goForward() }, enabled = forward, modifier = Modifier.semantics {
                            contentDescription = t("Forward", "前进")
                        }) { Glyph("arrow", LocalContentColor.current, Modifier.rotate(-90f)) }
                        Spacer(Modifier.weight(1f))
                        if (guided) {
                            Button(onClick = { setResult(RESULT_OK); finish() },
                                enabled = loaded && !clearing && !editing && problem.isBlank() && page != null) {
                                Text(t("Done", "已完成"))
                            }
                        } else {
                            IconButton(onClick = { confirm = true }, enabled = !starting && !clearing,
                                modifier = Modifier.semantics {
                                    contentDescription = t("Clear this browser’s site data", "清除此浏览器的网站数据")
                                }) { Glyph("delete", LocalContentColor.current, Modifier.size(20.dp)) }
                        }
                    }
                }
            }
            if (confirm) AlertDialog(
                onDismissRequest = { confirm = false },
                title = { Text(t("Clear this browser’s site data?", "清除此浏览器的网站数据？")) },
                text = { Text(t("You’ll sign out of sites in this browser. Agent tabs and sign-ins are unaffected.",
                    "将退出此浏览器中的网站。助手的标签页和登录状态不受影响。")) },
                confirmButton = { TextButton({ confirm = false; clearSites() }) { Text(t("Clear", "清除")) } },
                dismissButton = { TextButton({ confirm = false }) { Text(t("Cancel", "取消")) } })
        }
    }
}
