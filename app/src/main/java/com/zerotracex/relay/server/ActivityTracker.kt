package com.zerotracex.relay.server

import android.os.SystemClock
import java.util.concurrent.atomic.AtomicInteger

/**
 * Shared in-process activity signals used by the idle auto-stop policy.
 * Any page request, active transfer or visible app counts as activity.
 */
object ActivityTracker {
    @Volatile var appVisible: Boolean = false

    @Volatile var lastActivityElapsed: Long = SystemClock.elapsedRealtime()

    val activeTransfers = AtomicInteger(0)

    fun touch() {
        lastActivityElapsed = SystemClock.elapsedRealtime()
    }

    fun beginTransfer() {
        activeTransfers.incrementAndGet()
        touch()
    }

    fun endTransfer() {
        activeTransfers.updateAndGet { current -> (current - 1).coerceAtLeast(0) }
        touch()
    }

    fun reset() {
        activeTransfers.set(0)
        touch()
    }
}
