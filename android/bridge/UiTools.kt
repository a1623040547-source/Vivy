package app.vivy.android

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.view.View
import androidx.activity.ComponentDialog
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import org.json.JSONObject
import java.io.IOException

/** The bridge owns the copy, preview and one-shot grant. Pixels are never returned to scripts. */
internal class UiTools(private val host: Main) {
    private class Grant(val generation: Int, val task: String, val thread: String, val revision: String,
                        val step: Int, val screen: ChatScreen) {
        var image: Images.Attachment? = null
        var dialog: ComponentDialog? = null
    }

    private var overlay: ChatScreen? = null
    private var grant: Grant? = null

    fun setOverlay(screen: ChatScreen, open: Boolean) {
        if (screen.trial) return
        if (open && screen === host.live) overlay = screen
        else if (overlay === screen) overlay = null
    }

    private fun failure(code: String, reason: String) =
        JSONObject().put("ok",false).put("code",code).put("error",reason)

    fun inspect(call: JSONObject): JSONObject {
        try {
            UiCatalog.validate(call)
        } catch (invalid: IllegalArgumentException) {
            return failure("invalid_arguments", invalid.message ?: "Check uiTools.")
        }
        val screen = if (call.optString("scope") == "preview") host.preview else host.live
        if (screen == null || !screen.current() || !screen.checked || screen.pending() ||
            host.pages.active || overlay === screen || !host.thread.equals(host.task.optString("thread")))
            return failure("unavailable", "The requested screen is unavailable or changing.")
        val view = screen.view
        return UiCatalog.inspect(call,screen.outline(),view.width,view.height,view.resources.displayMetrics.density)
    }

    private fun active(g: Grant): Boolean = host.running && host.generation == g.generation &&
        host.thread == g.thread && host.task.optString("thread") == g.thread &&
        host.task.optString("taskId") == g.task && g.screen.current() && (!g.screen.trial || host.valid) &&
        !host.isDestroyed && !host.isFinishing

    private fun visible(screen: ChatScreen): Boolean =
        (!screen.trial || host.valid) && !host.pages.active && overlay==null && screen.current() && screen.checked && !screen.pending() &&
        overlay !== screen && screen.view.isAttachedToWindow && screen.view.isShown &&
        screen.view.hasWindowFocus() && screen.view.windowVisibility == View.VISIBLE

    fun screenshot(call: JSONObject) {
        try {
            UiCatalog.validate(call)
        } catch (invalid: IllegalArgumentException) {
            host.agent.event("screenshot", failure("invalid_arguments",invalid.message ?: "Check uiTools."))
            return
        }
        if (host.task.optBoolean("screenshotDeclined")) {
            host.agent.event("screenshot",failure("declined","Do not ask again during this request."))
            return
        }
        if (grant != null || host.tasks.cache == null || host.attachments.awaitingRequest() ||
            host.steps >= host.task.optInt("limit",30) || !host.thread.equals(host.task.optString("thread"))) {
            host.agent.event("screenshot",failure("unavailable","No eligible next request for this image."))
            return
        }
        val screen=if(call.optString("scope")=="preview")host.preview?.takeIf { host.valid } else host.live
        if(screen==null || !visible(screen)) {
            host.agent.event("screenshot",failure("unavailable","Inspect a ready live or verified preview screen."))
            return
        }
        val g=Grant(host.generation,host.task.getString("taskId"),host.thread,
            host.gateway.modelRevision(),host.steps,screen)
        grant=g
        host.busy=true
        host.frame.postOnAnimation {
            if (!owns(g)) return@postOnAnimation
            try {
                val selector=call.optString("selector","")
                if (!visible(g.screen)) {
                    finish(g,failure("not_visible","Close overlays and use the foreground Vivy chat."))
                    return@postOnAnimation
                }
                val area=bounds(g.screen,selector)
                if (area==null) {
                    finish(g,failure("not_found","Control not visible. Check ui_inspect."))
                    return@postOnAnimation
                }
                val pixels=render(g.screen.view,area)
                if (host.access.automatic()) encode(g,pixels,area,selector)
                else confirm(g,pixels,area,selector)
            } catch (_: Exception) {
                finish(g,failure("capture_failed","Could not render this view. Use ui_inspect."))
            } catch (_: OutOfMemoryError) {
                finish(g,failure("capture_failed","Try a single, smaller control."))
            }
        }
    }

    private fun bounds(screen: ChatScreen, selector: String): Rect? {
        val crop=Rect()
        if (!screen.view.getLocalVisibleRect(crop)) return null
        if (selector.isNotEmpty()) {
            val match=screen.outline(selector).optJSONObject(0) ?: return null
            val box=match.getJSONArray("bounds")
            if (!crop.intersect(box.getInt(0),box.getInt(1),box.getInt(2),box.getInt(3))) return null
        }
        return crop.takeUnless { it.isEmpty }
    }

