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

/**
 * `CLEANUP_EXECUTE` 适配器（照 [DedupScanTaskAdapterTest]：FakeDao + 真 RoomUserTaskStore，进度流直接传
 * MutableStateFlow）：一个方案一个任务 `cleanup:<planId>`，进度取自执行器；动词集只有取消 / 重试。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CleanupExecuteTaskAdapterTest {

    private class FakeDao : UserTaskDao {
        val rows = MutableStateFlow<List<UserTaskEntity>>(emptyList())
        override suspend fun upsert(task: UserTaskEntity) {
            rows.value = rows.value.filterNot { row -> row.id == task.id } + task
        }
        override fun observeAll(): Flow<List<UserTaskEntity>> = rows
        override suspend fun getById(id: String): UserTaskEntity? = rows.value.firstOrNull { row -> row.id == id }
        override suspend fun activeIdsOfKind(kind: String): List<String> =
            rows.value.filter { row -> row.kind == kind && row.status in setOf("PENDING", "RUNNING", "PAUSED") }.map { row -> row.id }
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

    // stateIn(Eagerly) 的收集协程需即时跑完才能让 .value 断言同步可见：
    // runTest 默认 StandardTestDispatcher 不会自动推进，故用共享 testScheduler 的 Unconfined scope（同 DedupScanTaskAdapterTest）。
    private fun fixture(scheduler: TestCoroutineScheduler): Fixture {
        val scope = TestScope(UnconfinedTestDispatcher(scheduler))
        val flow = MutableStateFlow<CleanupExecuteProgress?>(null)
        val registry = UserTaskRegistry(store = RoomUserTaskStore(FakeDao()), scope = scope, clock = { 1000L })
        val control = FakeControl()
        val adapter = CleanupExecuteTaskAdapter(
            registry = registry, control = control, scope = scope, progressFlow = flow,
        )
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
        planId = planId,
        phase = phase,
        total = total,
        trashedCount = trashed,
        freedBytes = 30L * trashed,
        skippedCount = skipped,
        failedCount = failed,
    )

    @Test
    fun `kind 与任务 id 互逆`() = runTest {
        assertEquals(UserTaskKind.CLEANUP_EXECUTE, fixture(testScheduler).adapter.kind)
        assertEquals("cleanup:p1", CleanupExecuteTaskAdapter.taskIdFor("p1"))
        assertEquals("p1", CleanupExecuteTaskAdapter.planIdOf("cleanup:p1"))
        assertEquals("a/b", CleanupExecuteTaskAdapter.planIdOf("cleanup:a/b"))
    }

    @Test
    fun `planIdOf 只认带非空方案 id 的 cleanup 前缀`() {
        assertNull(CleanupExecuteTaskAdapter.planIdOf("cleanup:"))
        assertNull(CleanupExecuteTaskAdapter.planIdOf("cleanup"))
        assertNull(CleanupExecuteTaskAdapter.planIdOf("dedupscan:main"))
        assertNull(CleanupExecuteTaskAdapter.planIdOf("download:cleanup:x"))
        assertNull(CleanupExecuteTaskAdapter.planIdOf(""))
    }

    @Test
    fun `执行中同步为运行态任务并带进度与已处理文本`() = runTest {
        val f = fixture(testScheduler)
        f.adapter.sync(progress(CleanupExecutePhase.RUNNING, total = 2, trashed = 1))
        val task = f.registry.tasks.value.single()
        assertEquals("cleanup:p1", task.id)
        assertEquals(UserTaskKind.CLEANUP_EXECUTE, task.kind)
        assertEquals(UserTaskStatus.RUNNING, task.status)
        assertEquals(0.5f, task.progress!!, 1e-5f)
        assertEquals("1/2", task.progressText)
        assertNull(task.etaMs)
        assertEquals(UserTaskDestination.CLEANUP_PLAN, task.destination)
        assertEquals(setOf(UserTaskAction.CANCEL), task.supportedActions)
        assertNull(task.errorCode)
    }

    @Test
    fun `等待系统确认时仍为运行态且进度不定，文案照常计数`() = runTest {
        val f = fixture(testScheduler)
        f.adapter.sync(progress(CleanupExecutePhase.WAITING_CONSENT, total = 3, trashed = 1, skipped = 1))
        val task = f.registry.tasks.value.single()
        assertEquals(UserTaskStatus.RUNNING, task.status)
        assertNull(task.progress) // 弹窗期间不定进度
        assertEquals("2/3", task.progressText)
    }

    @Test
    fun `带失败数的完成态附 PARTIAL_FAILURES`() = runTest {
        val f = fixture(testScheduler)
        f.adapter.sync(progress(CleanupExecutePhase.COMPLETED, total = 2, trashed = 1, failed = 1))
        val task = f.registry.tasks.value.single()
        assertEquals(UserTaskStatus.COMPLETED, task.status)
        assertEquals(UserTaskErrorCode.PARTIAL_FAILURES, task.errorCode)
        assertEquals("1", task.errorDetail)
        assertNull(task.progress)
        assertNull(task.progressText)
        assertTrue(task.supportedActions.isEmpty())
    }

    @Test
    fun `干净完成与停止分别落 COMPLETED 和 CANCELLED`() = runTest {
        val clean = fixture(testScheduler)
        clean.adapter.sync(progress(CleanupExecutePhase.COMPLETED, total = 2, trashed = 2))
        val done = clean.registry.tasks.value.single()
        assertEquals(UserTaskStatus.COMPLETED, done.status)
        assertNull(done.errorCode)
        assertNull(done.errorDetail)

        val stopped = fixture(testScheduler)
        stopped.adapter.sync(progress(CleanupExecutePhase.CANCELLED, total = 2, trashed = 1))
        val cancelled = stopped.registry.tasks.value.single()
        assertEquals(UserTaskStatus.CANCELLED, cancelled.status)
        assertNull(cancelled.errorCode)
        assertNull(cancelled.progress)
    }

    @Test
    fun `执行器 FAILED 阶段落 FAILED 可续跑`() = runTest {
        val f = fixture(testScheduler)
        f.adapter.sync(progress(CleanupExecutePhase.FAILED, total = 2, trashed = 0))
        val task = f.registry.tasks.value.single()
        assertEquals(UserTaskStatus.FAILED, task.status)
        assertNull(task.errorCode)
        assertEquals(setOf(UserTaskAction.RETRY), task.supportedActions)
    }

    @Test
    fun `同一方案先运行后完成只保留一行且进度快照清空`() = runTest {
        val f = fixture(testScheduler)
        f.adapter.sync(progress(CleanupExecutePhase.RUNNING, total = 2, trashed = 1))
        f.adapter.sync(progress(CleanupExecutePhase.COMPLETED, total = 2, trashed = 2))
        val task = f.registry.tasks.value.single()
        assertEquals(UserTaskStatus.COMPLETED, task.status)
        assertNull(task.progress)
        assertNull(task.progressText)
    }

    @Test
    fun `启动对账把非当前执行的活动行判为进程终止`() = runTest {
        val f = fixture(testScheduler)
        // 进程重启后库里还挂着一条 RUNNING 行（方案 p9 死在半途），而进度流是 null（没有执行在跑）
        f.registry.upsertStatus("cleanup:p9", UserTaskKind.CLEANUP_EXECUTE, null, UserTaskStatus.RUNNING)
        f.registry.upsertStatus("cleanup:done", UserTaskKind.CLEANUP_EXECUTE, null, UserTaskStatus.COMPLETED)
        f.registry.upsertStatus("dedupscan:main", UserTaskKind.DEDUP_SCAN, null, UserTaskStatus.RUNNING)

        f.adapter.sync(null)

        val tasks = f.registry.tasks.value.associateBy { task -> task.id }
        val orphan = tasks.getValue("cleanup:p9")
        assertEquals(UserTaskStatus.FAILED, orphan.status)
        assertEquals(UserTaskErrorCode.PROCESS_TERMINATED, orphan.errorCode)
        assertEquals(setOf(UserTaskAction.RETRY), orphan.supportedActions)
        // 终态行与别的 kind 不动
        assertEquals(UserTaskStatus.COMPLETED, tasks.getValue("cleanup:done").status)
        assertEquals(UserTaskStatus.RUNNING, tasks.getValue("dedupscan:main").status)
    }

    @Test
    fun `进度为 null 且库无活动行时不产生任务`() = runTest {
        val f = fixture(testScheduler)
        f.adapter.sync(null)
        assertTrue(f.registry.tasks.value.isEmpty())
    }

    @Test
    fun `start 订阅进度流，终态帧之后 null 帧不翻写`() = runTest {
        val f = fixture(testScheduler)
        f.flow.value = progress(CleanupExecutePhase.RUNNING, total = 2, trashed = 1)
        f.adapter.start()
        assertEquals(UserTaskStatus.RUNNING, f.registry.tasks.value.single().status)

        f.flow.value = progress(CleanupExecutePhase.CANCELLED, total = 2, trashed = 1)
        assertEquals(UserTaskStatus.CANCELLED, f.registry.tasks.value.single().status)

        // 终态帧先于死亡 null 到达：null 帧只对账活动行，CANCELLED 行入历史不被翻写
        f.flow.value = null
        val task = f.registry.tasks.value.single()
        assertEquals(UserTaskStatus.CANCELLED, task.status)
        assertNull(task.errorCode)
    }

    @Test
    fun `取消与重试转发给控制口，暂停恢复忽略`() = runTest {
        val f = fixture(testScheduler)
        f.adapter.perform("cleanup:p1", UserTaskAction.CANCEL)
        f.adapter.perform("cleanup:p1", UserTaskAction.RETRY)
        f.adapter.perform("cleanup:p1", UserTaskAction.PAUSE)
        f.adapter.perform("cleanup:p1", UserTaskAction.RESUME)
        assertEquals(listOf("cancel" to "p1", "retry" to "p1"), f.control.calls)
    }

    @Test
    fun `动词只认本体系的任务 id`() = runTest {
        val f = fixture(testScheduler)
        f.adapter.perform("dedupscan:main", UserTaskAction.CANCEL)
        f.adapter.perform("cleanup:", UserTaskAction.RETRY)
        assertTrue(f.control.calls.isEmpty())
    }

    companion object {
        private const val PLAN_ID = "p1"
    }
}
