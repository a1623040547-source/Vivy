package app.vivy.android

import android.view.View
import android.view.WindowManager.LayoutParams.FLAG_SECURE
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/** Activity destinations share Main's one inset-adjusted viewport. Covered
 * destinations stay mounted so navigating back preserves input and scroll. */
internal class AppPages(private val host: Main) {
    private val stack = mutableListOf<AppPage>()
    private var ownSecureFlag = false
    val active get() = stack.isNotEmpty()

    private fun clearInput() {
        host.currentFocus?.clearFocus()
        WindowInsetsControllerCompat(host.window, host.frame).hide(WindowInsetsCompat.Type.ime())
    }

    fun open(title: String, secure: Boolean = false, scroll: Boolean = true,
             content: @Composable ColumnScope.(AppPage) -> Unit) {
        if (host.isDestroyed || host.isFinishing) return
        clearInput()
        if (secure && host.window.attributes.flags and FLAG_SECURE == 0) {
            host.window.addFlags(FLAG_SECURE)
            ownSecureFlag = true
        }
        val view = ComposeView(host)
        if (secure) {
            view.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            view.isSaveEnabled = false
        }
        val page = AppPage(this, view, secure)
        val previous = stack.lastOrNull()
        previous?.view?.visibility = View.INVISIBLE
        if (previous == null) host.live?.view?.visibility = View.INVISIBLE
        stack.add(page)
        view.setContent {
            BackHandler { page.back() }
            PageContent(page, title, scroll, content)
        }
        host.frame.addView(view, -1, -1)
    }

    fun current(page: AppPage) = stack.lastOrNull() === page

    fun dismiss(page: AppPage) {
        val index = stack.indexOf(page)
        if (index < 0) return
        clearInput()
        while (stack.size > index) {
            val removed = stack.removeAt(stack.lastIndex)
            host.frame.removeView(removed.view)
            removed.view.disposeComposition()
            removed.onBack = null
        }
        (stack.lastOrNull()?.view ?: host.live?.view)?.visibility = View.VISIBLE
        if (ownSecureFlag && stack.none { it.secure }) {
            host.window.clearFlags(FLAG_SECURE)
            ownSecureFlag = false
        }
    }

    fun clear() { stack.firstOrNull()?.let(::dismiss) }

    @Composable
    private fun PageContent(page: AppPage, title: String, scroll: Boolean,
                            content: @Composable ColumnScope.(AppPage) -> Unit) {
        val style = DialogStyle.current(host)
        val ink = Color(style.ink)
        val paper = Color(style.surface)
        val muted = ink.copy(alpha = .64f)
        val back = if (host.resources.configuration.locales[0].language == "zh") "返回" else "Back"
        MaterialTheme(colorScheme = lightColorScheme(
            background = paper, surface = paper, onSurface = ink, onBackground = ink,
            primary = Color(style.accent), onPrimary = paper, onSurfaceVariant = muted,
            surfaceVariant = ink.copy(alpha = .045f), outline = ink.copy(alpha = .26f),
            outlineVariant = ink.copy(alpha = .09f)
        )) {
            Surface(Modifier.fillMaxSize().semantics { paneTitle = title }) {
                Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.widthIn(max = 680.dp).fillMaxWidth().heightIn(min = 60.dp)) {
                        IconButton(page::back, Modifier.align(Alignment.CenterStart).padding(start = 6.dp)
                            .semantics { contentDescription = back }) {
                            Glyph("arrow", ink, Modifier.rotate(90f))
                        }
                        Text(title, Modifier.align(Alignment.Center).padding(horizontal = 58.dp)
                            .semantics { heading() }, fontSize = 19.sp, fontWeight = FontWeight.SemiBold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Column(Modifier.weight(1f).widthIn(max = 680.dp).fillMaxWidth()
                        .then(if (scroll) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                        .padding(start = 22.dp, end = 22.dp, top = 12.dp, bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        content(page)
                    }
                }
            }
        }
    }
}

internal class AppPage(private val pages: AppPages, val view: ComposeView, val secure: Boolean) {
    var onBack: (() -> Unit)? = null
    val isShowing get() = pages.current(this)
    fun back() { if (isShowing) (onBack ?: ::dismiss).invoke() }
    fun dismiss() = pages.dismiss(this)
    fun cancel() = dismiss()
}
