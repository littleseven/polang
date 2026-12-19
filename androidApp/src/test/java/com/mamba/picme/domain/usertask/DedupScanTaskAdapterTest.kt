package com.mamba.picme.domain.usertask

import com.mamba.picme.data.local.RoomUserTaskStore
import com.mamba.picme.data.local.dao.UserTaskDao
import com.mamba.picme.data.local.entity.UserTaskEntity
import com.mamba.picme.domain.dedup.DedupLevel
import com.mamba.picme.domain.dedup.DedupScanProgress
import com.mamba.picme.domain.dedup.DedupScanState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DedupScanTaskAdapterTest {

    private class FakeDao : UserTaskDao {
        val rows = MutableStateFlow<List<UserTaskEntity>>(emptyList())
        override suspend fun upsert(task: UserTaskEntity) {
            rows.value = rows.value.filterNot { it.id == task.id } + task
        }
        override fun observeAll(): Flow<List<UserTaskEntity>> = rows
        override suspend fun getById(id: String): UserTaskEntity? = rows.value.firstOrNull { it.id == id }
        override suspend fun activeIdsOfKind(kind: String): List<String> =
            rows.value.filter { it.kind == kind && it.status in setOf("PENDING", "RUNNING", "PAUSED") }.map { it.id }
        override suspend fun trimHistory(keep: Int) = Unit
    }

    private class FakeControl : DedupScanControl {
        val actions = mutableListOf<String>()
        override suspend fun invoke(action: String) {
            actions += action
        }
    }

    private data class Fixture(
        val registry: UserTaskRegistry,
        val adapter: DedupScanTaskAdapter,
        val control: FakeControl,
        val flow: MutableStateFlow<DedupScanProgress?>,
    )

    private fun fixture(scheduler: TestCoroutineScheduler): Fixture {
        val scope = TestScope(UnconfinedTestDispatcher(scheduler))
        val flow = MutableStateFlow<DedupScanProgress?>(null)
        val registry = UserTaskRegistry(store = RoomUserTaskStore(FakeDao()), scope = scope, clock = { 1000L })
        val control = FakeControl()
        val adapter = DedupScanTaskAdapter(registry = registry, control = control, scope = scope, progressFlow = flow)
        return Fixture(registry, adapter, control, flow)
    }

    private fun progress(state: DedupScanState, scanned: Int = 0, total: Int = 0) = DedupScanProgress(
        state = state, phase = DedupLevel.EXACT, phaseIndex = 0, phaseCount = 2,
        scanned = scanned, total = total, foundGroups = emptyList(), resultGroups = null,
    )

    @Test
    fun `state mapping and sync project running, paused, zero-total, and completed frames`() = runTest {
        assertEquals(UserTaskStatus.RUNNING, UserTaskMapping.fromDedupScanState(DedupScanState.RUNNING))
        assertEquals(UserTaskStatus.PAUSED, UserTaskMapping.fromDedupScanState(DedupScanState.PAUSED))
        assertEquals(UserTaskStatus.COMPLETED, UserTaskMapping.fromDedupScanState(DedupScanState.COMPLETED))
        assertEquals(UserTaskStatus.CANCELLED, UserTaskMapping.fromDedupScanState(DedupScanState.CANCELLED))
        assertNull(UserTaskMapping.fromDedupScanState(null))

        val activeFixture = fixture(testScheduler)
        val registry = activeFixture.registry
        val adapter = activeFixture.adapter
        val flow = activeFixture.flow
        flow.value = progress(DedupScanState.RUNNING, scanned = 10, total = 20)
        adapter.start()
        val running = registry.tasks.value.single()
        assertEquals("dedupscan:main", running.id)
        assertEquals(UserTaskKind.DEDUP_SCAN, running.kind)
        assertEquals(UserTaskStatus.RUNNING, running.status)
        assertEquals(UserTaskDestination.ORGANIZE_HUB, running.destination)
        assertEquals(0.5f, running.progress!!, 1e-5f)
        assertEquals("10/20", running.progressText)
        assertNull(running.etaMs)

        adapter.sync(progress(DedupScanState.PAUSED, scanned = 8, total = 20))
        assertEquals(UserTaskStatus.PAUSED, registry.tasks.value.single().status)
        assertEquals(0.4f, registry.tasks.value.single().progress!!, 1e-5f)

        adapter.sync(progress(DedupScanState.RUNNING, scanned = 0, total = 0))
        assertNull(registry.tasks.value.single().progress)
        assertNull(registry.tasks.value.single().progressText)

        flow.value = progress(DedupScanState.COMPLETED, scanned = 20, total = 20)
        val done = registry.tasks.value.single()
        assertEquals(UserTaskStatus.COMPLETED, done.status)
        assertNull(done.errorCode)
        assertNull(done.progress)
        assertNull(done.progressText)
    }

    @Test
    fun `null frame reconciles active rows to FAILED without overwriting terminal rows`() = runTest {
        val empty = fixture(testScheduler)
        empty.adapter.sync(null)
        assertTrue(empty.registry.tasks.value.isEmpty())

        val activeFixture = fixture(testScheduler)
        val registry = activeFixture.registry
        val adapter = activeFixture.adapter
        val flow = activeFixture.flow
        flow.value = progress(DedupScanState.RUNNING, scanned = 10, total = 20)
        adapter.start()
        flow.value = null
        val failed = registry.tasks.value.single()
        assertEquals(UserTaskStatus.FAILED, failed.status)
        assertEquals(UserTaskErrorCode.PROCESS_TERMINATED, failed.errorCode)
        assertEquals(setOf(UserTaskAction.RETRY), failed.supportedActions)
        assertNull(failed.progress)

        val terminalFixture = fixture(testScheduler)
        val termReg = terminalFixture.registry
        val termAdapter = terminalFixture.adapter
        termAdapter.sync(progress(DedupScanState.CANCELLED, scanned = 8, total = 20))
        termAdapter.sync(null)
        assertEquals(UserTaskStatus.CANCELLED, termReg.tasks.value.single().status)
        assertNull(termReg.tasks.value.single().errorCode)
    }

    @Test
    fun `perform forwards unified actions to dedup control`() = runTest {
        val actionFixture = fixture(testScheduler)
        val adapter = actionFixture.adapter
        val control = actionFixture.control
        adapter.perform("dedupscan:main", UserTaskAction.PAUSE)
        adapter.perform("dedupscan:main", UserTaskAction.RESUME)
        adapter.perform("dedupscan:main", UserTaskAction.CANCEL)
        adapter.perform("dedupscan:main", UserTaskAction.RETRY)
        assertEquals(listOf("pause", "resume", "cancel", "start"), control.actions)
    }
}
