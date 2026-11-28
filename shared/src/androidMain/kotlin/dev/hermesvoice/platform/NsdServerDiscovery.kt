package dev.hermesvoice.platform

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import dev.hermesvoice.servers.DiscoveredServer
import dev.hermesvoice.servers.HERMES_SERVICE_TYPE
import dev.hermesvoice.servers.ServerDiscovery
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Finds Hermes servers on the Wi-Fi with Android's DNS-SD ([NsdManager]), looking for
 * [HERMES_SERVICE_TYPE]. Each service found is resolved to an address and port, one at a
 * time (older Android versions refuse a second resolve while one is running). A `scheme`
 * TXT record of `https` makes the address https; anything else is http.
 *
 * Callbacks arrive on binder threads, so the bookkeeping is synchronised.
 */
class NsdServerDiscovery(context: Context) : ServerDiscovery {
    private val nsd = context.applicationContext.getSystemService(Context.NSD_SERVICE) as NsdManager

    // Some Wi‑Fi drivers drop multicast (mDNS) packets unless an app holds this lock.
    private val multicast: WifiManager.MulticastLock? = try {
        (context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager)
            .createMulticastLock("hermes-discovery")
            .apply { setReferenceCounted(false) }
    } catch (_: Exception) {
        null
    }
    private val lock = Any()

    private val _found = MutableStateFlow<List<DiscoveredServer>>(emptyList())
    override val found: StateFlow<List<DiscoveredServer>> = _found.asStateFlow()

    private var listener: NsdManager.DiscoveryListener? = null
    private val byName = linkedMapOf<String, DiscoveredServer>()
    private val pending = ArrayDeque<NsdServiceInfo>()
    private var resolving = false

    override fun start() {
        synchronized(lock) {
            if (listener != null) return
            val l = Listener()
            listener = l
            runCatching { multicast?.acquire() }
            try {
                nsd.discoverServices(HERMES_SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, l)
            } catch (e: Exception) {
                log("discovery could not start: ${e::class.simpleName}")
                listener = null
            }
        }
    }

    override fun stop() {
        synchronized(lock) {
            val l = listener ?: return
            listener = null
            runCatching { multicast?.release() }
            pending.clear()
            byName.clear()
            _found.value = emptyList()
            try {
                nsd.stopServiceDiscovery(l)
            } catch (_: Exception) {
                // Already stopped.
            }
        }
    }

    private inner class Listener : NsdManager.DiscoveryListener {
        override fun onDiscoveryStarted(serviceType: String) = log("discovery started")

        override fun onDiscoveryStopped(serviceType: String) = log("discovery stopped")

        override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
            log("discovery failed to start code=$errorCode")
            synchronized(lock) { if (listener === this) listener = null }
        }

        override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit

        override fun onServiceFound(info: NsdServiceInfo) {
            synchronized(lock) {
                if (listener !== this) return
                pending.addLast(info)
            }
            resolveNext()
        }

        override fun onServiceLost(info: NsdServiceInfo) {
            synchronized(lock) {
                if (byName.remove(info.serviceName) != null) publish()
            }
        }
    }

    @Suppress("DEPRECATION") // resolveService is the only way below API 34, and still works above.
    private fun resolveNext() {
        val next = synchronized(lock) {
            if (resolving || listener == null) return
            val info = pending.removeFirstOrNull() ?: return
            resolving = true
            info
        }
        try {
            nsd.resolveService(
                next,
                object : NsdManager.ResolveListener {
                    override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {
                        log("resolve failed code=$errorCode")
                        done()
                    }

                    override fun onServiceResolved(info: NsdServiceInfo) {
                        val host = hostOf(info)
                        if (host != null && info.port > 0) {
                            val https = info.attributes["scheme"]?.decodeToString()?.lowercase() == "https"
                            val url = "${if (https) "https" else "http"}://$host:${info.port}"
                            synchronized(lock) {
                                if (listener != null) {
                                    byName[info.serviceName] = DiscoveredServer(info.serviceName, url)
                                    publish()
                                }
                            }
                        }
                        done()
                    }
                },
            )
        } catch (e: Exception) {
            log("resolve could not start: ${e::class.simpleName}")
            done()
        }
    }

    private fun done() {
        synchronized(lock) { resolving = false }
        resolveNext()
    }

    private fun publish() {
        _found.value = byName.values.toList()
    }

    @Suppress("DEPRECATION")
    private fun hostOf(info: NsdServiceInfo): String? {
        val addresses: List<InetAddress> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            info.hostAddresses
        } else {
            listOfNotNull(info.host)
        }
        val chosen = addresses.firstOrNull { it is Inet4Address } ?: addresses.firstOrNull() ?: return null
        val text = chosen.hostAddress ?: return null
        return if (chosen is Inet6Address) "[${text.substringBefore('%')}]" else text
    }

    private fun log(message: String) = println("HermesDiscovery: $message")
}
