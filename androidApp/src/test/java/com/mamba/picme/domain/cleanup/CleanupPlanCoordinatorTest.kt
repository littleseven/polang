package com.mamba.picme.domain.cleanup

import com.mamba.picme.domain.organize.CleanupProtections
import com.mamba.picme.domain.organize.OrganizeItem
import com.mamba.picme.domain.repository.BackfillBatchResult
import com.mamba.picme.domain.repository.OrganizeRepository
import com.mamba.picme.domain.trash.TrashSessionController
import com.mamba.picme.domain.usertask.CleanupExecuteTaskAdapter
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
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
 * 协调器：生成草稿、批准闸门、放弃、停止、续跑、首页「方案详情」入口复用。批准之前零写操作是红线——
 * 每个拒绝分支都断言媒体库原样、方案状态不变。执行器用真实现（跑在 backgroundScope），后端是内存替身。
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Suppress("LargeClass") // 同 CleanupPlanExecutorTest：替身 + 用例同文件才读得通（终审修复的删除安全用例也归这里）
class CleanupPlanCoordinatorTest {

    /** 整理仓库替身：loadItems 返回当前快照 [items]，并记调用次数（复用草稿时不得再取数）。 */
    private class FakeOrganizeRepository(items: List<OrganizeItem>) : OrganizeRepository {
        /** 整理快照；测试可中途改（模拟 D5 分析完成后媒体库里多出来的候选，重建时才读到）。 */
        var items: List<OrganizeItem> = items

        var loadCalls = 0
            private set

        /** 非 null 时 loadItems 挂起等它完成：模拟原地重建期间慢的媒体库读取（大库 1–3 s）。 */
        var loadGate: CompletableDeferred<Unit>? = null

        override fun observeItems(): Flow<List<OrganizeItem>> = flowOf(items)

        override suspend fun loadItems(): List<OrganizeItem> {
            loadCalls++
            loadGate?.await()
            return items
        }

        override suspend fun backfillQualitySignals(batchLimit: Int, excludeUris: Set<String>) =
            BackfillBatchResult(attempted = 0, written = 0)
    }

    /** 保护信号源替身：snapshot / observe 都给同一份；测试可中途改 [protections]（模拟方案生成之后才出现的保护信号）。 */
    private class FakeProtectionSource(var protections: CleanupProtections) : CleanupProtectionSource {
        override fun observeProtections(): Flow<CleanupProtections> = flowOf(protections)

        override suspend fun snapshot(): CleanupProtections = protections
    }

    /**
     * 仓库替身：对 [planId] 的第 [REBUILD_LOCKED_READ] 次 [getPlan]（= 重建的锁内重读）挂在 [gate] 上——
     * 重建读媒体库在串行锁外，只有落笔那段在锁里；这样卡住它 = 重建握着串行锁、还没落笔。其余读写落在 [inner]。
     */
    private class LockedReadGatedRepository(
        private val inner: InMemoryCleanupPlanRepository,
        private val planId: String,
        private val gate: CompletableDeferred<Unit>,
    ) : CleanupPlanRepository by inner {
        private var reads = 0

        override suspend fun getPlan(planId: String): CleanupPlan? {
            if (planId == this.planId && ++reads == REBUILD_LOCKED_READ) gate.await()
            return inner.getPlan(planId)
        }
    }

    /** 一次测试的全部替身与产物；协调器在 harness 里构造。 */
    private class Harness(
        val repository: InMemoryCleanupPlanRepository,
        val organize: FakeOrganizeRepository,
        val protections: FakeProtectionSource,
        val backend: FakeCleanupTrashBackend,
        val controller: TrashSessionController,
        val executor: CleanupPlanExecutor,
        val coordinator: CleanupPlanCoordinator,
        /**
         * 注入读取口读的「去重结果里用户改过的保留项」（生产 = 容器镜像 `AppContainer.dedupUserKeptUris` 的替身）：
         * 测试可中途改（模拟方案生成之后用户又保留了别的照片）。
         */
        val userKeptUris: MutableSet<String>,
    )

    // 执行器与 consent 控制器都跑在 backgroundScope；IO 用同一调度器的 StandardTestDispatcher。
    // [decorate] 让测试在仓库外面套一层（如在写状态的瞬间插入别的调用），默认原样。
    @Suppress("LongParameterList") // 测试夹具工厂：每个参数对应协调器的一个注入点（含 D5 的去重分析钩子）
    private fun TestScope.harness(
        repository: InMemoryCleanupPlanRepository = InMemoryCleanupPlanRepository(),
        items: List<OrganizeItem> = DUPLICATES,
        protections: CleanupProtections = CleanupProtections.NONE,
        supported: Boolean = true,
        clock: () -> Long = { NOW },
        id: String = NEW_PLAN_ID,
        dedupHook: CleanupDedupHook = CleanupDedupHook.NONE,
        /** 构造时一次性给的「去重结果里用户改过的保留项」（同 [Harness.userKeptUris]，建 harness 后仍可改那个集合）。 */
        userKeptUris: suspend () -> Set<String> = { emptySet() },
        decorate: (CleanupPlanRepository) -> CleanupPlanRepository = { repo -> repo },
    ): Harness {
        val backend = FakeCleanupTrashBackend(DEFAULT_LIBRARY.toMutableSet())
        val organize = FakeOrganizeRepository(items)
        val protectionSource = FakeProtectionSource(protections)
        val controller = TrashSessionController(backend.consentView, backgroundScope, StandardTestDispatcher(testScheduler))
        val wired = decorate(repository)
        val executor = CleanupPlanExecutor(
            plans = wired,
            backend = backend,
            consent = controller,
            ioDispatcher = StandardTestDispatcher(testScheduler),
            scope = backgroundScope,
            clock = clock,
        )
        val keptUris = mutableSetOf<String>()
        val coordinator = CleanupPlanCoordinator(
            plans = wired,
            organizeRepository = organize,
            protectionSource = protectionSource,
            executor = executor,
            silentTrash = { backend.canSilentTrash() },
            supported = { supported },
            ioDispatcher = StandardTestDispatcher(testScheduler),
            clock = clock,
            newId = { id },
            dedupHook = dedupHook,
            userKeptUris = { keptUris + userKeptUris() },
        )
        settle() // outcomes / errorEvent 订阅就位（replay=0，订阅必须先于首个请求）
        return Harness(repository, organize, protectionSource, backend, controller, executor, coordinator, keptUris)
    }

    /** 排空调度器：backgroundScope 里的协程要先推进 1ms 才会被跑（同 CleanupPlanExecutorTest.settle）。 */
    private fun TestScope.settle() {
        advanceTimeBy(1)
        advanceUntilIdle()
    }

    @Test
    fun `prepareDraft 落一份草稿并作废旧草稿`() = runTest {
        val h = harness(repository = InMemoryCleanupPlanRepository(draft(id = "old")))

        val plan = h.coordinator.prepareDraft()

        assertEquals(NEW_PLAN_ID, plan.id)
        assertEquals(CleanupPlanStatus.DRAFT, plan.status)
        assertEquals(NOW, plan.createdAt)
        assertEquals(setOf("b"), plan.selectedUris) // a=30 是 keeper，b=10 默认勾选
        assertEquals(plan, h.repository.plans.getValue(NEW_PLAN_ID))
        assertEquals(CleanupPlanStatus.CANCELLED, h.repository.plans.getValue("old").status)
        assertEquals(NOW, h.repository.plans.getValue("old").completedAt)
        // 走「仅对草稿生效」的单语句作废（内存仓库替身用自己的 now 盖完成时间），不是无条件的 updateStatus
        assertEquals(listOf("old"), h.repository.discardCalls)
        assertEquals(1, h.organize.loadCalls)
        // 生成草稿零写操作：没碰媒体库
        assertTrue(h.backend.silentBatches.isEmpty())
        assertEquals(DEFAULT_LIBRARY, h.backend.library)
    }

    @Test
    fun `prepareDraft 不作废已不是草稿的同范围方案`() = runTest {
        // 读到同范围旧草稿（此刻还是草稿）与落库作废之间，用户在别的入口批准了它：作废必须以「仍是草稿」为条件，
        // 否则一份正在执行的方案会被改成 CANCELLED
        val base = InMemoryCleanupPlanRepository(draft(id = "old"))
        val racing = object : CleanupPlanRepository by base {
            override suspend fun openPlans(): List<CleanupPlan> {
                val rows = base.openPlans()
                base.approve("old", APPROVED_AT)
                return rows
            }
        }
        val h = harness(repository = base, decorate = { repo -> check(repo === base); racing })

        assertEquals(NEW_PLAN_ID, h.coordinator.prepareDraft().id)

        val old = base.plans.getValue("old")
        assertEquals(CleanupPlanStatus.APPROVED, old.status)
        assertEquals(APPROVED_AT, old.approvedAt)
        assertTrue(base.discardCalls.isEmpty())
        assertEquals(listOf("old" to CleanupPlanStatus.APPROVED), base.statusCalls.filter { call -> call.first == "old" })
    }

