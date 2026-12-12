package com.abutorab.teacher.hub.sync

fun shouldAutoRetry(
    hasFailedPush: Boolean,
    isLoggedIn: Boolean,
    syncRunning: Boolean,
    lastAttemptMs: Long,
    nowMs: Long
): Boolean = hasFailedPush && isLoggedIn && !syncRunning && (nowMs - lastAttemptMs) >= 30_000L

fun shouldForceFullSync(
    lastPushTimeMs: Long,
    pullCursorMs: Long,
    nowMs: Long
): Boolean = lastPushTimeMs > nowMs + 5 * 60_000L || pullCursorMs > nowMs + 24 * 60 * 60_000L
