package com.mamba.picme.domain.cleanup

import com.mamba.picme.domain.organize.CleanupProtections
import com.mamba.picme.domain.trash.TrashBackend
import com.mamba.picme.domain.trash.TrashSessionController
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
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
 * 执行器：静默分批回收、取消、跳过已不存在的 uri、系统确认兜底、续跑、单实例、健壮性（异常落失败态 / 取消竞态 / 最后一道闸）。
 * consent 控制器用真 [TrashSessionController]（后端是「静默永远不可用」的视图，只走系统确认一条路，
 * 对应生产 `silentTrashEnabled = { false }`）；系统弹窗由测试扮演——读 [TrashSessionController.pendingRequest]
 * 后调 [TrashSessionController.onTrashResult]。
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Suppress("LargeClass") // 同 DedupViewModelTest：替身 + 用例同文件才读得通（仓库对它走 baseline，这里不动基线文件）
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

        var queryCalls = 0

        override fun queryExisting(uris: List<String>): List<String> {
            queryCalls++
            return uris.filter { uri -> uri in library }
        }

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

        /** 下一次 appendExecuted 抛异常（磁盘满 / DB 损坏）。 */
        var failNextAppend: Boolean = false

        /** 下一次 getPlan 抛异常。 */
        var failNextGetPlan: Boolean = false

        /** 非 null 时 getPlan 挂起等它完成：模拟慢 DB 读，用来在 start 挂起期间插入调用。 */
        var getPlanGate: CompletableDeferred<Unit>? = null

        /** 每次 updateStatus 落笔时执行器已发布的进度阶段（钉「终态进度先于状态落库」的顺序）。 */
        val phasesAtStatusWrite = mutableListOf<CleanupExecutePhase?>()

        /** 读执行器当前进度阶段的探针（harness 里接上执行器）。 */
        var progressPhase: () -> CleanupExecutePhase? = { null }

        /** 这些状态的写入会抛异常（磁盘满 / DB 损坏），每个状态只炸一次。 */
        var failStatusWrites: Set<CleanupPlanStatus> = emptySet()

        override fun observePlan(planId: String): Flow<CleanupPlan?> = flowOf(plans[planId])

        override suspend fun approve(planId: String, now: Long): Boolean {
            val current = plans[planId] ?: return false
            if (current.status != CleanupPlanStatus.DRAFT) return false
            plans[planId] = current.copy(status = CleanupPlanStatus.APPROVED, approvedAt = now, completedAt = null)
            return true
        }

        override suspend fun getPlan(planId: String): CleanupPlan? {
            getPlanGate?.await()
            if (failNextGetPlan) {
                failNextGetPlan = false
                error("db read failed")
            }
            return plans[planId]
        }

        override suspend fun save(plan: CleanupPlan) {
            error("executor must never call save: status is driven by updateStatus only")
        }

        override suspend fun updateStatus(planId: String, status: CleanupPlanStatus, completedAt: Long?) {
            phasesAtStatusWrite += progressPhase()
            if (status in failStatusWrites) {
                failStatusWrites = failStatusWrites - status
                error("db write failed")
            }
            statusCalls += status
            val current = plans[planId] ?: return
            plans[planId] = current.copy(
                status = status,
                completedAt = if (CleanupPlanOps.isTerminal(status)) completedAt ?: NOW else null,
            )
        }

        override suspend fun appendExecuted(planId: String, uris: List<String>) {
            if (failNextAppend) {
                failNextAppend = false
                error("db write failed")
            }
            appendCalls += uris
            val current = plans[planId] ?: return
            plans[planId] = current.copy(executedUris = (current.executedUris + uris).distinct())
        }

        override suspend fun removeExecuted(planId: String, uris: List<String>) {
            val current = plans[planId] ?: return
            plans[planId] = current.copy(executedUris = current.executedUris - uris.toSet())
        }

        override suspend fun discardDraft(planId: String): Boolean {
            val current = plans[planId] ?: return false
            if (current.status != CleanupPlanStatus.DRAFT) return false
            updateStatus(planId, CleanupPlanStatus.CANCELLED)
            return true
        }

        override suspend fun latestOpenPlan(): CleanupPlan? =
            plans.values.lastOrNull { plan -> !CleanupPlanOps.isTerminal(plan.status) }

        override suspend fun openPlans(): List<CleanupPlan> =
            plans.values.filter { plan -> !CleanupPlanOps.isTerminal(plan.status) }

        override suspend fun latestCompletedAt(): Long? = plans.values
            .filter { plan -> plan.status == CleanupPlanStatus.COMPLETED }
            .mapNotNull { plan -> plan.completedAt }
            .maxOrNull()

        override suspend fun hasActiveExecution(): Boolean = plans.values.any { plan ->
            plan.status == CleanupPlanStatus.EXECUTING
        }
    }

    /** 保护信号源替身：snapshot / observe 都给同一份。 */
    private class StaticProtectionSource(private val protections: CleanupProtections) : CleanupProtectionSource {
        override fun observeProtections(): Flow<CleanupProtections> = flowOf(protections)

        override suspend fun snapshot(): CleanupProtections = protections
    }

    /** 保护信号源替身：snapshot 抛 IllegalStateException("datastore")（生产源读 DataStore / Room，会抛）。 */
    private class ThrowingProtectionSource : CleanupProtectionSource {
        override fun observeProtections(): Flow<CleanupProtections> = flowOf(CleanupProtections.NONE)

        override suspend fun snapshot(): CleanupProtections = error("datastore")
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

        /** 执行器作用域里漏出来的未处理异常（执行器应自己兜住一切非取消异常，这里必须恒为空）。 */
        val uncaught = mutableListOf<Throwable>()

        /** 置位后 onCompleted（战报发布器）抛异常。 */
        var failOnCompleted: Boolean = false
    }

    /**
     * 执行器与 consent 控制器都跑在 backgroundScope，IO 用同一调度器的 StandardTestDispatcher；
     * 进度用 Unconfined 收集——每次 publish 同步落一条快照，不被 StateFlow 合并。
     * 执行器的作用域挂在 backgroundScope 上并带异常处理器：run 里漏出的异常被记进 [Harness.uncaught]，可以断言。
     */
    private fun TestScope.harness(
        backend: FakeBackend,
        repository: FakeRepository,
        batchSize: Int = CleanupPlanExecutor.SILENT_BATCH_SIZE,
        afterBatch: suspend Harness.(uris: List<String>) -> Unit = {},
        /** 执行器启动时补查保护信号用的源（默认无保护数据）。 */
        protectionSource: CleanupProtectionSource = CleanupProtectionSource.NONE,
        /** 去重结果里用户改过的保留项的读取口（生产 = 容器镜像 `dedupUserKeptUris`）；默认空。 */
        userKeptUris: suspend () -> Set<String> = { emptySet() },
    ): Harness {
        val controller = TrashSessionController(backend.consentView, backgroundScope, StandardTestDispatcher(testScheduler))
        val h = Harness(backend, repository, controller)
        val executorScope = CoroutineScope(
            backgroundScope.coroutineContext +
                CoroutineExceptionHandler { _, error -> h.uncaught += error },
        )
        h.executor = CleanupPlanExecutor(
            plans = repository,
            backend = backend,
            consent = controller,
            ioDispatcher = StandardTestDispatcher(testScheduler),
            scope = executorScope,
            protectionSource = protectionSource,
            userKeptUris = userKeptUris,
            onTrashed = { uris ->
                h.trashedBatches += uris
                h.afterBatch(uris)
            },
            onCompleted = { plan ->
                if (h.failOnCompleted) error("report publisher down")
                h.completedPlans += plan
            },
            batchSize = batchSize,
            clock = { NOW },
        )
        repository.progressPhase = { h.executor.progress.value?.phase }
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

    /** 单组方案：成员字节 = 10 × (序号 + 1)，即 a=10 … e=50；勾选集 = 全体成员；默认带批准凭据。 */
    private fun plan(
        uris: List<String>,
        id: String = PLAN_ID,
        status: CleanupPlanStatus = CleanupPlanStatus.APPROVED,
        executed: List<String> = emptyList(),
        approvedAt: Long? = NOW,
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
        approvedAt = approvedAt,
    )

    /** 手搭方案（不经构建器）：勾选集里混进了 keeper `k`。正常路径不可达，用来钉删除前最后一道闸。 */
    private fun planWithKeeperInSelection(): CleanupPlan {
        val members = listOf("k", "a", "b").mapIndexed { index, uri ->
            CleanupPlanMember(
                uri = uri,
                sizeBytes = BYTES_PER_INDEX * (index + 1),
                captureDate = 0L,
                keeper = uri == "k",
            )
        }
        return CleanupPlan(
            id = PLAN_ID,
            createdAt = NOW,
            groups = listOf(
                CleanupPlanGroup(
                    category = CleanupCategory.STALE_SCREENSHOT,
                    sourceApp = null,
                    members = members,
                    preselectedUris = setOf("a", "b"),
                ),
            ),
            selectedUris = setOf("k", "a", "b"),
            status = CleanupPlanStatus.APPROVED,
            approvedAt = NOW,
        )
    }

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
    fun `续跑时不回收批准后才变成保留项的照片`() = runTest {
        // 批准时 b、c 都在清单里；批准之后（续跑可能隔了很久）用户对 b 点了 KEEP——执行器是最后一道闸
        val backend = FakeBackend(library = setOf("b", "c").toMutableSet()).apply { silentAvailable = true }
        val repository = FakeRepository(plan(listOf("b", "c")))
        val protections = StaticProtectionSource(CleanupProtections(keepSuppressedUris = setOf("b")))
        val h = harness(backend, repository, protectionSource = protections)

        assertTrue(h.executor.start(PLAN_ID))
        settle()

        assertEquals(listOf(listOf("c")), backend.silentBatches)
        assertTrue("b" in backend.library)
        assertEquals(listOf("c"), repository.plans.getValue(PLAN_ID).executedUris)
        val final = h.executor.progress.value!!
        assertEquals(CleanupExecutePhase.COMPLETED, final.phase)
        assertEquals(1, final.trashedCount)
        assertEquals(0, final.skippedCount)
        assertEquals(0, final.failedCount)
        assertEquals(listOf(CleanupPlanStatus.EXECUTING, CleanupPlanStatus.COMPLETED), repository.statusCalls)
    }

    @Test
    fun `续跑时不回收批准后才在去重结果里被保留的照片`() = runTest {
        // 批准时 b、c 都在清单里；批准之后用户在去重结果里把 b 设成了保留项（只进了容器镜像 dedupUserKeptUris，
        // 数据源快照里没有它）——执行器的保护闸要把注入读取口一并算上
        val backend = FakeBackend(library = setOf("b", "c").toMutableSet()).apply { silentAvailable = true }
        val repository = FakeRepository(plan(listOf("b", "c")))
        val h = harness(backend, repository, userKeptUris = { setOf("b") })

        assertTrue(h.executor.start(PLAN_ID))
        settle()

        assertEquals(listOf(listOf("c")), backend.silentBatches)
        assertTrue("b" in backend.library)
        assertEquals(listOf("c"), repository.plans.getValue(PLAN_ID).executedUris)
        val final = h.executor.progress.value!!
        assertEquals(CleanupExecutePhase.COMPLETED, final.phase)
        assertEquals(1, final.total)
        assertEquals(1, final.trashedCount)
        assertEquals(0, final.skippedCount)
        assertEquals(0, final.failedCount)
    }

    @Test
    fun `保护信号读取失败时落 FAILED 且不占住运行槽`() = runTest {
        // 生产源读 DataStore / Room 可能抛：异常必须落进 run 的兜底（FAILED），不能带着运行标志从 start 漏出——
        // 否则此后每次 start 都返回 false，直到进程重启
        val backend = FakeBackend(library = URIS.toMutableSet()).apply { silentAvailable = true }
        val repository = FakeRepository(plan(URIS))
        val h = harness(backend, repository, protectionSource = ThrowingProtectionSource())

        assertTrue(h.executor.start(PLAN_ID))
        settle()

        val final = h.executor.progress.value!!
        assertEquals(CleanupExecutePhase.FAILED, final.phase)
        assertFalse(final.isActive)
        assertFalse(h.executor.isRunning)
        assertTrue(h.uncaught.isEmpty()) // 异常被 run 兜住，没有漏到作用域
        // 一张都没动
        assertTrue(backend.silentBatches.isEmpty())
        assertTrue(backend.builtTokens.isEmpty())
        assertTrue(repository.appendCalls.isEmpty())
        assertEquals(URIS.toSet(), backend.library)
        assertTrue(h.completedPlans.isEmpty())

        // 运行槽已释放：同一方案可以再次启动（保护信号仍读不出来 → 同样落 FAILED，而不是永远 BUSY）
        assertTrue(h.executor.start(PLAN_ID))
        settle()
        assertEquals(CleanupExecutePhase.FAILED, h.executor.progress.value?.phase)
        assertFalse(h.executor.isRunning)
        assertEquals(URIS.toSet(), backend.library)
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

    // ── 终态：先发布进度，再落库（进程死在两步之间可自愈）──

    @Test
    fun `完成后先发布终态进度再落库`() = runTest {
        val backend = FakeBackend(library = URIS.toMutableSet()).apply { silentAvailable = true }
        val repository = FakeRepository(plan(URIS))
        val h = harness(backend, repository, batchSize = 2)
        assertTrue(h.executor.start(PLAN_ID))
        settle()

        // 每次状态落库时执行器已发布的阶段：开跑写 EXECUTING 时还没有进度；写 COMPLETED 时终态进度已先发布
        assertEquals(listOf(null, CleanupExecutePhase.COMPLETED), repository.phasesAtStatusWrite)
        assertEquals(listOf(CleanupPlanStatus.EXECUTING, CleanupPlanStatus.COMPLETED), repository.statusCalls)
        assertEquals(CleanupPlanStatus.COMPLETED, repository.plans.getValue(PLAN_ID).status)
        assertEquals(listOf(repository.plans.getValue(PLAN_ID)), h.completedPlans)
    }

    @Test
    fun `终态落库抛异常时已发布的终态进度不被改写`() = runTest {
        val backend = FakeBackend(library = URIS.toMutableSet()).apply { silentAvailable = true }
        // COMPLETED 那一笔落库就炸（磁盘满 / DB 损坏）
        val repository = FakeRepository(plan(URIS)).apply { failStatusWrites = setOf(CleanupPlanStatus.COMPLETED) }
        val h = harness(backend, repository, batchSize = 2)
        assertTrue(h.executor.start(PLAN_ID))
        settle()

        // 照片确实都回收了：终态进度已发布，落库失败不得把它改写成 FAILED，也不得漏到作用域
        val final = h.executor.progress.value!!
        assertEquals(CleanupExecutePhase.COMPLETED, final.phase)
        assertEquals(5, final.trashedCount)
        assertFalse(final.isActive)
        assertFalse(h.executor.isRunning)
        assertTrue(h.uncaught.isEmpty())
        assertEquals(URIS, repository.plans.getValue(PLAN_ID).executedUris)
        assertEquals(listOf(repository.plans.getValue(PLAN_ID)), h.completedPlans) // 战报照常发布
        // 只是状态那一笔没落下：行停在 EXECUTING → 方案页按「被中断」显示，续跑时无事可做即补完
        assertEquals(CleanupPlanStatus.EXECUTING, repository.plans.getValue(PLAN_ID).status)
    }

    // ── X1 任何非取消异常都落可见终态（绝不卡在 RUNNING）──

    @Test
    fun `落库抛异常时执行落失败态且执行器可再次启动`() = runTest {
        val backend = FakeBackend(library = URIS.toMutableSet()).apply { silentAvailable = true }
        val repository = FakeRepository(plan(URIS))
        repository.failNextAppend = true // 第 1 批落库就炸（磁盘满 / DB 损坏）
        val h = harness(backend, repository, batchSize = 2)
        assertTrue(h.executor.start(PLAN_ID))
        settle()

        val final = h.executor.progress.value!!
        assertEquals(CleanupExecutePhase.FAILED, final.phase)
        assertFalse(final.isActive)
        assertEquals(2, final.trashedCount) // 已回收的照常记账
        assertFalse(h.executor.isRunning)
        assertTrue(h.uncaught.isEmpty()) // 异常被兜住，没有漏到作用域
        // FAILED 不写方案状态：行停在 EXECUTING，任务 FAILED + RETRY 从已执行集续跑
        assertEquals(listOf(CleanupPlanStatus.EXECUTING), repository.statusCalls)
        assertEquals(CleanupPlanStatus.EXECUTING, repository.plans.getValue(PLAN_ID).status)
        assertTrue(h.completedPlans.isEmpty())

        // 槽位已释放：同一方案可以再次启动（不再像僵尸任务那样永远 BUSY）
        assertTrue(h.executor.start(PLAN_ID))
        settle()
        assertFalse(h.executor.isRunning)
        assertEquals(CleanupExecutePhase.COMPLETED, h.executor.progress.value?.phase)
    }

    @Test
    fun `通知宿主刷新抛异常时执行落失败态`() = runTest {
        val backend = FakeBackend(library = URIS.toMutableSet()).apply { silentAvailable = true }
        val repository = FakeRepository(plan(URIS))
        val h = harness(backend, repository, batchSize = 2, afterBatch = { error("host refresh crashed") })
        assertTrue(h.executor.start(PLAN_ID))
        settle()

        val final = h.executor.progress.value!!
        assertEquals(CleanupExecutePhase.FAILED, final.phase)
        assertFalse(final.isActive)
        assertEquals(2, final.trashedCount)
        assertFalse(h.executor.isRunning)
        assertTrue(h.uncaught.isEmpty())
        assertEquals(listOf(listOf("a", "b")), repository.appendCalls)
        assertEquals(listOf(listOf("a", "b")), backend.silentBatches) // 第 2 批没有发出
        assertEquals(CleanupPlanStatus.EXECUTING, repository.plans.getValue(PLAN_ID).status)
    }

    @Test
    fun `战报发布器抛异常不改变已完成结局也不漏到作用域`() = runTest {
        val backend = FakeBackend(library = URIS.toMutableSet()).apply { silentAvailable = true }
        val repository = FakeRepository(plan(URIS))
        val h = harness(backend, repository, batchSize = 2).apply { failOnCompleted = true }
        assertTrue(h.executor.start(PLAN_ID))
        settle()

        val final = h.executor.progress.value!!
        assertEquals(CleanupExecutePhase.COMPLETED, final.phase)
        assertEquals(5, final.trashedCount)
        assertFalse(final.isActive)
        assertFalse(h.executor.isRunning)
        assertTrue(h.uncaught.isEmpty())
        assertEquals(CleanupPlanStatus.COMPLETED, repository.plans.getValue(PLAN_ID).status)
        assertTrue(h.completedPlans.isEmpty())
    }

    @Test
    fun `启动时读方案抛异常则释放执行槽并把异常抛给调用方`() = runTest {
        val backend = FakeBackend(library = URIS.toMutableSet()).apply { silentAvailable = true }
        val repository = FakeRepository(plan(URIS)).apply { failNextGetPlan = true }
        val h = harness(backend, repository)

        val raised = runCatching { h.executor.start(PLAN_ID) }.exceptionOrNull()

        assertTrue(raised is IllegalStateException)
        assertFalse(h.executor.isRunning) // 槽位没被占死
        assertNull(h.executor.progress.value)
        assertTrue(backend.silentBatches.isEmpty())
        // 下一次启动照常可用
        assertTrue(h.executor.start(PLAN_ID))
        settle()
        assertEquals(CleanupExecutePhase.COMPLETED, h.executor.progress.value?.phase)
        assertEquals(5, h.executor.progress.value?.trashedCount)
    }

    @Test
    fun `start 对没有批准凭据的方案返回 false 且不碰回收站`() = runTest {
        // 状态说是 APPROVED / EXECUTING，却没有批准凭据（作废过的草稿、历史行）：协调器的闸之外最后一道防线
        for (status in listOf(CleanupPlanStatus.APPROVED, CleanupPlanStatus.EXECUTING)) {
            val backend = FakeBackend(library = URIS.toMutableSet()).apply { silentAvailable = true }
            val repository = FakeRepository(plan(URIS, status = status, approvedAt = null))
            val h = harness(backend, repository)

            assertFalse(h.executor.start(PLAN_ID))
            settle()

            assertFalse(h.executor.isRunning)
            assertNull(h.executor.progress.value)
            assertTrue(backend.silentBatches.isEmpty())
            assertTrue(backend.builtTokens.isEmpty())
            assertNull(h.controller.pendingRequest.value)
            assertEquals(URIS.toSet(), backend.library)
            assertTrue(repository.statusCalls.isEmpty())
            assertTrue(h.uncaught.isEmpty())
        }
    }

    // ── X3 启动阶段的取消竞态 ──

    @Test
    fun `启动后进度发布前取消立即生效`() = runTest {
        val backend = FakeBackend(library = URIS.toMutableSet()).apply { silentAvailable = true }
        val repository = FakeRepository(plan(URIS))
        val h = harness(backend, repository, batchSize = 2)
        assertTrue(h.executor.start(PLAN_ID)) // run 还在调度队列里：没有任何进度发布
        assertNull(h.executor.progress.value)

        h.executor.cancel(PLAN_ID)
        settle()

        assertTrue(backend.silentBatches.isEmpty()) // 一张都没动
        val final = h.executor.progress.value!!
        assertEquals(CleanupExecutePhase.CANCELLED, final.phase)
        assertEquals(0, final.trashedCount)
        assertEquals(0, final.failedCount)
        assertFalse(final.isActive)
        assertFalse(h.executor.isRunning)
        assertEquals(URIS.toSet(), backend.library)
        assertEquals(CleanupPlanStatus.CANCELLED, repository.plans.getValue(PLAN_ID).status)
    }

    @Test
    fun `启动时读方案挂起期间到达的取消不会被冲掉`() = runTest {
        val backend = FakeBackend(library = URIS.toMutableSet()).apply { silentAvailable = true }
        val repository = FakeRepository(plan(URIS))
        val gate = CompletableDeferred<Unit>()
        repository.getPlanGate = gate // 慢 DB 读：start 挂在 getPlan 上
        val h = harness(backend, repository, batchSize = 2)
        val accepted = CompletableDeferred<Boolean>()
        backgroundScope.launch { accepted.complete(h.executor.start(PLAN_ID)) }
        settle()
        assertFalse(accepted.isCompleted)
        assertTrue(h.executor.isRunning)

        h.executor.cancel(PLAN_ID) // 用户此刻按了停止
        gate.complete(Unit)
        settle()

        assertTrue(accepted.await())
        assertTrue(backend.silentBatches.isEmpty()) // 取消没有被 start 里的复位冲掉
        val final = h.executor.progress.value!!
        assertEquals(CleanupExecutePhase.CANCELLED, final.phase)
        assertEquals(0, final.trashedCount)
        assertFalse(h.executor.isRunning)
        assertEquals(URIS.toSet(), backend.library)
        assertEquals(CleanupPlanStatus.CANCELLED, repository.plans.getValue(PLAN_ID).status)
    }

    // ── X4 小防线 ──

    @Test
    fun `后端不支持时不先查媒体库`() = runTest {
        val backend = FakeBackend(isSupported = false, library = URIS.toMutableSet())
        val repository = FakeRepository(plan(URIS))
        val h = harness(backend, repository)
        assertTrue(h.executor.start(PLAN_ID))
        settle()

        assertEquals(CleanupExecutePhase.FAILED, h.executor.progress.value?.phase)
        assertEquals(0, backend.queryCalls) // 不支持的设备上不必逐 uri 查库
    }

    @Test
    fun `删除前最后一道闸：勾选集里的 keeper 永不进静默批`() = runTest {
        val backend = FakeBackend(library = setOf("k", "a", "b").toMutableSet()).apply { silentAvailable = true }
        val repository = FakeRepository(planWithKeeperInSelection())
        val h = harness(backend, repository)
        assertTrue(h.executor.start(PLAN_ID))
        settle()

        assertEquals(listOf(listOf("a", "b")), backend.silentBatches)
        assertEquals(setOf("k"), backend.library) // keeper 原样在库
        assertEquals(listOf("a", "b"), repository.plans.getValue(PLAN_ID).executedUris)
        val final = h.executor.progress.value!!
        assertEquals(CleanupExecutePhase.COMPLETED, final.phase)
        assertEquals(2, final.trashedCount)
        assertEquals(0, final.failedCount) // 被闸挡下的不算失败
    }

    @Test
    fun `删除前最后一道闸：勾选集里的 keeper 永不进系统确认请求`() = runTest {
        val backend = FakeBackend(library = setOf("k", "a", "b").toMutableSet()) // silentAvailable = false
        val repository = FakeRepository(planWithKeeperInSelection())
        val h = harness(backend, repository)
        assertTrue(h.executor.start(PLAN_ID))
        settle()

        assertEquals(listOf("a", "b"), h.controller.pendingRequest.value?.uris)
        assertEquals(listOf(listOf("a", "b")), backend.builtTokens)

        backend.systemAllows(listOf("a", "b"))
        h.controller.onTrashResult(ok = true)
        settle()

        assertEquals(CleanupExecutePhase.COMPLETED, h.executor.progress.value?.phase)
        assertEquals(setOf("k"), backend.library)
        assertEquals(listOf("a", "b"), repository.plans.getValue(PLAN_ID).executedUris)
    }

    // ── X5 更多用例 ──

    @Test
    fun `第二批静默直写抛异常时已回收的照常落库且剩余项不丢`() = runTest {
        val backend = FakeBackend(library = URIS.toMutableSet()).apply { silentAvailable = true }
        val repository = FakeRepository(plan(URIS))
        val h = harness(
            backend,
            repository,
            batchSize = 2,
            afterBatch = { uris -> if (uris.contains("a")) backend.failNextSilent = true }, // 第 2 批 IPC 异常
        )
        assertTrue(h.executor.start(PLAN_ID))
        settle()

        // 第 1 批已记账落库；第 3 批照常；抛异常的第 2 批没记
        assertEquals(listOf(listOf("a", "b"), listOf("e")), repository.appendCalls)
        // c、d 没丢：合成一次系统确认请求
        assertEquals(listOf("c", "d"), h.controller.pendingRequest.value?.uris)
        assertEquals(CleanupExecutePhase.WAITING_CONSENT, h.executor.progress.value?.phase)
        assertEquals(3, h.executor.progress.value?.trashedCount)
        assertTrue(h.executor.isRunning)

        backend.systemAllows(listOf("c", "d"))
        h.controller.onTrashResult(ok = true)
        settle()

        val final = h.executor.progress.value!!
        assertEquals(CleanupExecutePhase.COMPLETED, final.phase)
        assertEquals(5, final.trashedCount)
        assertEquals(0, final.failedCount)
        // 已执行集按执行顺序追加：静默批 a、b、e 在前，系统确认的 c、d 在后
        assertEquals(listOf("a", "b", "e", "c", "d"), repository.plans.getValue(PLAN_ID).executedUris)
        assertTrue(backend.library.isEmpty())
    }

    @Test
    fun `续跑遇系统确认时请求只含剩余项`() = runTest {
        val backend = FakeBackend(library = setOf("b", "c").toMutableSet()) // a 已在回收站；静默不可用
        val repository = FakeRepository(
            plan(listOf("a", "b", "c"), status = CleanupPlanStatus.EXECUTING, executed = listOf("a")),
        )
        val h = harness(backend, repository)
        assertTrue(h.executor.start(PLAN_ID))
        settle()

        assertEquals(listOf("b", "c"), h.controller.pendingRequest.value?.uris) // a 不再进请求
        assertEquals(CleanupPlanExecutor.tagFor(PLAN_ID), h.controller.pendingRequest.value?.tag)
        assertEquals(1, h.executor.progress.value?.trashedCount)

        backend.systemAllows(listOf("b", "c"))
        h.controller.onTrashResult(ok = true)
        settle()

        val final = h.executor.progress.value!!
        assertEquals(CleanupExecutePhase.COMPLETED, final.phase)
        assertEquals(3, final.trashedCount)
        assertEquals(listOf("a", "b", "c"), repository.plans.getValue(PLAN_ID).executedUris)
        assertEquals(listOf(CleanupPlanStatus.COMPLETED), repository.statusCalls) // 续跑不重写 EXECUTING
    }

    @Test
    fun `errorEvent 路径：连续两次请求构造失败都能等到结局`() = runTest {
        val backend = FakeBackend(library = URIS.take(2).toMutableSet()).apply { failNextBuild = true }
        val repository = FakeRepository(plan(URIS.take(2), id = PLAN_ID), plan(URIS.take(2), id = OTHER_PLAN_ID))
        val h = harness(backend, repository)
        assertTrue(h.executor.start(PLAN_ID))
        settle()

        assertEquals(CleanupExecutePhase.COMPLETED, h.executor.progress.value?.phase)
        assertEquals(2, h.executor.progress.value?.failedCount) // 未能删除的按失败结算（既定口径）
        assertFalse(h.executor.isRunning)
        // errorEvent 是一次性事件：执行器消费后复位——不复位的话下一次置位不构成状态变化，第二次就等不到
        assertFalse(h.controller.errorEvent.value)

        backend.failNextBuild = true
        assertTrue(h.executor.start(OTHER_PLAN_ID))
        settle()

        assertEquals(OTHER_PLAN_ID, h.executor.progress.value?.planId)
        assertEquals(CleanupExecutePhase.COMPLETED, h.executor.progress.value?.phase)
        assertEquals(2, h.executor.progress.value?.failedCount)
        assertFalse(h.executor.isRunning) // 第二次也等到了结局，没有挂死
        assertEquals(setOf("a", "b"), backend.library)
    }

    @Test
    fun `系统确认请求被控制器丢弃时落失败态而不是挂死`() = runTest {
        val backend = FakeBackend(library = URIS.take(2).toMutableSet())
        val repository = FakeRepository(plan(URIS.take(2)))
        val h = harness(backend, repository)
        assertTrue(h.controller.requestTrash(listOf("x"), tag = "other")) // 别的宿先把确认通道占住（请求挂着没人拉起）
        settle()
        assertNotNull(h.controller.pendingRequest.value)

        assertTrue(h.executor.start(PLAN_ID))
        settle()

        val final = h.executor.progress.value!!
        assertEquals(CleanupExecutePhase.FAILED, final.phase) // 删除通道被堵：不能算完成，用户须重试
        assertEquals(2, final.failedCount)
        assertEquals(0, final.trashedCount)
        assertFalse(final.isActive)
        assertFalse(h.executor.isRunning)
        assertEquals(listOf("x"), h.controller.pendingRequest.value?.uris) // 别人的请求原样不动
        assertEquals(setOf("a", "b"), backend.library)
        assertEquals(CleanupPlanStatus.EXECUTING, repository.plans.getValue(PLAN_ID).status) // 行停在 EXECUTING：RETRY 续跑
        assertTrue(h.completedPlans.isEmpty())
    }

    companion object {
        private const val PLAN_ID = "p1"
        private const val OTHER_PLAN_ID = "p2"
        private const val NOW = 1_800_000_000_000L
        private const val BYTES_PER_INDEX = 10L
        private val URIS = listOf("a", "b", "c", "d", "e")
    }
}
