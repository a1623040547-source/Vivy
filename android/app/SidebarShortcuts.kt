package app.vivy.android

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.launch
import androidx.lifecycle.lifecycleScope
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal val DeviceEntry.sidebarId get() =
    "device:$id:" + java.net.URLEncoder.encode(key, "UTF-8") + ":$firstInstallTime"

@Composable
internal fun SidebarActions(s: ChatScreen, id: String, exit: (() -> Unit) -> Unit,
                            close: () -> Unit, reorder: Boolean = false, device: DeviceEntry? = null) {
    val host = s.host
    val pins = host.skills.sidebar
    val order = pins.ids ?: return
    val index = order.indexOf(id)
    fun live() = host.skills.library.installed().find { it.id == id && it.visible && !it.portable }
    DropdownMenuItem(text = { Text(if (index < 0) s.host.getString(R.string.vi_sidebar_pin_shortcut) else s.host.getString(R.string.vi_sidebar_unpin_shortcut)) },
        onClick = {
            close()
            if (s.current() && pins.ids == order) {
                val next = SidebarOrder.toggle(order, id)
                if (next == order) host.message(s.host.getString(R.string.vi_sidebar_max_pins))
                else pins.save(next)
            }
        })
    if (reorder && index >= 0) for (delta in listOf(-1,1)) if (index + delta in order.indices) {
        DropdownMenuItem(text = { Text(if (delta < 0) s.host.getString(R.string.vi_sidebar_move_up) else s.host.getString(R.string.vi_sidebar_move_down)) },
            onClick = {
                close()
                if (s.current() && pins.ids == order) pins.save(SidebarOrder.move(order,id,index+delta))
            })
    }
    if (device != null) {
        if (!s.trial && device.available) DeviceMenu(s,device,close)
        return
    }
    val item = live() ?: return
    fun navigate(fresh: Boolean) {
        close()
        exit {
            if (s.current() && live()?.workspace == item.workspace) {
                try {
                    if (fresh) host.sessions.fresh(item.workspace) else host.sessions.develop(item.workspace)
                } catch (_: Exception) { host.message(s.host.getString(R.string.vi_sidebar_workspace_error)) }
            }
        }
    }
    DropdownMenuItem(text = { Text(s.host.getString(R.string.vi_sidebar_new_here)) }, onClick = { navigate(true) })
    DropdownMenuItem(text = { Text(s.host.getString(R.string.vi_sidebar_open_project)) }, onClick = { navigate(false) })
}

@Composable
private fun DeviceMenu(s:ChatScreen, entry:DeviceEntry, close:()->Unit) {
    val host=s.host
    val name=entry.component.packageName
    fun remove()=android.content.Intent(android.content.Intent.ACTION_DELETE,android.net.Uri.fromParts("package",name,null))
    fun removable():Boolean {
        val info=host.packageManager.getApplicationInfo(name,0)
        return name!=host.packageName && info.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM==0 &&
            !host.getSystemService(android.os.UserManager::class.java).hasUserRestriction(android.os.UserManager.DISALLOW_UNINSTALL_APPS) &&
            !host.getSystemService(android.app.admin.DevicePolicyManager::class.java).isUninstallBlocked(null,name) &&
            remove().resolveActivity(host.packageManager)!=null
    }
    val actions by produceState<Pair<DeviceRelease?,Boolean>?>(null,entry) {
        value=withContext(Dispatchers.IO) {
            DeviceRelease.update(host,entry) to runCatching { removable() }.getOrDefault(false)
        }
    }
    val (update,uninstall)=actions ?: return
    fun act(release:DeviceRelease?) {
        close()
        host.lifecycleScope.launch {
            try {
                val data=withContext(Dispatchers.IO) {
                    check(entry in DeviceEntries.list(host))
                    if(release==null) { check(removable()); null }
                    else {
                        check(DeviceRelease.update(host,entry)?.digest==release.digest)
                        release.inspect(host,org.json.JSONObject()).also { check(it.getBoolean("updateAvailable")) }
                    }
                }
                check(s.current() && host.visible() && host.hasWindow())
                if(release==null) host.startActivity(remove())
                else {
                    val guide=SkillGuide(host,page={s.current()}) { receipt ->
                        val ok=receipt.optBoolean("ok")
                        host.message(host.getString(if (ok) R.string.vi_sidebar_updated else R.string.vi_sidebar_update_failed))
                    }
                    host.message(host.getString(R.string.vi_sidebar_downloading))
                    withContext(Dispatchers.IO) {
                        host.skills.deviceInstall.install(guide,release,requireNotNull(data)) { guide.current() }
                    }
                }
            } catch(e:kotlinx.coroutines.CancellationException) { throw e }
            catch(_:Exception) { host.message(host.getString(R.string.vi_device_unavailable)) }
        }
    }
    if(update!=null) DropdownMenuItem(text={Text(s.host.getString(R.string.vi_sidebar_update))},onClick={act(update)})
    if(uninstall) DropdownMenuItem(text={Text(s.host.getString(R.string.vi_sidebar_uninstall),color=MaterialTheme.colorScheme.error)},onClick={act(null)})
}