    @Test
    fun `prepareDraft 同时并入注入读取口与调用方给的用户保留项`() = runTest {
        // 读取口（容器镜像）里有 wx2，页面入口另给了 wx3：两边都要生效，而不是只认其中一个
        val h = harness(items = (1..3).map { index -> wx("wx$index") }, userKeptUris = { setOf("wx2") })

        val plan = h.coordinator.prepareDraft(userKeptUris = setOf("wx3"))

        assertEquals(listOf("wx1"), plan.groups.single().members.map { member -> member.uri })
        assertEquals(setOf("wx1"), plan.selectedUris)
    }

    @Test
    fun `prepareDraft 把去重结果里用户改过的保留项并进保护信号`() = runTest {
        val h = harness()

        val plan = h.coordinator.prepareDraft(userKeptUris = setOf("b"))

        // 不传时 b 默认勾选（对照）；传了之后 b 永不默认勾选，且不可勾
        assertEquals(setOf("b"), h.coordinator.prepareDraft().selectedUris)
        assertTrue(plan.selectedUris.isEmpty())
        val group = plan.groups.single()
        assertTrue(group.members.first { member -> member.uri == "b" }.mustKeep)
        assertFalse("b" in group.selectableUris)
        assertTrue("a" in group.members.map { member -> member.uri })
    }

    @Test
    fun `prepareDraft 叠加数据源自带的保护信号而不是替换`() = runTest {
        // 数据源：wx2 在 KEEP 抑制期；用户在去重结果里改过 wx3 → App 转存组只剩 wx1 且默认勾选
        val items = (1..3).map { index -> wx("wx$index") }
        val h = harness(
            items = items,
            protections = CleanupProtections(keepSuppressedUris = setOf("wx2")),
        )

        val plan = h.coordinator.prepareDraft(userKeptUris = setOf("wx3"))

        assertEquals(setOf("wx1"), plan.selectedUris)
        assertEquals(listOf("wx1"), plan.groups.single().members.map { member -> member.uri })
        // 对照：不传用户保留项时 wx3 回到默认勾选，wx2 仍被数据源的 KEEP 抑制排除
        assertEquals(setOf("wx1", "wx3"), h.coordinator.prepareDraft().selectedUris)
    }

    @Test
    fun `approve 拒绝空勾选与未支持的设备`() = runTest {
        val empty = harness(repository = InMemoryCleanupPlanRepository(draft(id = "empty", uris = emptyList())))
        assertEquals(
            CleanupApproveResult.Rejected(CleanupRejectReason.NOTHING_SELECTED),
            empty.coordinator.approve("empty"),
        )
        val old = harness(
            repository = InMemoryCleanupPlanRepository(draft(id = "p")),
            supported = false,
        )
        assertEquals(
            CleanupApproveResult.Rejected(CleanupRejectReason.UNSUPPORTED),
            old.coordinator.approve("p"),
        )
        // 拒绝即零写操作：状态仍 DRAFT、媒体库原样
        val all = listOf(empty, old)
        for (h in all) {
            assertEquals(CleanupPlanStatus.DRAFT, h.repository.plans.values.single().status)
            assertTrue(h.repository.statusCalls.isEmpty())
            assertTrue(h.backend.silentBatches.isEmpty())
            assertEquals(DEFAULT_LIBRARY, h.backend.library)
            assertFalse(h.executor.isRunning)
        }
    }

    @Test
    fun `approve 拒绝不存在与非草稿方案`() = runTest {
        val h = harness(
            repository = InMemoryCleanupPlanRepository(
                draft(id = "done", status = CleanupPlanStatus.COMPLETED),
                draft(id = "run", status = CleanupPlanStatus.EXECUTING, approvedAt = NOW),
            ),
        )
        assertEquals(CleanupApproveResult.Rejected(CleanupRejectReason.NOT_FOUND), h.coordinator.approve("missing"))
        assertEquals(CleanupApproveResult.Rejected(CleanupRejectReason.NOT_DRAFT), h.coordinator.approve("done"))
        assertEquals(CleanupApproveResult.Rejected(CleanupRejectReason.NOT_DRAFT), h.coordinator.approve("run"))
        assertTrue(h.repository.statusCalls.isEmpty())
        assertEquals(DEFAULT_LIBRARY, h.backend.library)
    }

    // ── 批准前的最后一道保护：方案生成之后才变成「必须保留」的照片不进执行清单 ──

    @Test
    fun `approve 前补一次保护信号，保留项不进回收请求`() = runTest {
        // 两张 App 转存都默认勾选；方案生成之后用户在滑动整理里对 b 点了 KEEP
        val h = harness(items = listOf(wx("a"), wx("b")))
        val plan = h.coordinator.prepareDraft()
        assertEquals(setOf("a", "b"), plan.selectedUris)
        h.protections.protections = CleanupProtections(keepSuppressedUris = setOf("b"))

        assertEquals(CleanupApproveResult.Started, h.coordinator.approve(plan.id))
        settle()

        // 只有 a 进了回收请求；b 原样在库，已执行集里也没有它
        assertEquals(listOf(listOf("a")), h.backend.silentBatches)
        assertEquals(listOf("a"), h.repository.plans.getValue(NEW_PLAN_ID).executedUris)
        assertEquals(setOf("b", "c", "d", "e"), h.backend.library)
        assertEquals(CleanupPlanStatus.COMPLETED, h.repository.plans.getValue(NEW_PLAN_ID).status)
    }

    @Test
    fun `approve 前补保护后勾选为空则拒绝`() = runTest {
        val h = harness()
        val plan = h.coordinator.prepareDraft() // a=30 是 keeper，只有 b 默认勾选
        assertEquals(setOf("b"), plan.selectedUris)
        h.protections.protections = CleanupProtections(keepSuppressedUris = setOf("b"))

        assertEquals(CleanupApproveResult.Rejected(CleanupRejectReason.NOTHING_SELECTED), h.coordinator.approve(plan.id))

        assertTrue(h.repository.approveCalls.isEmpty())
        assertTrue(h.repository.statusCalls.isEmpty())
        assertTrue(h.backend.silentBatches.isEmpty())
        assertEquals(DEFAULT_LIBRARY, h.backend.library)
        assertFalse(h.executor.isRunning)
        // 行里的勾选同步清空、b 标成必须保留：方案页不会再把它当可勾选项
        val row = h.repository.plans.getValue(NEW_PLAN_ID)
        assertTrue(row.selectedUris.isEmpty())
        assertTrue(row.groups.single().members.first { member -> member.uri == "b" }.mustKeep)
        assertEquals(plan.protectedCount + 1, row.protectedCount)
    }

    @Test
    fun `approve 对过期草稿返回 EXPIRED 且零写`() = runTest {
        var now = NOW
        val h = harness(clock = { now })
        val plan = h.coordinator.prepareDraft()
        now = NOW + CleanupPlanCoordinator.DRAFT_TTL_MS + 1 // 聊天卡「查看方案」进来 / 页面开着没动，超过 30 分钟才批准

        assertEquals(CleanupApproveResult.Rejected(CleanupRejectReason.EXPIRED), h.coordinator.approve(plan.id))

        assertTrue(h.repository.approveCalls.isEmpty())
        assertTrue(h.repository.statusCalls.isEmpty())
        assertTrue(h.backend.silentBatches.isEmpty())
        assertEquals(DEFAULT_LIBRARY, h.backend.library)
        assertFalse(h.executor.isRunning)
    }

    @Test
    fun `approve 在已有执行时返回 BUSY`() = runTest {
        val h = harness(
            repository = InMemoryCleanupPlanRepository(
                draft(id = "p1", uris = listOf("a", "b")),
                draft(id = "p2", uris = listOf("c", "d")),
            ),
        )
        h.backend.silentAvailable = false // p1 会卡在系统确认，占住单授权通道
        assertEquals(CleanupApproveResult.Started, h.coordinator.approve("p1"))
        settle()
        assertNotNull(h.controller.pendingRequest.value)
        assertTrue(h.executor.isRunning)

        assertEquals(CleanupApproveResult.Rejected(CleanupRejectReason.BUSY), h.coordinator.approve("p2"))

        // 第二个方案原样：仍是草稿、没被改状态
        assertEquals(CleanupPlanStatus.DRAFT, h.repository.plans.getValue("p2").status)
        assertEquals(
            listOf("p1" to CleanupPlanStatus.APPROVED, "p1" to CleanupPlanStatus.EXECUTING),
            h.repository.statusCalls,
        )
    }

