package com.abutorab.teacher.hub

import com.abutorab.teacher.hub.sync.shouldAutoRetry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncPolicyTest {

    @Test
    fun retriesWhenFailedLoggedInIdleAnd31SecondsSinceLastAttempt() {
        val lastAttempt = 1_000_000L
        val now = lastAttempt + 31_000L

        assertTrue(
            shouldAutoRetry(
                hasFailedPush = true,
                isLoggedIn = true,
                syncRunning = false,
                lastAttemptMs = lastAttempt,
                nowMs = now
            )
        )
    }

    @Test
    fun retriesAtExact30SecondBoundary() {
        val lastAttempt = 1_000_000L
        val now = lastAttempt + 30_000L

        assertTrue(
            shouldAutoRetry(
                hasFailedPush = true,
                isLoggedIn = true,
                syncRunning = false,
                lastAttemptMs = lastAttempt,
                nowMs = now
            )
        )
    }

    @Test
    fun doesNotRetryWhenNoFailedPush() {
        val lastAttempt = 1_000_000L
        val now = lastAttempt + 31_000L

        assertFalse(
            shouldAutoRetry(
                hasFailedPush = false,
                isLoggedIn = true,
                syncRunning = false,
                lastAttemptMs = lastAttempt,
                nowMs = now
            )
        )
    }

    @Test
    fun doesNotRetryWhenSignedOut() {
        val lastAttempt = 1_000_000L
        val now = lastAttempt + 31_000L

        assertFalse(
            shouldAutoRetry(
                hasFailedPush = true,
                isLoggedIn = false,
                syncRunning = false,
                lastAttemptMs = lastAttempt,
                nowMs = now
            )
        )
    }

    @Test
    fun doesNotRetryWhenSyncIsRunning() {
        val lastAttempt = 1_000_000L
        val now = lastAttempt + 31_000L

        assertFalse(
            shouldAutoRetry(
                hasFailedPush = true,
                isLoggedIn = true,
                syncRunning = true,
                lastAttemptMs = lastAttempt,
                nowMs = now
            )
        )
    }

    @Test
    fun doesNotRetryWhenOnly10SecondsSinceLastAttempt() {
        val lastAttempt = 1_000_000L
        val now = lastAttempt + 10_000L

        assertFalse(
            shouldAutoRetry(
                hasFailedPush = true,
                isLoggedIn = true,
                syncRunning = false,
                lastAttemptMs = lastAttempt,
                nowMs = now
            )
        )
    }
}
