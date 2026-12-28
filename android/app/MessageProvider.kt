package app.vivy.android

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import org.json.JSONObject

internal data class MessageContent(val source:String,val type:String,val instance:String,
    val job:String,val reference:String,val version:Int=1) {
    companion object {
        fun extension(key:String)=key.substringAfter('/').let { it=="render" || it.startsWith("extension:") }
        fun decode(key:String,body:String):MessageContent? {
            val job=key.substringBefore('/')
            val item=key.substringAfter('/')
            if(item=="render") return MessageContent("ui_preview","render","main",job,body)
            val p=item.split(':')
            if(p.size!=4 || p[0]!="extension" || !p.drop(1).all { MessageSource.valid(it) })return null
            return runCatching {
                val data=JSONObject(body)
                MessageContent(p[1],p[2],p[3],job,data.getString("ref"),data.getInt("version"))
            }.getOrNull()
        }
    }
}

internal class MessageRenderContext(val screen:ChatScreen,val seq:Int,val zh:Boolean) {
    val thread=screen.host.thread
    val ink get()=Color(screen.spec.ink)
    val gap=8.dp
    val touch=48.dp
    fun current()=!screen.trial && screen.current() && thread==screen.host.thread
    fun active(job:String)=current() && screen.working && screen.host.task.optString("taskId")==job
}

internal interface MessageProvider : MessageSource {
    @Composable fun Render(message:MessageContent,context:MessageRenderContext)
    @Composable fun linked(context:MessageRenderContext,text:String):MessageContent?=null
    fun replacesText(message:MessageContent,text:String)=false
}
