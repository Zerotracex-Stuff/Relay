package com.zerotracex.relay.server

import java.net.InetAddress
import java.net.ServerSocket
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PortProbeTest {
    @Test
    fun reportsPortsAlreadyHeldByAnotherListener() {
        val holder = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val port = holder.localPort
        try {
            assertTrue(PortProbe.isInUse(port))
        } finally {
            holder.close()
        }
        assertFalse(PortProbe.isInUse(port))
    }
}
