package com.mamba.picme.domain.routine

const val REMINDER_MIN_COUNT = 10
const val REMINDER_MIN_BYTES = 50L * 1024 * 1024
const val COMPLETION_COOLDOWN_MS = 7L * 24 * 3600 * 1000

fun shouldCreateReminder(
    current: CleanupRoutineSummary,
    previous: CleanupRoutineSummary?,
    lastCompletedAt: Long?,
    executing: Boolean,
    now: Long,
): Boolean {
    if (executing) return false
    if (lastCompletedAt != null && now - lastCompletedAt < COMPLETION_COOLDOWN_MS) return false
    val baselineCount = previous?.candidateCount ?: 0
    val baselineBytes = previous?.reclaimBytes ?: 0L
    return current.candidateCount - baselineCount >= REMINDER_MIN_COUNT ||
        current.reclaimBytes - baselineBytes >= REMINDER_MIN_BYTES
}
