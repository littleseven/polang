package com.mamba.picme.domain.cleanup

import com.mamba.picme.domain.trash.TrashBackend
import com.mamba.picme.domain.trash.TrashSessionController
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 执行器：静默分批回收、取消、跳过已不存在的 uri、系统确认兜底、续跑、单实例。
 * consent 控制器用真 [TrashSessionController]（后端是「静默永远不可用」的视图，只走系统确认一条路，
 * 对应生产 `silentTrashEnabled = { false }`）；系统弹窗由测试扮演——读 [TrashSessionController.pendingRequest]
 * 后调 [TrashSessionController.onTrashResult]。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CleanupPlanExecutorTest {

    /** 媒体库替身：[library] = 现存（未回收）uri；静默直写与系统确认放行都从这里移除。 */
    private class FakeBackend(
        override val isSupported: Boolean = true,
        val library: MutableSet<String>,
    ) : TrashBackend {
        /** 静默回收是否可用（用户开关开 + MANAGE_MEDIA）；false 时 [trySilentTrash] 回 null。 */
        var silentAvailable: Boolean = false

        /** 静默直写会被 ROM 拒绝的 uri（漏网，留给系统确认）。 */
        var silentRefused: Set<String> = emptySet()
        var failNextSilent: Boolean = false
        var failNextBuild: Boolean = false
        val silentBatches = mutableListOf<List<String>>()
        val builtTokens = mutableListOf<List<String>>()

        override suspend fun canSilentTrash(): Boolean = silentAvailable

        override suspend fun trySilentTrash(uris: List<String>): List<String>? {
            if (!silentAvailable) return null
            if (failNextSilent) {
                failNextSilent = false
                error("ipc fail")
            }
            silentBatches += uris
            val done = uris.filter { uri -> uri !in silentRefused }
            library.removeAll(done.toSet())
            return done
        }

        override fun buildTrashToken(uris: List<String>): Any {
            if (failNextBuild) {
                failNextBuild = false
                error("ipc fail")
            }
            builtTokens += uris
            return "trash-token"
        }

        override fun buildRestoreToken(uris: List<String>): Any = "restore-token"

        override fun queryExisting(uris: List<String>): List<String> = uris.filter { uri -> uri in library }

        /** 系统确认弹窗放行：这些 uri 离开媒体库。 */
        fun systemAllows(uris: List<String>) {
            library.removeAll(uris.toSet())
        }

        /** consent 控制器专用后端视图：静默路径永远不可用，控制器只会构建 token / 发 Trashed。 */
        val consentView: TrashBackend = object : TrashBackend by this {
            override suspend fun canSilentTrash(): Boolean = false
            override suspend fun trySilentTrash(uris: List<String>): List<String>? = null
        }
    }

    /** 仓库替身：内存方案表，照 Room 语义——终态带完成时间、非终态清空、appendExecuted 去重追加。 */
    private class FakeRepository(vararg initial: CleanupPlan) : CleanupPlanRepository {
        val plans = initial.associateBy { plan -> plan.id }.toMutableMap()
        val appendCalls = mutableListOf<List<String>>()
        val statusCalls = mutableListOf<CleanupPlanStatus>()

        override fun observePlan(planId: String): Flow<CleanupPlan?> = flowOf(plans[planId])

        override suspend fun getPlan(planId: String): CleanupPlan? = plans[planId]

        override suspend fun save(plan: CleanupPlan) {
            error("executor must never call save: status is driven by updateStatus only")
        }

        override suspend fun updateStatus(planId: String, status: CleanupPlanStatus, completedAt: Long?) {
            statusCalls += status
            val current = plans[planId] ?: return
            plans[planId] = current.copy(
                status = status,
                completedAt = if (CleanupPlanOps.isTerminal(status)) completedAt ?: NOW else null,
            )
        }

        override suspend fun appendExecuted(planId: String, uris: List<String>) {
            appendCalls += uris
            val current = plans[planId] ?: return
            plans[planId] = current.copy(executedUris = (current.executedUris + uris).distinct())
        }

        override suspend fun latestOpenPlan(): CleanupPlan? =
            plans.values.lastOrNull { plan -> !CleanupPlanOps.isTerminal(plan.status) }

        override suspend fun cancelOtherDrafts(keepPlanId: String, now: Long) = Unit
    }

    /** 一次测试的全部替身与产物；executor 在 harness 里构造，回调里要用到 harness 自己。 */
    private class Harness(
        val backend: FakeBackend,
        val repository: FakeRepository,
        val controller: TrashSessionController,
    ) {
        lateinit var executor: CleanupPlanExecutor
        val snapshots = mutableListOf<CleanupExecuteProgress>()
        val trashedBatches = mutableListOf<List<String>>()
        val completedPlans = mutableListOf<CleanupPlan>()
    }

    /**
     * 执行器与 consent 控制器都跑在 backgroundScope，IO 用同一调度器的 StandardTestDispatcher；
     * 进度用 Unconfined 收集——每次 publish 同步落一条快照，不被 StateFlow 合并。
     */
    private fun TestScope.harness(
        backend: FakeBackend,
        repository: FakeRepository,
        batchSize: Int = CleanupPlanExecutor.SILENT_BATCH_SIZE,
        afterBatch: suspend Harness.(uris: List<String>) -> Unit = {},
    ): Harness {
        val controller = TrashSessionController(backend.consentView, backgroundScope, StandardTestDispatcher(testScheduler))
        val h = Harness(backend, repository, controller)
        h.executor = CleanupPlanExecutor(
            plans = repository,
            backend = backend,
            consent = controller,
            ioDispatcher = StandardTestDispatcher(testScheduler),
            scope = backgroundScope,
            onTrashed = { uris ->
                h.trashedBatches += uris
                h.afterBatch(uris)
            },
            onCompleted = { plan -> h.completedPlans += plan },
            batchSize = batchSize,
            clock = { NOW },
        )
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            h.executor.progress.filterNotNull().collect { snapshot -> h.snapshots += snapshot }
        }
        settle() // outcomes / errorEvent 订阅就位（replay=0，订阅必须先于首个请求）
        return h
    }

    /**
     * 排空调度器。本环境里 `advanceUntilIdle` 只跑前台任务、跳过 backgroundScope 里的协程
     * （执行器的 run 与 consent 控制器都在那边），先推进 1ms 把它们一并跑完（同 DedupViewModelTest.settle）。
     */
    private fun TestScope.settle() {
        advanceTimeBy(1)
        advanceUntilIdle()
    }

    /** 单组方案：成员字节 = 10 × (序号 + 1)，即 a=10 … e=50；勾选集 = 全体成员。 */
    private fun plan(
        uris: List<String>,
        id: String = PLAN_ID,
        status: CleanupPlanStatus = CleanupPlanStatus.APPROVED,
        executed: List<String> = emptyList(),
    ): CleanupPlan = CleanupPlan(
        id = id,
        createdAt = NOW,
        groups = listOf(
            CleanupPlanGroup(
                category = CleanupCategory.STALE_SCREENSHOT,
                sourceApp = null,
                members = uris.mapIndexed { index, uri ->
                    CleanupPlanMember(
                        uri = uri,
                        sizeBytes = BYTES_PER_INDEX * (index + 1),
                        captureDate = 0L,
                        keeper = false,
                    )
                },
                preselectedUris = uris.toSet(),
            ),
        ),
        selectedUris = uris.toSet(),
        executedUris = executed,
        status = status,
    )

    @Test
    fun `静默可用时按批回收并逐批落库进度`() = runTest {
        val backend = FakeBackend(library = URIS.toMutableSet()).apply { silentAvailable = true }
        val repository = FakeRepository(plan(URIS))
        val h = harness(backend, repository, batchSize = 2)
        assertTrue(h.executor.start(PLAN_ID))
        settle()

        // 5 个 uri、批 2 → 3 批；每批落库一次、通知宿主刷新一次
        val batches = listOf(listOf("a", "b"), listOf("c", "d"), listOf("e"))
        assertEquals(batches, backend.silentBatches)
        assertEquals(batches, repository.appendCalls)
        assertEquals(batches, h.trashedBatches)
        // 逐批发布进度 0 → 2 → 4 → 5，终态停在 COMPLETED
        assertEquals(
            listOf(
                CleanupExecutePhase.RUNNING to 0,
                CleanupExecutePhase.RUNNING to 2,
                CleanupExecutePhase.RUNNING to 4,
                CleanupExecutePhase.RUNNING to 5,
                CleanupExecutePhase.COMPLETED to 5,
            ),
            h.snapshots.map { snapshot -> snapshot.phase to snapshot.trashedCount },
        )
        assertEquals(listOf(0L, 30L, 100L, 150L, 150L), h.snapshots.map { snapshot -> snapshot.freedBytes })
        val final = h.executor.progress.value!!
        assertEquals(PLAN_ID, final.planId)
        assertEquals(5, final.total)
        assertEquals(5, final.trashedCount)
        assertEquals(0, final.skippedCount)
        assertEquals(0, final.failedCount)
        assertEquals(1f, final.fraction)
        assertFalse(final.isActive)
        assertFalse(h.executor.isRunning)
        // 没有漏网：不碰系统确认
        assertTrue(backend.builtTokens.isEmpty())
        assertNull(h.controller.pendingRequest.value)
        // 方案终态：EXECUTING → COMPLETED（带完成时间），已执行集齐全
        assertEquals(listOf(CleanupPlanStatus.EXECUTING, CleanupPlanStatus.COMPLETED), repository.statusCalls)
        val stored = repository.plans.getValue(PLAN_ID)
        assertEquals(CleanupPlanStatus.COMPLETED, stored.status)
        assertEquals(NOW, stored.completedAt)
        assertEquals(URIS, stored.executedUris)
        assertEquals(150L, stored.freedBytes)
        assertEquals(listOf(stored), h.completedPlans)
    }

    @Test
    fun `取消在批间生效且已回收的不回滚`() = runTest {
        val backend = FakeBackend(library = URIS.toMutableSet()).apply { silentAvailable = true }
        val repository = FakeRepository(plan(URIS))
        // 第 1 批落地（已落库 + 已通知刷新）之后用户按「停止」
        val h = harness(
            backend,
            repository,
            batchSize = 2,
            afterBatch = { if (trashedBatches.size == 1) executor.cancel(PLAN_ID) },
        )
        assertTrue(h.executor.start(PLAN_ID))
        settle()

        assertEquals(listOf(listOf("a", "b")), backend.silentBatches) // 第 2 批没有发出
        assertEquals(listOf(listOf("a", "b")), repository.appendCalls)
        val final = h.executor.progress.value!!
        assertEquals(CleanupExecutePhase.CANCELLED, final.phase)
        assertEquals(2, final.trashedCount)
        assertEquals(30L, final.freedBytes)
        assertEquals(0, final.failedCount)
        assertFalse(final.isActive)
        assertFalse(h.executor.isRunning)
        // 已回收的不回滚：回收站里还是那 2 张，其余 3 张原样在库
        assertEquals(setOf("c", "d", "e"), backend.library)
        assertEquals(listOf("a", "b"), repository.plans.getValue(PLAN_ID).executedUris)
        assertEquals(CleanupPlanStatus.CANCELLED, repository.plans.getValue(PLAN_ID).status)
        assertEquals(NOW, repository.plans.getValue(PLAN_ID).completedAt)
        assertTrue(h.completedPlans.isEmpty())
        assertTrue(backend.builtTokens.isEmpty())
    }

    @Test
    fun `取消只对当前执行中的方案生效`() = runTest {
        val backend = FakeBackend(library = URIS.toMutableSet()).apply { silentAvailable = true }
        val repository = FakeRepository(plan(URIS))
        val h = harness(
            backend,
            repository,
            batchSize = 2,
            afterBatch = { uris -> if (uris.contains("a")) executor.cancel(OTHER_PLAN_ID) },
        )
        assertTrue(h.executor.start(PLAN_ID))
        h.executor.cancel(OTHER_PLAN_ID) // 不在跑的方案 id：忽略
        settle()

        assertEquals(3, backend.silentBatches.size)
        assertEquals(CleanupExecutePhase.COMPLETED, h.executor.progress.value?.phase)
        assertEquals(5, h.executor.progress.value?.trashedCount)
        assertEquals(CleanupPlanStatus.COMPLETED, repository.plans.getValue(PLAN_ID).status)
    }

    @Test
    fun `执行清单里已不存在的 uri 被跳过不算失败`() = runTest {
        // d、e 在批准之后已被用户自己删掉：不在库里
        val backend = FakeBackend(library = setOf("a", "b", "c").toMutableSet()).apply { silentAvailable = true }
        val repository = FakeRepository(plan(URIS))
        val h = harness(backend, repository, batchSize = 2)
        assertTrue(h.executor.start(PLAN_ID))
        settle()

        assertEquals(listOf(listOf("a", "b"), listOf("c")), backend.silentBatches) // 只对现存的 3 个发请求
        val final = h.executor.progress.value!!
        assertEquals(CleanupExecutePhase.COMPLETED, final.phase)
        assertEquals(5, final.total)
        assertEquals(3, final.trashedCount)
        assertEquals(2, final.skippedCount)
        assertEquals(0, final.failedCount)
        assertEquals(60L, final.freedBytes)
        assertEquals(1f, final.fraction) // 跳过的也算处理完
        assertEquals(listOf("a", "b", "c"), repository.plans.getValue(PLAN_ID).executedUris)
        assertEquals(CleanupPlanStatus.COMPLETED, repository.plans.getValue(PLAN_ID).status)
    }

    @Test
    fun `静默不可用时合并为一次系统确认并等待用户`() = runTest {
        val backend = FakeBackend(library = URIS.take(3).toMutableSet()) // silentAvailable = false：开关关 / API 30
        val repository = FakeRepository(plan(URIS.take(3)))
        val h = harness(backend, repository, batchSize = 2)
        assertTrue(h.executor.start(PLAN_ID))
        settle()

        // 全部剩余 uri 合成一个带方案 tag 的系统确认请求；等待期间进度不定
        val pending = h.controller.pendingRequest.value
        assertEquals(listOf("a", "b", "c"), pending?.uris)
        assertEquals("trash-token", pending?.token)
        assertEquals(CleanupPlanExecutor.tagFor(PLAN_ID), pending?.tag)
        assertEquals(1, backend.builtTokens.size)
        assertTrue(backend.silentBatches.isEmpty())
        val waiting = h.executor.progress.value!!
        assertEquals(CleanupExecutePhase.WAITING_CONSENT, waiting.phase)
        assertNull(waiting.fraction)
        assertTrue(waiting.isActive)
        assertTrue(h.executor.isRunning)
        assertEquals(0, waiting.trashedCount)
        assertEquals(CleanupPlanStatus.EXECUTING, repository.plans.getValue(PLAN_ID).status)

        // 用户在系统弹窗里放行 → 全部回收完成
        backend.systemAllows(URIS.take(3))
        h.controller.onTrashResult(ok = true)
        settle()

        val final = h.executor.progress.value!!
        assertEquals(CleanupExecutePhase.COMPLETED, final.phase)
        assertEquals(3, final.trashedCount)
        assertEquals(60L, final.freedBytes)
        assertEquals(0, final.failedCount)
        assertEquals(1f, final.fraction)
        assertFalse(final.isActive)
        assertFalse(h.executor.isRunning)
        // 系统确认回收的也要落库 + 通知刷新，否则方案释放量与本地媒体缓存都是旧的
        assertEquals(listOf(URIS.take(3)), repository.appendCalls)
        assertEquals(listOf(URIS.take(3)), h.trashedBatches)
        val stored = repository.plans.getValue(PLAN_ID)
        assertEquals(CleanupPlanStatus.COMPLETED, stored.status)
        assertEquals(URIS.take(3), stored.executedUris)
        assertTrue(backend.library.isEmpty())
    }

    @Test
    fun `静默批里的漏网合并成一次系统确认`() = runTest {
        val backend = FakeBackend(library = URIS.toMutableSet()).apply {
            silentAvailable = true
            silentRefused = setOf("b", "d") // ROM 拒写
        }
        val repository = FakeRepository(plan(URIS))
        val h = harness(backend, repository, batchSize = 2)
        assertTrue(h.executor.start(PLAN_ID))
        settle()

        assertEquals(listOf(listOf("a", "b"), listOf("c", "d"), listOf("e")), backend.silentBatches)
        assertEquals(listOf(listOf("a"), listOf("c"), listOf("e")), repository.appendCalls)
        // 漏网的 b、d 合成一个系统确认请求，带着方案 tag
        val pending = h.controller.pendingRequest.value
        assertEquals(listOf("b", "d"), pending?.uris)
        assertEquals(CleanupPlanExecutor.tagFor(PLAN_ID), pending?.tag)
        assertEquals(CleanupExecutePhase.WAITING_CONSENT, h.executor.progress.value?.phase)
        assertEquals(3, h.executor.progress.value?.trashedCount)

        backend.systemAllows(listOf("b", "d"))
        h.controller.onTrashResult(ok = true)
        settle()

        val final = h.executor.progress.value!!
        assertEquals(CleanupExecutePhase.COMPLETED, final.phase)
        assertEquals(5, final.trashedCount)
        assertEquals(0, final.failedCount)
        assertEquals(150L, final.freedBytes)
        // 已执行集按执行顺序追加：静默批 a、c、e 在前，系统确认的 b、d 在后
        assertEquals(listOf("a", "c", "e", "b", "d"), repository.plans.getValue(PLAN_ID).executedUris)
        assertEquals(4, h.trashedBatches.size) // 3 个静默批 + 1 次系统确认
    }

    @Test
    fun `用户拒绝系统弹窗即停止`() = runTest {
        val backend = FakeBackend(library = URIS.take(2).toMutableSet())
        val repository = FakeRepository(plan(URIS.take(2)))
        val h = harness(backend, repository)
        assertTrue(h.executor.start(PLAN_ID))
        settle()
        assertEquals(listOf("a", "b"), h.controller.pendingRequest.value?.uris)

        h.controller.onTrashResult(ok = false)
        settle()

        val final = h.executor.progress.value!!
        assertEquals(CleanupExecutePhase.CANCELLED, final.phase)
        assertEquals(0, final.trashedCount)
        assertEquals(2, final.failedCount) // 未能删除的按失败结算
        assertFalse(final.isActive)
        assertFalse(h.executor.isRunning)
        // 一张都没动；方案作废
        assertEquals(setOf("a", "b"), backend.library)
        assertTrue(repository.appendCalls.isEmpty())
        assertEquals(CleanupPlanStatus.CANCELLED, repository.plans.getValue(PLAN_ID).status)
        assertTrue(h.completedPlans.isEmpty())
    }

    @Test
    fun `等待系统确认时取消会撤回请求并停止`() = runTest {
        val backend = FakeBackend(library = URIS.take(2).toMutableSet())
        val repository = FakeRepository(plan(URIS.take(2)))
        val h = harness(backend, repository)
        assertTrue(h.executor.start(PLAN_ID))
        settle()
        assertNotNull(h.controller.pendingRequest.value)

        h.executor.cancel(PLAN_ID)
        settle()

        assertNull(h.controller.pendingRequest.value) // 请求已撤回
        assertEquals(CleanupExecutePhase.CANCELLED, h.executor.progress.value?.phase)
        assertEquals(0, h.executor.progress.value?.trashedCount)
        assertEquals(setOf("a", "b"), backend.library)
        assertEquals(CleanupPlanStatus.CANCELLED, repository.plans.getValue(PLAN_ID).status)
        assertFalse(h.executor.isRunning)
        // 撤回后弹窗晚到的结果不再被处理
        h.controller.onTrashResult(ok = true)
        settle()
        assertEquals(CleanupExecutePhase.CANCELLED, h.executor.progress.value?.phase)
        assertEquals(setOf("a", "b"), backend.library)
    }

    @Test
    fun `静默直写抛异常时该批回落系统确认而不是炸掉执行`() = runTest {
        val backend = FakeBackend(library = URIS.take(2).toMutableSet()).apply {
            silentAvailable = true
            failNextSilent = true // 唯一一批直写抛异常（与 TrashSessionController 同口径：按不可用回落）
        }
        val repository = FakeRepository(plan(URIS.take(2)))
        val h = harness(backend, repository, batchSize = 2)
        assertTrue(h.executor.start(PLAN_ID))
        settle()

        // 整批改走系统确认，执行器仍活着并在等用户
        assertEquals(listOf("a", "b"), h.controller.pendingRequest.value?.uris)
        assertEquals(CleanupExecutePhase.WAITING_CONSENT, h.executor.progress.value?.phase)
        assertTrue(h.executor.isRunning)
        assertTrue(repository.appendCalls.isEmpty())

        backend.systemAllows(URIS.take(2))
        h.controller.onTrashResult(ok = true)
        settle()

        assertEquals(CleanupExecutePhase.COMPLETED, h.executor.progress.value?.phase)
        assertEquals(2, h.executor.progress.value?.trashedCount)
        assertEquals(0, h.executor.progress.value?.failedCount)
    }

    @Test
    fun `系统确认只放行一部分时报告失败数`() = runTest {
        val backend = FakeBackend(library = URIS.take(2).toMutableSet())
        val repository = FakeRepository(plan(URIS.take(2)))
        val h = harness(backend, repository)
        assertTrue(h.executor.start(PLAN_ID))
        settle()
        assertEquals(listOf("a", "b"), h.controller.pendingRequest.value?.uris)

        backend.systemAllows(listOf("a")) // b 被系统留下
        h.controller.onTrashResult(ok = true)
        settle()

        val final = h.executor.progress.value!!
        assertEquals(CleanupExecutePhase.COMPLETED, final.phase)
        assertEquals(1, final.trashedCount)
        assertEquals(10L, final.freedBytes)
        assertEquals(1, final.failedCount)
        assertEquals(1f, final.fraction)
        assertEquals(setOf("b"), backend.library)
        assertEquals(listOf("a"), repository.plans.getValue(PLAN_ID).executedUris)
        assertEquals(CleanupPlanStatus.COMPLETED, repository.plans.getValue(PLAN_ID).status)
    }

    @Test
    fun `系统确认请求构造失败按未能删除结算`() = runTest {
        val backend = FakeBackend(library = URIS.take(2).toMutableSet()).apply { failNextBuild = true }
        val repository = FakeRepository(plan(URIS.take(2)))
        val h = harness(backend, repository)
        assertTrue(h.executor.start(PLAN_ID))
        settle()

        assertNull(h.controller.pendingRequest.value)
        val final = h.executor.progress.value!!
        assertEquals(CleanupExecutePhase.COMPLETED, final.phase)
        assertEquals(0, final.trashedCount)
        assertEquals(2, final.failedCount)
        assertFalse(final.isActive)
        assertFalse(h.executor.isRunning)
        assertEquals(setOf("a", "b"), backend.library)
        assertEquals(CleanupPlanStatus.COMPLETED, repository.plans.getValue(PLAN_ID).status)
    }

    @Test
    fun `草稿方案不能启动`() = runTest {
        val backend = FakeBackend(library = URIS.toMutableSet()).apply { silentAvailable = true }
        val repository = FakeRepository(
            plan(URIS, id = "draft", status = CleanupPlanStatus.DRAFT),
            plan(URIS, id = "done", status = CleanupPlanStatus.COMPLETED),
            plan(URIS, id = "cancelled", status = CleanupPlanStatus.CANCELLED),
        )
        val h = harness(backend, repository)

        assertFalse(h.executor.start("draft"))
        assertFalse(h.executor.start("done"))
        assertFalse(h.executor.start("cancelled"))
        assertFalse(h.executor.start("missing"))
        settle()

        // 什么都没发生：没动状态、没碰媒体库；执行器也没被占住
        assertTrue(repository.statusCalls.isEmpty())
        assertTrue(backend.silentBatches.isEmpty())
        assertEquals(URIS.toSet(), backend.library)
        assertNull(h.executor.progress.value)
        assertFalse(h.executor.isRunning)
    }

    @Test
    fun `同一时刻只跑一个方案`() = runTest {
        val backend = FakeBackend(library = URIS.take(2).toMutableSet()) // 系统确认路径：第一个方案会卡在等用户
        val repository = FakeRepository(plan(URIS.take(2), id = PLAN_ID), plan(URIS.take(2), id = OTHER_PLAN_ID))
        val h = harness(backend, repository)
        assertTrue(h.executor.start(PLAN_ID))
        settle()
        assertEquals(PLAN_ID, h.executor.progress.value?.planId)
        assertEquals(listOf("a", "b"), h.controller.pendingRequest.value?.uris)

        // 第一个方案在等系统确认：第二个方案起不来
        assertFalse(h.executor.start(OTHER_PLAN_ID))
        assertEquals(PLAN_ID, h.executor.progress.value?.planId)
        assertEquals(CleanupPlanStatus.APPROVED, repository.plans.getValue(OTHER_PLAN_ID).status)

        // 第一个方案结束后通道释放：第二个方案可以启动，并拿到属于自己的系统确认请求
        h.controller.onTrashResult(ok = false)
        settle()
        assertFalse(h.executor.isRunning)
        assertEquals(CleanupPlanStatus.CANCELLED, repository.plans.getValue(PLAN_ID).status)
        assertTrue(h.executor.start(OTHER_PLAN_ID))
        settle()
        assertEquals(OTHER_PLAN_ID, h.executor.progress.value?.planId)
        assertEquals(CleanupPlanExecutor.tagFor(OTHER_PLAN_ID), h.controller.pendingRequest.value?.tag)
        h.controller.onTrashResult(ok = false)
        settle()
        assertEquals(CleanupPlanStatus.CANCELLED, repository.plans.getValue(OTHER_PLAN_ID).status)
        assertFalse(h.executor.isRunning)
    }

    @Test
    fun `续跑从已执行集之后开始`() = runTest {
        // 进程在第 1 批落地后被杀：方案仍是 EXECUTING，a 已在回收站
        val backend = FakeBackend(library = setOf("b", "c").toMutableSet()).apply { silentAvailable = true }
        val repository = FakeRepository(plan(listOf("a", "b", "c"), status = CleanupPlanStatus.EXECUTING, executed = listOf("a")))
        val h = harness(backend, repository, batchSize = 2)
        assertTrue(h.executor.start(PLAN_ID))
        settle()

        assertEquals(listOf(listOf("b", "c")), backend.silentBatches) // a 不再碰
        assertEquals(listOf(listOf("b", "c")), repository.appendCalls)
        assertEquals(listOf(CleanupPlanStatus.COMPLETED), repository.statusCalls) // 续跑不重写 EXECUTING
        val final = h.executor.progress.value!!
        assertEquals(CleanupExecutePhase.COMPLETED, final.phase)
        assertEquals(3, final.total)
        assertEquals(3, final.trashedCount) // 含上次已回收的 a
        assertEquals(0, final.skippedCount)
        assertEquals(60L, final.freedBytes)
        assertEquals(1f, final.fraction)
        val stored = repository.plans.getValue(PLAN_ID)
        assertEquals(listOf("a", "b", "c"), stored.executedUris)
        assertEquals(CleanupPlanStatus.COMPLETED, stored.status)
    }

    @Test
    fun `后端不支持时失败且不碰回收站`() = runTest {
        val backend = FakeBackend(isSupported = false, library = URIS.toMutableSet())
        val repository = FakeRepository(plan(URIS))
        val h = harness(backend, repository)
        assertTrue(h.executor.start(PLAN_ID))
        settle()

        val final = h.executor.progress.value!!
        assertEquals(CleanupExecutePhase.FAILED, final.phase)
        assertFalse(final.isActive)
        assertFalse(h.executor.isRunning)
        // 静默、系统确认都没碰，媒体库原样
        assertTrue(backend.silentBatches.isEmpty())
        assertTrue(backend.builtTokens.isEmpty())
        assertNull(h.controller.pendingRequest.value)
        assertTrue(repository.appendCalls.isEmpty())
        assertEquals(URIS.toSet(), backend.library)
        assertTrue(h.completedPlans.isEmpty())
        // 终态里没有 FAILED：方案行停在 EXECUTING
        assertEquals(listOf(CleanupPlanStatus.EXECUTING), repository.statusCalls)
        assertEquals(CleanupPlanStatus.EXECUTING, repository.plans.getValue(PLAN_ID).status)
    }

    companion object {
        private const val PLAN_ID = "p1"
        private const val OTHER_PLAN_ID = "p2"
        private const val NOW = 1_800_000_000_000L
        private const val BYTES_PER_INDEX = 10L
        private val URIS = listOf("a", "b", "c", "d", "e")
    }
}
