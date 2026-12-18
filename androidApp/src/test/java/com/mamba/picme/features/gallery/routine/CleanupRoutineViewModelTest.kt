package com.mamba.picme.features.gallery.routine

import com.mamba.picme.domain.routine.CleanupCadence
import com.mamba.picme.domain.routine.CleanupReminderActionState
import com.mamba.picme.domain.routine.CleanupReminderRecord
import com.mamba.picme.domain.routine.CleanupRoutineRepository
import com.mamba.picme.domain.routine.CleanupRoutineSnapshot
import com.mamba.picme.domain.routine.CleanupRoutineSummary
import com.mamba.picme.domain.routine.CleanupSchedule
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class CleanupRoutineViewModelTest {

    @Test
    fun `default is off and weekly save reschedules`() = runTest {
        val repository = FakeRepository()
        val reschedules = mutableListOf<CleanupSchedule>()
        val viewModel = viewModel(repository, reschedules)
        assertEquals(CleanupCadence.OFF, viewModel.schedule.value.cadence)

        val weekly = CleanupSchedule(cadence = CleanupCadence.WEEKLY, dayOfWeek = 5, hour = 19, minute = 30)
        assertTrue(viewModel.save(weekly))
        assertEquals(weekly, repository.snapshot().schedule)
        assertEquals(listOf(weekly), reschedules)
    }

    @Test
    fun `invalid time is rejected and off cancels schedule`() = runTest {
        val repository = FakeRepository()
        val viewModel = viewModel(repository)
        assertFalse(viewModel.save(CleanupSchedule(cadence = CleanupCadence.WEEKLY, hour = 24)))
        assertEquals(CleanupCadence.OFF, repository.snapshot().schedule.cadence)

        viewModel.save(CleanupSchedule(cadence = CleanupCadence.MONTHLY, dayOfMonth = 3))
        viewModel.save(CleanupSchedule())
        assertEquals(CleanupCadence.OFF, repository.snapshot().schedule.cadence)
    }

    @Test
    fun `debug trigger does not change schedule`() = runTest {
        val repository = FakeRepository()
        val runs = mutableListOf<String>()
        val viewModel = viewModel(repository, debugRuns = runs)
        val configured = CleanupSchedule(cadence = CleanupCadence.WEEKLY, dayOfWeek = 5)
        viewModel.save(configured)

        viewModel.runDebugCycle()
        assertEquals(1, runs.size)
        assertEquals(configured, repository.snapshot().schedule)
    }

    private fun TestScope.viewModel(
        repository: FakeRepository,
        reschedules: MutableList<CleanupSchedule> = mutableListOf(),
        debugRuns: MutableList<String> = mutableListOf(),
    ) = CleanupRoutineViewModel(
        repository = repository,
        reschedule = { schedule -> reschedules += schedule },
        runDue = { cycleId -> debugRuns += cycleId },
        now = { ZonedDateTime.parse("2026-12-18T09:00:00+08:00") },
        coroutineScope = backgroundScope,
    )

    private class FakeRepository : CleanupRoutineRepository {
        private val stateFlow = MutableStateFlow(CleanupRoutineSnapshot())
        override val schedule: Flow<CleanupSchedule> = MutableStateFlow(stateFlow.value.schedule)
        override suspend fun snapshot(): CleanupRoutineSnapshot = stateFlow.value
        override suspend fun updateSchedule(schedule: CleanupSchedule) {
            stateFlow.value = stateFlow.value.copy(schedule = schedule)
        }
        override suspend fun savePending(summary: CleanupRoutineSummary) {
            stateFlow.value = stateFlow.value.copy(pending = CleanupReminderRecord(summary))
        }
        override suspend fun markReminder(cycleId: String, state: CleanupReminderActionState) {
            val pending = stateFlow.value.pending ?: return
            if (pending.summary.cycleId == cycleId) {
                stateFlow.value = stateFlow.value.copy(pending = pending.copy(state = state))
            }
        }
        override suspend fun markDelivered(cycleId: String) {
            val pending = stateFlow.value.pending ?: return
            stateFlow.value = stateFlow.value.copy(
                lastShownSummary = pending.summary,
                pending = pending.copy(deliveredCycleId = cycleId),
            )
        }
        override fun reminderState(cycleId: String): Flow<CleanupReminderActionState?> =
            MutableStateFlow(stateFlow.value.pending?.takeIf { it.summary.cycleId == cycleId }?.state)
    }
}
