package com.hunter.ownplayer

/**
 * Pure policy for limiting consecutive failed Private Vault PIN attempts.
 * State is persisted by SecureVault so the lockout survives process restarts.
 */
internal data class VaultPinAttemptState(
    val failedAttempts: Int = 0,
    val lockedUntilEpochMs: Long = 0L
)

internal class VaultPinAttemptPolicy(
    private val maxFailedAttempts: Int = 5,
    private val lockoutDurationMs: Long = 30_000L
) {
    init {
        require(maxFailedAttempts > 0) { "maxFailedAttempts must be positive" }
        require(lockoutDurationMs > 0L) { "lockoutDurationMs must be positive" }
    }

    fun remainingLockoutMs(state: VaultPinAttemptState, nowEpochMs: Long): Long =
        (state.lockedUntilEpochMs - nowEpochMs).coerceAtLeast(0L)

    fun recordFailure(state: VaultPinAttemptState, nowEpochMs: Long): VaultPinAttemptState {
        // Do not change state while an existing lockout is active.
        if (remainingLockoutMs(state, nowEpochMs) > 0L) return state

        val nextAttempts = state.failedAttempts.coerceAtLeast(0) + 1
        return if (nextAttempts >= maxFailedAttempts) {
            VaultPinAttemptState(
                failedAttempts = 0,
                lockedUntilEpochMs = nowEpochMs + lockoutDurationMs
            )
        } else {
            VaultPinAttemptState(failedAttempts = nextAttempts)
        }
    }

    fun reset(): VaultPinAttemptState = VaultPinAttemptState()
}
