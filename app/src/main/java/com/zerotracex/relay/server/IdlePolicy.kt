package com.zerotracex.relay.server

/**
 * Pure rules for idle auto-stop. A server only stops when the feature is on,
 * nobody is looking at the app, no transfer or approval is in flight, and
 * enough quiet time has passed since the last activity.
 */
object IdlePolicy {
    const val MIN_MINUTES = 1
    const val MAX_MINUTES = 1440

    fun clampMinutes(minutes: Int): Int = minutes.coerceIn(MIN_MINUTES, MAX_MINUTES)

    fun idleTimeoutMs(minutes: Int): Long = clampMinutes(minutes) * 60_000L

    fun shouldStop(
        enabled: Boolean,
        appVisible: Boolean,
        pendingApprovals: Int,
        activeTransfers: Int,
        elapsedSinceActivityMs: Long,
        timeoutMs: Long,
    ): Boolean {
        if (!enabled || appVisible) return false
        if (pendingApprovals > 0 || activeTransfers > 0) return false
        return elapsedSinceActivityMs >= timeoutMs
    }
}
