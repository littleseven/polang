package com.mamba.picme.domain.usertask

import com.mamba.picme.data.local.RoomUserTaskStore
import com.mamba.picme.data.local.dao.UserTaskDao
import com.mamba.picme.data.local.entity.UserTaskEntity
import com.mamba.picme.domain.cleanup.CleanupExecutePhase
import com.mamba.picme.domain.cleanup.CleanupExecuteProgress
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
class CleanupExecuteTaskAdapterTest {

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

    private class FakeControl : CleanupExecuteControl {
        val calls = mutableListOf<Pair<String, String>>()
        override suspend fun invoke(action: String, planId: String) {
            calls += action to planId
        }
    }

    private class Fixture(
        val registry: UserTaskRegistry,
        val adapter: CleanupExecuteTaskAdapter,
        val control: FakeControl,
        val flow: MutableStateFlow<CleanupExecuteProgress?>,
    )

    private fun fixture(scheduler: TestCoroutineScheduler): Fixture {
        val scope = TestScope(UnconfinedTestDispatcher(scheduler))
        val flow = MutableStateFlow<CleanupExecuteProgress?>(null)
        val registry = UserTaskRegistry(store = RoomUserTaskStore(FakeDao()), scope = scope, clock = { 1000L })
        val control = FakeControl()
        val adapter = CleanupExecuteTaskAdapter(registry = registry, control = control, scope = scope, progressFlow = flow)
        return Fixture(registry, adapter, control, flow)
    }

    private fun progress(
        phase: CleanupExecutePhase,
        planId: String = PLAN_ID,
        total: Int = 2,
        trashed: Int = 1,
        skipped: Int = 0,
        failed: Int = 0,
    ) = CleanupExecuteProgress(
        planId = planId, phase = phase, total = total,
        trashedCount = trashed, freedBytes = 30L * trashed,
        skippedCount = skipped, failedCount = failed,
    )

    @Test
    fun `sync projects running, waiting-consent, completed, cancelled, and failed phases`() = runTest {
        val f = fixture(testScheduler)
        assertEquals(UserTaskKind.CLEANUP_EXECUTE, f.adapter.kind)

        f.adapter.sync(progress(CleanupExecutePhase.RUNNING, total = 2, trashed = 1))
        val running = f.registry.tasks.value.single()
        assertEquals("cleanup:p1", running.id)
        assertEquals(UserTaskStatus.RUNNING, running.status)
        assertEquals(0.5f, running.progress!!, 1e-5f)
        assertEquals("1/2", running.progressText)
        assertEquals(UserTaskDestination.CLEANUP_PLAN, running.destination)
        assertEquals(setOf(UserTaskAction.CANCEL), running.supportedActions)

        f.adapter.sync(progress(CleanupExecutePhase.WAITING_CONSENT, total = 3, trashed = 1, skipped = 1))
        val waiting = f.registry.tasks.value.single()
        assertEquals(UserTaskStatus.RUNNING, waiting.status)
        assertNull(waiting.progress)
        assertEquals("2/3", waiting.progressText)

        f.adapter.sync(progress(CleanupExecutePhase.COMPLETED, total = 2, trashed = 1, failed = 1))
        val partial = f.registry.tasks.value.single()
        assertEquals(UserTaskStatus.COMPLETED, partial.status)
        assertEquals(UserTaskErrorCode.PARTIAL_FAILURES, partial.errorCode)
        assertEquals("1", partial.errorDetail)
        assertNull(partial.progress)
        assertNull(partial.progressText)
        assertTrue(partial.supportedActions.isEmpty())

        f.adapter.sync(progress(CleanupExecutePhase.COMPLETED, total = 2, trashed = 2))
        assertNull(f.registry.tasks.value.single().errorCode)

        f.adapter.sync(progress(CleanupExecutePhase.CANCELLED, total = 2, trashed = 1))
        assertEquals(UserTaskStatus.CANCELLED, f.registry.tasks.value.single().status)

        f.adapter.sync(progress(CleanupExecutePhase.FAILED, total = 2, trashed = 0))
        val failed = f.registry.tasks.value.single()
        assertEquals(UserTaskStatus.FAILED, failed.status)
        assertEquals(setOf(UserTaskAction.RETRY), failed.supportedActions)
    }

    @Test
    fun `null frame reconciles orphan active rows to FAILED without overwriting terminal rows or other kinds`() = runTest {
        val empty = fixture(testScheduler)
        empty.adapter.sync(null)
        assertTrue(empty.registry.tasks.value.isEmpty())

        val f = fixture(testScheduler)
        f.registry.upsertStatus("cleanup:p9", UserTaskKind.CLEANUP_EXECUTE, null, UserTaskStatus.RUNNING)
        f.registry.upsertStatus("cleanup:done", UserTaskKind.CLEANUP_EXECUTE, null, UserTaskStatus.COMPLETED)
        f.registry.upsertStatus("dedupscan:main", UserTaskKind.DEDUP_SCAN, null, UserTaskStatus.RUNNING)
        f.adapter.sync(null)

        val tasks = f.registry.tasks.value.associateBy { it.id }
        val orphan = tasks.getValue("cleanup:p9")
        assertEquals(UserTaskStatus.FAILED, orphan.status)
        assertEquals(UserTaskErrorCode.PROCESS_TERMINATED, orphan.errorCode)
        assertEquals(setOf(UserTaskAction.RETRY), orphan.supportedActions)
        assertEquals(UserTaskStatus.COMPLETED, tasks.getValue("cleanup:done").status)
        assertEquals(UserTaskStatus.RUNNING, tasks.getValue("dedupscan:main").status)

        // Stream subscription: terminal frame followed by null does not overwrite CANCELLED
        val stream = fixture(testScheduler)
        stream.flow.value = progress(CleanupExecutePhase.RUNNING, total = 2, trashed = 1)
        stream.adapter.start()
        assertEquals(UserTaskStatus.RUNNING, stream.registry.tasks.value.single().status)
        stream.flow.value = progress(CleanupExecutePhase.CANCELLED, total = 2, trashed = 1)
        stream.flow.value = null
        assertEquals(UserTaskStatus.CANCELLED, stream.registry.tasks.value.single().status)
        assertNull(stream.registry.tasks.value.single().errorCode)
    }

    @Test
    fun `taskId parsing and perform forward only valid cleanup actions`() = runTest {
        assertEquals("cleanup:p1", CleanupExecuteTaskAdapter.taskIdFor("p1"))
        assertEquals("p1", CleanupExecuteTaskAdapter.planIdOf("cleanup:p1"))
        assertEquals("a/b", CleanupExecuteTaskAdapter.planIdOf("cleanup:a/b"))
        for (invalid in listOf("cleanup:", "cleanup", "dedupscan:main", "download:cleanup:x", "")) {
            assertNull("invalid=$invalid", CleanupExecuteTaskAdapter.planIdOf(invalid))
        }

        val f = fixture(testScheduler)
        f.adapter.perform("cleanup:p1", UserTaskAction.CANCEL)
        f.adapter.perform("cleanup:p1", UserTaskAction.RETRY)
        f.adapter.perform("cleanup:p1", UserTaskAction.PAUSE)
        f.adapter.perform("cleanup:p1", UserTaskAction.RESUME)
        f.adapter.perform("dedupscan:main", UserTaskAction.CANCEL)
        f.adapter.perform("cleanup:", UserTaskAction.RETRY)
        assertEquals(listOf("cancel" to "p1", "retry" to "p1"), f.control.calls)
    }

    companion object {
        private const val PLAN_ID = "p1"
    }
}
