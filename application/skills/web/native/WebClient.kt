package app.vivy.android

import android.content.*
import android.graphics.Bitmap
import android.os.*
import org.json.JSONObject

/** One application binding; a dead process never replays in-flight commands. */
internal object WebClient:ServiceConnection {
    fun portable(receiver:ResultReceiver):ResultReceiver {
        val parcel=Parcel.obtain()
        return try {
            receiver.writeToParcel(parcel,0)
            parcel.setDataPosition(0)
            ResultReceiver.CREATOR.createFromParcel(parcel)
        } finally { parcel.recycle() }
    }
    private val main=Handler(Looper.getMainLooper())
    private var remote:Messenger?=null
    private var binding:Context?=null
    private val pending=mutableMapOf<ResultReceiver,Runnable>()
    private val waiting=mutableMapOf<ResultReceiver,()->Unit>()
    fun send(context:Context,q:JSONObject,valid:()->Boolean={true},done:(JSONObject,Bitmap?)->Unit){
        val receiver=object:ResultReceiver(main){
            @Suppress("DEPRECATION") override fun onReceiveResult(code:Int,result:Bundle?){
                val timer=pending.remove(this) ?: return
                waiting.remove(this);main.removeCallbacks(timer)
                val data=runCatching { JSONObject(result!!.getString("data")!!) }.getOrNull()
                val uncertain=q.optString("action") in setOf("click","fill","select","press")
                if(valid())done(data ?: JSONObject().put("error",if(uncertain)"unconfirmed" else "unavailable"),result?.getParcelable("frame"))
            }
        }
        val timeout=Runnable {receiver.send(0,null)}
        pending[receiver]=timeout;main.postDelayed(timeout,15000)
        val transmit:()->Unit={
            if(!valid())timeout.run() else runCatching {
                val m=Message.obtain()
                // Messenger's framework class loader cannot instantiate our anonymous subclass.
                val reply=portable(receiver)
                m.data=Bundle().apply {putString("request",q.toString());putParcelable("reply",reply)}
                checkNotNull(remote).send(m)
            }.onFailure { timeout.run() }
            Unit
        }
        if(remote!=null)return transmit()
        waiting[receiver]=transmit
        if(binding==null){
            val app=context.applicationContext;binding=app
            val service=Intent().setClassName(app,"app.vivy.android.WebAgentService")
            if(!runCatching { app.bindService(service,this,Context.BIND_AUTO_CREATE) }.getOrDefault(false))disconnect()
        }
    }
    override fun onServiceConnected(name:ComponentName,binder:IBinder){
        remote=Messenger(binder);val queue=waiting.values.toList();waiting.clear();queue.forEach{it()}
    }
    private fun disconnect(){
        remote=null;runCatching {binding?.unbindService(this)};binding=null
        pending.values.toList().forEach { it.run() }
    }
    override fun onServiceDisconnected(name:ComponentName)=disconnect()
    override fun onBindingDied(name:ComponentName)=disconnect()
    override fun onNullBinding(name:ComponentName)=disconnect()
}
