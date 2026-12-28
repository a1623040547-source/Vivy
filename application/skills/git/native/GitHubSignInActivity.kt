package app.vivy.android

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class GitHubSignInActivity : ComponentActivity() {
    private val api = GitHubAuthApi()
    private val epoch = GitHubAuth.epoch()
    private val ink = Color(0xff191919)
    private fun t(en: String, zh: String) = if (resources.configuration.locales[0].language == "zh") zh else en

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        if (Build.VERSION.SDK_INT >= 30)
            window.decorView.importantForContentCapture = View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = true
            isAppearanceLightNavigationBars = true
        }
        val repo = intent.getStringExtra("repo").orEmpty()
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = ink, surface = Color.White)) {
                Surface(Modifier.fillMaxSize(), color = Color.White) {
                    Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing).imePadding(),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.fillMaxWidth().heightIn(min = 56.dp), contentAlignment = Alignment.Center) {
                            IconButton(onClick = { finish() }, modifier = Modifier.align(Alignment.CenterStart)
                                .semantics { contentDescription = t("Cancel", "取消") }) { Glyph("close", ink) }
                            Text("GitHub", fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                        }
                        CompositionLocalProvider(LocalSaveableStateRegistry provides null) { Form(repo) }
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        api.close()
        super.onDestroy()
    }

    @Composable
    private fun Form(repo: String) {
        var device by remember { mutableStateOf(false) }
        var value by remember(device) { mutableStateOf("") }
        var privateRepos by remember { mutableStateOf(false) }
        var code by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf("") }
        val scope = rememberCoroutineScope()
        val muted = MaterialTheme.colorScheme.onSurfaceVariant

        fun external(url: Uri) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, url).addCategory(Intent.CATEGORY_BROWSABLE))
            } catch (_: Exception) {
                error = t("No browser could open GitHub. Try a different browser.", "无法打开 GitHub，请检查系统浏览器。")
            }
        }

        fun createToken() {
            @Suppress("DEPRECATION")
            val page = intent.getParcelableExtra<Intent>("tokenBrowser")
            if (page?.component?.packageName == packageName && runCatching { startActivity(page) }.isSuccess)
                return
            external(GitHubAuth.tokenPage(repo))
        }

        fun submit() {
            if (isFinishing || isDestroyed || busy) return
            val input = value.trim()
            if (device && !input.matches(Regex("[a-zA-Z0-9.-]{6,64}"))) {
                error = t("Enter the public OAuth client ID.", "请填写公开的 OAuth Client ID。")
                return
            }
            if (!device && !input.startsWith("github_pat_") && !input.startsWith("ghp_")) {
                error = t("Enter a GitHub personal access token.", "请填写 GitHub 个人访问令牌。")
                return
            }
            // A device code is displayed in clear text. Secure this window before
            // requesting it and never clear the flag on the same surface.
            if(device) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            busy = true
            value = ""
            error = ""
            scope.launch {
                try {
                    val grant = if (device) api.device(input, privateRepos) { code = it }
                        else GitHubAuthApi.Grant(input)
                    val login = api.login(grant)
                    val encrypted = withContext(Dispatchers.IO) { GitHubAuthStore.seal(grant, login) }
                    if (isFinishing || isDestroyed) return@launch
                    if (GitHubAuth.epoch() == epoch) {
                        GitHubAuthStore.store(this@GitHubSignInActivity, encrypted)
                        setResult(RESULT_OK)
                    }
                    finish()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    busy = false
                    code = ""
                    error = when ((e as? GitHubAuthApi.Rejected)?.code) {
                        "invalid_token" -> t("GitHub rejected this token. Check its expiry.", "GitHub 未接受令牌，请检查有效期。")
                        "client" -> t("This client ID must support device flow.", "请使用已启用设备授权的 Client ID。")
                        "expired_token" -> t("The code expired. Get a new code.", "设备码已过期，请重新获取。")
                        "access_denied" -> t("Authorization declined.", "授权已拒绝。")
                        "limited" -> t("GitHub restricted this request. Try again later.", "GitHub 限制了本次请求，请稍后重试。")
                        else -> t("Couldn’t connect to GitHub. Try again.", "未能连接 GitHub，请重试。")
                    }
                }
            }
        }

        Column(Modifier.widthIn(max = 520.dp).fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(horizontal = 22.dp, vertical = 18.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(if (device) t("Device authorization", "设备授权") else t("Connect GitHub", "连接 GitHub"),
                fontWeight = FontWeight.SemiBold, fontSize = 18.sp,lineHeight=24.sp)
            if (repo.isNotEmpty()) Text(repo, fontWeight = FontWeight.Medium, fontSize = 16.sp)
            if (!busy) {
                if (device) {
                    Text(t("Use the public client ID of a GitHub OAuth app with device flow enabled. You’ll approve in your browser.",
                        "填写已启用设备授权的 GitHub OAuth 应用的公开 Client ID，然后在系统浏览器中授权。"), color = muted)
                } else {
                    Text(t("Grant only the permissions you need. Publishing requires Contents write access to the target repository.",
                        "只授予这项工作需要的权限。发布文件需要目标仓库的内容写入权限。"), color = muted)
                }
                key(device) {
                    OutlinedTextField(value, { if (it.length <= 1024) value = it; error = "" },
                        modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), singleLine = true,
                        label = { Text(if (device) "Client ID" else t("Personal access token", "个人访问令牌")) },
                        keyboardOptions = KeyboardOptions(
                            keyboardType = if (device) KeyboardType.Ascii else KeyboardType.Password,
                            autoCorrectEnabled = false),
                        visualTransformation = if (device) VisualTransformation.None else PasswordVisualTransformation())
                }
                if (device) Row(Modifier.fillMaxWidth().heightIn(min=48.dp)
                    .toggleable(privateRepos, role = Role.Switch) { privateRepos=it }, verticalAlignment = Alignment.CenterVertically) {
                    Text(t("Include private repositories", "包含私有仓库"), Modifier.weight(1f))
                    Switch(privateRepos, null)
                } else {
                    Text(t("Encrypted on this device. Never paste the token into chat.",
                        "令牌仅在本机加密保存。不要粘贴到会话。"), color=muted, fontSize=14.sp)
                }
            } else {
                if (code.isNotEmpty()) {
                    Text(t("Enter this code at github.com/login/device.", "请在 github.com/login/device 输入以下设备码。"))
                    SelectionContainer {
                        Text(code, fontSize = 25.sp, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold)
                    }
                    Button({ external(Uri.parse("https://github.com/login/device")) }, Modifier.fillMaxWidth()) {
                        Text(t("Open GitHub in browser", "在系统浏览器打开 GitHub"))
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text(if (code.isEmpty()) t("Connecting…", "正在连接…") else t("Waiting for approval…", "等待授权…"))
                }
            }
            if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error, fontSize = 14.sp)
            if (!busy) {
                Button(onClick = ::submit, enabled = value.isNotBlank(),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), shape = RoundedCornerShape(14.dp)) {
                    Text(if (device) t("Get code", "获取设备码") else t("Connect", "连接"))
                }
                Column(Modifier.fillMaxWidth(),horizontalAlignment=Alignment.CenterHorizontally){
                    if(!device)TextButton(onClick=::createToken){
                        Text(t("Create a token on GitHub", "前往 GitHub 创建令牌"))
                    }
                    TextButton(onClick = { value="";device = !device;error = "" }) {
                        Text(if (device) t("Use a token", "改用访问令牌") else t("Use a device code", "改用设备授权"))
                    }
                }
            }
        }
    }
}
