@file:Suppress("DEPRECATION")
package app.vivy.android

import android.content.Context
import android.net.*
import android.net.nsd.*
import android.os.Build
import java.io.Closeable
import java.net.*
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel

/** Explicit, foreground-only Wi-Fi rendezvous, not a discovery tool for the agent. */
internal class PeerWifi(private val context:Context) : Closeable {
    private val type="_vivydraft._tcp."
    private val nsd by lazy { requireNotNull(context.getSystemService(NsdManager::class.java)) }
    private val name=Regex("Vivy [0-9a-f]{6}")
    private val wifi by lazy {
        val cm=requireNotNull(context.getSystemService(ConnectivityManager::class.java))
        cm.allNetworks.firstNotNullOfOrNull { network ->
            val caps=cm.getNetworkCapabilities(network) ?: return@firstNotNullOfOrNull null
            if(!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN))
                return@firstNotNullOfOrNull null
            val link=cm.getLinkProperties(network)?.linkAddresses?.firstOrNull {
                it.address is Inet4Address && it.address.isSiteLocalAddress && it.prefixLength in 1..30
            } ?: return@firstNotNullOfOrNull null
            network to link
        } ?: error("wifi")
    }
    private fun local(ip:InetAddress):Boolean {
        val link=wifi.second
        return ip is Inet4Address && ip.isSiteLocalAddress && ip!=link.address &&
            IpPrefix(link.address,link.prefixLength).contains(ip)
    }
    private var closed=false
    private val resources=mutableListOf<Closeable>()
    @Synchronized private fun <T:Closeable> own(resource:T):T {
        if(closed){resource.close();error("closed")}
        resources.add(resource)
        return resource
    }
    @Synchronized override fun close(){
        closed=true
        resources.forEach { runCatching { it.close() } }
        resources.clear()
    }
    suspend fun receive(show:suspend(String)->Unit):Socket {
        val server=own(ServerSocket())
        server.bind(InetSocketAddress(wifi.second.address,0),1)
        val label="Vivy "+UUID.randomUUID().toString().take(6)
        val info=NsdServiceInfo().apply {
            serviceName=label
            serviceType=type
            port=server.localPort
            if(Build.VERSION.SDK_INT>=33) network=wifi.first
        }
        val ready=CompletableDeferred<String>()
        val registration=object:NsdManager.RegistrationListener {
            override fun onRegistrationFailed(i:NsdServiceInfo,e:Int){ready.complete("")}
            override fun onServiceRegistered(i:NsdServiceInfo){ready.complete(i.serviceName)}
            override fun onServiceUnregistered(i:NsdServiceInfo){}
            override fun onUnregistrationFailed(i:NsdServiceInfo,e:Int){}
        }
        nsd.registerService(info,NsdManager.PROTOCOL_DNS_SD,registration)
        try {
            check(withTimeout(9000){ready.await()}==label)
            show(label)
            val socket=own(server.accept())
            check(local(socket.inetAddress))
            return socket
        } finally {
            server.close()
            runCatching { nsd.unregisterService(registration) }
        }
    }

    suspend fun send(pick:suspend(String)->Boolean):Socket {
        val hits=Channel<NsdServiceInfo>(8)
        val discovery=object:NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(t:String){}
            override fun onDiscoveryStopped(t:String){}
            override fun onStartDiscoveryFailed(t:String,e:Int){hits.close()}
            override fun onStopDiscoveryFailed(t:String,e:Int){}
            override fun onServiceLost(i:NsdServiceInfo){}
            override fun onServiceFound(i:NsdServiceInfo) {
                if(name.matches(i.serviceName)) hits.trySend(i)
            }
        }
        val network=wifi.first
        nsd.discoverServices(type,NsdManager.PROTOCOL_DNS_SD,discovery)
        val selected=try {
            var info=hits.receive()
            while(!pick(info.serviceName)) info=hits.receive()
            info
        } finally { runCatching { nsd.stopServiceDiscovery(discovery) } }
        val result=CompletableDeferred<NsdServiceInfo?>()
        nsd.resolveService(selected,object:NsdManager.ResolveListener {
            override fun onResolveFailed(i:NsdServiceInfo,e:Int){result.complete(null)}
            override fun onServiceResolved(i:NsdServiceInfo){result.complete(i)}
        })
        val peer=requireNotNull(withTimeout(9000){result.await()})
        check(peer.serviceName==selected.serviceName && peer.port in 1024..65535)
        val ips=if(Build.VERSION.SDK_INT>=34) peer.hostAddresses else listOfNotNull(peer.host)
        val address=ips.first(::local)
        val socket=own(Socket())
        network.bindSocket(socket)
        socket.bind(InetSocketAddress(wifi.second.address,0))
        socket.connect(InetSocketAddress(address,peer.port),6000)
        return socket
    }
}