    @Test
    fun `approve 把草稿置为 APPROVED 并启动执行`() = runTest {
        val h = harness(repository = InMemoryCleanupPlanRepository(draft(id = "p1", uris = listOf("a", "b", "c"))))

        assertEquals(CleanupApproveResult.Started, h.coordinator.approve("p1"))
        settle()

        assertEquals(
            listOf(
                "p1" to CleanupPlanStatus.APPROVED,
                "p1" to CleanupPlanStatus.EXECUTING,
                "p1" to CleanupPlanStatus.COMPLETED,
            ),
            h.repository.statusCalls,
        )
        val stored = h.repository.plans.getValue("p1")
        assertEquals(CleanupPlanStatus.COMPLETED, stored.status)
        assertEquals(listOf("a", "b", "c"), stored.executedUris)
        assertEquals(NOW, stored.completedAt)
        assertEquals(listOf(listOf("a", "b", "c")), h.backend.silentBatches)
        assertEquals(setOf("d", "e"), h.backend.library)
        assertFalse(h.executor.isRunning)
    }

    @Test
    fun `discard 只作废草稿`() = runTest {
        val h = harness(
            repository = InMemoryCleanupPlanRepository(
                draft(id = "d"),
                draft(id = "done", status = CleanupPlanStatus.COMPLETED),
                draft(id = "run", status = CleanupPlanStatus.EXECUTING, approvedAt = NOW),
            ),
        )
        h.coordinator.discard("d")
        h.coordinator.discard("done")
        h.coordinator.discard("run")
        h.coordinator.discard("missing") // 不抛即通过

        assertEquals(CleanupPlanStatus.CANCELLED, h.repository.plans.getValue("d").status)
        assertEquals(NOW, h.repository.plans.getValue("d").completedAt)
        assertEquals(CleanupPlanStatus.COMPLETED, h.repository.plans.getValue("done").status)
        assertEquals(CleanupPlanStatus.EXECUTING, h.repository.plans.getValue("run").status)
        assertEquals(listOf("d" to CleanupPlanStatus.CANCELLED), h.repository.statusCalls)
        assertTrue(h.backend.silentBatches.isEmpty())
    }

    @Test
    fun `retry 对被停止且有剩余的方案续跑`() = runTest {
        // 被停止 / 进程死在半途：方案 CANCELLED，a 已在回收站；b、c 仍在库
        val h = harness(
            repository = InMemoryCleanupPlanRepository(
                draft(id = "p1", uris = listOf("a", "b", "c"), executed = listOf("a"), status = CleanupPlanStatus.CANCELLED, approvedAt = NOW),
            ),
        )
        h.backend.library.remove("a")

        assertTrue(h.coordinator.retry("p1"))
        settle()

        assertEquals(
            listOf("p1" to CleanupPlanStatus.EXECUTING, "p1" to CleanupPlanStatus.COMPLETED),
            h.repository.statusCalls,
        )
        val stored = h.repository.plans.getValue("p1")
        assertEquals(CleanupPlanStatus.COMPLETED, stored.status)
        assertEquals(listOf("a", "b", "c"), stored.executedUris) // 已执行集永远 ⊆ 勾选集，不重复处理 a
        assertEquals(listOf(listOf("b", "c")), h.backend.silentBatches)
        assertEquals(setOf("d", "e"), h.backend.library) // 方案外的照片不碰
    }

    @Test
    fun `retry 对被中断的执行中方案同样续跑`() = runTest {
        val h = harness(
            repository = InMemoryCleanupPlanRepository(
                draft(id = "p1", uris = listOf("a", "b", "c"), executed = listOf("a"), status = CleanupPlanStatus.EXECUTING, approvedAt = NOW),
            ),
        )
        h.backend.library.remove("a")

        assertTrue(h.coordinator.retry("p1"))
        settle()

        assertEquals(CleanupPlanStatus.COMPLETED, h.repository.plans.getValue("p1").status)
        assertEquals(listOf("b", "c"), h.backend.silentBatches.single())
    }

    @Test
    fun `retry 对已完成、草稿与不存在的方案返回 false，无剩余的被中断方案补完`() = runTest {
        val h = harness(
            repository = InMemoryCleanupPlanRepository(
                draft(id = "done", status = CleanupPlanStatus.COMPLETED),
                // 被停止时其实已全部回收（最后一批落库后才停）：行停在 CANCELLED，续跑没有剩余项也要走一遍补成 COMPLETED
                draft(id = "exhausted", uris = listOf("a"), executed = listOf("a"), status = CleanupPlanStatus.CANCELLED, approvedAt = NOW),
                draft(id = "draft"),
            ),
        )
        assertFalse(h.coordinator.retry("done"))
        assertFalse(h.coordinator.retry("draft"))
        assertFalse(h.coordinator.retry("missing"))
        assertTrue(h.coordinator.retry("exhausted"))
        settle()

        assertEquals(CleanupPlanStatus.COMPLETED, h.repository.plans.getValue("exhausted").status)
        assertEquals(listOf("a"), h.repository.plans.getValue("exhausted").executedUris)
        assertEquals(
            listOf("exhausted" to CleanupPlanStatus.EXECUTING, "exhausted" to CleanupPlanStatus.COMPLETED),
            h.repository.statusCalls,
        )
        assertTrue(h.backend.silentBatches.isEmpty()) // 没有新东西可回收
        assertEquals(DEFAULT_LIBRARY, h.backend.library)
        assertFalse(h.executor.isRunning)
    }

    @Test
    fun `retry 在平台不支持时返回 false 且不改状态`() = runTest {
        val h = harness(
            repository = InMemoryCleanupPlanRepository(
                draft(id = "p1", uris = listOf("a", "b"), status = CleanupPlanStatus.CANCELLED, approvedAt = NOW),
            ),
            supported = false,
        )

        assertFalse(h.coordinator.retry("p1"))
        settle()

        assertEquals(CleanupPlanStatus.CANCELLED, h.repository.plans.getValue("p1").status)
        assertTrue(h.repository.statusCalls.isEmpty())
        assertTrue(h.backend.silentBatches.isEmpty())
        assertEquals(DEFAULT_LIBRARY, h.backend.library)
        assertFalse(h.executor.isRunning)
    }

    @Test
    fun `retry 启动抛异常时状态复原且不漏异常`() = runTest {
        val base = InMemoryCleanupPlanRepository(
            draft(id = "p1", uris = listOf("a", "b"), status = CleanupPlanStatus.CANCELLED, approvedAt = NOW),
        )
        // 协调器自己那次读方案读得出来；执行器启动时的那次读抛异常（磁盘 / 游标损坏），执行器把它原样抛给调用方
        var reads = 0
        val flaky = object : CleanupPlanRepository by base {
            override suspend fun getPlan(planId: String): CleanupPlan? {
                if (planId == "p1" && ++reads == EXECUTOR_READ) error("db read failed")
                return base.getPlan(planId)
            }
        }
        val h = harness(repository = base, decorate = { repo -> check(repo === base); flaky })

        val resumed = h.coordinator.retry("p1")
        settle()

        assertFalse(resumed) // 异常没漏出来，返回 false
        val row = base.plans.getValue("p1")
        // 行回到续跑前的 CANCELLED，批准凭据还在（之后还能再试）；没有东西被回收
        assertEquals(CleanupPlanStatus.CANCELLED, row.status)
        assertEquals(NOW, row.approvedAt)
        assertEquals(listOf("p1" to CleanupPlanStatus.EXECUTING, "p1" to CleanupPlanStatus.CANCELLED), base.statusCalls)
        assertTrue(h.backend.silentBatches.isEmpty())
        assertEquals(DEFAULT_LIBRARY, h.backend.library)
        assertFalse(h.executor.isRunning)
    }

