package com.mamba.picme.domain.routine

import com.mamba.picme.domain.organize.AppSource
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CleanupReminderPolicyTest {

    @Test
    fun `first reminder needs ten items or fifty mib`() {
        assertTrue(shouldCreateReminder(summary(10, 0), null, null, false, NOW))
        assertTrue(shouldCreateReminder(summary(1, 50L * 1024 * 1024), null, null, false, NOW))
        assertFalse(shouldCreateReminder(summary(9, 49L * 1024 * 1024), null, null, false, NOW))
    }

    @Test
    fun `later reminders need a delta`() {
        val previous = summary(100, 100L * 1024 * 1024)
        assertFalse(shouldCreateReminder(summary(109, previous.reclaimBytes), previous, null, false, NOW))
        assertTrue(shouldCreateReminder(summary(110, previous.reclaimBytes), previous, null, false, NOW))
        assertTrue(shouldCreateReminder(summary(100, previous.reclaimBytes + 50L * 1024 * 1024), previous, null, false, NOW))
    }

    @Test
    fun `execution and recent completion suppress reminders`() {
        val current = summary(120, 100L * 1024 * 1024)
        assertFalse(shouldCreateReminder(current, null, null, true, NOW))
        assertFalse(shouldCreateReminder(current, null, NOW - 6L * DAY, false, NOW))
        assertTrue(shouldCreateReminder(current, null, NOW - 7L * DAY, false, NOW))
    }

    private fun summary(count: Int, bytes: Long) = CleanupRoutineSummary(
        cycleId = "2026-W51",
        candidateCount = count,
        reclaimBytes = bytes,
        newCandidateCount = count,
        deltaBytes = bytes,
        topSources = listOf(AppSource.WECHAT),
        analyzedAt = NOW,
    )

    private companion object {
        const val NOW = 1_800_000_000_000L
        const val DAY = 24L * 3600 * 1000
    }
}
