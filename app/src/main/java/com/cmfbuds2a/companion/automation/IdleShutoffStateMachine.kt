package com.cmfbuds2a.companion.automation

import com.cmfbuds2a.companion.protocol.AncMode

/**
 * Pure Kotlin, deterministically unit-testable state machine for the
 * 15-minute (configurable) Idle ANC Kill + Auto-Disconnect Engine.
 *
 * Flow once media remains silent for `timeoutMs`:
 *   1) Send B185 RFCOMM `ANC Off` immediately to stop ANC drain.
 *   2) Wait up to 1,500 ms for the `0x700F` ACK (handled by [transport]).
 *   3) Disconnect ONLY the Buds 2a so their hardware idle power-off countdown starts.
 */
class IdleShutoffStateMachine(
    private val clockMs: () -> Long,
    private val transport: Transport,
    private val timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    private val ackWaitMs: Long = DEFAULT_ACK_WAIT_MS,
) {
    companion object {
        const val DEFAULT_TIMEOUT_MS = 15L * 60L * 1000L
        const val DEFAULT_ACK_WAIT_MS = 1_500L
    }

    interface Transport {
        suspend fun sendAncOffAndAwaitAck(waitMs: Long): Boolean
        suspend fun disconnectBudsOnly(): Boolean
    }

    enum class Phase { IDLE_RESET, COUNTING_SILENCE, SHUTTING_DOWN, COMPLETED }

    var phase: Phase = Phase.IDLE_RESET
        private set

    var silenceStartedAtMs: Long? = null
        private set

    var remainingSilenceMs: Long = timeoutMs
        private set

    /**
     * Evaluate current playback state. Returns true if the shutoff sequence executed on this tick.
     */
    suspend fun onTick(
        enabled: Boolean,
        isConnected: Boolean,
        isAudioActivelyPlaying: Boolean,
        currentAncMode: AncMode,
        timeoutOverrideMs: Long = timeoutMs,
    ): Boolean {
        if (!enabled || !isConnected) {
            reset(timeoutOverrideMs)
            return false
        }

        if (isAudioActivelyPlaying) {
            reset(timeoutOverrideMs)
            return false
        }

        val now = clockMs()
        if (phase == Phase.COMPLETED) return false

        if (silenceStartedAtMs == null) {
            silenceStartedAtMs = now
            phase = Phase.COUNTING_SILENCE
            remainingSilenceMs = timeoutOverrideMs
            return false
        }

        val elapsed = (now - silenceStartedAtMs!!).coerceAtLeast(0L)
        remainingSilenceMs = (timeoutOverrideMs - elapsed).coerceAtLeast(0L)

        if (elapsed >= timeoutOverrideMs) {
            phase = Phase.SHUTTING_DOWN
            if (currentAncMode != AncMode.OFF) {
                transport.sendAncOffAndAwaitAck(ackWaitMs)
            }
            transport.disconnectBudsOnly()
            phase = Phase.COMPLETED
            remainingSilenceMs = 0L
            return true
        }
        return false
    }

    fun reset(newTimeoutMs: Long = timeoutMs) {
        phase = Phase.IDLE_RESET
        silenceStartedAtMs = null
        remainingSilenceMs = newTimeoutMs
    }
}
