package com.zerotracex.relay.server

import com.zerotracex.relay.data.StartErrorKind
import java.net.BindException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StartErrorsTest {
    @Test
    fun classifiesPrivilegedPortRefusalAsPortDenied() {
        val error = RuntimeException("bind failed", BindException("Permission denied (EACCES)"))
        assertEquals(StartErrorKind.PORT_DENIED, StartErrors.classify(error))
        val message = StartErrors.message(StartErrorKind.PORT_DENIED, 80)
        assertTrue(message.contains("won't allow"))
        assertTrue(message.contains("port 80"))
        assertTrue(message.contains("1024 to 65535"))
    }

    @Test
    fun classifiesAddressAlreadyInUseAsPortInUse() {
        val error = RuntimeException("start failed", BindException("Address already in use"))
        assertEquals(StartErrorKind.PORT_IN_USE, StartErrors.classify(error))
        assertTrue(StartErrors.message(StartErrorKind.PORT_IN_USE, 8080).contains("already in use"))
    }

    @Test
    fun unknownFailureFallsBackToServerStartAndKeepsPortInMessage() {
        val error = IllegalStateException("unexpected")
        assertEquals(StartErrorKind.SERVER_START, StartErrors.classify(error))
        assertTrue(StartErrors.message(StartErrorKind.SERVER_START, 8080).contains("8080"))
    }

    @Test
    fun suggestedAlternativeDiffersFromDeniedPort() {
        val suggestion = StartErrors.suggestedAlternative(80)
        assertNotEquals(80, suggestion)
        assertTrue(suggestion in 1024..65535)
        assertNotEquals(8080, StartErrors.suggestedAlternative(8080))
    }
}