    @Test
    fun `retry 在已有执行时返回 false 且不改方案状态`() = runTest {
        val h = harness(
            repository = InMemoryCleanupPlanRepository(
                draft(id = "p1", uris = listOf("a", "b")),
                draft(id = "p2", uris = listOf("c", "d"), executed = listOf("c"), status = CleanupPlanStatus.CANCELLED, approvedAt = NOW),
            ),
        )
        h.backend.silentAvailable = false
        assertEquals(CleanupApproveResult.Started, h.coordinator.approve("p1"))
        settle()
        assertTrue(h.executor.isRunning)

        assertFalse(h.coordinator.retry("p2"))

        assertEquals(CleanupPlanStatus.CANCELLED, h.repository.plans.getValue("p2").status)
        assertTrue(h.repository.statusCalls.none { call -> call.first == "p2" })
    }

    // ── 批准凭据：作废的草稿永不续跑（删除红线）──

    @Test
    fun `retry 对作废的草稿返回 false 且不碰回收站`() = runTest {
        // 从没批准过的草稿：放弃后也是 CANCELLED——状态分不出「中途停止」与「作废」，只有凭据分得出
        val h = harness(repository = InMemoryCleanupPlanRepository(draft(id = "p1", uris = listOf("a", "b"))))
        h.coordinator.discard("p1")
        assertEquals(CleanupPlanStatus.CANCELLED, h.repository.plans.getValue("p1").status)

        val resumed = h.coordinator.retry("p1")
        settle()

        assertFalse(resumed)
        assertEquals(CleanupPlanStatus.CANCELLED, h.repository.plans.getValue("p1").status)
        // 没被翻成 EXECUTING：状态调用只有放弃那一次
        assertEquals(listOf("p1" to CleanupPlanStatus.CANCELLED), h.repository.statusCalls)
        // 零写操作：静默 / 系统确认都没碰，媒体库原样
        assertTrue(h.backend.silentBatches.isEmpty())
        assertNull(h.controller.pendingRequest.value)
        assertEquals(DEFAULT_LIBRARY, h.backend.library)
        assertFalse(h.executor.isRunning)
    }

    @Test
    fun `retry 输掉执行器竞争后状态复原`() = runTest {
        val base = InMemoryCleanupPlanRepository(
            draft(id = "p1", uris = listOf("a", "b"), status = CleanupPlanStatus.CANCELLED, approvedAt = NOW),
            draft(id = "p2", uris = listOf("c", "d"), status = CleanupPlanStatus.APPROVED, approvedAt = NOW),
        )
        lateinit var executor: CleanupPlanExecutor
        // retry 把 p1 翻成 EXECUTING 的同一瞬间，别的入口抢先让 p2 占住执行器
        val racing = object : CleanupPlanRepository by base {
            override suspend fun updateStatus(planId: String, status: CleanupPlanStatus, completedAt: Long?) {
                base.updateStatus(planId, status, completedAt)
                if (planId == "p1" && status == CleanupPlanStatus.EXECUTING) executor.start("p2")
            }
        }
        val h = harness(repository = base, decorate = { repo -> check(repo === base); racing })
        executor = h.executor
        h.backend.silentAvailable = false // p2 会卡在系统确认，占住单授权通道

        val resumed = h.coordinator.retry("p1")
        settle()

        assertFalse(resumed)
        assertTrue(h.executor.isRunning) // 执行器跑的是 p2
        assertEquals(listOf("c", "d"), h.controller.pendingRequest.value?.uris)
        // p1 回到续跑前的状态，而不是停在「EXECUTING 却没有任何东西在跑」
        assertEquals(CleanupPlanStatus.CANCELLED, base.plans.getValue("p1").status)
        assertEquals(
            listOf("p1" to CleanupPlanStatus.EXECUTING, "p1" to CleanupPlanStatus.CANCELLED),
            base.statusCalls.filter { call -> call.first == "p1" },
        )
        assertTrue(h.backend.silentBatches.isEmpty())
        assertEquals(DEFAULT_LIBRARY, h.backend.library) // a、b 原样在库
    }

    @Test
    fun `approve 盖上批准凭据`() = runTest {
        val h = harness(repository = InMemoryCleanupPlanRepository(draft(id = "p1", uris = listOf("a", "b", "c"))))

        assertEquals(CleanupApproveResult.Started, h.coordinator.approve("p1"))

        // 执行器还没接手：行已是 APPROVED，并带着用户点「批准清理」的钟点
        assertEquals(CleanupPlanStatus.APPROVED, h.repository.plans.getValue("p1").status)
        assertEquals(NOW, h.repository.plans.getValue("p1").approvedAt)
        assertEquals(listOf("p1"), h.repository.approveCalls)

        settle()

        // 执行推进后凭据仍在：续跑与执行器都只认它
        val stored = h.repository.plans.getValue("p1")
        assertEquals(CleanupPlanStatus.COMPLETED, stored.status)
        assertEquals(NOW, stored.approvedAt)
    }

    @Test
    fun `retry 对已批准但未启动的方案续跑`() = runTest {
        // 进程死在「批准」与「启动」之间：用户批准过这份清单，续跑就是把它执行完
        val h = harness(
            repository = InMemoryCleanupPlanRepository(
                draft(id = "p1", uris = listOf("a", "b"), status = CleanupPlanStatus.APPROVED, approvedAt = NOW - 1),
            ),
        )

        assertTrue(h.coordinator.retry("p1"))
        settle()

        val stored = h.repository.plans.getValue("p1")
        assertEquals(CleanupPlanStatus.COMPLETED, stored.status)
        assertEquals(listOf("a", "b"), stored.executedUris)
        assertEquals(listOf(listOf("a", "b")), h.backend.silentBatches)
        assertEquals(NOW - 1, stored.approvedAt) // 续跑不重盖凭据
    }

    @Test
    fun `approve 被执行器拒绝后回到草稿且不可续跑`() = runTest {
        val h = harness(
            repository = InMemoryCleanupPlanRepository(
                draft(id = "busy", uris = listOf("a", "b")),
                draft(id = "p", uris = listOf("c", "d")),
            ),
        )
        h.backend.silentAvailable = false // busy 会卡在系统确认，占住执行器
        assertEquals(CleanupApproveResult.Started, h.coordinator.approve("busy"))
        settle()
        assertTrue(h.executor.isRunning)

        assertEquals(CleanupApproveResult.Rejected(CleanupRejectReason.BUSY), h.coordinator.approve("p"))

        // 没批准成：仍是草稿、没有凭据；续跑与执行器都不认它
        val stored = h.repository.plans.getValue("p")
        assertEquals(CleanupPlanStatus.DRAFT, stored.status)
        assertNull(stored.approvedAt)
        assertFalse(h.coordinator.retry("p"))
        assertFalse(h.executor.start("p"))
        assertEquals(listOf("busy"), h.repository.approveCalls)
        assertEquals(DEFAULT_LIBRARY, h.backend.library) // busy 还在等系统确认，一张都没动；c、d 更没动
    }

    @Test
    fun `approve 输掉执行器后凭据清空，再放弃也不可续跑`() = runTest {
        val base = InMemoryCleanupPlanRepository(
            draft(id = "p", uris = listOf("a", "b")),
            draft(id = "other", uris = listOf("c", "d"), status = CleanupPlanStatus.APPROVED, approvedAt = NOW),
        )
        lateinit var executor: CleanupPlanExecutor
        // 批准落库的同一瞬间，别的入口抢先让另一份方案占住执行器：闸门检查时执行器还空着，start 时已被占
        val racing = object : CleanupPlanRepository by base {
            override suspend fun approve(planId: String, now: Long): Boolean {
                val approved = base.approve(planId, now)
                if (planId == "p") executor.start("other")
                return approved
            }
        }
        val h = harness(repository = base, decorate = { repo -> check(repo === base); racing })
        executor = h.executor
        h.backend.silentAvailable = false // other 会卡在系统确认，占住单授权通道

        assertEquals(CleanupApproveResult.Rejected(CleanupRejectReason.BUSY), h.coordinator.approve("p"))
        settle()

        // 退回草稿的那一笔同时作废了批准凭据：这份清单用户没能批准成
        val reverted = base.plans.getValue("p")
        assertEquals(CleanupPlanStatus.DRAFT, reverted.status)
        assertNull(reverted.approvedAt)
        assertEquals(listOf("p"), base.approveCalls)

        // 占着执行器的那份方案停下，执行器空出来——之后能否续跑只取决于凭据
        h.controller.onTrashResult(ok = false)
        settle()
        assertFalse(h.executor.isRunning)
        h.backend.silentAvailable = true

        // 用户放弃这份草稿：走仅对草稿生效的单语句作废，CANCELLED 且没有凭据 → 续跑被拒，回收站一次都没碰
        h.coordinator.discard("p")
        assertEquals(listOf("p"), base.discardCalls)
        val discarded = base.plans.getValue("p")
        assertEquals(CleanupPlanStatus.CANCELLED, discarded.status)
        assertNull(discarded.approvedAt)

        val resumed = h.coordinator.retry("p")
        settle()

        assertFalse(resumed)
        assertEquals(CleanupPlanStatus.CANCELLED, base.plans.getValue("p").status)
        assertTrue(h.backend.silentBatches.isEmpty())
        assertEquals(DEFAULT_LIBRARY, h.backend.library)
        assertFalse(h.executor.isRunning)
    }

