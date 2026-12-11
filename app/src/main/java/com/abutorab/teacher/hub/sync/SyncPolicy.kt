package com.abutorab.teacher.hub.sync

fun shouldAutoRetry(
    hasFailedPush: Boolean,
    isLoggedIn: Boolean,
    syncRunning: Boolean,
    lastAttemptMs: Long,
    nowMs: Long
): Boolean = hasFailedPush && isLoggedIn && !syncRunning && (nowMs - lastAttemptMs) >= 30_000L
