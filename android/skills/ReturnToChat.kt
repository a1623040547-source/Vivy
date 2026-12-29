package app.vivy.android

import android.app.Activity
import android.content.Intent
import android.os.Looper
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import java.util.function.Consumer
import java.util.function.BiConsumer

internal class ReturnToChat(private val code: Int) : DefaultLifecycleObserver {
    private var owner: Main? = null
    private var callback: BiConsumer<Boolean,Intent?>? = null
    val pending get() = owner != null

    fun launch(host: Main, request: Intent, done: Consumer<Boolean>): Boolean =
        launchData(host, request) { ok, _ -> done.accept(ok) }

    @Suppress("DEPRECATION")
    fun launchData(host: Main, request: Intent, done: BiConsumer<Boolean,Intent?>): Boolean {
        if (Looper.myLooper() != Looper.getMainLooper() || pending || host.isDestroyed || host.isFinishing)
            return false
        owner = host
        callback = done
        host.lifecycle.addObserver(this)
        return try {
            host.startActivityForResult(request, code)
            true
        } catch (_: Exception) {
            release(host, null)
            false
        }
    }

    @JvmOverloads fun result(host: Main, request: Int, status: Int, data: Intent? = null): Boolean {
        if (request != code) return false
        release(host, status == Activity.RESULT_OK, data)
        return true
    }

    override fun onDestroy(owner: LifecycleOwner) = release(owner, false)

    private fun release(host: LifecycleOwner, value: Boolean?, data: Intent? = null) {
        if (owner !== host) return
        val done = callback
        owner = null
        callback = null
        host.lifecycle.removeObserver(this)
        if (value != null) done?.accept(value, data)
    }
}