internal class LibraryActions(val s: ChatScreen, val root: AppPage) {
    @Composable fun Entry(id: String, open: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean=true, device:DeviceEntry?=null, content: @Composable (Modifier) -> Unit) {
        var expanded by remember(id) { mutableStateOf(false) }
        Box(modifier) {
            val label = s.host.getString(R.string.vi_sidebar_shortcut_options)
            content(Modifier.combinedClickable(enabled=enabled, role = Role.Button, onLongClickLabel = label,
                onLongClick = if (s.trial) null else ({ if (root.isShowing && s.current()) expanded = true }),
                onClick = open))
            if (expanded) AnchoredMenu(true, { expanded = false }) {
                SidebarActions(s,id,{ action -> if (root.isShowing) { root.dismiss(); action() } },{ expanded=false },device=device)
            }
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun SidebarShortcuts(s: ChatScreen, ink: Color,
                              visit: (() -> Unit) -> Unit, dismiss: (() -> Unit) -> Unit) {
    val host = s.host
    val pins = host.skills.sidebar
    LaunchedEffect(host) { pins.load(host) }
    val ids = pins.ids ?: return
    if (ids.isEmpty()) return
    val skills = host.skills.library.installed().filter { it.visible && (!it.portable || LocalApplications.available(host,it)) }.associateBy { it.id }
    val external = if (ids.any { it.startsWith("device:") }) deviceEntries(host,0,strict=true) else emptyList()
    val devices = external.orEmpty().filter { it.available }.associateBy { it.sidebarId }
    val rows = SidebarOrder.clean(ids,skills.keys + devices.keys)
    if (external != null && skills.isNotEmpty() && rows != ids) LaunchedEffect(ids,rows) {
        if (s.current() && pins.ids == ids) pins.save(rows)
    }
    val feedback = LocalHapticFeedback.current
    val height = 52.dp
    val step = with(androidx.compose.ui.platform.LocalDensity.current) { height.toPx() }
    var held by remember(rows) { mutableIntStateOf(-1) }
    var offset by remember(rows) { mutableFloatStateOf(0f) }
    val target = if (held < 0) -1 else (held + (offset / step).roundToInt()).coerceIn(rows.indices)
    // One stable layout child for the LazyColumn destination item. Keep slots in
    // physical order and update their contents even for equal-height swaps.
    Column(Modifier.fillMaxWidth()) {
        for ((index,id) in rows.withIndex()) {
            val item = skills[id]
            val device = devices[id]
            val name = item?.name ?: requireNotNull(device).label
            var menu by remember(id) { mutableStateOf(false) }
            fun open() {
                if (!s.current() || held >= 0 || menu) return
                if (device == null) visit { openSkillLibrary(s,directId=id) }
                else dismiss { host.lifecycleScope.launch {
                    try {
                        withContext(Dispatchers.IO) { check(device in DeviceEntries.list(host)) }
                        if (s.current() && host.visible() && host.pages.top == null) {
                            host.startActivity(android.content.Intent(DeviceEntries.OPEN).setComponent(device.component))
                        }
                    } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                    catch (_: Exception) { host.message(host.getString(R.string.vi_device_unavailable)) }
                } }
            }
            val dy = when {
                index == held -> offset
                held < 0 -> 0f
                index > held && index <= target -> -step
                index < held && index >= target -> step
                else -> 0f
            }
            Box(Modifier.zIndex(if (held == index) 1f else 0f)) {
                Row(Modifier.fillMaxWidth().height(height)
                    .clickable(role = Role.Button, onClick = ::open)
                    .semantics { onLongClick(s.host.getString(R.string.vi_sidebar_shortcut_options)) { menu=true; true } }
                    // Measure from a stationary hit target. Moving the pointer receiver
                    // with its artwork makes the next delta depend on the previous frame.
                    .pointerInput(rows, index, step) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val press = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
                            held = index
                            offset = 0f
                            try {
                                feedback.performHapticFeedback(HapticFeedbackType.LongPress)
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.singleOrNull() ?: break
                                    if (change.id != press.id || change.isConsumed) break
                                    val distance = change.position.y - press.position.y
                                    offset = distance.coerceIn(-index * step, (rows.lastIndex-index) * step)
                                    val released = change.changedToUp()
                                    change.consume()
                                    if (released) {
                                        if (s.current() && pins.ids == rows) {
                                            if (kotlin.math.abs(distance) < viewConfiguration.touchSlop) menu = true
                                            else pins.save(SidebarOrder.move(rows,id,index+(offset/step).roundToInt()))
                                        }
                                        break
                                    }
                                }
                            } finally {
                                held = -1
                                offset = 0f
                            }
                        }
                    }.graphicsLayer { translationY = dy }.padding(horizontal=12.dp),
                    verticalAlignment=Alignment.CenterVertically, horizontalArrangement=Arrangement.spacedBy(14.dp)) {
                    if (item == null) DeviceIcon(host, requireNotNull(device), ink, 22.dp)
                    else SkillIcon(item.icon,name,Modifier.size(22.dp))
                    Text(name,color=ink,fontSize=16.sp,fontWeight=androidx.compose.ui.text.font.FontWeight.Medium,
                        maxLines=1,overflow=TextOverflow.Ellipsis)
                }
                if (menu) AnchoredMenu(true,{menu=false}) {
                    SidebarActions(s,id,dismiss,{menu=false},reorder=true,device=device)
                }
            }
        }
    }
}
