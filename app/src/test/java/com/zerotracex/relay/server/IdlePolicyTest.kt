package com.zerotracex.relay.server

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IdlePolicyTest {
    @Test
    fun convertsMinutesAndClampsToSupportedRange() {
        assertEquals(60_000L, IdlePolicy.idleTimeoutMs(1))
        assertEquals(15 * 60_000L, IdlePolicy.idleTimeoutMs(15))
        assertEquals(1440 * 60_000L, IdlePolicy.idleTimeoutMs(1440))
        assertEquals(60_000L, IdlePolicy.idleTimeoutMs(0))
        assertEquals(60_000L, IdlePolicy.idleTimeoutMs(-5))
        assertEquals(1440 * 60_000L, IdlePolicy.idleTimeoutMs(99_999))
    }

    @Test
    fun stopsOnlyAfterQuietTimeWhenEnabledAndNothingIsActive() {
        val timeout = 15 * 60_000L
        assertTrue(
            IdlePolicy.shouldStop(
                enabled = true,
                appVisible = false,
                pendingApprovals = 0,
                activeTransfers = 0,
                elapsedSinceActivityMs = timeout,
                timeoutMs = timeout,
            )
        )
        assertFalse(
            IdlePolicy.shouldStop(
                enabled = true,
                appVisible = false,
                pendingApprovals = 0,
                activeTransfers = 0,
                elapsedSinceActivityMs = timeout - 1,
                timeoutMs = timeout,
            )
        )
    }

    @Test
    fun neverStopsWhenDisabledVisibleOrBusy() {
        val timeout = 5 * 60_000L
        val longIdle = timeout * 10
        assertFalse(
            IdlePolicy.shouldStop(
                enabled = false,
                appVisible = false,
                pendingApprovals = 0,
                activeTransfers = 0,
                elapsedSinceActivityMs = longIdle,
                timeoutMs = timeout,
            )
        )
        assertFalse(
            IdlePolicy.shouldStop(
                enabled = true,
                appVisible = true,
                pendingApprovals = 0,
                activeTransfers = 0,
                elapsedSinceActivityMs = longIdle,
                timeoutMs = timeout,
            )
        )
        assertFalse(
            IdlePolicy.shouldStop(
                enabled = true,
                appVisible = false,
                pendingApprovals = 1,
                activeTransfers = 0,
                elapsedSinceActivityMs = longIdle,
                timeoutMs = timeout,
            )
        )
        assertFalse(
            IdlePolicy.shouldStop(
                enabled = true,
                appVisible = false,
                pendingApprovals = 0,
                activeTransfers = 1,
                elapsedSinceActivityMs = longIdle,
                timeoutMs = timeout,
            )
        )
    }
}
