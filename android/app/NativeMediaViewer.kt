package app.vivy.android

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.graphics.Bitmap
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.*

// Only internal resolvers can supply a source. No links or paths from assistant prose.
internal class MediaRequest(val label: String, val kind: String, val resolve: (() -> LocalMediaSource)?,
                            val preview: Bitmap? = null)

internal val LocalMediaOpen = staticCompositionLocalOf<(MediaRequest) -> Unit> { {} }

@Composable internal fun MediaViewerHost(screen: ChatScreen, content: @Composable () -> Unit) {
    val thread = screen.host.thread
    val focus = LocalFocusManager.current
    var request by remember(screen, thread) { mutableStateOf<MediaRequest?>(null) }
    val show = remember(screen, thread, focus) {
        { selected: MediaRequest ->
            if (screen.current() && screen.host.thread == thread && !screen.trial) {
                focus.clearFocus()
                request = selected
            }
        }
    }
    CompositionLocalProvider(LocalMediaOpen provides show, content = content)
    request?.let { media ->
        if (screen.current() && screen.host.thread == thread) key(media) {
            MediaDetail(screen, thread, media) { request = null }
        }
    }
}

@Composable private fun MediaDetail(screen: ChatScreen, thread: String, media: MediaRequest, close: () -> Unit) {
    val host = screen.host
    val zh = LocalConfiguration.current.locales[0].language == "zh"
    fun t(en: String, cn: String) = if (zh) cn else en
    val scope = rememberCoroutineScope()
    var retry by remember { mutableIntStateOf(0) }
    var sharing by remember { mutableStateOf(false) }
    var shareError by remember { mutableStateOf(false) }
    var ready by remember(retry) { mutableStateOf(false) }
    var failed by remember(retry) { mutableStateOf(false) }
    var image by remember(retry) { mutableStateOf(media.preview) }
    var mime by remember(retry) { mutableStateOf<String?>(null) }
    var saveStatus by remember { mutableStateOf("") }
    var paused by remember { mutableIntStateOf(0) }
    var file by remember(retry) { mutableStateOf<LocalMediaSource?>(null) }
    LaunchedEffect(retry) {
        val resolve = media.resolve ?: return@LaunchedEffect
        try {
            val (source, picture, type) = withContext(Dispatchers.IO) {
                val source = resolve()
                Triple(source, if (media.kind == "IMAGE") source.picture(host) else null, source.type(media.kind))
            }
            mime = type
            file = source
            image = picture
            ready = picture != null
        } catch (e: CancellationException) { throw e }
        catch (_: Exception) { failed = true }
    }
    val destination = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(mime ?: "application/octet-stream")) { uri ->
        if (uri != null && screen.current() && host.thread == thread) {
            sharing = true
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        requireNotNull(file).save(host, uri)
                    }
                    saveStatus = t("Saved", "已保存")
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { saveStatus = t("Couldn’t save the file.", "文件未保存。") }
                finally { sharing = false }
            }
        }
    }
    Dialog(onDismissRequest = close, properties = DialogProperties(
        usePlatformDefaultWidth = false, decorFitsSystemWindows = false
    )) {
        Column(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(close, Modifier.semantics { contentDescription = t("Close", "关闭") }) {
                    Glyph("close", Color.White, Modifier.size(24.dp))
                }
                Text(media.label, Modifier.weight(1f).padding(horizontal = 8.dp), color = Color.White,
                    fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                if (media.resolve != null && ready && !failed) {
                    if (sharing) CircularProgressIndicator(Modifier.padding(12.dp).size(24.dp), color = Color.White, strokeWidth = 2.dp)
                    else {
                        IconButton(onClick = {
                            paused++
                            saveStatus = ""
                            shareError = false
                            try { destination.launch(MediaShare.exportName(requireNotNull(mime))) }
                            catch (_: Exception) { saveStatus = t("Couldn’t open the file picker.", "无法打开文件选择器。") }
                        },modifier = Modifier.semantics { contentDescription = t("Save a copy", "保存副本") }) {
                            Glyph("save", Color.White, Modifier.size(22.dp))
                        }
                        IconButton(onClick = {
                            paused++
                            sharing = true
                            shareError = false
                            scope.launch {
                                try {
                                    val chooser = withContext(Dispatchers.IO) {
                                        requireNotNull(file).chooser(host, requireNotNull(mime))
                                    }
                                    if (screen.current() && thread == host.thread && host.visible()) host.startActivity(chooser)
                                    else shareError = true
                                } catch (e: CancellationException) { throw e }
                                catch (_: Exception) { shareError = true }
                                finally { sharing = false }
                            }
                        }, modifier = Modifier.semantics { contentDescription = t("Share original", "分享原文件") }) {
                            Glyph("share", Color.White, Modifier.size(22.dp))
                        }
                    }
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                val frame = image
                val local = file
                when {
                    failed -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(if (media.kind == "VIDEO") t("Video missing or unplayable", "视频不存在或无法播放")
                            else if (media.kind == "AUDIO") t("Audio missing or unplayable", "音频不存在或无法播放")
                            else t("Image missing or unreadable", "图片不存在或无法读取"), color = Color.White)
                        TextButton({ retry++ }) { Text(t("Try again", "重试"), color = Color.White) }
                    }
                    frame != null -> ZoomImage(frame, media.label)
                    local != null -> LocalPlayback(host, local, mime?.startsWith("video/") == true, zh, paused, { ready = true }, { failed = true })
                    else -> CircularProgressIndicator(color = Color.White)
                }
            }
            if (saveStatus.isNotEmpty()) Text(saveStatus, Modifier.padding(12.dp).semantics { liveRegion = LiveRegionMode.Polite }, color = Color.White)
            if (shareError) Text(t("Couldn’t share the file.", "暂时无法分享文件。"),
                Modifier.padding(16.dp).semantics { liveRegion = LiveRegionMode.Polite }, color = Color.White)
        }
    }
}

@Composable private fun ZoomImage(bitmap: Bitmap, label: String) {
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds()) {
        val width = constraints.maxWidth.toFloat()
        val height = constraints.maxHeight.toFloat()
        val fit = minOf(width / bitmap.width, height / bitmap.height)
        var zoom by remember(bitmap, width, height) { mutableFloatStateOf(1f) }
        var offset by remember(bitmap, width, height) { mutableStateOf(Offset.Zero) }
        fun transform(point: Offset, pan: Offset, factor: Float) {
            val scale = (zoom * factor).coerceIn(1f, 8f)
            val center = point - Offset(width / 2, height / 2)
            val target = center + (offset - center) * (scale / zoom) + pan
            val x = ((bitmap.width * fit * scale - width) / 2).coerceAtLeast(0f)
            val y = ((bitmap.height * fit * scale - height) / 2).coerceAtLeast(0f)
            offset = Offset(target.x.coerceIn(-x, x), target.y.coerceIn(-y, y))
            zoom = scale
        }
        Image(bitmap.asImageBitmap(), label, Modifier.fillMaxSize()
            .pointerInput(bitmap, width, height) {
                detectTapGestures(onDoubleTap = { transform(it, Offset.Zero, if (zoom > 1f) .1f else 2.5f) })
            }
            .pointerInput(bitmap, width, height) {
                detectTransformGestures { point, pan, factor, _ -> transform(point, pan, factor) }
            }
            .graphicsLayer { scaleX = zoom; scaleY = zoom; translationX = offset.x; translationY = offset.y }
            .then(if (bitmap.hasAlpha()) Modifier.background(Color(0xffa0a0a0)) else Modifier),
            contentScale = ContentScale.Fit)
    }
}