    @Test
    fun `cancel 与 control 转给执行器，未知动作只记日志`() = runTest {
        val h = harness(repository = InMemoryCleanupPlanRepository(draft(id = "p1", uris = listOf("a", "b"))))
        h.backend.silentAvailable = false
        assertEquals(CleanupApproveResult.Started, h.coordinator.approve("p1"))
        settle()
        assertNotNull(h.controller.pendingRequest.value)

        // 等系统确认时「停止」= 撤回请求，已回收的不回滚（这里一张都没动）
        h.coordinator.control(CleanupExecuteTaskAdapter.ACTION_CANCEL, "p1")
        settle()
        assertNull(h.controller.pendingRequest.value)
        assertEquals(CleanupPlanStatus.CANCELLED, h.repository.plans.getValue("p1").status)
        assertEquals(DEFAULT_LIBRARY, h.backend.library) // 一张都没动

        // 未知动作：不抛、不改状态
        h.coordinator.control("bogus", "p1")
        assertEquals(CleanupPlanStatus.CANCELLED, h.repository.plans.getValue("p1").status)

        // 控制口的 retry = 续跑：用户之后开了静默 → 剩余项全部回收
        h.backend.silentAvailable = true
        h.coordinator.control(CleanupExecuteTaskAdapter.ACTION_RETRY, "p1")
        settle()
        val stored = h.repository.plans.getValue("p1")
        assertEquals(CleanupPlanStatus.COMPLETED, stored.status)
        assertEquals(listOf("a", "b"), stored.executedUris)
        assertEquals(setOf("c", "d", "e"), h.backend.library)
    }

    @Test
    fun `openPlan 复用 30 分钟内的草稿否则重新生成`() = runTest {
        var now = NOW
        val h = harness(
            repository = InMemoryCleanupPlanRepository(draft(id = "old")),
            clock = { now },
        )
        // 刚好 30 分钟：仍算「30 分钟内」→ 复用，不重新取数
        now = NOW + CleanupPlanCoordinator.DRAFT_TTL_MS
        assertEquals("old", h.coordinator.openPlan().id)
        assertEquals(0, h.organize.loadCalls)
        assertEquals(CleanupPlanStatus.DRAFT, h.repository.plans.getValue("old").status)

        // 过期 → 重新生成（带当时的钟点），旧草稿作废
        now = NOW + CleanupPlanCoordinator.DRAFT_TTL_MS + 1
        val fresh = h.coordinator.openPlan()
        assertEquals(NEW_PLAN_ID, fresh.id)
        assertEquals(now, fresh.createdAt)
        assertEquals(CleanupPlanStatus.DRAFT, fresh.status)
        assertEquals(CleanupPlanStatus.CANCELLED, h.repository.plans.getValue("old").status)
        assertEquals(1, h.organize.loadCalls)
    }

    @Test
    fun `openPlan 复用草稿时把迟到的保留项移出勾选集`() = runTest {
        val h = harness()
        assertEquals(setOf("b"), h.coordinator.prepareDraft().selectedUris)
        // 开着这份草稿的期间，用户去滑动整理里对 b 点了 KEEP
        h.protections.protections = CleanupProtections(keepSuppressedUris = setOf("b"))

        val opened = h.coordinator.openPlan()

        assertEquals(NEW_PLAN_ID, opened.id) // 仍是同一份草稿
        assertFalse("b" in opened.selectedUris)
        assertFalse("b" in opened.groups.single().selectableUris)
        assertTrue(opened.groups.single().members.first { member -> member.uri == "b" }.mustKeep)
        assertEquals(opened, h.repository.plans.getValue(NEW_PLAN_ID)) // 行也同步更新
        assertEquals(1, h.organize.loadCalls) // 复用分支照旧不重新取数
    }

    @Test
    fun `openPlan 复用草稿时把去重结果里新保留的照片移出勾选集`() = runTest {
        val h = harness()
        assertEquals(setOf("b"), h.coordinator.prepareDraft().selectedUris)
        // 回到首页，在去重结果里把 b 设成了保留项（只进了容器镜像 dedupUserKeptUris，数据源快照里没有它）；
        // 再点「让 AI 整理」复用这份草稿
        h.userKeptUris += "b"

        val opened = h.coordinator.openPlan()

        assertEquals(NEW_PLAN_ID, opened.id) // 仍是同一份草稿
        assertFalse("b" in opened.selectedUris)
        assertFalse("b" in opened.groups.single().selectableUris)
        assertTrue(opened.groups.single().members.first { member -> member.uri == "b" }.mustKeep)
        assertEquals(opened, h.repository.plans.getValue(NEW_PLAN_ID)) // 行也同步更新
        assertEquals(1, h.organize.loadCalls) // 复用分支照旧不重新取数
    }

    @Test
    fun `approve 前把去重结果里新保留的照片移出勾选集`() = runTest {
        // 两张 App 转存都默认勾选；方案生成之后用户在去重结果里把 b 设成了保留项（只进了容器镜像）
        val h = harness(items = listOf(wx("a"), wx("b")))
        val plan = h.coordinator.prepareDraft()
        assertEquals(setOf("a", "b"), plan.selectedUris)
        h.userKeptUris += "b"

        assertEquals(CleanupApproveResult.Started, h.coordinator.approve(plan.id))
        settle()

        // 只有 a 进了回收请求；b 原样在库，已执行集里也没有它
        assertEquals(listOf(listOf("a")), h.backend.silentBatches)
        assertTrue("b" in h.backend.library)
        assertEquals(listOf("a"), h.repository.plans.getValue(NEW_PLAN_ID).executedUris)
        // 行里的 b 已标成必须保留
        val b = h.repository.plans.getValue(NEW_PLAN_ID).groups.single().members.first { member -> member.uri == "b" }
        assertTrue(b.mustKeep)
        assertEquals(CleanupPlanStatus.COMPLETED, h.repository.plans.getValue(NEW_PLAN_ID).status)
    }

    // ── 批准只认用户看过的候选：等锁期间方案被原地重建，没在屏幕上出现过的候选不进执行清单 ──

    @Test
    fun `等锁期间方案被原地重建，批准只执行用户看过的候选`() = runTest {
        // 页面开着草稿（重复组：a 是 keeper、b 勾选）；D5 分析完成 → 原地重建，读完媒体库握着串行锁落笔，
        // 新快照里多了一组 App 转存 d、e（默认勾上）。落笔期间用户点「批准清理」，他看到的是 seen（只有 a、b）
        val base = InMemoryCleanupPlanRepository()
        val lockedReadGate = CompletableDeferred<Unit>()
        val gated = LockedReadGatedRepository(base, NEW_PLAN_ID, lockedReadGate)
        val h = harness(repository = base, decorate = { repo -> check(repo === base); gated })
        val seen = h.coordinator.prepareDraft()
        assertEquals(setOf("b"), seen.selectedUris)
        // 分析完成后媒体库里多了 d、e：只有重建会读到
        h.organize.items = DUPLICATES + listOf(wx("d"), wx("e"))

        val rebuildJob = launch { h.coordinator.rebuild(seen) }
        settle()
        assertEquals(2, h.organize.loadCalls) // 生成草稿一次 + 重建读完媒体库一次；重建握着串行锁、卡在锁内重读上，还没写

        var result: CleanupApproveResult? = null
        val approveJob = launch { result = h.coordinator.approve(seen.id, seen) }
        settle()
        assertTrue(base.approveCalls.isEmpty()) // 批准在等锁

        lockedReadGate.complete(Unit)
        settle()
        rebuildJob.join()
        approveJob.join()

        assertEquals(CleanupApproveResult.Started, result)
        val row = base.plans.getValue(NEW_PLAN_ID)
        // 只执行用户看过的候选 b；重建并进来的 d、e 他没看过，不进执行清单，原样在库
        assertEquals(setOf("b"), row.selectedUris)
        assertEquals(listOf("b"), row.executedUris)
        assertEquals(listOf(listOf("b")), h.backend.silentBatches)
        assertTrue(h.backend.library.containsAll(setOf("d", "e")))
        assertEquals(CleanupPlanStatus.COMPLETED, row.status)
    }

