package com.mamba.picme.features.gallery.cleanup

import com.mamba.picme.data.local.RoomUserTaskStore
import com.mamba.picme.data.local.dao.UserTaskDao
import com.mamba.picme.data.local.entity.UserTaskEntity
import com.mamba.picme.domain.cleanup.CleanupCategory
import com.mamba.picme.domain.cleanup.CleanupDedupRefresher
import com.mamba.picme.domain.cleanup.CleanupPlan
import com.mamba.picme.domain.cleanup.CleanupPlanCoordinator
import com.mamba.picme.domain.cleanup.CleanupPlanExecutor
import com.mamba.picme.domain.cleanup.CleanupPlanGroup
import com.mamba.picme.domain.cleanup.CleanupPlanMember
import com.mamba.picme.domain.cleanup.CleanupPlanRepository
import com.mamba.picme.domain.cleanup.CleanupPlanStatus
import com.mamba.picme.domain.cleanup.CleanupProtectionSource
import com.mamba.picme.domain.cleanup.DEFAULT_LIBRARY
import com.mamba.picme.domain.cleanup.DUPLICATES
import com.mamba.picme.domain.cleanup.DedupCoverage
import com.mamba.picme.domain.cleanup.DedupSignalsSource
import com.mamba.picme.domain.cleanup.FakeCleanupTrashBackend
import com.mamba.picme.domain.cleanup.InMemoryCleanupPlanRepository
import com.mamba.picme.domain.cleanup.NOW
import com.mamba.picme.domain.cleanup.draft
import com.mamba.picme.domain.cleanup.wx
import com.mamba.picme.domain.organize.CleanupProtections
import com.mamba.picme.domain.organize.OrganizeItem
import com.mamba.picme.domain.repository.BackfillBatchResult
import com.mamba.picme.domain.repository.OrganizeRepository
import com.mamba.picme.domain.trash.TrashSessionController
import com.mamba.picme.domain.usertask.CleanupExecuteTaskAdapter
import com.mamba.picme.domain.usertask.TaskProgressSnapshot
import com.mamba.picme.domain.usertask.UserTaskKind
import com.mamba.picme.domain.usertask.UserTaskRegistry
import com.mamba.picme.domain.usertask.UserTaskStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 方案页 ViewModel：勾选落库、批准事件、plan / task 流按 planId 取数。协调器与执行器都用真实现
 * （执行器跑在 backgroundScope），仓库与媒体库是内存替身。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class CleanupPlanViewModelTest {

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

    /** 整理仓库替身（ViewModel 不生成草稿，取数不该发生）。 */
    private class UnusedOrganizeRepository : OrganizeRepository {
        override fun observeItems(): Flow<List<OrganizeItem>> = flowOf(emptyList())

        override suspend fun loadItems(): List<OrganizeItem> = error("ViewModel must not regenerate the plan")

        override suspend fun backfillQualitySignals(batchLimit: Int, excludeUris: Set<String>) =
            BackfillBatchResult(attempted = 0, written = 0)
    }

    /** 整理仓库替身（D5「更新方案」）：loadItems 返回固定快照，并记下取数次数。 */
    private class SnapshotOrganizeRepository(private val items: List<OrganizeItem>) : OrganizeRepository {
        var loadCalls = 0
            private set

        override fun observeItems(): Flow<List<OrganizeItem>> = flowOf(items)

        override suspend fun loadItems(): List<OrganizeItem> {
            loadCalls++
            return items
        }

        override suspend fun backfillQualitySignals(batchLimit: Int, excludeUris: Set<String>) =
            BackfillBatchResult(attempted = 0, written = 0)
    }

    /** 去重分析信号替身（D5）：两个状态量由测试直接驱动（同 CleanupDedupRefresherTest）。 */
    private class FakeSignals : DedupSignalsSource {
        val completed = MutableStateFlow<Long?>(null)
        val running = MutableStateFlow(false)
        override val lastCompletedAt: Flow<Long?> = completed
        override val scanning: Flow<Boolean> = running
    }

    /** 一次测试的全部替身与产物；[starts] = 横幅「开始分析」触发后台分析的次数。 */
    private class Harness(
        val repository: InMemoryCleanupPlanRepository,
        val backend: FakeCleanupTrashBackend,
        val executor: CleanupPlanExecutor,
        val registry: UserTaskRegistry,
        val vm: CleanupPlanViewModel,
        /** 页面作用域（VM 的协程作用域）：漏进去的异常会把它取消——用它断言「没崩」。 */
        val vmScope: CoroutineScope,
        val events: MutableList<CleanupPlanEvent>,
        val starts: () -> Int,
    )

    // 注册表 stateIn(Eagerly) 的收集协程需即时跑完才能让 .value 断言同步可见：用共享 testScheduler 的
    // Unconfined scope；VM 挂独立 TestScope（WhileSubscribed 的订阅是永活收集，不挂 runTest 子作用域，
    // 避免 teardown 等待——同 OrganizeCategoryViewModelTest 先例）。
    @Suppress("LongParameterList") // 测试夹具工厂：每个参数对应协调器 / 执行器的一个注入点（含保护信号源）
    private fun TestScope.harness(
        repository: InMemoryCleanupPlanRepository = InMemoryCleanupPlanRepository(draft(id = PLAN_ID)),
        backend: FakeCleanupTrashBackend = FakeCleanupTrashBackend(DEFAULT_LIBRARY.toMutableSet()),
        /** 协调器看到的仓库（默认就是 [repository]）：给 observePlan 不重发的替身用。 */
        coordinatorPlans: CleanupPlanRepository = repository,
        /** 协调器读媒体库的替身：默认不许取数；D5「更新方案」的用例换成返回快照的替身。 */
        organize: OrganizeRepository = UnusedOrganizeRepository(),
        /** 去重分析信号（D5）：默认「从未分析、也没在跑」。 */
        signals: DedupSignalsSource = DedupSignalsSource.NONE,
        /** 协调器与执行器的钟点（草稿过期用例要中途拨快）。 */
        clock: () -> Long = { NOW },
        /** 协调器探测静默回收可用性的口（默认问后端替身）；探测失败用例让它抛异常。 */
        silentTrash: suspend () -> Boolean = { backend.canSilentTrash() },
        /** 保护信号源（协调器与执行器共用）：默认无保护数据；自动补记失败用例换成读取即抛的替身。 */
        protectionSource: CleanupProtectionSource = CleanupProtectionSource.NONE,
    ): Harness {
        val controller = TrashSessionController(backend.consentView, backgroundScope, StandardTestDispatcher(testScheduler))
        val executor = CleanupPlanExecutor(
            plans = repository,
            backend = backend,
            consent = controller,
            ioDispatcher = StandardTestDispatcher(testScheduler),
            scope = backgroundScope,
            clock = clock,
            protectionSource = protectionSource,
        )
        val coordinator = CleanupPlanCoordinator(
            plans = coordinatorPlans,
            organizeRepository = organize,
            protectionSource = protectionSource,
            executor = executor,
            silentTrash = silentTrash,
            supported = { true },
            ioDispatcher = StandardTestDispatcher(testScheduler),
            clock = clock,
        )
        var starts = 0
        val refresher = CleanupDedupRefresher(
            coordinator = coordinator,
            plans = coordinatorPlans,
            signals = signals,
            startAnalysis = { starts++ },
            clock = { NOW },
        )
        val registry = UserTaskRegistry(
            store = RoomUserTaskStore(FakeDao()),
            scope = TestScope(UnconfinedTestDispatcher(testScheduler)),
            clock = { NOW },
        )
        val vmScope = TestScope(testScheduler)
        val vm = CleanupPlanViewModel(
            planId = PLAN_ID,
            coordinator = coordinator,
            registry = registry,
            refresher = refresher,
            coroutineScope = vmScope,
        )
        val events = mutableListOf<CleanupPlanEvent>()
        val collector = UnconfinedTestDispatcher(testScheduler)
        backgroundScope.launch(collector) { vm.events.collect { event -> events += event } }
        // WhileSubscribed：要有订阅者上游才启动
        backgroundScope.launch(collector) { vm.plan.collect() }
        backgroundScope.launch(collector) { vm.loaded.collect() } // 同方案页：missing 屏靠它区分「加载中」与「不存在」
        backgroundScope.launch(collector) { vm.task.collect() }
        backgroundScope.launch(collector) { vm.silentTrashAvailable.collect() }
        backgroundScope.launch(collector) { vm.dedupCoverage.collect() }
        settle()
        return Harness(repository, backend, executor, registry, vm, vmScope, events) { starts }
    }

    /** 排空调度器：backgroundScope / 独立 scope 里的协程要先推进 1ms 才会被跑（同 DedupViewModelTest.settle）。 */
    private fun TestScope.settle() {
        advanceTimeBy(1)
        advanceUntilIdle()
    }

    @Test
    fun `plan 与 task 流按 planId 取数`() = runTest {
        val h = harness(repository = InMemoryCleanupPlanRepository(draft(id = PLAN_ID), draft(id = "p2")))
        assertEquals(PLAN_ID, h.vm.plan.value?.id)
        assertNull(h.vm.task.value) // 还没有任务行

        // 另一个方案的任务行不得串进来
        h.registry.upsertStatus(CleanupExecuteTaskAdapter.taskIdFor("p2"), UserTaskKind.CLEANUP_EXECUTE, null, UserTaskStatus.RUNNING)
        h.registry.upsertStatus(CleanupExecuteTaskAdapter.taskIdFor(PLAN_ID), UserTaskKind.CLEANUP_EXECUTE, null, UserTaskStatus.RUNNING)
        h.registry.updateProgress(CleanupExecuteTaskAdapter.taskIdFor(PLAN_ID), TaskProgressSnapshot(0.5f, "1/2", null))
        settle()

        assertEquals(CleanupExecuteTaskAdapter.taskIdFor(PLAN_ID), h.vm.task.value?.id)
        assertEquals(UserTaskStatus.RUNNING, h.vm.task.value?.status)
        assertEquals("1/2", h.vm.task.value?.progressText)
        assertEquals(0.5f, h.vm.task.value?.progress!!, 1e-5f)
    }

    @Test
    fun `toggleMember 在草稿态落库、非草稿态忽略`() = runTest {
        val h = harness()
        assertEquals(setOf("a", "b"), h.vm.plan.value?.selectedUris)

        h.vm.toggleMember("a")
        settle()
        assertEquals(setOf("b"), h.repository.plans.getValue(PLAN_ID).selectedUris)
        assertEquals(setOf("b"), h.vm.plan.value?.selectedUris)

        // 进入执行后（这里是进程重启后残留的 EXECUTING）：改勾选被忽略
        h.repository.updateStatus(PLAN_ID, CleanupPlanStatus.EXECUTING)
        settle()
        assertEquals(CleanupPlanStatus.EXECUTING, h.vm.plan.value?.status)
        h.vm.toggleMember("b")
        settle()
        assertEquals(setOf("b"), h.repository.plans.getValue(PLAN_ID).selectedUris)
    }

    @Test
    fun `toggleGroup 在草稿态整组增删勾选`() = runTest {
        val h = harness()
        val group = h.vm.plan.value!!.groups.single()

        h.vm.toggleGroup(group, selected = false)
        settle()
        assertTrue(h.repository.plans.getValue(PLAN_ID).selectedUris.isEmpty())
        h.vm.toggleGroup(group, selected = true)
        settle()
        assertEquals(setOf("a", "b"), h.repository.plans.getValue(PLAN_ID).selectedUris)
    }

    @Test
    fun `toggleBucket 一次落库取消或勾选节内全部分组，keeper 不进勾选集`() = runTest {
        // 同一节（完全重复）下两个重复簇：k1 / k2 是各自保留的那一张
        val groups = listOf("k1" to "a", "k2" to "b").map { (keeper, dup) ->
            CleanupPlanGroup(
                category = CleanupCategory.EXACT_DUP,
                sourceApp = null,
                members = listOf(member(keeper, keeper = true), member(dup)),
                preselectedUris = emptySet(),
            )
        }
        val plan = draft(id = PLAN_ID).copy(groups = groups, selectedUris = setOf("a", "b"))
        val h = harness(repository = InMemoryCleanupPlanRepository(plan))
        val bucket = CleanupPlanBucketUi.bucketsOf(h.vm.plan.value!!).single()
        assertEquals(2, bucket.groups.size)

        h.vm.toggleBucket(bucket, selected = false)
        settle()
        assertTrue(h.repository.plans.getValue(PLAN_ID).selectedUris.isEmpty())

        h.vm.toggleBucket(bucket, selected = true)
        settle()
        assertEquals(setOf("a", "b"), h.repository.plans.getValue(PLAN_ID).selectedUris)
        assertEquals(setOf("a", "b"), h.vm.plan.value?.selectedUris)
    }

    private fun member(uri: String, keeper: Boolean = false) =
        CleanupPlanMember(uri = uri, sizeBytes = 1L, captureDate = 0L, keeper = keeper)

    @Test
    fun `方案流为空时改勾选不崩也不落库`() = runTest {
        val h = harness(repository = InMemoryCleanupPlanRepository())
        assertNull(h.vm.plan.value)
        h.vm.toggleMember("a")
        settle()
        assertTrue(h.repository.plans.isEmpty())
    }

    @Test
    fun `approve 被拒时发事件，通过时不发`() = runTest {
        val empty = harness(repository = InMemoryCleanupPlanRepository(draft(id = PLAN_ID, uris = emptyList())))
        empty.vm.approve()
        settle()
        assertEquals(listOf(CleanupPlanEvent.NOTHING_SELECTED), empty.events)
        assertEquals(CleanupPlanStatus.DRAFT, empty.repository.plans.getValue(PLAN_ID).status)
        assertEquals(DEFAULT_LIBRARY, empty.backend.library)

        val ok = harness()
        ok.vm.approve()
        settle()
        assertTrue(ok.events.isEmpty())
        assertEquals(CleanupPlanStatus.COMPLETED, ok.repository.plans.getValue(PLAN_ID).status)
        assertEquals(setOf("c", "d", "e"), ok.backend.library) // 方案外的照片不碰
    }

    @Test
    fun `approve 对不存在的方案发 NOT_FOUND，非草稿发 NOT_DRAFT`() = runTest {
        val gone = harness(repository = InMemoryCleanupPlanRepository())
        gone.vm.approve()
        settle()
        assertEquals(listOf(CleanupPlanEvent.NOT_FOUND), gone.events)

        val done = harness(repository = InMemoryCleanupPlanRepository(draft(id = PLAN_ID, status = CleanupPlanStatus.COMPLETED)))
        done.vm.approve()
        settle()
        assertEquals(listOf(CleanupPlanEvent.NOT_DRAFT), done.events)
    }

    @Test
    fun `discard 作废草稿，cancel 停止执行，retry 续跑`() = runTest {
        val discarded = harness()
        discarded.vm.discard()
        settle()
        assertEquals(CleanupPlanStatus.CANCELLED, discarded.repository.plans.getValue(PLAN_ID).status)

        // 批准后卡在系统确认（静默关）→ cancel 撤回请求并停止；之后静默可用 → retry 续跑完成
        val h = harness()
        h.backend.silentAvailable = false
        h.vm.approve()
        settle()
        assertEquals(CleanupPlanStatus.EXECUTING, h.repository.plans.getValue(PLAN_ID).status)
        h.vm.cancel()
        settle()
        assertEquals(CleanupPlanStatus.CANCELLED, h.repository.plans.getValue(PLAN_ID).status)
        assertEquals(DEFAULT_LIBRARY, h.backend.library)

        h.backend.silentAvailable = true
        h.vm.retry()
        settle()
        assertEquals(CleanupPlanStatus.COMPLETED, h.repository.plans.getValue(PLAN_ID).status)
        assertEquals(setOf("c", "d", "e"), h.backend.library)
    }

    @Test
    fun `silentTrashAvailable 订阅时读一次协调器`() = runTest {
        assertTrue(harness().vm.silentTrashAvailable.value)
        val quiet = FakeCleanupTrashBackend(DEFAULT_LIBRARY.toMutableSet()).apply { silentAvailable = false }
        assertFalse(harness(backend = quiet).vm.silentTrashAvailable.value)
    }

    // ── D5：重复照片分析横幅（dedupCoverage / startDedupAnalysis / refreshPlan） ──

    @Test
    fun `dedupCoverage 随方案与信号变化`() = runTest {
        val signals = FakeSignals()
        val h = harness(signals = signals)

        // 从没分析过、也没在跑 → 过旧
        assertEquals(DedupCoverage.Stale, h.vm.dedupCoverage.value)

        // 分析跑起来 → 分析中
        signals.running.value = true
        settle()
        assertEquals(DedupCoverage.Analyzing, h.vm.dedupCoverage.value)

        // 方案生成前刚完成过分析（24h 内）→ 新鲜
        signals.running.value = false
        signals.completed.value = NOW - 1
        settle()
        assertEquals(DedupCoverage.Fresh, h.vm.dedupCoverage.value)

        // 方案生成之后才完成的分析 → 有新结果
        signals.completed.value = NOW + 1
        settle()
        assertEquals(DedupCoverage.Updatable, h.vm.dedupCoverage.value)

        // 草稿被原地重建（生成时间晚于这次完成）：同一组信号下按新方案重算 → 新鲜，横幅随之消失
        val rebuilt = h.repository.plans.getValue(PLAN_ID).copy(createdAt = NOW + 2)
        h.repository.save(rebuilt)
        settle()
        assertEquals(DedupCoverage.Fresh, h.vm.dedupCoverage.value)
    }

    @Test
    fun `startDedupAnalysis 触发钩子`() = runTest {
        // 信号「从未分析、也没在跑」：钩子触发后台分析
        val stale = harness()
        stale.vm.startDedupAnalysis()
        settle()
        assertEquals(1, stale.starts())

        // 已经在跑：钩子不重复触发
        val running = FakeSignals().apply { running.value = true }
        val busy = harness(signals = running)
        busy.vm.startDedupAnalysis()
        settle()
        assertEquals(0, busy.starts())
    }

    @Test
    fun `refreshPlan 调协调器 rebuild`() = runTest {
        val organize = SnapshotOrganizeRepository(DUPLICATES)
        val h = harness(organize = organize)
        assertEquals(setOf("a", "b"), h.repository.plans.getValue(PLAN_ID).selectedUris)

        h.vm.refreshPlan()
        settle()

        // 同一份草稿（同一个 id、仍是草稿），明细换成当前媒体库快照：完全重复组，a 是保留项、只有 b 默认勾选
        val rebuilt = h.repository.plans.getValue(PLAN_ID)
        assertEquals(PLAN_ID, rebuilt.id)
        assertEquals(CleanupPlanStatus.DRAFT, rebuilt.status)
        assertEquals(CleanupCategory.EXACT_DUP, rebuilt.groups.single().category)
        assertEquals(setOf("b"), rebuilt.selectedUris)
        assertEquals("协调器重读了媒体库（= rebuild）", 1, organize.loadCalls)
        assertTrue(h.events.isEmpty())
    }

    @Test
    fun `方案流为空时 refreshPlan 不重建`() = runTest {
        val organize = SnapshotOrganizeRepository(DUPLICATES)
        val h = harness(repository = InMemoryCleanupPlanRepository(), organize = organize)

        h.vm.refreshPlan()
        settle()

        assertEquals("没有方案可重建：不重读媒体库", 0, organize.loadCalls)
    }

    /**
     * 重建要读全量媒体行（大库冷读可能出错）：异常绝不能漏到 viewModelScope 炸掉应用——
     * 发失败事件让界面提示重试，草稿原样不动。
     */
    @Test
    fun `重建过程抛异常时发失败事件而不崩`() = runTest {
        val broken = object : OrganizeRepository {
            override fun observeItems(): Flow<List<OrganizeItem>> = flowOf(emptyList())

            override suspend fun loadItems(): List<OrganizeItem> = error("db read failed")

            override suspend fun backfillQualitySignals(batchLimit: Int, excludeUris: Set<String>) =
                BackfillBatchResult(attempted = 0, written = 0)
        }
        val h = harness(organize = broken)

        h.vm.refreshPlan()
        settle()

        assertEquals(listOf(CleanupPlanEvent.FAILED), h.events)
        assertEquals(CleanupPlanStatus.DRAFT, h.repository.plans.getValue(PLAN_ID).status)
        assertEquals(setOf("a", "b"), h.repository.plans.getValue(PLAN_ID).selectedUris)
    }

    /**
     * 连续两次快速切换不丢更新：仓库 observePlan 在 save 后不重发（Room 重发有几毫秒延迟），
     * 第二次切换若读的是 StateFlow 里的旧快照，第一次的改动会被整份覆盖掉。
     */
    @Test
    fun `连续两次快速切换不丢更新`() = runTest {
        val store = InMemoryCleanupPlanRepository(draft(id = PLAN_ID))
        val h = harness(repository = store, coordinatorPlans = StaleObserveRepository(store))
        assertEquals(setOf("a", "b"), h.vm.plan.value?.selectedUris)

        h.vm.toggleMember("a") // 取消 a
        h.vm.toggleMember("b") // 取消 b（StateFlow 仍是旧快照 a+b）
        settle()

        // 旧实现：第二次读到 a+b，整份覆盖 → 只剩 a（丢了第一次）；新实现两笔都落库
        assertTrue(store.plans.getValue(PLAN_ID).selectedUris.isEmpty())
    }

    /**
     * 删除红线：取消勾选的落库还没完成（慢写）时用户点「批准清理」，批准必须排在它之后——
     * 否则协调器读到取消之前的勾选集去批准，那笔迟到的勾选写入又因「行已不是草稿」被丢弃，
     * 用户刚取消勾选的照片照样被回收。
     */
    @Test
    fun `批准会等前面排队的勾选写入完成`() = runTest {
        val store = InMemoryCleanupPlanRepository(draft(id = PLAN_ID))
        val gated = GatedSaveRepository(store)
        val h = harness(repository = store, coordinatorPlans = gated)
        assertEquals(setOf("a", "b"), h.vm.plan.value?.selectedUris)

        h.vm.toggleMember("a") // 取消 a：这笔落库挂在闸门上
        h.vm.approve() // 用户紧接着点「批准清理」
        settle()

        // 闸门关着（取消还没落库）：批准不能先跑到仓库 / 执行器
        assertTrue(gated.approveCalls.isEmpty())
        assertTrue(store.approveCalls.isEmpty())
        assertEquals(CleanupPlanStatus.DRAFT, store.plans.getValue(PLAN_ID).status)
        assertFalse(h.executor.isRunning)
        assertTrue(h.backend.silentBatches.isEmpty())

        gated.saveGate.complete(Unit)
        settle()

        // 批准读到的是取消之后的勾选集：只有 b 被回收，a 原样在库
        assertEquals(listOf(setOf("b")), gated.approveCalls)
        assertEquals(CleanupPlanStatus.COMPLETED, store.plans.getValue(PLAN_ID).status)
        assertEquals(listOf("b"), store.plans.getValue(PLAN_ID).executedUris)
        assertEquals(setOf("a", "c", "d", "e"), h.backend.library)
        assertTrue(h.events.isEmpty())
    }

    /**
     * 删除红线：用户点「批准清理」时页面显示的是哪份方案，就只执行那份里看得到的候选。
     * 这里 D5 原地重建已经把新的 App 转存 d、e 按默认勾上落库，但 Room 重发还没到（`plan.value` 仍是旧快照 a、b）——
     * 方案页必须把 `plan.value` 作为 `seen` 交给协调器，d、e 用户没看过，不能执行。
     */
    @Test
    fun `方案页把当前方案作为 seen 传给批准`() = runTest {
        val store = InMemoryCleanupPlanRepository(draft(id = PLAN_ID))
        val organize = SnapshotOrganizeRepository(DUPLICATES + listOf(wx("d"), wx("e")))
        val h = harness(repository = store, coordinatorPlans = StaleObserveRepository(store), organize = organize)
        assertEquals(setOf("a", "b"), h.vm.plan.value?.selectedUris)

        h.vm.refreshPlan()
        settle()
        assertEquals(setOf("b", "d", "e"), store.plans.getValue(PLAN_ID).selectedUris) // 行已重建
        assertEquals(setOf("a", "b"), h.vm.plan.value?.selectedUris) // 页面仍是旧快照

        h.vm.approve()
        settle()

        val row = store.plans.getValue(PLAN_ID)
        assertEquals(CleanupPlanStatus.COMPLETED, row.status)
        assertEquals(listOf("b"), row.executedUris) // 只执行页面上看得到的那份勾选里的 b
        assertTrue(h.backend.library.containsAll(setOf("d", "e"))) // 没看过的新候选原样在库
        assertTrue(h.events.isEmpty())
    }

    @Test
    fun `批准过程抛异常时发失败事件而不崩`() = runTest {
        val store = InMemoryCleanupPlanRepository(draft(id = PLAN_ID))
        // 协调器读方案时 Room 抛异常（磁盘 / 游标损坏）：异常绝不能漏到 viewModelScope 炸掉应用
        val broken = object : CleanupPlanRepository by store {
            override suspend fun getPlan(planId: String): CleanupPlan? = error("db read failed")
        }
        val h = harness(repository = store, coordinatorPlans = broken)

        h.vm.approve()
        settle()

        // 发失败事件让界面提示重试；零写操作
        assertEquals(listOf(CleanupPlanEvent.FAILED), h.events)
        assertEquals(CleanupPlanStatus.DRAFT, store.plans.getValue(PLAN_ID).status)
        assertTrue(store.approveCalls.isEmpty())
        assertFalse(h.executor.isRunning)
        assertTrue(h.backend.silentBatches.isEmpty())
        assertEquals(DEFAULT_LIBRARY, h.backend.library)
    }

    @Test
    fun `改勾选过程抛异常时发失败事件而不崩`() = runTest {
        val store = InMemoryCleanupPlanRepository(draft(id = PLAN_ID))
        // 协调器读最新草稿时 Room 抛异常（磁盘 / 游标损坏）：异常绝不能漏到 viewModelScope 炸掉应用
        val broken = object : CleanupPlanRepository by store {
            override suspend fun getPlan(planId: String): CleanupPlan? = error("db read failed")
        }
        val h = harness(repository = store, coordinatorPlans = broken)

        h.vm.toggleMember("a")
        settle()

        assertEquals(listOf(CleanupPlanEvent.FAILED), h.events)
        assertEquals(setOf("a", "b"), store.plans.getValue(PLAN_ID).selectedUris) // 那一笔没落库
    }

    @Test
    fun `方案流抛异常时降级为空方案`() = runTest {
        // observePlan 的流在收集时抛异常（Room 查询失败）：降级成「方案不存在或已被替换」，
        // 异常绝不能漏进页面作用域（= 生产里炸掉应用的 viewModelScope）把它取消掉
        val store = InMemoryCleanupPlanRepository(draft(id = PLAN_ID))
        val broken = object : CleanupPlanRepository by store {
            override fun observePlan(planId: String): Flow<CleanupPlan?> = flow { error("db read failed") }
        }
        val h = harness(repository = store, coordinatorPlans = broken)

        assertNull(h.vm.plan.value)
        assertTrue(h.vm.loaded.value)
        assertTrue(h.vmScope.coroutineContext.job.isActive) // 页面作用域没被异常取消
    }

    @Test
    fun `静默回收探测抛异常时按可用降级而不崩`() = runTest {
        val h = harness(silentTrash = { error("probe failed") })

        assertTrue(h.vm.silentTrashAvailable.value)
        assertTrue(h.vmScope.coroutineContext.job.isActive)
        assertEquals(setOf("a", "b"), h.vm.plan.value?.selectedUris) // 别的流照常
    }

    @Test
    fun `approve 被过期拒绝时发 EXPIRED`() = runTest {
        var now = NOW
        val h = harness(clock = { now })
        now = NOW + CleanupPlanCoordinator.DRAFT_TTL_MS + 1 // 页面开着放了超过 30 分钟才点「批准清理」

        h.vm.approve()
        settle()

        assertEquals(listOf(CleanupPlanEvent.EXPIRED), h.events)
        assertEquals(CleanupPlanStatus.DRAFT, h.repository.plans.getValue(PLAN_ID).status)
        assertEquals(DEFAULT_LIBRARY, h.backend.library)
    }

    /**
     * 最后一批落库后才停：行停在 CANCELLED，但勾选的 a、b 其实都已回收。方案页没有「继续清理剩余项」可点
     * （`canRetry` 要求有剩余项），不自动补记就永远停在「已停止」、也没有战报。
     * 媒体库替身刻意保留 a、b：若补记误把它们再发一次回收请求，`silentBatches` 会记下来。
     */
    @Test
    fun `被停止且没有剩余项的方案在方案页自动补记完成`() = runTest {
        val stopped = draft(
            id = PLAN_ID,
            executed = listOf("a", "b"),
            status = CleanupPlanStatus.CANCELLED,
            approvedAt = NOW,
        )
        val h = harness(repository = InMemoryCleanupPlanRepository(stopped))

        settle()

        val row = h.repository.plans.getValue(PLAN_ID)
        assertEquals(CleanupPlanStatus.COMPLETED, row.status)
        assertEquals(NOW, row.completedAt)
        assertEquals(listOf("a", "b"), row.executedUris) // 已执行集原样
        assertEquals(NOW, row.approvedAt) // 批准凭据保留
        assertTrue(h.backend.silentBatches.isEmpty()) // 没有新东西可回收
        assertEquals(DEFAULT_LIBRARY, h.backend.library)
        assertFalse(h.executor.isRunning)
        assertTrue(h.events.isEmpty())
    }

    /**
     * 自动补记只起一次：补记时执行器读保护信号失败（DataStore / Room 读不出来）→ 落 FAILED、行停在 EXECUTING，
     * 方案流再发帧时它仍是「可续跑 + 没有剩余」。若每次发帧都再补一次，就是「写一行 → 再失败」的死循环。
     */
    @Test
    fun `自动补记只起一次，保护信号持续读失败时不随发帧反复重试`() = runTest {
        val stopped = draft(
            id = PLAN_ID,
            executed = listOf("a", "b"),
            status = CleanupPlanStatus.CANCELLED,
            approvedAt = NOW,
        )
        val store = InMemoryCleanupPlanRepository(stopped)
        val brokenSource = object : CleanupProtectionSource {
            override fun observeProtections(): Flow<CleanupProtections> = flowOf(CleanupProtections.NONE)

            override suspend fun snapshot(): CleanupProtections = error("datastore")
        }
        val h = harness(repository = store, protectionSource = brokenSource)

        repeat(4) { settle() }

        assertEquals(1, store.statusCalls.count { call -> call.second == CleanupPlanStatus.EXECUTING })
        assertTrue(h.backend.silentBatches.isEmpty()) // 没有剩余项：任何一次都不碰媒体库
        assertEquals(DEFAULT_LIBRARY, h.backend.library)
    }

    @Test
    fun `loaded 在方案流发出首帧前为 false`() = runTest {
        // 慢设备：Room 首帧还没到。界面此时显示「加载中」，不能提前显示「方案不存在或已被替换」
        val gate = CompletableDeferred<Unit>()
        val store = InMemoryCleanupPlanRepository(draft(id = PLAN_ID))
        val slow = object : CleanupPlanRepository by store {
            override fun observePlan(planId: String): Flow<CleanupPlan?> = flow {
                gate.await()
                emitAll(store.observePlan(planId))
            }
        }
        val h = harness(repository = store, coordinatorPlans = slow)

        assertFalse(h.vm.loaded.value)
        assertNull(h.vm.plan.value)

        gate.complete(Unit)
        settle()

        assertTrue(h.vm.loaded.value)
        assertEquals(PLAN_ID, h.vm.plan.value?.id)
    }

    /** save 挂在闸门上的仓库替身：模拟慢写；并记下每次 approve 时仓库里的勾选集。其余读写落在同一张内存表。 */
    private class GatedSaveRepository(private val inner: InMemoryCleanupPlanRepository) : CleanupPlanRepository {
        val saveGate = CompletableDeferred<Unit>()

        /** 每次 approve 落笔时行里的勾选集（按调用顺序）。 */
        val approveCalls = mutableListOf<Set<String>>()

        override suspend fun save(plan: CleanupPlan) {
            saveGate.await()
            inner.save(plan)
        }

        override suspend fun approve(planId: String, now: Long): Boolean {
            approveCalls += inner.plans.getValue(planId).selectedUris
            return inner.approve(planId, now)
        }

        override fun observePlan(planId: String): Flow<CleanupPlan?> = inner.observePlan(planId)
        override suspend fun getPlan(planId: String): CleanupPlan? = inner.getPlan(planId)
        override suspend fun updateStatus(planId: String, status: CleanupPlanStatus, completedAt: Long?) =
            inner.updateStatus(planId, status, completedAt)
        override suspend fun appendExecuted(planId: String, uris: List<String>) = inner.appendExecuted(planId, uris)
        override suspend fun removeExecuted(planId: String, uris: List<String>) = inner.removeExecuted(planId, uris)
        override suspend fun latestOpenPlan(): CleanupPlan? = inner.latestOpenPlan()
        override suspend fun openPlans(): List<CleanupPlan> = inner.openPlans()
        override suspend fun discardDraft(planId: String): Boolean = inner.discardDraft(planId)
        override suspend fun latestCompletedAt(): Long? = inner.latestCompletedAt()
        override suspend fun hasActiveExecution(): Boolean = inner.hasActiveExecution()
    }

    /** observePlan 只发首帧的仓库替身：模拟 Room 重发尚未到达的窗口；读写仍落在同一张内存表。 */
    private class StaleObserveRepository(
        private val inner: InMemoryCleanupPlanRepository,
    ) : CleanupPlanRepository {
        override fun observePlan(planId: String): Flow<CleanupPlan?> = inner.observePlan(planId).take(1)
        override suspend fun getPlan(planId: String): CleanupPlan? = inner.getPlan(planId)
        override suspend fun save(plan: CleanupPlan) = inner.save(plan)
        override suspend fun updateStatus(planId: String, status: CleanupPlanStatus, completedAt: Long?) =
            inner.updateStatus(planId, status, completedAt)
        override suspend fun approve(planId: String, now: Long): Boolean = inner.approve(planId, now)
        override suspend fun appendExecuted(planId: String, uris: List<String>) = inner.appendExecuted(planId, uris)
        override suspend fun removeExecuted(planId: String, uris: List<String>) = inner.removeExecuted(planId, uris)
        override suspend fun latestOpenPlan(): CleanupPlan? = inner.latestOpenPlan()
        override suspend fun openPlans(): List<CleanupPlan> = inner.openPlans()
        override suspend fun discardDraft(planId: String): Boolean = inner.discardDraft(planId)
        override suspend fun latestCompletedAt(): Long? = inner.latestCompletedAt()
        override suspend fun hasActiveExecution(): Boolean = inner.hasActiveExecution()
    }

    companion object {
        private const val PLAN_ID = "p1"
    }
}
