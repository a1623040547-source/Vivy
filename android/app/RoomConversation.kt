package app.vivy.android

import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A short foreground conversation, with no tools, separate from the borrowed project job. */
internal class RoomConversation(private val host:Main,private val port:RoomPort, private val isolated:Boolean=false) {
    private var running:Gateway?=null
    fun visible()=port.current() && host.visible() && host.pages.active
    fun connected()=visible() && host.gateway.ready()
    fun steer(job:String,text:String,done:(String)->Unit):Boolean {
        if(!visible() || text.isBlank() || text.length>1600 || !port.active(job) || !host.requests.canSteer())return false
        return host.requests.steer(UUID.randomUUID().toString(),text){status->
            if(port.current() && port.job()==job)done(status)
        }
    }
    fun progress(job:String)=if(port.active(job))host.live?.progress.orEmpty().take(100) else ""

    fun cancel(){
        val turn=running?:return
        running=null
        turn.cancelled=true
        Thread({runCatching{turn.connection?.disconnect()}},"Room-cancel").start()
    }
    suspend fun text(instructions:String,rows:JSONArray,partial:(String)->Unit):String {
        check(connected() && running==null)
        require(instructions.length<=2000 && rows.length() in 1..9)
        if(isolated)require(rows.length()==1)
        val input=JSONArray()
        for(i in 0 until rows.length()){
            val row=rows.getJSONObject(i)
            val role=row.getString("role")
            val text=row.getString("content")
            require(role==if(i%2==0)"user" else "assistant")
            require(text.isNotBlank() && text.length<=(if(isolated)12000 else 1600))
            input.put(JSONObject().put("type","message").put("role",role).put("content",text))
        }
        require(input.length()%2==1)
        return generate(instructions,input,partial)
    }

    // Only trusted role code supplies the instructions. This is an app event,
    // never a user request. The request has neither tools nor a workspace.
    suspend fun opening(instructions:String,first:Boolean):String {
        require(!isolated && instructions.isNotBlank() && instructions.length<=2000)
        check(connected() && running==null)
        val event=if(first)"First meeting." else "A new update is available in this room."
        val input=JSONArray().put(JSONObject().put("type","message").put("role","developer")
            .put("content","$event Speak first in one brief message. No user message was sent."))
        return generate(instructions,input){}
    }

    private suspend fun generate(instructions:String,input:JSONArray,partial:(String)->Unit):String {
        val turn=host.gateway.transport()
        turn.beginTurn()
        val revision=turn.modelRevision()
        running=turn
        try {
            val req=JSONObject().put("instructions",instructions).put("tools",JSONArray()).put("input",input)
            val answer=withContext(Dispatchers.IO){
                val buffer=StringBuilder()
                val response=turn.responses(req,revision,ChatWire(),null,{ chunk->
                    check(!turn.cancelled && buffer.length+chunk.length<=4000)
                    val value=buffer.append(chunk).toString()
                    host.runOnUiThread {
                        if(running===turn && port.current() && revision==host.gateway.defaultRevision())partial(value)
                    }
                },{})
                ChatWire.validate(response)
            }
            check(running===turn && port.current() && revision==host.gateway.defaultRevision() &&
                revision==turn.modelRevision() && answer.isNotBlank() && answer.length<=4000)
            return answer
        } finally {
            if(running===turn)running=null
            turn.endTurn()
        }
    }
}
