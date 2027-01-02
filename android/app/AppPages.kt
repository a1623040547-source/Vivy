package app.vivy.android

import android.view.View
import java.lang.ref.WeakReference
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.res.stringResource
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

internal val PageGutter = 22.dp

/** Each destination paints edge to edge and insets its own content. Covered
 * destinations stay mounted so navigating back preserves input and scroll. */
internal class AppPages(private val host: Main) {
    private val stack = mutableListOf<AppPage>()
    private var pending: Array<String>? = null
    private var pendingOrigin: String? = null
    fun readWindow(state: android.os.Bundle?) {
        pending = state?.getStringArray("window.route")
        pendingOrigin = state?.getString("window.mediaOrigin")
    }
    fun saveWindow(state: android.os.Bundle) {
        if (host.recoveryThread != null || host.live?.trial == true) return
        val page = top
        val saved = if (page == null) pending else page.address?.takeIf { page.active }?.let {
            it.save(host.versions.code.toLong(), host.thread, UpgradeDestination.mount(host))
        }
        if (saved != null) {
            state.putStringArray("window.route", saved)
            val origin = if (page == null) pendingOrigin else page.address?.takeIf {
                it.kind == "connection" && it.parent
            }?.let { host.sessions.mediaOrigin() }
            if (origin != null) state.putString("window.mediaOrigin", origin)
        }
    }

    fun restoreWindowPage(explicit: Boolean) {
        val saved = pending ?: return
        if (!host.visible() || host.live == null || !host.live.checked) return
        val origin = pendingOrigin
        pendingOrigin = null
        pending = null
        if (explicit || active || host.recoveryThread != null || host.live.trial || !host.live.current()) return
        val address = WindowRoute.read(saved, host.versions.code.toLong(), host.thread,
            UpgradeDestination.mount(host)) ?: return
        if (address.kind == "connection") {
            host.sessions.restoreMediaOrigin(if (address.parent) origin else null)
            host.connections.restoreMedia(address.id, address.parent)
        } else openSkillLibrary(host.live, address.kind == "apps", restored = address)
    }

    val active get() = stack.isNotEmpty()
    var generation by mutableStateOf(0L)
        private set
    fun invalidatePageReferences(){ generation++ }
    val top get()=stack.lastOrNull()

    // Only the returning destination reserves space. Neither the toolbar nor the composer is covered.
    private var calendarReturn by mutableStateOf<Pair<WeakReference<View>, Long>?>(null)
    fun showCalendarReturn() {
        val target = top?.view ?: host.live?.view ?: return
        calendarReturn = WeakReference<View>(target) to generation
    }
    fun clearCalendarReturn() { calendarReturn = null }

