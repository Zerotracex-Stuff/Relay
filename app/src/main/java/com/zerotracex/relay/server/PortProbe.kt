package com.zerotracex.relay.server

import java.net.BindException
import java.net.InetSocketAddress
import java.net.ServerSocket

enum class PortProbeResult { AVAILABLE, IN_USE, DENIED }

/**
 * Checks whether Relay would be able to listen on a TCP port before handing
 * the port to Ktor. A privileged-port refusal is reported separately so Relay
 * can ask for another port without starting the HTTP server.
 */
object PortProbe {
    fun check(port: Int): PortProbeResult {
        if (port !in 1..65535) return PortProbeResult.AVAILABLE
        return try {
            ServerSocket().use { socket ->
                socket.reuseAddress = true
                socket.bind(InetSocketAddress(RelayHttpServer.LISTEN_HOST, port))
            }
            PortProbeResult.AVAILABLE
        } catch (error: BindException) {
            val message = error.message.orEmpty()
            if (StartErrors.looksLikePermissionDenied(message)) {
                PortProbeResult.DENIED
            } else {
                PortProbeResult.IN_USE
            }
        } catch (_: SecurityException) {
            PortProbeResult.DENIED
        } catch (_: Exception) {
            // Anything other than "already bound" is left for the real server
            // to report, so a probe quirk never blocks a valid start.
            PortProbeResult.AVAILABLE
        }
    }

    fun isInUse(port: Int): Boolean = check(port) == PortProbeResult.IN_USE
}
