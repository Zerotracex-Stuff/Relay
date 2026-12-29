package com.zerotracex.relay.service

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.net.Inet4Address
import java.net.NetworkInterface

data class WlanBinding(
    val networkInterface: NetworkInterface,
    val address: Inet4Address,
) {
    val ip: String get() = address.hostAddress?.substringBefore('%') ?: ""
}

object NetworkUtils {
    private val preferredPrefixes = listOf("wlan", "ap", "swlan", "softap", "wifi", "eth")

    /**
     * Finds the phone's site-local IPv4 address on Wi-Fi, hotspot or Ethernet
     * together with the interface it belongs to. The interface is needed to
     * join the mDNS multicast group on the right network. Interface names come
     * first because they work on hotspots where the active transport looks
     * like cellular to ConnectivityManager.
     */
    fun wlanBinding(context: Context): WlanBinding? {
        val interfaces = runCatching {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
        }.getOrDefault(emptyList())

        val preferred = interfaces
            .filter { it.isUp && !it.isLoopback }
            .mapNotNull { iface ->
                val rank = preferredPrefixes.indexOfFirst { iface.name.startsWith(it) }
                if (rank < 0) null else rank to iface
            }
            .sortedBy { it.first }

        preferred.forEach { (_, iface) ->
            val address = iface.inetAddresses.toList()
                .filterIsInstance<Inet4Address>()
                .firstOrNull { it.isSiteLocalAddress && !it.isLoopbackAddress }
            if (address != null) return WlanBinding(iface, address)
        }

        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return null
        return runCatching {
            val networks = buildList {
                manager.activeNetwork?.let { add(it) }
                addAll(manager.allNetworks.toList())
            }.distinct()
            val addresses = networks.asSequence()
                .filter { network ->
                    val caps = manager.getNetworkCapabilities(network) ?: return@filter false
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
                }
                .flatMap { network -> manager.getLinkProperties(network)?.linkAddresses.orEmpty().asSequence() }
                .map { it.address }
                .filter { it is Inet4Address && !it.isLoopbackAddress && it.isSiteLocalAddress }
                .filterIsInstance<Inet4Address>()
                .toList()
            addresses.firstNotNullOfOrNull { address ->
                interfaces.firstOrNull { iface -> iface.inetAddresses.toList().any { it == address } }
                    ?.let { iface -> WlanBinding(iface, address) }
            }
        }.getOrNull()
    }

    fun wlanIp(context: Context): String? = wlanBinding(context)?.ip
}
