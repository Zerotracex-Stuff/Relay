package com.zerotracex.relay.server

import java.net.BindException
import java.net.InetSocketAddress
import java.net.ServerSocket

/**
 * Checks whether Relay would be able to listen on a TCP port before handing
 * the port to Ktor. Ktor can fail lazily after start() returns, so probing
 * first gives the user a reliable "port already in use" message.
 */
object PortProbe {
    fun isInUse(port: Int): Boolean {
        if (port !in 1..65535) return false
        return try {
            ServerSocket().use { socket ->
                socket.reuseAddress = true
                socket.bind(InetSocketAddress(RelayHttpServer.LISTEN_HOST, port))
            }
            false
        } catch (error: BindException) {
            val message = error.message.orEmpty()
            // A privileged-port refusal is not "in use"; let the real server
            // report it so the user gets the right explanation.
            if (message.contains("Permission denied", ignoreCase = true) || message.contains("EACCES", ignoreCase = true)) {
                false
            } else {
                true
            }
        } catch (_: Exception) {
            // Anything other than "already bound" is left for the real server
            // to report, so a probe quirk never blocks a valid start.
            false
        }
    }
}
