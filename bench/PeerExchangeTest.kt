package app.vivy.android

import java.io.File
import java.net.*
import java.security.*
import java.security.cert.X509Certificate
import kotlinx.coroutines.*
import app.vivy.android.PeerExchange.Stage

/** Disposable JDK identities, two independent endpoints, loopback only. */
fun main(args:Array<String>)=runBlocking {
    val store=KeyStore.getInstance("PKCS12")
    val pass="fixture".toCharArray()
    File(args.first()).inputStream().use {store.load(it,pass)}
    fun link(socket:Socket,sender:Boolean):PeerLink{
        val alias=if(sender)"a" else "b"
        return PeerLink(socket,sender,store.getKey(alias,pass) as PrivateKey,store.getCertificate(alias) as X509Certificate)
    }
    val draft=PeerDraft.create("Review the layout 复核布局")
    val request=draft.linked("")
    for(note in listOf(draft,request,draft.linked(request.id()))) for(mode in listOf("saved","duplicate","blocked","revoke","cancel","reject","dropped")) {
        val local=InetAddress.getLoopbackAddress()
        val server=ServerSocket(0,1,local)
        val sent=Socket(local,server.localPort)
        val inbound=server.accept()
        server.close()
        val code=CompletableDeferred<String>()
        val pending=CompletableDeferred<Unit>()
        val preview=CompletableDeferred<Unit>()
        var writes=0
        val sender=async(Dispatchers.IO) {
            runCatching {
                val tls=link(sent,true)
                code.complete(tls.code)
                PeerExchange.run(tls,note,{s,_ ->check(s==Stage.COMPARE || s==Stage.WAITING || s==Stage.RELEASED)},
                    {mode!="reject"},{error("sender never saves")})
            }
        }
        val receiver=async(Dispatchers.IO) {
            runCatching {
                val tls=link(inbound,false)
                check(code.await()==tls.code)
                var i=0
                PeerExchange.run(tls,null,{s,text ->
                    if(s==Stage.COMPARE)check(text==tls.code)
                    if(s==Stage.PREVIEW) {check(PeerDraft.parse(text)==note);preview.complete(Unit)}
                },{
                    if(++i==1) mode!="cancel" else {
                        if(mode=="revoke") pending.await()
                        true
                    }
                },{
                    check(note==it)
                    if(mode in listOf("saved","dropped"))writes++
                    if(mode=="dropped")inbound.close()
                    if(mode=="dropped")"saved" else mode
                })
            }
        }
        if(mode=="revoke") {preview.await();sent.close()}
        val a=sender.await()
        val b=receiver.await()
        when(mode) {
            "saved","duplicate","blocked" -> check(a.getOrThrow()==Stage.valueOf(mode.uppercase()) && b.getOrThrow()==a.getOrThrow())
            "dropped" -> check(a.isFailure && b.getOrThrow()==Stage.SAVED)
            else -> check(a.isFailure && b.isFailure)
        }
        check(writes==if(mode in listOf("saved","dropped"))1 else 0)
        check(preview.isCompleted==(mode!="reject" && mode!="cancel"))
        println("PASS request=${note.request()} result=${note.result()} $mode preview=${preview.isCompleted} writes=$writes sender=${a.getOrNull()} receiver=${b.getOrNull()}")
    }
}
