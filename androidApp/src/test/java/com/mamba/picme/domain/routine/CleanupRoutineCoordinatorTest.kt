package com.mamba.picme.domain.routine

import com.mamba.picme.domain.cleanup.CleanupPlanRepository
import com.mamba.picme.domain.cleanup.CleanupProtectionSource
import com.mamba.picme.domain.cleanup.InMemoryCleanupPlanRepository
import com.mamba.picme.domain.organize.AppSource
import com.mamba.picme.domain.organize.OrganizeItem
import com.mamba.picme.domain.repository.BackfillBatchResult
import com.mamba.picme.domain.repository.OrganizeRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CleanupRoutineCoordinatorTest {

    @Test
    fun `same cycle is idempotent and a new cycle replaces pending`() = runTest {
        val routine = FakeRoutineRepository()
        val coordinator = coordinator(routine, items = oldReceived(12))

        coordinator.runDue("2026-W51")
        coordinator.runDue("2026-W51")
        assertEquals(1, routine.savePendingCalls.size)

        coordinator.runDue("2026-W52")
        assertEquals(listOf("2026-W51", "2026-W52"), routine.savePendingCalls)
        assertEquals("2026-W52", routine.snapshot().pending?.summary?.cycleId)
        assertEquals(3, routine.rescheduleCalls.size)
    }

    @Test
    fun `analysis failure does not create a reminder but still reschedules`() = runTest {
        val routine = FakeRoutineRepository()
        val coordinator = coordinator(routine, items = oldReceived(12), failAnalysis = true)

        assertNull(coordinator.runDue("2026-W51"))
        assertEquals(emptyList<String>(), routine.savePendingCalls)
        assertEquals(1, routine.rescheduleCalls.size)
    }

    private fun coordinator(
        routine: FakeRoutineRepository,
        items: List<OrganizeItem>,
        failAnalysis: Boolean = false,
    ): CleanupRoutineCoordinator {
        val plans = InMemoryCleanupPlanRepository()
        val planRepository = object : CleanupPlanRepository by plans {
            override suspend fun latestCompletedAt(): Long? = null
            override suspend fun hasActiveExecution(): Boolean = false
        }
        return CleanupRoutineCoordinator(
            routineRepository = routine,
            organizeRepository = FakeOrganizeRepository(items),
            protectionSource = CleanupProtectionSource.NONE,
            planRepository = planRepository,
            analysis = CleanupRoutineAnalysis {
                if (failAnalysis) error("analysis failed")
            },
            now = { NOW },
            reschedule = { routine.rescheduleCalls += it.cadence },
        )
    }

    private fun oldReceived(count: Int): List<OrganizeItem> = (1..count).map { index ->
        OrganizeItem(
            uri = "content://media/$index",
            isVideo = false,
            captureDate = NOW - 400L * DAY,
            sizeBytes = 1024L,
            relativePath = "WhatsApp/Media/WhatsApp Images/$index.jpg",
            ocrText = null,
            pixelArea = null,
            labels = null,
            hasFace = false,
            aestheticScore = null,
            faceQualityScore = null,
        )
    }

    private class FakeOrganizeRepository(private val items: List<OrganizeItem>) : OrganizeRepository {
        override fun observeItems(): Flow<List<OrganizeItem>> = flowOf(items)
        override suspend fun loadItems(): List<OrganizeItem> = items
        override suspend fun backfillQualitySignals(batchLimit: Int, excludeUris: Set<String>) =
            BackfillBatchResult(0, 0, emptyList())
    }

    private class FakeRoutineRepository : CleanupRoutineRepository {
        private var state = CleanupRoutineSnapshot(
            schedule = CleanupSchedule(cadence = CleanupCadence.WEEKLY),
        )
        val savePendingCalls = mutableListOf<String>()
        val rescheduleCalls = mutableListOf<CleanupCadence>()

        override val schedule: Flow<CleanupSchedule> = MutableStateFlow(state.schedule)
        override suspend fun snapshot(): CleanupRoutineSnapshot = state
        override suspend fun updateSchedule(schedule: CleanupSchedule) {
            state = state.copy(schedule = schedule)
        }
        override suspend fun savePending(summary: CleanupRoutineSummary) {
            savePendingCalls += summary.cycleId
            state = state.copy(pending = CleanupReminderRecord(summary))
        }
        override suspend fun markReminder(cycleId: String, state: CleanupReminderActionState) {
            val pending = this.state.pending ?: return
            if (pending.summary.cycleId == cycleId) {
                this.state = this.state.copy(pending = pending.copy(state = state))
            }
        }
        override suspend fun markDelivered(cycleId: String) {
            val pending = state.pending ?: return
            state = state.copy(lastShownSummary = pending.summary, pending = pending.copy(deliveredCycleId = cycleId))
        }
        override fun reminderState(cycleId: String): Flow<CleanupReminderActionState?> =
            MutableStateFlow(state.pending?.takeIf { it.summary.cycleId == cycleId }?.state)
    }

    private companion object {
        const val NOW = 1_800_000_000_000L
        const val DAY = 24L * 3600 * 1000
    }
}
