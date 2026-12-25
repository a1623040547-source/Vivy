package app.vivy.android

import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager.LayoutParams as WindowFlags
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

internal class BuildTip private constructor(
    private val host: ComponentActivity,
    private val stop: Runnable? = null
) : FrameLayout(host) {
    private class State(
        val title: String, val detail: String, val step: Int = 0,
        val success: Boolean? = null, val button: String = "", val action: Runnable? = null
    )

    private val zh = resources.configuration.locales[0].language == "zh"
    private var state by mutableStateOf(State(if (zh) "正在编译" else "Building", ""))
    private var folded by mutableStateOf(false)
    private val expire = Runnable { dismiss() }

    init {
        addView(ComposeView(host).apply {
            setContent { MaterialTheme { Content(state) } }
        }, LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.RIGHT))
    }

    private fun toggleFold() {
        folded = !folded
        if (host is CompileActivity) {
            val width = if (folded) (68 * resources.displayMetrics.density).roundToInt() else WRAP_CONTENT
            host.window.setLayout(width, WRAP_CONTENT)
        }
    }

    fun step(number: Int, detail: String) {
        state = State(if (zh) "正在编译" else "Building", detail, number)
    }

    private fun dismiss() {
        removeCallbacks(expire)
        (parent as? FrameLayout)?.removeView(this)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(expire)
        super.onDetachedFromWindow()
    }

    companion object {
        @JvmStatic
        fun compile(a: CompileActivity): BuildTip {
            val tip = BuildTip(a, a::finish)
            val w = a.window
            a.setFinishOnTouchOutside(false)
            w.setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
            w.clearFlags(WindowFlags.FLAG_DIM_BEHIND)
            w.addFlags(WindowFlags.FLAG_NOT_TOUCH_MODAL or WindowFlags.FLAG_NOT_FOCUSABLE or
                WindowFlags.FLAG_KEEP_SCREEN_ON)
            a.setContentView(tip, LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.RIGHT))
            w.attributes = w.attributes.apply {
                width = WRAP_CONTENT
                height = WRAP_CONTENT
                gravity = Gravity.TOP or Gravity.RIGHT
                y = (82 * a.resources.displayMetrics.density).roundToInt()
                windowAnimations = 0
            }
            return tip
        }

        private fun find(a: Main): BuildTip? {
            val container = a.frame ?: return null
            for (index in 0 until container.childCount) {
                (container.getChildAt(index) as? BuildTip)?.let { return it }
            }
            return null
        }

        private fun display(a: Main, value: State) = a.runOnUiThread {
            if (a.isDestroyed || a.isFinishing || a.frame == null) return@runOnUiThread
            val tip = find(a) ?: BuildTip(a).also {
                val params = LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.RIGHT)
                params.topMargin = (54 * a.resources.displayMetrics.density).roundToInt()
                a.frame.addView(it, params)
            }
            tip.removeCallbacks(tip.expire)
            tip.state = value
            if (value.success != null) tip.folded = false
            if (value.success != null && value.action == null) {
                tip.postDelayed(tip.expire, if (value.success) 4000L else 8000L)
            }
        }

        @JvmStatic fun show(a: Main, title: String, detail: String) =
            display(a, State(title, detail))

        @JvmStatic fun finish(a: Main, title: String, detail: String, success: Boolean) =
            display(a, State(title, detail, success = success))

        @JvmStatic fun action(a: Main, title: String, detail: String, button: String, click: Runnable) =
            display(a, State(title, detail, success = true, button = button, action = click))

        @JvmStatic fun hide(a: Main) = a.runOnUiThread { find(a)?.dismiss() }
    }

    @Composable
    private fun Content(value: State) {
        val ink = Color(0xff191919)
        val shape = if (folded) CircleShape else RoundedCornerShape(22.dp)
        val toggle = if (folded) {
            if (zh) "展开进度" else "Expand progress"
        } else if (zh) "收起进度" else "Collapse progress"
        val count = if (value.step > 0) "  ·  ${value.step}/7" else ""
        Surface(
            Modifier.padding(10.dp).widthIn(max = 258.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
            shape = shape, color = Color.White, contentColor = ink,
            shadowElevation = 6.dp, border = BorderStroke(1.dp, ink.copy(.09f))
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f, fill = false).clickable(
                    role = Role.Button, onClickLabel = toggle
                ) { toggleFold() }, verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(48.dp).semantics {
                        if (folded) contentDescription = value.title + count + " " + value.detail
                    }, contentAlignment = Alignment.Center) {
                        if (value.success == null) {
                            CircularProgressIndicator(Modifier.size(28.dp), color = ink,
                                strokeWidth = 2.dp, trackColor = ink.copy(.1f))
                            Glyph("layers", ink, Modifier.size(16.dp))
                        } else {
                            val color = if (value.success) Color(0xff10765a) else Color(0xff9d4817)
                            Box(Modifier.size(28.dp).background(color.copy(.09f), CircleShape),
                                contentAlignment = Alignment.Center) {
                                Text(if (value.success) "✓" else "!", color = color,
                                    fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                    if (!folded) {
                        Column(Modifier.widthIn(max = 158.dp).padding(vertical = 11.dp, horizontal = 2.dp)) {
                            Text(value.title + count, fontSize = 14.sp, lineHeight = 19.sp,
                                fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (value.detail.isNotBlank()) {
                                Text(value.detail, Modifier.padding(top = 2.dp), color = ink.copy(.65f),
                                    fontSize = 12.sp, lineHeight = 17.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
                if (!folded) when {
                    value.action != null -> Box(Modifier.heightIn(min = 48.dp)
                        .clickable(role = Role.Button) {
                            if (value === state && isAttachedToWindow && !host.isFinishing) {
                                dismiss()
                                value.action.run()
                            }
                        }.padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
                        Text(value.button, Modifier.background(ink, CircleShape)
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                            color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    }
                    stop != null || value.success != null -> IconButton(
                        onClick = { if (stop != null) stop.run() else dismiss() },
                        modifier = Modifier.semantics {
                            contentDescription = if (stop != null) {
                                if (zh) "停止编译" else "Stop build"
                            } else if (zh) "关闭" else "Dismiss"
                        }
                    ) {
                        if (stop != null) Box(Modifier.size(28.dp).background(ink, CircleShape),
                            contentAlignment = Alignment.Center) {
                            Glyph("stop", Color.White, Modifier.size(19.dp))
                        } else Glyph("close", ink.copy(.6f), Modifier.size(18.dp))
                    }
                    else -> Spacer(Modifier.width(14.dp))
                }
            }
        }
    }
}
