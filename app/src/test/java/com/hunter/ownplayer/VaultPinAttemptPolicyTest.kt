package com.hunter.ownplayer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultPinAttemptPolicyTest {
    private val policy = VaultPinAttemptPolicy(maxFailedAttempts = 5, lockoutDurationMs = 30_000L)

    @Test
    fun firstFourFailuresDoNotLockVault() {
        var state = VaultPinAttemptState()
        repeat(4) { state = policy.recordFailure(state, nowEpochMs = 1_000L) }

        assertEquals(4, state.failedAttempts)
        assertEquals(0L, policy.remainingLockoutMs(state, nowEpochMs = 1_000L))
    }

    @Test
    fun fifthFailureStartsThirtySecondLockout() {
        var state = VaultPinAttemptState()
        repeat(5) { state = policy.recordFailure(state, nowEpochMs = 1_000L) }

        assertEquals(0, state.failedAttempts)
        assertEquals(30_000L, policy.remainingLockoutMs(state, nowEpochMs = 1_000L))
    }

    @Test
    fun activeLockoutCannotBeExtendedByMoreAttempts() {
        val locked = VaultPinAttemptState(failedAttempts = 0, lockedUntilEpochMs = 31_000L)

        val next = policy.recordFailure(locked, nowEpochMs = 2_000L)

        assertEquals(locked, next)
        assertEquals(29_000L, policy.remainingLockoutMs(next, nowEpochMs = 2_000L))
    }

    @Test
    fun lockoutExpiresAfterThirtySeconds() {
        val locked = VaultPinAttemptState(lockedUntilEpochMs = 31_000L)

        assertEquals(0L, policy.remainingLockoutMs(locked, nowEpochMs = 31_000L))
        assertTrue(policy.recordFailure(locked, nowEpochMs = 31_000L).failedAttempts == 1)
    }

    @Test
    fun successfulVerificationCanResetAttemptState() {
        val reset = policy.reset()

        assertEquals(VaultPinAttemptState(), reset)
    }
}
