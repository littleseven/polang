package com.mamba.picme.data.preferences

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.test.core.app.ApplicationProvider
import com.mamba.picme.domain.organize.AppSource
import com.mamba.picme.domain.routine.CleanupCadence
import com.mamba.picme.domain.routine.CleanupReminderActionState
import com.mamba.picme.domain.routine.CleanupRoutineSummary
import com.mamba.picme.domain.routine.CleanupSchedule
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class DataStoreCleanupRoutineRepositoryTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        runBlocking { context.dataStore.edit { it.clear() } }
    }

    @Test
    fun `default schedule is off`() = runBlocking {
        val repository = DataStoreCleanupRoutineRepository(context)
        assertEquals(CleanupCadence.OFF, repository.schedule.first().cadence)
        assertNull(repository.snapshot().pending)
        assertNull(repository.reminderState("cycle").first())
    }

    @Test
    fun `schedule pending action and delivery survive recreation`() = runBlocking {
        val schedule = CleanupSchedule(cadence = CleanupCadence.WEEKLY, dayOfWeek = 5, hour = 19, minute = 30)
        val summary = CleanupRoutineSummary(
            cycleId = "2026-W51",
            candidateCount = 12,
            reclaimBytes = 1024L,
            newCandidateCount = 12,
            deltaBytes = 1024L,
            topSources = listOf(AppSource.WECHAT, AppSource.WHATSAPP),
            analyzedAt = 123L,
        )
        DataStoreCleanupRoutineRepository(context).apply {
            updateSchedule(schedule)
            savePending(summary)
            markDelivered(summary.cycleId)
        }

        val restored = DataStoreCleanupRoutineRepository(context)
        assertEquals(schedule, restored.schedule.first())
        assertEquals(summary, restored.snapshot().lastShownSummary)
        assertEquals(summary.cycleId, restored.snapshot().pending?.summary?.cycleId)
        assertEquals(CleanupReminderActionState.PENDING, restored.snapshot().pending?.state)

        restored.markReminder(summary.cycleId, CleanupReminderActionState.IGNORED)
        assertEquals(CleanupReminderActionState.IGNORED, restored.reminderState(summary.cycleId).first())
    }

    @Test
    fun `historical action state survives pending replacement`() = runBlocking {
        val repository = DataStoreCleanupRoutineRepository(context)
        val first = CleanupRoutineSummary(
            cycleId = "2026-W51",
            candidateCount = 12,
            reclaimBytes = 1024L,
            newCandidateCount = 12,
            deltaBytes = 1024L,
            topSources = listOf(AppSource.WECHAT),
            analyzedAt = 123L,
        )
        repository.savePending(first)
        repository.markReminder(first.cycleId, CleanupReminderActionState.IGNORED)
        repository.savePending(first.copy(cycleId = "2026-W52"))

        assertEquals(CleanupReminderActionState.IGNORED, repository.reminderState(first.cycleId).first())
        assertEquals(
            CleanupReminderActionState.IGNORED,
            DataStoreCleanupRoutineRepository(context).reminderState(first.cycleId).first(),
        )
        assertEquals(CleanupReminderActionState.PENDING, repository.reminderState("2026-W52").first())
    }
}