    @Composable
    fun CalendarReturn(view: View, ink: Color) {
        val notice = calendarReturn ?: return
        if (notice.first.get() !== view || notice.second != generation) return
        val timeout = LocalAccessibilityManager.current?.calculateRecommendedTimeoutMillis(
            4000L, containsText = true) ?: 4000L
        LaunchedEffect(notice) {
            kotlinx.coroutines.delay(timeout)
            if (calendarReturn === notice) clearCalendarReturn()
        }
        Text(stringResource(R.string.vi_calendar_handoff),
            Modifier.widthIn(max = 680.dp).fillMaxWidth().padding(horizontal = PageGutter, vertical = 6.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
            color = ink.copy(alpha = .78f), fontSize = 14.sp, lineHeight = 20.sp,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
    }

    private fun clearInput() {
        host.currentFocus?.clearFocus()
        WindowInsetsControllerCompat(host.window, host.frame).hide(WindowInsetsCompat.Type.ime())
    }

    fun open(title: String, scroll: Boolean = true,
             action: (@Composable (AppPage) -> Unit)? = null,
             privateInput: Boolean = false,
             paged: Boolean = false,
             address: WindowRoute? = null,
             content: @Composable ColumnScope.(AppPage) -> Unit) {
        if (host.isDestroyed || host.isFinishing || !host.hasWindow()) return
        settle()
        clearInput()
        val view = ComposeView(host)
        if (privateInput) {
            view.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            view.isSaveEnabled = false
        }
        if (address != null && address.kind != "connection" && address.id.isNotEmpty() && stack.none { it.address?.id?.isNotEmpty() == true })
            view.id = R.id.vi_skill_page
        val page = AppPage(this, view)
        page.address = address
        stack.lastOrNull()?.active = false
        generation++
        stack.add(page)
        UpgradeDestination.pageChanged(host)
        view.setContent {
            PredictiveBackHandler(enabled = page.active) { gesture ->
                try {
                    gesture.collect { event ->
                        if (current(page) && page.onBack == null) {
                            settle()
                            reveal(page)
                            view.translationX = direction(view) * event.progress * .65f
                        }
                    }
                    page.back()
                } catch (cancel: CancellationException) {
                    if (current(page)) enter(page)
                    throw cancel
                }
            }
            PageContent(page, title, scroll && !paged, paged, action, content)
        }
        view.translationX = direction(view)
        host.frame.addView(view, -1, -1)
        enter(page)
    }

    private fun direction(view: View): Float =
        host.frame.width.toFloat() * if (view.layoutDirection == View.LAYOUT_DIRECTION_RTL) -1 else 1

    private fun behind(page: AppPage) = stack.getOrNull(stack.indexOf(page) - 1)?.view ?: host.live?.view

    private fun reveal(page: AppPage) {
        behind(page)?.visibility = View.VISIBLE
        page.view.animate().cancel()
    }

    private fun enter(page: AppPage) {
        page.view.animate().translationX(0f).setDuration(260)
            .setInterpolator(android.view.animation.DecelerateInterpolator())
            .withEndAction {
                if (current(page)) {
                    behind(page)?.visibility = View.INVISIBLE
                    page.onEntered?.invoke()
                    page.onEntered = null
                }
            }
            .start()
    }

    fun destinationChanged(page: AppPage) {
        if(current(page)) UpgradeDestination.pageChanged(host)
    }

    fun current(page: AppPage) = stack.lastOrNull() === page

    private var departing: AppPage? = null
    private fun settle() {
        val page = departing ?: return
        departing = null
        dispose(page)
    }

    private fun dispose(page: AppPage) {
        page.view.animate().cancel()
        host.frame.removeView(page.view)
        page.view.disposeComposition()
        page.onEntered = null
        page.onBack = null
    }

    fun dismiss(page: AppPage, animate: Boolean = true) {
        val index = stack.indexOf(page)
        if (index < 0) return
        settle()
        clearInput()
        val top = stack.removeAt(stack.lastIndex)
        top.active = false
        top.view.animate().cancel()
        while (stack.size > index) dispose(stack.removeAt(stack.lastIndex))
        stack.lastOrNull()?.active = true
        UpgradeDestination.pageChanged(host)
        generation++
        (stack.lastOrNull()?.view ?: host.live?.view)?.visibility = View.VISIBLE
        departing = top
        if (!animate || !top.view.isLaidOut) settle()
        else top.view.animate().translationX(direction(top.view)).setDuration(220)
            .setInterpolator(android.view.animation.AccelerateDecelerateInterpolator())
            .withEndAction { if (departing === top) settle() }.start()
    }

    fun composeInChat() {
        val screen=host.live ?: return
        stack.firstOrNull()?.let { dismiss(it) }
        screen.view.post {
            if(screen.current() && !active) {
                screen.composerFocus.requestFocus()
                WindowInsetsControllerCompat(host.window,host.frame).show(WindowInsetsCompat.Type.ime())
            }
        }
    }

    fun clear() {
        settle()
        stack.firstOrNull()?.let { dismiss(it, false) }
    }

    @Composable
    private fun PageContent(page: AppPage, title: String, scroll: Boolean, paged: Boolean,
                            action: (@Composable (AppPage) -> Unit)?,
                            content: @Composable ColumnScope.(AppPage) -> Unit) {
        val style = DialogStyle.current(host)
        val ink = Color(style.ink)
        val back = if (host.resources.configuration.locales[0].language == "zh") "返回" else "Back"
        MaterialTheme(colorScheme = pageScheme(style.ink,style.surface,style.accent)) {
            Surface(Modifier.fillMaxSize().semantics { paneTitle = title }) {
                Column(Modifier.fillMaxSize().safeDrawingPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.widthIn(max = 680.dp).fillMaxWidth().heightIn(min = 60.dp)) {
                        IconButton(page::back, Modifier.align(Alignment.CenterStart).padding(start = 6.dp)
                            .semantics { contentDescription = back }) {
                            Glyph("arrow", ink, Modifier.rotate(90f))
                        }
                        if (action != null) Box(Modifier.align(Alignment.CenterEnd)) { action(page) }
                        val custom = page.titleContent
                        if (custom != null) Box(Modifier.align(Alignment.Center).padding(horizontal=58.dp)) {
                            custom()
                        } else Text(title, Modifier.align(Alignment.Center).padding(horizontal = 58.dp)
                            .semantics { heading() }, fontSize = 19.sp, fontWeight = FontWeight.SemiBold,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    CalendarReturn(page.view, ink)
                    // Tab panes own their insets. The viewport still respects safe drawing and tablet width.
                    val inset = if (paged) 0.dp else PageGutter
                    Column(Modifier.weight(1f).widthIn(max = 680.dp).fillMaxWidth()
                        .then(if (scroll) Modifier.verticalScroll(rememberScrollState()) else Modifier)
                        .padding(start = inset, end = inset, top = 12.dp, bottom = 24.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        content(page)
                    }
                }
            }
        }
    }
}

internal class AppPage(private val pages: AppPages, val view: ComposeView) {
    var address: WindowRoute? = null
    var applicationId:String?=null
        set(value) {
            if(field==value)return
            field=value
            pages.destinationChanged(this)
        }
    var titleContent by mutableStateOf<(@Composable () -> Unit)?>(null)
    var active by mutableStateOf(true)
    var onEntered: (() -> Unit)? = null
    var interceptsBack by mutableStateOf(false)
        private set
    var onBack: (() -> Unit)? = null
        set(value) { field = value; interceptsBack = value != null }
    val isShowing get() = pages.current(this)
    fun back() { if (isShowing) (onBack ?: ::dismiss).invoke() }
    fun dismiss() = pages.dismiss(this)
    fun cancel() = dismiss()
}

// Shared with the isolated renderer. Standalone apps retain their own Material defaults.
internal fun pageScheme(text:Int,surface:Int,accent:Int):ColorScheme {
    val ink=Color(text)
    val paper=Color(surface)
    val muted=ink.copy(alpha=.64f)
    return lightColorScheme(
            background = paper, surface = paper, onSurface = ink, onBackground = ink,
            primary = Color(accent), onPrimary = paper, onSurfaceVariant = muted,
            surfaceVariant = ink.copy(alpha = .045f), outline = ink.copy(alpha = .26f),
            outlineVariant = ink.copy(alpha = .09f)
        )
}

/** Only for a user-initiated action that discards data or interrupts other work. */
@Composable internal fun ConfirmAction(
    title:String, consequence:String, action:String, cancel:String,
    dismiss:()->Unit, confirm:()->Unit
) {
    val colors=androidx.compose.material3.MaterialTheme.colorScheme
    androidx.compose.material3.AlertDialog(
        onDismissRequest=dismiss,
        modifier=Modifier.padding(horizontal=16.dp),
        properties=androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth=false),
        containerColor=colors.surface,
        title={ Text(title) },
        text={ Text(consequence) },
        dismissButton={ androidx.compose.material3.TextButton(dismiss){Text(cancel,color=colors.onSurface)} },
        confirmButton={ androidx.compose.material3.TextButton(confirm){Text(action,color=colors.error)} }
    )
}