    // Drawing this one ComposeView excludes status/navigation bars, keyboard,
    // connection windows, other applications and the headless agent.
    private fun render(view: View, area: Rect): Bitmap {
        val scale=minOf(1f,1536f/maxOf(area.width(),area.height()))
        val bitmap=Bitmap.createBitmap(maxOf(1,(scale*area.width()).toInt()),
            maxOf(1,(scale*area.height()).toInt()),Bitmap.Config.ARGB_8888)
        val canvas=Canvas(bitmap)
        canvas.drawColor(android.graphics.Color.WHITE)
        canvas.scale(scale,scale)
        canvas.translate(-area.left.toFloat(),-area.top.toFloat())
        view.draw(canvas)
        return bitmap
    }

    private fun owns(g: Grant) = grant === g && active(g) && host.steps == g.step

    private fun confirm(g: Grant, pixels: Bitmap, area: Rect, selector: String) {
        val zh=host.resources.configuration.locales[0].language=="zh"
        val model=host.providers.inspect().optString("model",if (zh) "当前模型" else "the current model")
        val modal=DialogStyle.builder(host).setTitle(
            if (g.screen.trial) { if (zh) "发送候选界面截图？" else "Send preview screenshot?" }
            else if (zh) "发送这张截图？" else "Send this screenshot?")
        var submitted=false
        modal.present(secure=true,onDismiss={
            if (!submitted && owns(g)) {
                host.task.put("screenshotDeclined",true)
                finish(g,failure("declined","Screenshot declined. Do not ask again during this request."))
            }
        }) { dialog ->
            DisposableEffect(dialog) {
                if (owns(g)) g.dialog=dialog else dialog.dismiss()
                onDispose { if (g.dialog===dialog) g.dialog=null }
            }
            Text(if (zh) "请检查截图中的私人信息。确认后会向 $model 发送一次。"
                 else "Check for private details before sending this image once to $model.")
            Image(pixels.asImageBitmap(),if (zh) "当前界面截图" else "Screenshot preview",
                modifier=Modifier.fillMaxWidth().heightIn(max=250.dp), contentScale=ContentScale.Fit)
            modal.Actions(if (zh) "取消" else "Cancel",if (zh) "发送" else "Send",
                onCancel={ dialog.dismiss() },
                onAccept={
                    if (!submitted && owns(g)) {
                        submitted=true
                        dialog.dismiss()
                        encode(g,pixels,area,selector)
                    }
                })
        }
    }

    private fun encode(g: Grant,pixels: Bitmap,area: Rect,selector: String) {
        host.io.execute {
            val attachment = try { Images.fromBitmap(pixels) }
                catch (_: Exception) { null }
                catch (_: OutOfMemoryError) { null }
            host.runOnUiThread {
                if (!owns(g)) return@runOnUiThread
                if (attachment==null || g.revision!=host.gateway.modelRevision()) {
                    finish(g,failure("expired","Image unavailable or model changed. The screenshot was discarded."))
                } else {
                    g.image=attachment.restrictTo { host.running && host.generation==g.generation &&
                        host.gateway.modelRevision()==g.revision }
                    finish(g, JSONObject().put("ok",true).put("scope",if (g.screen.trial) "preview" else "live")
                        .put("selector",selector).put("attachedTo","nextRequest")
                        .put("width",pixels.width).put("height",pixels.height)
                        .put("bounds",org.json.JSONArray(listOf(area.left,area.top,area.right,area.bottom))))
                }
            }
        }
    }

    fun offerFrame(pixels: Bitmap, current:()->Boolean, ready:(Boolean)->Unit) {
        val screen=host.live
        if(grant!=null || screen==null || host.attachments.awaitingRequest() || !current()) {
            ready(false)
            return
        }
        val g=Grant(host.generation,host.task.getString("taskId"),host.thread,host.gateway.modelRevision(),host.steps,screen)
        grant=g
        host.io.execute {
            val frame=runCatching { Images.fromBitmap(pixels) }.getOrNull()
            host.runOnUiThread {
                if(grant!==g)return@runOnUiThread
                if(frame==null || !current() || !active(g) || host.gateway.modelRevision()!=g.revision) {
                    grant=null
                    ready(false)
                } else {
                    frame.rendered=true
                    g.image=frame.restrictTo { host.running && host.generation==g.generation && host.thread==g.thread &&
                        host.gateway.modelRevision()==g.revision }
                    ready(true)
                }
            }
        }
    }

    private fun finish(g: Grant, result: JSONObject) {
        if (!owns(g)) return
        if (g.image==null) grant=null
        host.busy=false
        host.agent.event("screenshot",result)
    }

    @Throws(IOException::class)
    fun take(generation: Int): Images.Attachment? {
        val g=grant ?: return host.images.take(generation)
        val valid=owns(g) && generation==g.generation && host.gateway.modelRevision()==g.revision
        grant=null
        if (!valid || g.image==null) throw IOException("Expired screenshot")
        return g.image
    }

    fun cancel() {
        val g=grant
        grant=null
        g?.dialog?.dismiss()
        if (overlay!==host.live) overlay=null
    }
}
