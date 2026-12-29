package app.vivy.android

import android.app.Activity
import android.content.Intent
import android.os.CancellationSignal
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.*

/** One launch per window. A delayed result never targets the newly mounted chat. */
internal class RoomPicker(private val screen:ShellActivity) {
    companion object {
        private val active = mutableStateOf<String?>(null)
        fun busy(owner:String) = active.value == owner
    }
    private class Selection(val port:RoomPort, val owner:String, val photos:Boolean)
    private var waiting:Selection? = null

    private val picker=screen.registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()){
        result(it.resultCode,it.data)
    }
    fun open(port:RoomPort, owner:String, photos:Boolean):Boolean {
        if(active.value!=null || !port.attachedHere())return false
        active.value=owner
        waiting=Selection(port,owner,photos)
        return try {
            picker.launch(Attachments.pickerIntent(photos))
            true
        }catch(_:Exception) {
            close()
            screen.host.message(if(screen.host.outcomes.chinese())"系统文件选择器不可用。" else "Document picker unavailable.")
            false
        }
    }

    fun close() {
        if(waiting!=null)active.value=null
        waiting=null
    }

    private fun result(code:Int,data:Intent?) {
        val token=waiting ?: return
        if(code!=Activity.RESULT_OK || data==null || !token.port.current()){close();return}
        waiting=null
        val host=screen.host
        screen.lifecycleScope.launch(start=CoroutineStart.UNDISPATCHED) {
            val signal=CancellationSignal()
            val copy=async(Dispatchers.IO) {
                runCatching {
                    RoomShares.add(host,token.owner,Attachments.selectedUris(data),token.photos,signal)
                }
            }
            try {
                withTimeout(60000){copy.await().getOrThrow()}
            }catch(e:Exception) {
                signal.cancel()
                withContext(NonCancellable){copy.join()}
                if(token.port.current() && !screen.isDestroyed) {
                    val zh=host.outcomes.chinese()
                    host.message(when {
                        e is AttachmentFiles.Issue -> if(zh)e.zh else e.en
                        zh -> "未能添加附件。请检查文件后重试。"
                        else -> "Couldn't add the attachment. Check the file and try again."
                    })
                }
                if(e is CancellationException && e !is TimeoutCancellationException)throw e
            }finally{active.value=null}
        }
    }
}
