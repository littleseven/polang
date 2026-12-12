package com.mamba.picme.domain.usertask

import com.mamba.picme.data.local.RoomUserTaskStore
import com.mamba.picme.data.local.dao.UserTaskDao
import com.mamba.picme.data.local.entity.UserTaskEntity
import com.mamba.picme.domain.tag.scan.ScanSessionState
import com.mamba.picme.domain.tag.scan.TagScanSessionProgress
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
class TagScanTaskAdapterTest {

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

    private class FakeControl : TagScanControl {
        val actions = mutableListOf<String>()
        override suspend fun invoke(action: String) {
            actions += action
        }
    }

    private fun fixture(scheduler: TestCoroutineScheduler): Triple<UserTaskRegistry, TagScanTaskAdapter, FakeControl> {
        val scope = TestScope(UnconfinedTestDispatcher(scheduler))
        val registry = UserTaskRegistry(store = RoomUserTaskStore(FakeDao()), scope = scope, clock = { 1000L })
        val control = FakeControl()
        val adapter = TagScanTaskAdapter(registry = registry, control = control, scope = scope)
        return Triple(registry, adapter, control)
    }

    private fun progress(
        state: ScanSessionState,
        processed: Int = 0,
        total: Int = 0,
        failed: Int = 0,
        eta: Long? = null,
        weightedFraction: Float? = null,
    ) = TagScanSessionProgress(
        sessionId = "s1", state = state, processed = processed, total = total,
        pending = total - processed, failed = failed, estimatedRemainingMs = eta,
        weightedFraction = weightedFraction,
    )

    @Test
    fun `sync projects running weighted or fallback progress, zero total, and completed states`() = runTest {
        val (registry, adapter, _) = fixture(testScheduler)

        adapter.sync(progress(ScanSessionState.RUNNING, processed = 10, total = 20, eta = 5000L, weightedFraction = 0.42f))
        val weighted = registry.tasks.value.single()
        assertEquals("tagscan:main", weighted.id)
        assertEquals(UserTaskStatus.RUNNING, weighted.status)
        assertEquals(0.42f, weighted.progress!!, 1e-5f)
        assertEquals("10/20", weighted.progressText)
        assertEquals(5000L, weighted.etaMs)

        adapter.sync(progress(ScanSessionState.RUNNING, processed = 10, total = 20))
        assertEquals(0.5f, registry.tasks.value.single().progress!!, 1e-5f)

        adapter.sync(progress(ScanSessionState.RUNNING, processed = 0, total = 0))
        assertNull(registry.tasks.value.single().progress)
        assertNull(registry.tasks.value.single().progressText)

        adapter.sync(progress(ScanSessionState.COMPLETED, processed = 18, total = 20, failed = 2, eta = 5000L))
        val partial = registry.tasks.value.single()
        assertEquals(UserTaskStatus.COMPLETED, partial.status)
        assertEquals(UserTaskErrorCode.PARTIAL_FAILURES, partial.errorCode)
        assertEquals("2", partial.errorDetail)
        assertNull(partial.progress)
        assertNull(partial.progressText)
        assertNull(partial.etaMs)

        adapter.sync(progress(ScanSessionState.COMPLETED, processed = 20, total = 20, failed = 0))
        assertNull(registry.tasks.value.single().errorCode)
    }

    @Test
    fun `null and IDLE frames reconcile active rows without overwriting terminal rows`() = runTest {
        val (emptyReg, emptyAdapter, _) = fixture(testScheduler)
        emptyAdapter.sync(null)
        assertTrue(emptyReg.tasks.value.isEmpty())

        val (reg, adapter, _) = fixture(testScheduler)
        adapter.sync(progress(ScanSessionState.RUNNING, processed = 10, total = 20))
        adapter.sync(null)
        val failed = reg.tasks.value.single()
        assertEquals(UserTaskStatus.FAILED, failed.status)
        assertEquals(UserTaskErrorCode.PROCESS_TERMINATED, failed.errorCode)
        assertEquals(setOf(UserTaskAction.RETRY), failed.supportedActions)
        assertNull(failed.progress)

        val (termReg, termAdapter, _) = fixture(testScheduler)
        termAdapter.sync(progress(ScanSessionState.COMPLETED, processed = 20, total = 20))
        termAdapter.sync(null)
        assertEquals(UserTaskStatus.COMPLETED, termReg.tasks.value.single().status)
        assertNull(termReg.tasks.value.single().errorCode)

        val (idleReg, idleAdapter, _) = fixture(testScheduler)
        idleReg.upsertStatus("tagscan:main", UserTaskKind.TAG_SCAN, null, UserTaskStatus.RUNNING)
        idleReg.updateProgress("tagscan:main", TaskProgressSnapshot(0.5f, "10/20", 3000L))
        idleAdapter.sync(progress(ScanSessionState.IDLE, processed = 10, total = 20))
        assertEquals(UserTaskStatus.RUNNING, idleReg.tasks.value.single().status)
        assertNull(idleReg.tasks.value.single().errorCode)
        assertNull(idleReg.tasks.value.single().progress)
    }

    @Test
    fun `perform forwards unified actions to scan control`() = runTest {
        val (_, adapter, control) = fixture(testScheduler)
        adapter.perform("tagscan:main", UserTaskAction.PAUSE)
        adapter.perform("tagscan:main", UserTaskAction.RESUME)
        adapter.perform("tagscan:main", UserTaskAction.CANCEL)
        adapter.perform("tagscan:main", UserTaskAction.RETRY)
        assertEquals(listOf("pause", "resume", "cancel", "start"), control.actions)
    }
}
