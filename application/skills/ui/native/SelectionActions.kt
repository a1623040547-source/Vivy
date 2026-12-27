package app.vivy.android

import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.view.View
import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.*

// SelectionContainer can deliver its formatted selection through its copy callback.
// Divert that write only while the user is invoking a selection action. No read of
// the system clipboard is required, and normal copy operations stay unchanged.
internal class SelectionSink(private val delegate: Clipboard) : Clipboard by delegate {
    private var active: ((String) -> Unit)? = null

    override suspend fun setClipEntry(clipEntry: ClipEntry?) {
        val capture = active ?: return delegate.setClipEntry(clipEntry)
        clipEntry?.clipData?.getItemAt(0)?.text?.toString()?.let(capture)
    }

    fun read(copy: () -> Unit): String? {
        var selected: String? = null
        active = { selected = it }
        try {
            copy()
        } finally {
            active = null
        }
        return selected
    }
}

internal class SelectionAction(val label: String, val run: (copy: () -> Unit) -> Unit)

@Composable
internal fun SelectionActions(actions: List<SelectionAction>, content: @Composable () -> Unit) {
    if (actions.isEmpty()) {
        content()
        return
    }
    val view = LocalView.current
    val current = rememberUpdatedState(actions)
    val toolbar = remember(view) { ExtensionToolbar(view, current) }
    DisposableEffect(toolbar) { onDispose { toolbar.hide() } }
    CompositionLocalProvider(LocalTextToolbar provides toolbar, content = content)
}

private class ExtensionToolbar(
    private val view: View,
    private val actions: State<List<SelectionAction>>
) : TextToolbar, ActionMode.Callback2() {
    private var mode: ActionMode? = null
    private var bounds = Rect.Zero
    private val entries = mutableListOf<Pair<String, () -> Unit>>()

    override val status get() = if (mode == null) TextToolbarStatus.Hidden else TextToolbarStatus.Shown

    override fun showMenu(
        rect: Rect, onCopyRequested: (() -> Unit)?, onPasteRequested: (() -> Unit)?,
        onCutRequested: (() -> Unit)?, onSelectAllRequested: (() -> Unit)?
    ) = showMenu(rect, onCopyRequested, onPasteRequested, onCutRequested, onSelectAllRequested, null)

    override fun showMenu(
        rect: Rect, onCopyRequested: (() -> Unit)?, onPasteRequested: (() -> Unit)?,
        onCutRequested: (() -> Unit)?, onSelectAllRequested: (() -> Unit)?, onAutofillRequested: (() -> Unit)?
    ) {
        bounds = rect
        entries.clear()
        fun standard(id: Int, command: (() -> Unit)?) {
            if (command != null) entries.add(view.resources.getString(id) to command)
        }
        standard(android.R.string.copy, onCopyRequested)
        if (onCopyRequested != null) for (action in actions.value) {
            entries.add(action.label to { action.run(onCopyRequested) })
        }
        standard(android.R.string.cut, onCutRequested)
        standard(android.R.string.paste, onPasteRequested)
        standard(android.R.string.selectAll, onSelectAllRequested)
        standard(android.R.string.autofill, onAutofillRequested)
        if (mode == null) mode = view.startActionMode(this, ActionMode.TYPE_FLOATING)
        else {
            mode?.invalidate()
            mode?.invalidateContentRect()
        }
    }

    override fun hide() {
        mode?.finish()
        mode = null
    }

    override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean = true

    override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean {
        menu.clear()
        entries.forEachIndexed { index, entry ->
            menu.add(Menu.NONE, index + 1, index, entry.first).setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
        }
        return true
    }

    override fun onGetContentRect(mode: ActionMode, view: View, outRect: android.graphics.Rect) {
        outRect.set(bounds.left.toInt(), bounds.top.toInt(), bounds.right.toInt(), bounds.bottom.toInt())
    }

    override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
        val entry = entries.getOrNull(item.itemId - 1) ?: return false
        entry.second()
        mode.finish()
        return true
    }

    override fun onDestroyActionMode(mode: ActionMode) {
        if (this.mode === mode) this.mode = null
    }
}
