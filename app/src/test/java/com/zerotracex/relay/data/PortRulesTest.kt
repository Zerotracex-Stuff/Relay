package com.zerotracex.relay.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class PortRulesTest {
    @Test
    fun acceptsPort80AndPortsInRangeIncludingBounds() {
        assertEquals(80 to null, PortRules.validate("80"))
        assertEquals(80 to null, PortRules.validate(" 80 "))
        assertEquals(1024 to null, PortRules.validate("1024"))
        assertEquals(8080 to null, PortRules.validate("8080"))
        assertEquals(65535 to null, PortRules.validate(" 65535 "))
    }

    @Test
    fun rejectsEmptyNonNumericAndOutOfRangeInput() {
        assertEquals(null, PortRules.validate("").first)
        assertNotNull(PortRules.validate("").second)

        assertEquals(null, PortRules.validate("80ab").first)
        assertEquals(null, PortRules.validate("79").first)
        assertEquals(null, PortRules.validate("1023").first)
        assertEquals(null, PortRules.validate("65536").first)
        assertEquals(null, PortRules.validate("-1").first)
        assertNotNull(PortRules.validate("0").second)
    }

    @Test
    fun returnsNoErrorForValidPort() {
        val (port, error) = PortRules.validate("3000")
        assertEquals(3000, port)
        assertNull(error)
    }

    @Test
    fun defaultPortIsEighty() {
        assertEquals(80, RelayStore.DEFAULT_PORT)
        assertEquals(80, RelayStore.STANDARD_PORT)
    }
}
