package com.zerotracex.relay.share

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Handler
import android.os.Looper
import java.net.Inet4Address
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

data class DiscoveredShare(
    val serviceName: String,
    val siteName: String,
    val deviceName: String,
    val sessionId: String,
    val baseUrl: String,
    val hasBackend: Boolean = false,
)

/**
 * Finds Relay shares advertised with DNS-SD (`_relay._tcp`) and asks each one
 * for its current share over HTTP. Reading share details over HTTP instead of
 * DNS-SD TXT records keeps discovery working on Android 8 and newer.
 */
class NsdDiscovery(
    context: Context,
    private val client: ShareClient,
    private val onChanged: (List<DiscoveredShare>) -> Unit,
    private val onError: (String) -> Unit,
) {
    private val nsdManager = context.applicationContext.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val shares = ConcurrentHashMap<String, DiscoveredShare>()
    private val resolving = ConcurrentHashMap.newKeySet<String>()
    private val running = AtomicBoolean(false)
    private val worker = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var listener: NsdManager.DiscoveryListener? = null

    fun start() {
        if (!running.compareAndSet(false, true)) return
        shares.clear()
        resolving.clear()
        onChanged(emptyList())
        val discovery = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(regType: String) = Unit

            override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                resolve(serviceInfo)
            }

            override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                shares.remove(serviceInfo.serviceName)
                resolving.remove(serviceInfo.serviceName)
                publish()
            }

            override fun onDiscoveryStopped(serviceName: String) = Unit

            override fun onStartDiscoveryFailed(serviceName: String, errorCode: Int) {
                runCatching { nsdManager.stopServiceDiscovery(this) }
                running.set(false)
                onError("Nearby discovery could not start. Enter the sender's address instead.")
            }

            override fun onStopDiscoveryFailed(serviceName: String, errorCode: Int) = Unit
        }
        listener = discovery
        runCatching {
            nsdManager.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, discovery)
        }.onFailure {
            running.set(false)
            listener = null
            onError("Nearby discovery is unavailable. Enter the sender's address instead.")
        }
    }

    fun stop() {
        val current = listener
        listener = null
        val wasRunning = running.getAndSet(false)
        resolving.clear()
        if (current != null && wasRunning) runCatching { nsdManager.stopServiceDiscovery(current) }
        shares.clear()
        worker.shutdownNow()
    }

    @Suppress("DEPRECATION")
    private fun resolve(info: NsdServiceInfo) {
        if (!running.get()) return
        if (!resolving.add(info.serviceName)) return
        val callback = object : NsdManager.ResolveListener {
            override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                resolving.remove(serviceInfo.serviceName)
            }

            override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                resolving.remove(serviceInfo.serviceName)
                if (!running.get()) return
                val port = serviceInfo.port
                val address = serviceInfo.host
                if (address == null || port !in 1..65535) return
                val host = address.hostAddress?.substringBefore('%') ?: return
                val formattedHost = if (host.contains(':')) "[$host]" else host
                val baseUrl = "http://$formattedHost:$port"
                val serviceName = serviceInfo.serviceName
                runCatching {
                    worker.execute {
                        if (!running.get()) return@execute
                        val remote = runCatching { client.fetchShareInfo(baseUrl) }.getOrNull() ?: return@execute
                        if (!running.get()) return@execute
                        shares[serviceName] = DiscoveredShare(
                            serviceName = serviceName,
                            siteName = remote.siteName,
                            deviceName = remote.deviceName,
                            sessionId = remote.sessionId,
                            baseUrl = remote.baseUrl,
                            hasBackend = remote.hasBackend,
                        )
                        mainHandler.post { if (running.get()) publish() }
                    }
                }
            }
        }
        runCatching { nsdManager.resolveService(info, callback) }
            .onFailure { resolving.remove(info.serviceName) }
    }

    private fun publish() {
        onChanged(shares.values.sortedBy { it.siteName.lowercase() })
    }

    companion object {
        const val SERVICE_TYPE = "_relay._tcp."
    }
}