    @Test
    fun `approve 不传 seen 时按行里的勾选集`() = runTest {
        // 没有页面快照可给的调用方（seen = null）：按行里的勾选集批准，不做限制——重建并进来的 d、e 照样执行
        val h = harness()
        val plan = h.coordinator.prepareDraft()
        h.organize.items = DUPLICATES + listOf(wx("d"), wx("e"))
        val rebuilt = h.coordinator.rebuild(plan)
        assertNotNull(rebuilt)
        assertEquals(setOf("b", "d", "e"), rebuilt?.selectedUris)

        assertEquals(CleanupApproveResult.Started, h.coordinator.approve(plan.id))
        settle()

        val row = h.repository.plans.getValue(NEW_PLAN_ID)
        assertEquals(setOf("b", "d", "e"), row.executedUris.toSet())
        assertEquals(setOf("a", "c"), h.backend.library)
        assertEquals(CleanupPlanStatus.COMPLETED, row.status)
    }

    @Test
    fun `openPlan 每个范围各留一份草稿，整份与单类互不顶替`() = runTest {
        // 用户 2026-11-29：点哪行就进只含这一类的方案页；各范围的草稿各留一份（「各留一份」）
        val h = harness(
            repository = InMemoryCleanupPlanRepository(
                draft(id = "full"),
                draft(id = "exact").copy(scopeCategory = CleanupCategory.EXACT_DUP),
            ),
            clock = { NOW },
        )
        // 点某一条建议行（App 转存）：生成只含这一类的方案；整份与别的类的草稿原样保留，勾选不丢
        val scoped = h.coordinator.openPlan(category = CleanupCategory.APP_NOISE)
        assertEquals(NEW_PLAN_ID, scoped.id)
        assertEquals(CleanupCategory.APP_NOISE, scoped.scopeCategory)
        assertTrue(scoped.groups.all { group -> group.category == CleanupCategory.APP_NOISE })
        assertEquals(CleanupPlanStatus.DRAFT, h.repository.plans.getValue("full").status)
        assertEquals(CleanupPlanStatus.DRAFT, h.repository.plans.getValue("exact").status)
        assertEquals(1, h.organize.loadCalls)

        // 每个范围再点 → 各自复用各自的草稿，不重新取数
        assertEquals(NEW_PLAN_ID, h.coordinator.openPlan(category = CleanupCategory.APP_NOISE).id)
        assertEquals("full", h.coordinator.openPlan().id)
        assertEquals("exact", h.coordinator.openPlan(category = CleanupCategory.EXACT_DUP).id)
        assertEquals(1, h.organize.loadCalls)
    }

    @Test
    fun `prepareDraft 只作废同范围的其它草稿`() = runTest {
        val h = harness(
            repository = InMemoryCleanupPlanRepository(
                draft(id = "full"),
                draft(id = "stale").copy(scopeCategory = CleanupCategory.STALE_SCREENSHOT),
            ),
        )
        val fresh = h.coordinator.prepareDraft(category = CleanupCategory.STALE_SCREENSHOT)
        assertEquals(NEW_PLAN_ID, fresh.id)
        assertEquals(CleanupPlanStatus.CANCELLED, h.repository.plans.getValue("stale").status)
        assertEquals(CleanupPlanStatus.DRAFT, h.repository.plans.getValue("full").status)
    }

    @Test
    fun `openPlan 对非草稿的未终态方案与空库都重新生成并把保留项带过去`() = runTest {
        val h = harness(
            repository = InMemoryCleanupPlanRepository(
                draft(id = "running", status = CleanupPlanStatus.EXECUTING, approvedAt = NOW),
            ),
        )
        val regenerated = h.coordinator.openPlan(userKeptUris = setOf("b"))
        assertEquals(NEW_PLAN_ID, regenerated.id)
        assertTrue(regenerated.selectedUris.isEmpty()) // userKeptUris 透传给 prepareDraft
        assertEquals(CleanupPlanStatus.EXECUTING, h.repository.plans.getValue("running").status) // 不作废执行中的

        val empty = harness()
        assertEquals(NEW_PLAN_ID, empty.coordinator.openPlan().id)
        assertEquals(1, empty.organize.loadCalls)
    }

    @Test
    fun `openPlan 传入快照时不再加载媒体库`() = runTest {
        // 仓库给的是空库：方案若来自仓库就一定没有成员——有成员只能来自快照
        val snapshot = listOf(wx("hub1"), wx("hub2"), wx("hub3"))
        val h = harness(items = emptyList())

        val plan = h.coordinator.openPlan(itemsSnapshot = snapshot)

        assertEquals(NEW_PLAN_ID, plan.id)
        assertEquals(
            setOf("hub1", "hub2", "hub3"),
            plan.groups.flatMap { group -> group.members }.map { member -> member.uri }.toSet(),
        )
        assertEquals(0, h.organize.loadCalls)
        assertEquals(plan, h.repository.plans.getValue(NEW_PLAN_ID))
        // 生成草稿零写操作：没碰媒体库
        assertTrue(h.backend.silentBatches.isEmpty())
        assertEquals(DEFAULT_LIBRARY, h.backend.library)

        // 复用草稿的分支不看快照：30 分钟内已有同范围草稿就直接返回它，同样不取数
        val reused = harness(repository = InMemoryCleanupPlanRepository(draft(id = "old")))
        assertEquals("old", reused.coordinator.openPlan(itemsSnapshot = snapshot).id)
        assertEquals(0, reused.organize.loadCalls)
    }

    @Test
    fun `openPlan 不传快照时回退自己加载`() = runTest {
        val h = harness()
        val plan = h.coordinator.openPlan()
        assertEquals(NEW_PLAN_ID, plan.id)
        assertEquals(setOf("b"), plan.selectedUris) // 方案来自仓库的 DUPLICATES（a=30 是 keeper，b=10 默认勾选）
        assertEquals(1, h.organize.loadCalls)

        // 显式传 null 同样回退
        val explicit = harness()
        assertEquals(setOf("b"), explicit.coordinator.openPlan(itemsSnapshot = null).selectedUris)
        assertEquals(1, explicit.organize.loadCalls)
    }

    // ── D5 无快照冷启动：生成 / 复用草稿前先起后台去重分析；分析完成后原地重建草稿 ──

    @Test
    fun `生成草稿前去重结果过旧则触发钩子`() = runTest {
        // 钩子被调用那一刻记下媒体库的读取次数：0 = 还没取数就先调了钩子（先起后台分析，再算方案）
        val loadCallsWhenHooked = mutableListOf<Int>()
        lateinit var organize: FakeOrganizeRepository
        val hook = CleanupDedupHook { loadCallsWhenHooked += organize.loadCalls; true }
        val h = harness(dedupHook = hook)
        organize = h.organize

        val plan = h.coordinator.prepareDraft()

        assertEquals(listOf(0), loadCallsWhenHooked)
        assertEquals(NEW_PLAN_ID, plan.id) // 钩子不影响方案照常即时生成
        assertEquals(1, h.organize.loadCalls)
        assertTrue(h.backend.silentBatches.isEmpty()) // 零写操作
    }

    @Test
    fun `复用 30 分钟内的草稿同样触发钩子`() = runTest {
        var calls = 0
        val h = harness(
            repository = InMemoryCleanupPlanRepository(draft(id = "old")),
            dedupHook = CleanupDedupHook { calls++; true },
        )

        assertEquals("old", h.coordinator.openPlan().id)

        assertEquals(1, calls)
        assertEquals(0, h.organize.loadCalls) // 复用分支照旧不取数
    }

