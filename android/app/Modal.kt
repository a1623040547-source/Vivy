package app.vivy.android

import android.content.DialogInterface
import android.graphics.drawable.ColorDrawable
import android.view.View
import android.view.WindowManager
import androidx.activity.ComponentDialog
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner

/** Native callbacks own every choice. Only the validated presentation tokens come from the app. */
internal class Modal(private val host: Main) {
    private val style = DialogStyle.current(host)
    private var title = ""
    private var message = ""
    private var items = emptyArray<String>()
    private var select: DialogInterface.OnClickListener? = null
    private var positive = ""
    private var negative = "Cancel"
    private var accept: DialogInterface.OnClickListener? = null
    private var decline: DialogInterface.OnClickListener? = null
    private var cancel: DialogInterface.OnCancelListener? = null

    fun setTitle(text: String) = apply { title = text }
    fun setMessage(text: String) = apply { message = text }
    fun setItems(labels: Array<String>, listener: DialogInterface.OnClickListener) = apply {
        items = labels
        select = listener
    }

    fun setPositiveButton(text: String, listener: DialogInterface.OnClickListener?) = apply {
        positive = text
        accept = listener
    }

    fun setNegativeButton(text: String, listener: DialogInterface.OnClickListener?) = apply {
        negative = text
        decline = listener
    }

    fun setOnCancelListener(listener: DialogInterface.OnCancelListener) = apply { cancel = listener }

    fun show() = present { dialog ->
        fun choose(listener: DialogInterface.OnClickListener?, index: Int) {
            if (!dialog.isShowing) return
            dialog.dismiss()
            listener?.onClick(dialog, index)
        }
        if (message.isNotEmpty()) {
            Text(message, fontSize = style.bodySize.sp, lineHeight = (style.bodySize + 7).sp)
        }
        if (items.isNotEmpty()) {
            Column {
                items.forEachIndexed { index, label ->
                    HorizontalDivider()
                    Text(
                        label, fontSize = style.bodySize.sp,
                        modifier = Modifier.fillMaxWidth()
                            .clickable(role = Role.Button) { choose(select, index) }
                            .padding(vertical = 16.dp)
                    )
                }
            }
        }
        Actions(
            negative, positive,
            onCancel = { choose(decline, DialogInterface.BUTTON_NEGATIVE) },
            onAccept = { choose(accept, DialogInterface.BUTTON_POSITIVE) }
        )
    }

    fun present(
        secure: Boolean = false,
        onDismiss: () -> Unit = {},
        content: @Composable (ComponentDialog) -> Unit
    ) {
        if (host.isFinishing || host.isDestroyed) return
        val dialog = ComponentDialog(host, android.R.style.Theme_Material_Light_Dialog_NoActionBar)
        val observer = object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) = dialog.dismiss()
        }
        host.lifecycle.addObserver(observer)
        dialog.setOnCancelListener(cancel)
        dialog.setOnDismissListener {
            host.lifecycle.removeObserver(observer)
            onDismiss()
        }
        dialog.setCanceledOnTouchOutside(true)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
            setDimAmount(.28f)
            // Floating windows must shrink above the keyboard, including on Android 9 and 10.
            @Suppress("DEPRECATION")
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            if (secure) addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
        val view = ComposeView(host)
        if (secure) view.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        view.setContent {
            val ink = Color(style.ink)
            val surface = Color(style.surface)
            MaterialTheme(
                colorScheme = lightColorScheme(
                    surface = surface, onSurface = ink,
                    primary = Color(style.accent), onPrimary = surface,
                    onSurfaceVariant = ink.copy(alpha = .72f),
                    outline = ink.copy(alpha = .32f), outlineVariant = ink.copy(alpha = .11f)
                )
            ) {
                Box(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), Alignment.Center) {
                    Surface(
                        modifier = Modifier.widthIn(max = 424.dp).fillMaxWidth(),
                        shape = RoundedCornerShape(style.radius.dp)
                    ) {
                        Column(
                            Modifier.verticalScroll(rememberScrollState()).padding(24.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            Text(
                                title, Modifier.semantics { heading() },
                                fontSize = style.titleSize.sp, lineHeight = (style.titleSize + 6).sp,
                                fontWeight = FontWeight.SemiBold, letterSpacing = (-.4).sp
                            )
                            content(dialog)
                        }
                    }
                }
            }
        }
        dialog.setContentView(view)
        dialog.show()
    }

    @Composable
    fun Actions(negative: String, positive: String, onCancel: () -> Unit, onAccept: () -> Unit) {
        val shape = RoundedCornerShape(style.buttonRadius.dp)
        Row(
            Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val button = Modifier.weight(1f).heightIn(min = 48.dp)
            val inset = PaddingValues(8.dp)
            if (negative.isNotEmpty()) OutlinedButton(onCancel, button, shape = shape, contentPadding = inset) {
                Text(negative, textAlign = TextAlign.Center)
            }
            if (positive.isNotEmpty()) {
                Button(onAccept, button, shape = shape, contentPadding = inset) {
                    Text(positive, textAlign = TextAlign.Center)
                }
            }
        }
    }
}
