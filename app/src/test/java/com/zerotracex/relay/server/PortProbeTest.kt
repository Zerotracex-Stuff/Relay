package com.zerotracex.relay.server

import java.net.InetAddress
import java.net.ServerSocket
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PortProbeTest {
    @Test
    fun reportsPortsAlreadyHeldByAnotherListener() {
        val holder = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))
        val port = holder.localPort
        try {
            assertEquals(PortProbeResult.IN_USE, PortProbe.check(port))
            assertTrue(PortProbe.isInUse(port))
        } finally {
            holder.close()
        }
        assertEquals(PortProbeResult.AVAILABLE, PortProbe.check(port))
        assertFalse(PortProbe.isInUse(port))
    }
}
