package com.zerotracex.relay.service

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import java.net.Inet4Address
import java.net.NetworkInterface

object NetworkUtils {
    /**
     * Returns the phone's site-local IPv4 address on Wi-Fi, hotspot or Ethernet.
     * Interface names come first because they work on hotspots where the active
     * transport looks like cellular to ConnectivityManager.
     */
    fun wlanIp(context: Context): String? {
        val preferredPrefixes = listOf("wlan", "ap", "swlan", "wifi", "eth")
        val fromInterfaces = runCatching {
            NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
                .filter { it.isUp && !it.isLoopback }
                .sortedByDescending { iface -> preferredPrefixes.indexOfFirst { iface.name.startsWith(it) } }
                .flatMap { iface -> iface.inetAddresses.toList().map { iface.name to it } }
                .filter { (name, address) ->
                    address is Inet4Address && address.isSiteLocalAddress && !address.isLoopbackAddress &&
                        preferredPrefixes.any { name.startsWith(it) }
                }
                .mapNotNull { (_, address) -> address.hostAddress?.substringBefore('%') }
                .firstOrNull()
        }.getOrNull()
        if (!fromInterfaces.isNullOrBlank()) return fromInterfaces

        val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return null
        return runCatching {
            val networks = buildList {
                manager.activeNetwork?.let { add(it) }
                addAll(manager.allNetworks.toList())
            }
            networks.asSequence()
                .distinct()
                .filter { network ->
                    val caps = manager.getNetworkCapabilities(network) ?: return@filter false
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
                }
                .flatMap { network -> manager.getLinkProperties(network)?.linkAddresses.orEmpty().asSequence() }
                .map { it.address }
                .filter { it is Inet4Address && !it.isLoopbackAddress && it.isSiteLocalAddress }
                .mapNotNull { it.hostAddress?.substringBefore('%') }
                .firstOrNull()
        }.getOrNull()
    }
}