    @Test
    fun `rebuild 保持 id、刷新 createdAt、带上用户改过的勾选并落库`() = runTest {
        var now = NOW
        // 旧草稿 a/b/c 可选、默认勾 a/b；用户取消 a、加选 c
        val edited = draft(id = "p1", uris = listOf("a", "b", "c"), selected = setOf("a", "b"))
            .let { plan -> CleanupPlanOps.toggleMember(CleanupPlanOps.toggleMember(plan, "a"), "c") }
        assertEquals(setOf("b", "c"), edited.selectedUris)
        // 新快照（去重分析并进来之后的媒体库）：a/b/d 默认勾，c 只列出
        val h = harness(
            repository = InMemoryCleanupPlanRepository(edited),
            items = listOf(wx("a"), wx("b"), wx("d"), big("c")),
            clock = { now },
        )
        now = NOW + REBUILT_AT_OFFSET

        val refreshed = h.coordinator.rebuild(edited)

        assertNotNull(refreshed)
        // 同一个 id，createdAt 取现在
        assertEquals("p1", refreshed?.id)
        assertEquals(now, refreshed?.createdAt)
        // 取消的 a 仍不勾、加选的 c 仍勾、新候选 d 按默认勾上
        assertEquals(setOf("b", "c", "d"), refreshed?.selectedUris)
        assertEquals(CleanupPlanStatus.DRAFT, refreshed?.status)
        assertNull(refreshed?.approvedAt)
        // 落库：行与返回值一致，createdAt 也一起刷新（否则方案页会一直提示「分析有了新结果」）
        assertEquals(refreshed, h.repository.plans.getValue("p1"))
        assertEquals(now, h.repository.plans.getValue("p1").createdAt)
        // 明细确实来自当前媒体库快照
        val memberUris = refreshed?.groups?.flatMap { group -> group.members }?.map { member -> member.uri }?.toSet()
        assertEquals(setOf("a", "b", "c", "d"), memberUris)
        assertEquals(1, h.organize.loadCalls)
        assertTrue(h.backend.silentBatches.isEmpty()) // 重建草稿零写操作
        assertTrue(h.repository.statusCalls.isEmpty()) // 不碰状态
    }

    @Test
    fun `rebuild 让单类方案仍只含这一类`() = runTest {
        // 整理首页点建议行进来的单类方案：重建后范围原样带过去，绝不含别的类目（big 是大文件类）
        val scoped = draft(id = "scoped").copy(scopeCategory = CleanupCategory.APP_NOISE)
        val h = harness(repository = InMemoryCleanupPlanRepository(scoped), items = listOf(wx("a"), big("b")))

        val refreshed = h.coordinator.rebuild(scoped)

        assertNotNull(refreshed)
        assertEquals(CleanupCategory.APP_NOISE, refreshed?.scopeCategory)
        assertEquals(listOf(CleanupCategory.APP_NOISE), refreshed?.groups?.map { group -> group.category })
        assertEquals(setOf("a"), refreshed?.selectedUris)
    }

    @Test
    fun `rebuild 对非草稿返回 null 且不写库`() = runTest {
        val running = draft(id = "run", status = CleanupPlanStatus.EXECUTING, approvedAt = NOW)
        val h = harness(repository = InMemoryCleanupPlanRepository(running), items = listOf(wx("a")))

        assertNull(h.coordinator.rebuild(running))
        assertNull(h.coordinator.rebuild(draft(id = "missing"))) // 行不存在

        assertEquals(running, h.repository.plans.getValue("run")) // 整行原样
        assertEquals(0, h.organize.loadCalls) // 不是草稿：连媒体库都不读
        assertTrue(h.repository.statusCalls.isEmpty())
        assertTrue(h.backend.silentBatches.isEmpty())
    }

    @Test
    fun `rebuild 从注入的读取口取去重结果里的用户保留项`() = runTest {
        // 旧草稿 a、b 都可选且都勾着（生成时去重结果页还没打开过）；之后用户在去重结果里把 b 设成了保留项。
        // 原地重建由应用级观察者触发，它没有界面 VM 可问——保留项只能从协调器注入的读取口拿
        val h = harness(
            repository = InMemoryCleanupPlanRepository(draft(id = "p1")),
            userKeptUris = { setOf("b") },
        )

        val refreshed = h.coordinator.rebuild(h.repository.plans.getValue("p1"))

        assertNotNull(refreshed)
        val group = refreshed!!.groups.single()
        assertTrue(group.members.first { member -> member.uri == "b" }.mustKeep)
        assertFalse("b" in group.selectableUris)
        assertTrue(refreshed.selectedUris.isEmpty()) // 旧勾选里的 b 带不进来
        assertEquals(refreshed, h.repository.plans.getValue("p1"))
    }

    @Test
    fun `rebuild 读媒体库期间落下的取消勾选不被冲掉`() = runTest {
        // 旧草稿 a、b 都勾着；重建要读媒体库（a=30 是 keeper、b 默认勾选）。读媒体库在串行锁外（大库 1–3 s），
        // 读的期间用户取消了 b——这笔改动不等重建、立刻落库；重建读完在锁内重读行，把它带上
        val h = harness(repository = InMemoryCleanupPlanRepository(draft(id = "p1")))
        val gate = CompletableDeferred<Unit>()
        h.organize.loadGate = gate
        val rebuildJob = launch { h.coordinator.rebuild(h.repository.plans.getValue("p1")) }
        settle()
        assertEquals(1, h.organize.loadCalls) // 重建卡在 loadItems 上
        assertEquals(setOf("a", "b"), h.repository.plans.getValue("p1").selectedUris) // 还没写

        val editJob = launch { h.coordinator.editDraft("p1") { plan -> CleanupPlanOps.toggleMember(plan, "b") } }
        settle()
        assertEquals(setOf("a"), h.repository.plans.getValue("p1").selectedUris) // 不等重建：取消已经落库

        gate.complete(Unit)
        settle()
        rebuildJob.join()
        editJob.join()

        val row = h.repository.plans.getValue("p1")
        // 重建确实落了（明细换成重复组）；用户取消的 b 不在勾选集里——重建在锁内重读到的是取消之后的行
        assertEquals(CleanupCategory.EXACT_DUP, row.groups.single().category)
        assertTrue(row.selectedUris.isEmpty())
        assertEquals(1, h.organize.loadCalls)
        assertTrue(h.repository.statusCalls.isEmpty())
    }

    @Test
    fun `rebuild 读媒体库期间方案被批准则放弃重建`() = runTest {
        // 重建读媒体库（锁外）期间用户批准了这份草稿：批准的是他看到的那份清单（截图组 a、b），照常启动；
        // 重建读完在锁内重读到行已不是草稿 → 放弃，不把明细换成重建结果
        val h = harness(repository = InMemoryCleanupPlanRepository(draft(id = "p1")))
        h.backend.silentAvailable = false // 批准后卡在系统确认，行停在 EXECUTING 便于观察
        val before = h.repository.plans.getValue("p1")
        val gate = CompletableDeferred<Unit>()
        h.organize.loadGate = gate
        var rebuilt: CleanupPlan? = before
        val rebuildJob = launch { rebuilt = h.coordinator.rebuild(before) }
        settle()
        assertEquals(1, h.organize.loadCalls)

        var approved: CleanupApproveResult? = null
        val approveJob = launch { approved = h.coordinator.approve("p1") }
        settle()
        assertEquals(CleanupApproveResult.Started, approved) // 批准不等重建
        assertEquals(CleanupPlanStatus.EXECUTING, h.repository.plans.getValue("p1").status)
        assertEquals(listOf("a", "b"), h.controller.pendingRequest.value?.uris) // 用户看到的那份清单

        gate.complete(Unit)
        settle()
        rebuildJob.join()
        approveJob.join()

        assertNull(rebuilt) // 重建放弃
        val row = h.repository.plans.getValue("p1")
        assertEquals(CleanupPlanStatus.EXECUTING, row.status)
        assertEquals(NOW, row.approvedAt)
        assertEquals(before.groups, row.groups) // 明细没被重写成重建结果（重复组）
        assertEquals(setOf("a", "b"), row.selectedUris)
        assertTrue(h.backend.silentBatches.isEmpty()) // 还在等系统确认，一张都没动
    }

