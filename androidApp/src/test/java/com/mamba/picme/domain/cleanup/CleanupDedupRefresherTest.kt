package com.mamba.picme.domain.cleanup

import com.mamba.picme.domain.organize.CleanupProtections
import com.mamba.picme.domain.organize.OrganizeItem
import com.mamba.picme.domain.repository.BackfillBatchResult
import com.mamba.picme.domain.repository.OrganizeRepository
import com.mamba.picme.domain.trash.TrashSessionController
import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * D5 无快照冷启动：去重结果过旧且没在跑 → 触发后台分析；分析完成后原地更新保鲜期内的草稿并回联。
 * 观察者跑在 backgroundScope（= 无异常处理器的应用级作用域）：回联抛异常若漏出去，runTest 会在收尾时报错。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CleanupDedupRefresherTest {

    /** 信号替身：两个状态量由测试直接驱动。 */
    private class FakeSignals : DedupSignalsSource {
        val completed = MutableStateFlow<Long?>(null)
        val running = MutableStateFlow(false)
        override val lastCompletedAt: Flow<Long?> = completed
        override val scanning: Flow<Boolean> = running
    }

    /** 整理仓库替身：loadItems 返回固定快照。 */
    private class FakeOrganizeRepository(private val items: List<OrganizeItem>) : OrganizeRepository {
        override fun observeItems(): Flow<List<OrganizeItem>> = flowOf(items)

        override suspend fun loadItems(): List<OrganizeItem> = items

        override suspend fun backfillQualitySignals(batchLimit: Int, excludeUris: Set<String>) =
            BackfillBatchResult(attempted = 0, written = 0)
    }

    /** 保护信号源替身：无保护。 */
    private class FakeProtectionSource : CleanupProtectionSource {
        override fun observeProtections(): Flow<CleanupProtections> = flowOf(CleanupProtections.NONE)

        override suspend fun snapshot(): CleanupProtections = CleanupProtections.NONE
    }

    /** 一次测试的全部替身与产物；[starts] = 后台分析被触发的次数。 */
    private class Harness(
        val repository: InMemoryCleanupPlanRepository,
        val refresher: CleanupDedupRefresher,
        val starts: () -> Int,
    )

    // 协调器的重建跑在 StandardTestDispatcher 上；执行器 / consent 控制器只是构造出来占位，测试里从不执行。
    private fun TestScope.harness(
        repository: InMemoryCleanupPlanRepository = InMemoryCleanupPlanRepository(),
        signals: DedupSignalsSource = FakeSignals(),
        items: List<OrganizeItem> = DUPLICATES,
        clock: () -> Long = { NOW },
    ): Harness {
        val backend = FakeCleanupTrashBackend(DEFAULT_LIBRARY.toMutableSet())
        val dispatcher = StandardTestDispatcher(testScheduler)
        val controller = TrashSessionController(backend.consentView, backgroundScope, dispatcher)
        val executor = CleanupPlanExecutor(
            plans = repository,
            backend = backend,
            consent = controller,
            ioDispatcher = dispatcher,
            scope = backgroundScope,
            clock = clock,
        )
        val coordinator = CleanupPlanCoordinator(
            plans = repository,
            organizeRepository = FakeOrganizeRepository(items),
            protectionSource = FakeProtectionSource(),
            executor = executor,
            silentTrash = { true },
            supported = { true },
            ioDispatcher = dispatcher,
            clock = clock,
        )
        var starts = 0
        val refresher = CleanupDedupRefresher(
            coordinator = coordinator,
            plans = repository,
            signals = signals,
            startAnalysis = { starts++ },
            clock = clock,
        )
        return Harness(repository, refresher) { starts }
    }

    /** 起观察者并让订阅就位（drop(1) 丢掉启动时的首个值）；回联收到的方案进 [refreshed]。 */
    private fun TestScope.watch(h: Harness, refreshed: MutableList<CleanupPlan>) {
        h.refresher.start(backgroundScope) { plan -> refreshed += plan }
        settle()
    }

    /** 排空调度器：backgroundScope 里的收集协程要先推进 1ms 才会订阅。 */
    private fun TestScope.settle() {
        advanceTimeBy(1)
        advanceUntilIdle()
    }

    // ── 生成草稿前的钩子 ──

    @Test
    fun `结果新鲜时不触发`() = runTest {
        val signals = FakeSignals()
        val h = harness(signals = signals)
        signals.completed.value = NOW - DedupCoverageRules.STALE_MS + 1 // 24h 内完成过

        assertFalse(h.refresher.ensureAnalysis())

        assertEquals(0, h.starts())
    }

    @Test
    fun `结果过旧且没在跑时触发一次；已在跑时不重复触发`() = runTest {
        val signals = FakeSignals()
        val h = harness(signals = signals)

        // 从没分析过、也没在跑 → 触发后台分析
        assertTrue(h.refresher.ensureAnalysis())
        assertEquals(1, h.starts())

        // 上一笔触发之后分析已经在跑 → 不重复触发
        signals.running.value = true
        assertFalse(h.refresher.ensureAnalysis())
        assertEquals(1, h.starts())

        // 这轮被取消 / 失败后停了、结果依旧过旧 → 再触发
        signals.running.value = false
        assertTrue(h.refresher.ensureAnalysis())
        assertEquals(2, h.starts())
    }

    // ── 方案页横幅的实时覆盖状态 ──

    @Test
    fun `observeCoverage 随信号变化`() = runTest {
        val signals = FakeSignals()
        val h = harness(signals = signals)
        val plan = draft(id = "p1") // createdAt = NOW
        signals.completed.value = NOW - 1
        assertEquals(DedupCoverage.Fresh, h.refresher.observeCoverage(plan).first())

        // 方案生成之后分析出了新结果
        signals.completed.value = NOW + 1
        assertEquals(DedupCoverage.Updatable, h.refresher.observeCoverage(plan).first())

        // 结果被清掉（任务历史被修剪）且没在跑 → 过期
        signals.completed.value = null
        assertEquals(DedupCoverage.Stale, h.refresher.observeCoverage(plan).first())
    }

    // ── 分析完成后的更新与回联观察者 ──

    @Test
    fun `分析完成后更新 30 分钟内的草稿并回联`() = runTest {
        val signals = FakeSignals()
        val before = draft(id = "p1", uris = listOf("x", "y"))
        val h = harness(repository = InMemoryCleanupPlanRepository(before), signals = signals)
        val refreshed = mutableListOf<CleanupPlan>()
        watch(h, refreshed)
        assertTrue(refreshed.isEmpty()) // 启动时的首个值不触发

        signals.completed.value = NOW + 1 // 这次分析完成晚于草稿
        settle()

        val plan = refreshed.single()
        assertEquals("p1", plan.id) // 同一个 id
        assertEquals(plan, h.repository.plans.getValue("p1")) // 已落库
        // 明细换成当前快照（DUPLICATES：a 是 keeper、b 默认勾选）；旧草稿里的 x / y 已不在媒体库，带不进来
        assertEquals(setOf("b"), plan.selectedUris)
        assertEquals(CleanupPlanStatus.DRAFT, plan.status)
    }

    @Test
    fun `完成时间不晚于草稿时不更新`() = runTest {
        val signals = FakeSignals()
        val before = draft(id = "p1")
        val h = harness(repository = InMemoryCleanupPlanRepository(before), signals = signals)
        val refreshed = mutableListOf<CleanupPlan>()
        watch(h, refreshed)

        signals.completed.value = NOW // 恰好等于草稿生成时刻：不算晚于
        settle()
        signals.completed.value = NOW - 1 // 早于草稿：生成时已经有这个结果了
        settle()

        assertTrue(refreshed.isEmpty())
        assertEquals(before, h.repository.plans.getValue("p1"))
    }

    @Test
    fun `草稿超过 30 分钟不更新`() = runTest {
        val signals = FakeSignals()
        var now = NOW
        val before = draft(id = "p1")
        val h = harness(repository = InMemoryCleanupPlanRepository(before), signals = signals, clock = { now })
        val refreshed = mutableListOf<CleanupPlan>()
        watch(h, refreshed)

        // 恰好 30 分钟：仍在保鲜期内 → 更新
        now = NOW + CleanupPlanCoordinator.DRAFT_TTL_MS
        signals.completed.value = now
        settle()
        assertEquals(1, refreshed.size)

        // 草稿的 createdAt 已是上一轮的 now；再过 30 分钟零 1ms → 过期草稿不动
        now += CleanupPlanCoordinator.DRAFT_TTL_MS + 1
        signals.completed.value = now
        settle()
        assertEquals(1, refreshed.size)
        assertEquals(NOW + CleanupPlanCoordinator.DRAFT_TTL_MS, h.repository.plans.getValue("p1").createdAt)
    }

    @Test
    fun `没有草稿不更新`() = runTest {
        val signals = FakeSignals()
        val h = harness(signals = signals)
        val refreshed = mutableListOf<CleanupPlan>()
        watch(h, refreshed)

        signals.completed.value = NOW + 1
        settle()

        assertTrue(refreshed.isEmpty())
        assertEquals(0, h.starts()) // 观察者只做更新与回联，不触发分析
    }

    @Test
    fun `回联抛异常不炸观察者`() = runTest {
        val signals = FakeSignals()
        val h = harness(repository = InMemoryCleanupPlanRepository(draft(id = "p1")), signals = signals)
        val refreshed = mutableListOf<CleanupPlan>()
        var attempts = 0
        val watcher = h.refresher.start(backgroundScope) { plan ->
            attempts++
            // 回联写会话失败（如数据库异常）
            if (attempts == 1) throw IOException("publish failed")
            refreshed += plan
        }
        settle()

        signals.completed.value = NOW + 1
        settle()

        // 回联抛了：观察者仍在，草稿本身已重建（抛的是回联那一步）
        assertEquals(1, attempts)
        assertTrue(refreshed.isEmpty())
        assertTrue(watcher.isActive)
        assertEquals(setOf("b"), h.repository.plans.getValue("p1").selectedUris)

        // 后续的完成照常处理
        signals.completed.value = NOW + 2
        settle()
        assertEquals(2, attempts)
        assertEquals(listOf("p1"), refreshed.map { plan -> plan.id })
        assertTrue(watcher.isActive)
    }

    @Test
    fun `启动时的首个值不触发更新`() = runTest {
        val signals = FakeSignals()
        val before = draft(id = "p1")
        val h = harness(repository = InMemoryCleanupPlanRepository(before), signals = signals)
        signals.completed.value = NOW - 100 // 启动前就有的历史完成记录
        val refreshed = mutableListOf<CleanupPlan>()
        watch(h, refreshed)

        // 历史记录不该把刚生成的草稿重建成「方案已更新」
        assertTrue(refreshed.isEmpty())
        assertEquals(before, h.repository.plans.getValue("p1"))

        // 之后的一次完成才触发
        signals.completed.value = NOW + 1
        settle()
        assertEquals(listOf("p1"), refreshed.map { plan -> plan.id })
    }

    @Test
    fun `每个范围的草稿各自更新并各回联一张卡，过期与非草稿的方案不动`() = runTest {
        val signals = FakeSignals()
        val stale = draft(id = "stale").copy(createdAt = NOW - CleanupPlanCoordinator.DRAFT_TTL_MS - 1)
        val approved = draft(id = "approved", status = CleanupPlanStatus.APPROVED, approvedAt = NOW)
        val scoped = draft(id = "scoped").copy(scopeCategory = CleanupCategory.APP_NOISE)
        val h = harness(
            repository = InMemoryCleanupPlanRepository(draft(id = "full"), scoped, stale, approved),
            signals = signals,
            // 当前媒体库：一组完全重复（k 是 keeper、d 默认勾）+ 一张 App 转存
            items = listOf(dup("k", size = 30), dup("d", size = 10), wx("a")),
        )
        val refreshed = mutableListOf<CleanupPlan>()
        watch(h, refreshed)

        signals.completed.value = NOW + 1
        settle()

        // 整份方案与 App 转存的单类方案（首页点建议行进来的）都更新；单类方案重建后仍只含这一类
        assertEquals(setOf("full", "scoped"), refreshed.map { plan -> plan.id }.toSet())
        val rebuiltScoped = h.repository.plans.getValue("scoped")
        assertEquals(CleanupCategory.APP_NOISE, rebuiltScoped.scopeCategory)
        assertEquals(listOf(CleanupCategory.APP_NOISE), rebuiltScoped.groups.map { group -> group.category })
        assertEquals(setOf("a"), rebuiltScoped.selectedUris)
        assertTrue(h.repository.plans.getValue("full").groups.any { group -> group.category == CleanupCategory.EXACT_DUP })
        // 过期草稿与已批准的方案整行原样
        assertEquals(stale, h.repository.plans.getValue("stale"))
        assertEquals(approved, h.repository.plans.getValue("approved"))
    }
}
