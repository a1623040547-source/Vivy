package app.vivy.android

import android.app.Presentation
import android.content.Context
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.os.Handler
import android.os.Looper
import android.view.WindowManager.LayoutParams
import android.widget.FrameLayout
import androidx.lifecycle.*
import androidx.activity.*
import androidx.savedstate.*
import kotlin.math.roundToInt

/** A private output sink. No projection token, display mirroring, touch routing or IME. */
internal class PreviewDisplay : SavedStateRegistryOwner, ViewModelStoreOwner, OnBackPressedDispatcherOwner, AutoCloseable {
    override val onBackPressedDispatcher=OnBackPressedDispatcher()
    override val lifecycle = LifecycleRegistry(this)
    override val viewModelStore = ViewModelStore()
    private val state = SavedStateRegistryController.create(this)
    override val savedStateRegistry get() = state.savedStateRegistry
    private var sink: ImageReader? = null
    private var display: VirtualDisplay? = null
    private var dialog: Presentation? = null
    private var content: FrameLayout? = null

    fun open(context: Context, config: Configuration): FrameLayout {
        val dm = context.resources.displayMetrics
        val w = (config.screenWidthDp * dm.density).roundToInt()
        val h = (config.screenHeightDp * dm.density).roundToInt()
        require(w.toLong() * h <= 12_000_000)
        val reader = ImageReader.newInstance(w,h,PixelFormat.RGBA_8888,2)
        sink = reader
        reader.setOnImageAvailableListener({
            if (sink === it) it.acquireLatestImage()?.close()
        },Handler(Looper.getMainLooper()))
        val manager = context.getSystemService(DisplayManager::class.java)
        val vd = checkNotNull(manager.createVirtualDisplay("Vivy preview",w,h,dm.densityDpi,
            reader.surface,DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY or DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION))
        display = vd
        check(vd.display.displayId != android.view.Display.DEFAULT_DISPLAY)
        val p = Presentation(context,vd.display,android.R.style.Theme_Material_Light_NoActionBar_Fullscreen)
        dialog = p
        val window = checkNotNull(p.window)
        window.addFlags(LayoutParams.FLAG_NOT_FOCUSABLE or LayoutParams.FLAG_NOT_TOUCHABLE)
        window.setSoftInputMode(LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN)
        state.performAttach()
        state.performRestore(null)
        lifecycle.currentState = Lifecycle.State.CREATED
        window.decorView.apply {
            setViewTreeOnBackPressedDispatcherOwner(this@PreviewDisplay)
            setViewTreeLifecycleOwner(this@PreviewDisplay)
            setViewTreeSavedStateRegistryOwner(this@PreviewDisplay)
            setViewTreeViewModelStoreOwner(this@PreviewDisplay)
        }
        val box = FrameLayout(p.context)
        content = box
        p.setContentView(box)
        p.show()
        lifecycle.currentState = Lifecycle.State.RESUMED
        return box
    }

    override fun close() {
        runCatching { content?.removeAllViews() }
        runCatching { if (lifecycle.currentState != Lifecycle.State.INITIALIZED) lifecycle.currentState = Lifecycle.State.DESTROYED }
        runCatching { viewModelStore.clear() }
        runCatching { dialog?.dismiss() }
        runCatching { display?.release() }
        val reader = sink
        sink = null
        runCatching { reader?.close() }
    }
}