    @Test
    fun `openPlan 复用草稿时在锁内重读，不冲掉等锁期间的原地重建`() = runTest {
        // 旧草稿 a、b 都勾着（截图单组）；D5 重建读完媒体库，正握着串行锁做「重读 → 带上勾选 → 落库」，这期间首页点
        // 「让 AI 整理」复用这份草稿：openPlan 在锁外读到的是重建前的旧行——不能拿它去补保护信号再整份写回，
        // 否则重建并进来的重复组被冲掉。重建的锁内重读挂在闸门上，让它握着锁
        var now = NOW
        val base = InMemoryCleanupPlanRepository(draft(id = "p1"))
        val lockedReadGate = CompletableDeferred<Unit>()
        val gated = LockedReadGatedRepository(base, "p1", lockedReadGate)
        val h = harness(repository = base, clock = { now }, decorate = { repo -> check(repo === base); gated })
        // 重建在草稿生成 5 s 后开始：createdAt 取重建开始那一刻（读媒体库之前），仍在 30 分钟保鲜期内
        now = NOW + REBUILT_AT_OFFSET
        val rebuildJob = launch { h.coordinator.rebuild(base.plans.getValue("p1")) }
        settle()
        assertEquals(1, h.organize.loadCalls) // 媒体库已读完；重建握着串行锁、卡在锁内重读上，还没写
        assertEquals(setOf("a", "b"), base.plans.getValue("p1").selectedUris) // 还没写

        // 等锁期间冒出的保护信号：复用草稿要按现在的信号补一次（有变化才落库——正是这一笔会冲掉重建结果）
        h.protections.protections = CleanupProtections(keepSuppressedUris = setOf("a"))
        var opened: CleanupPlan? = null
        val openJob = launch { opened = h.coordinator.openPlan() }
        settle()
        assertEquals(setOf("a", "b"), base.plans.getValue("p1").selectedUris) // openPlan 在等锁

        lockedReadGate.complete(Unit)
        settle()
        rebuildJob.join()
        openJob.join()

        val row = base.plans.getValue("p1")
        // 行是重建后的方案：明细换成了重复组（a=30 是 keeper、b 默认勾选），生成时间取重建那一刻
        assertEquals(CleanupCategory.EXACT_DUP, row.groups.single().category)
        assertEquals(setOf("a", "b"), row.groups.single().members.map { member -> member.uri }.toSet())
        assertEquals(NOW + REBUILT_AT_OFFSET, row.createdAt)
        assertEquals(CleanupPlanStatus.DRAFT, row.status)
        // 返回给首页的是同一份重建后的行（补保护信号落在它上面），不是锁外读到的旧草稿
        assertEquals(row, opened)
        assertEquals(1, h.organize.loadCalls) // 复用分支照旧不重新取数
        assertTrue(h.backend.silentBatches.isEmpty()) // 零写操作
    }

    @Test
    fun `openPlan 等锁期间草稿已被放弃则重新生成`() = runTest {
        // 等锁期间（D5 重建正握着锁落笔）这份草稿被用户放弃（或被批准）：锁内重读到它已不是草稿，按重新生成处理，
        // 而不是把一份 CANCELLED 的行当草稿返回。重建的锁内重读挂在闸门上，让它握着锁
        val base = InMemoryCleanupPlanRepository(draft(id = "p1"))
        val lockedReadGate = CompletableDeferred<Unit>()
        val gated = LockedReadGatedRepository(base, "p1", lockedReadGate)
        val h = harness(repository = base, decorate = { repo -> check(repo === base); gated })
        val rebuildJob = launch { h.coordinator.rebuild(base.plans.getValue("p1")) }
        settle()
        var opened: CleanupPlan? = null
        val openJob = launch { opened = h.coordinator.openPlan() }
        settle()
        h.coordinator.discard("p1") // 等锁期间用户放弃了它（discard 不经串行锁）
        assertEquals(CleanupPlanStatus.CANCELLED, base.plans.getValue("p1").status)

        lockedReadGate.complete(Unit)
        settle()
        rebuildJob.join()
        openJob.join()

        assertEquals(NEW_PLAN_ID, opened?.id)
        assertEquals(CleanupPlanStatus.DRAFT, opened?.status)
        assertEquals(CleanupPlanStatus.CANCELLED, base.plans.getValue("p1").status)
        assertNull(base.plans.getValue("p1").approvedAt)
    }

    @Test
    fun `openPlan 等锁期间草稿已被放弃，重新生成读媒体库时不占着串行锁`() = runTest {
        // 同上：等锁期间草稿被放弃 → 锁内重读到它已不是草稿 → 重新生成。重新生成要读媒体库（大库 1–3 s），这一段不在锁里：
        // 别的范围的方案改勾选不必排在这一个重新生成后面，界面上没有任何反馈。别的方案取单类范围（整份方案重新生成时
        // 不会作废它）
        val base = InMemoryCleanupPlanRepository(
            draft(id = "p1"),
            draft(id = "scoped").copy(scopeCategory = CleanupCategory.APP_NOISE),
        )
        val lockedReadGate = CompletableDeferred<Unit>()
        val gated = LockedReadGatedRepository(base, "p1", lockedReadGate)
        val h = harness(repository = base, decorate = { repo -> check(repo === base); gated })
        val rebuildJob = launch { h.coordinator.rebuild(base.plans.getValue("p1")) }
        settle()
        var opened: CleanupPlan? = null
        val openJob = launch { opened = h.coordinator.openPlan() }
        settle()
        h.coordinator.discard("p1") // 等锁期间用户放弃了它（discard 不经串行锁）
        // 接下来重新生成要读媒体库：挂在闸门上（大库冷读）
        val loadGate = CompletableDeferred<Unit>()
        h.organize.loadGate = loadGate

        lockedReadGate.complete(Unit)
        settle()
        rebuildJob.join()
        assertEquals(2, h.organize.loadCalls) // 重建读完一次；重新生成正挂在第二次读上
        assertEquals("openPlan 还没返回", null, opened)

        // 重新生成还在读媒体库：别的方案改勾选不必等它
        val editJob = launch { h.coordinator.editDraft("scoped") { plan -> CleanupPlanOps.toggleMember(plan, "a") } }
        settle()
        assertTrue("改勾选不等重新生成", editJob.isCompleted)
        assertEquals(setOf("b"), base.plans.getValue("scoped").selectedUris)

        loadGate.complete(Unit)
        settle()
        openJob.join()
        editJob.join()

        assertEquals(NEW_PLAN_ID, opened?.id)
        assertEquals(CleanupPlanStatus.DRAFT, opened?.status)
        assertEquals(CleanupPlanStatus.CANCELLED, base.plans.getValue("p1").status)
        assertNull(base.plans.getValue("p1").approvedAt)
        assertEquals(CleanupPlanStatus.DRAFT, base.plans.getValue("scoped").status)
        assertEquals(setOf("b"), base.plans.getValue("scoped").selectedUris)
    }

    @Test
    fun `editDraft 只在草稿态落库、变换返回同一实例不写`() = runTest {
        val base = InMemoryCleanupPlanRepository(
            draft(id = "d"),
            draft(id = "run", status = CleanupPlanStatus.EXECUTING, approvedAt = NOW),
        )
        var saves = 0
        val counting = object : CleanupPlanRepository by base {
            override suspend fun save(plan: CleanupPlan) {
                saves++
                base.save(plan)
            }
        }
        val h = harness(repository = base, decorate = { repo -> check(repo === base); counting })
        val clear: (CleanupPlan) -> CleanupPlan = { plan -> plan.copy(selectedUris = emptySet()) }

        h.coordinator.editDraft("d", clear)
        h.coordinator.editDraft("run", clear) // 非草稿：不写
        h.coordinator.editDraft("d") { plan -> plan } // 变换返回同一实例：不写
        h.coordinator.editDraft("missing", clear) // 行不存在：不写

        assertTrue(base.plans.getValue("d").selectedUris.isEmpty())
        assertEquals(setOf("a", "b"), base.plans.getValue("run").selectedUris)
        assertEquals(1, saves)
        assertTrue(base.statusCalls.isEmpty()) // 改勾选不碰状态
    }

    @Test
    fun `silentTrashAvailable 跟随后端，observePlan 透传仓库流`() = runTest {
        val h = harness(repository = InMemoryCleanupPlanRepository(draft(id = "d")))
        assertTrue(h.coordinator.silentTrashAvailable())
        h.backend.silentAvailable = false
        assertFalse(h.coordinator.silentTrashAvailable())

        assertEquals(h.repository.plans.getValue("d"), h.coordinator.observePlan("d").first())
        assertNull(h.coordinator.observePlan("missing").first())
    }

    companion object {
        /** rebuild 测试里「去重分析完成」相对草稿生成时刻的偏移（毫秒）。 */
        private const val REBUILT_AT_OFFSET = 5_000L

        /** 别的入口批准旧草稿时盖的凭据时刻（与 NOW 不同，好断言凭据没被动过）。 */
        private const val APPROVED_AT = 5L

        /** retry 流程里执行器启动时那次 getPlan 是对该方案的第几次读取（第 1 次是协调器自己）。 */
        private const val EXECUTOR_READ = 2

        /**
         * rebuild 流程里锁内重读是对该方案的第几次 getPlan（第 1 次在锁外、读媒体库之前）；
         * 把这一次挂在闸门上 = 重建握着串行锁、还没落笔。
         */
        private const val REBUILD_LOCKED_READ = 2
    }
}
