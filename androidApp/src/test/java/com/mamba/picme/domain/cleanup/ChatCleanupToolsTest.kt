package com.mamba.picme.domain.cleanup

import com.mamba.picme.domain.chat.CleanupPlanNotice
import com.mamba.picme.domain.organize.OrganizeCategorizer
import com.mamba.picme.domain.organize.OrganizeItem
import com.mamba.picme.domain.organize.StorageStory
import com.mamba.picme.domain.repository.BackfillBatchResult
import com.mamba.picme.domain.repository.OrganizeRepository
import com.mamba.picme.domain.trash.TrashSessionController
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 聊天清理工具面：prepare（快路径 / 超预算后台补卡 / 失败与空方案可见 / 不重复生成 / 发起方在预算内被取消 /
 * 平台不支持 / 保留项保护）、execute（删除红线：草稿与作废的草稿一律拒绝、执行器零调用；只续跑带批准凭据的方案——
 * 空串遇到被停止的方案先确认）、storageStory。
 * 协调器与执行器都是真实现（跑在 backgroundScope，搭建方式同 [CleanupPlanCoordinatorTest]），发布器是记录调用的替身。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatCleanupToolsTest {

    /** 整理仓库替身：loadItems 返回固定快照；[gate] 非 null 时挂在其上（模拟大库冷读），[failure] 非 null 时读数即抛。 */
    private class FakeOrganizeRepository(
        private val items: List<OrganizeItem>,
        private val gate: CompletableDeferred<Unit>? = null,
        private val failure: Exception? = null,
    ) : OrganizeRepository {
        var loadCalls = 0
            private set

        override fun observeItems(): Flow<List<OrganizeItem>> = flowOf(items)

        override suspend fun loadItems(): List<OrganizeItem> {
            loadCalls++
            gate?.await()
            failure?.let { error -> throw error }
            return items
        }

        override suspend fun backfillQualitySignals(batchLimit: Int, excludeUris: Set<String>) =
            BackfillBatchResult(attempted = 0, written = 0)
    }

    /** 发布器替身：记录方案卡、通知卡与「方案已更新」卡（会话 id → 内容）。 */
    private class RecordingPublisher : CleanupPlanCardPublisher {
        val cards = mutableListOf<Pair<String, String>>()
        val notices = mutableListOf<Pair<String, CleanupPlanNotice>>()
        val updated = mutableListOf<Pair<String, String>>()

        override suspend fun publishPlanCard(sessionId: String, planId: String) {
            cards += sessionId to planId
        }

        override suspend fun publishNotice(sessionId: String, notice: CleanupPlanNotice) {
            notices += sessionId to notice
        }

        override suspend fun publishUpdated(sessionId: String, planId: String) {
            updated += sessionId to planId
        }
    }

    /** 去重分析信号替身（D5）：两个状态量由测试直接驱动（同 CleanupDedupRefresherTest）。 */
    private class FakeSignals : DedupSignalsSource {
        val completed = MutableStateFlow<Long?>(null)
        val running = MutableStateFlow(false)
        override val lastCompletedAt: Flow<Long?> = completed
        override val scanning: Flow<Boolean> = running
    }

    /** 一次测试的全部替身与产物；工具面、协调器、执行器在 harness 里构造。 */
    private class Harness(
        val repository: InMemoryCleanupPlanRepository,
        val organize: FakeOrganizeRepository,
        val backend: FakeCleanupTrashBackend,
        val controller: TrashSessionController,
        val executor: CleanupPlanExecutor,
        val coordinator: CleanupPlanCoordinator,
        val publisher: RecordingPublisher,
        val tools: ChatCleanupTools,
    )

    // 工具面、执行器与 consent 控制器都跑在 backgroundScope；IO 用同一调度器的 StandardTestDispatcher。
    private fun TestScope.harness(
        repository: InMemoryCleanupPlanRepository = InMemoryCleanupPlanRepository(),
        organize: FakeOrganizeRepository = FakeOrganizeRepository(DUPLICATES),
        supported: Boolean = true,
        userKeptUris: Set<String> = emptySet(),
        /** 去重分析信号（D5）：默认「方案生成前刚分析过」= 新鲜，结论不提去重分析。 */
        signals: DedupSignalsSource = FakeSignals().apply { completed.value = NOW - 1 },
    ): Harness {
        val backend = FakeCleanupTrashBackend(DEFAULT_LIBRARY.toMutableSet())
        val controller = TrashSessionController(backend.consentView, backgroundScope, StandardTestDispatcher(testScheduler))
        val executor = CleanupPlanExecutor(
            plans = repository,
            backend = backend,
            consent = controller,
            ioDispatcher = StandardTestDispatcher(testScheduler),
            scope = backgroundScope,
            clock = { NOW },
        )
        val coordinator = CleanupPlanCoordinator(
            plans = repository,
            organizeRepository = organize,
            protectionSource = CleanupProtectionSource.NONE,
            executor = executor,
            silentTrash = { backend.canSilentTrash() },
            supported = { supported },
            ioDispatcher = StandardTestDispatcher(testScheduler),
            clock = { NOW },
            newId = { NEW_PLAN_ID },
        )
        val refresher = CleanupDedupRefresher(
            coordinator = coordinator,
            plans = repository,
            signals = signals,
            startAnalysis = {},
            clock = { NOW },
        )
        val publisher = RecordingPublisher()
        val tools = ChatCleanupTools(
            coordinator = coordinator,
            executor = executor,
            plans = repository,
            organizeRepository = organize,
            publisher = publisher,
            userKeptUris = { userKeptUris },
            supported = { supported },
            refresher = refresher,
            scope = backgroundScope,
            clock = { NOW },
        )
        settle() // outcomes / errorEvent 订阅就位（replay=0，订阅必须先于首个请求）
        return Harness(repository, organize, backend, controller, executor, coordinator, publisher, tools)
    }

    /** 排空调度器：backgroundScope 里的协程要先推进 1ms 才会被跑（同 CleanupPlanCoordinatorTest.settle）。 */
    private fun TestScope.settle() {
        advanceTimeBy(1)
        advanceUntilIdle()
    }

    /**
     * 只推进 1ms 并跑完当前时刻的任务（不推进虚拟时间过预算）：让发起方的 prepare 跑进预算等待、生成挂在 loadItems 上。
     * 不能用 [settle]——advanceUntilIdle 会把虚拟时间推过 8 s 预算，发起方就拿到慢路径回复了。
     */
    private fun TestScope.enterBudgetWait() {
        advanceTimeBy(1)
        runCurrent()
    }

    /** 零执行断言：静默 / 系统确认都没碰、媒体库原样、没被批准、没翻状态、执行器空闲。 */
    private fun assertNothingExecuted(h: Harness, planId: String) {
        assertTrue("静默回收零调用", h.backend.silentBatches.isEmpty())
        assertNull("没有系统确认请求", h.controller.pendingRequest.value)
        assertEquals("媒体库原样", DEFAULT_LIBRARY, h.backend.library)
        assertTrue("没有被批准", h.repository.approveCalls.isEmpty())
        assertTrue("状态未被改动", h.repository.statusCalls.none { call -> call.first == planId })
        assertFalse("执行器空闲", h.executor.isRunning)
    }

    // ── 删除红线：execute 永不替用户批准 ──

    @Test
    fun `execute 对草稿拒绝且执行器零调用`() = runTest {
        val h = harness(repository = InMemoryCleanupPlanRepository(draft(id = "p1")))

        val result = h.tools.execute("p1") as CleanupToolResult.Reply

        assertEquals(CleanupToolTexts.NOT_APPROVED, result.text)
        assertNothingExecuted(h, "p1")
        assertEquals(CleanupPlanStatus.DRAFT, h.repository.plans.getValue("p1").status)

        // 空串取「最近一份未结束的方案」落到这份草稿上：同样拒绝
        assertEquals(CleanupToolResult.Reply(CleanupToolTexts.NOT_APPROVED), h.tools.execute(""))
        assertNothingExecuted(h, "p1")
    }

    @Test
    fun `execute 对草稿拒绝时把方案卡重新插到当前会话，作废的草稿不出卡`() = runTest {
        // 真机 2026-11-29：模型沿用会话历史里的 planId 直接调 execute，回复让用户「往上翻到那张方案卡」
        val h = harness(repository = InMemoryCleanupPlanRepository(draft(id = "p1")))

        val result = h.tools.execute("p1", sessionId = SESSION) as CleanupToolResult.Reply

        assertEquals(CleanupToolTexts.NOT_APPROVED, result.text)
        assertEquals(listOf(SESSION to "p1"), h.publisher.cards)
        assertNothingExecuted(h, "p1")

        // 作废的草稿：同样拒绝，但不插卡（这份方案已经不能用了，要重新生成）
        val discarded = harness(
            repository = InMemoryCleanupPlanRepository(
                draft(id = "p2", status = CleanupPlanStatus.CANCELLED, approvedAt = null),
            ),
        )
        discarded.tools.execute("p2", sessionId = SESSION)
        assertTrue(discarded.publisher.cards.isEmpty())
        assertNothingExecuted(discarded, "p2")
    }

    @Test
    fun `execute 对作废的草稿拒绝`() = runTest {
        // 从没批准过的草稿被放弃：CANCELLED 且没有批准凭据——状态与「中途停止」相同，只有凭据分得出
        val h = harness(
            repository = InMemoryCleanupPlanRepository(draft(id = "p1", status = CleanupPlanStatus.CANCELLED)),
        )
        assertNull(h.repository.plans.getValue("p1").approvedAt)

        val result = h.tools.execute("p1") as CleanupToolResult.Reply

        assertEquals(CleanupToolTexts.DISCARDED, result.text)
        assertEquals(CleanupPlanStatus.CANCELLED, h.repository.plans.getValue("p1").status)
        assertNothingExecuted(h, "p1")
        // 空串也取不到它：终态方案不算「未结束」
        assertEquals(CleanupToolResult.Reply(CleanupToolTexts.NO_PLAN), h.tools.execute(""))
    }

    // ── prepare ──

    @Test
    fun `prepare 在预算内完成：先出卡再回带数字的结论`() = runTest {
        val h = harness()

        val result = h.tools.prepare(SESSION) as CleanupToolResult.Reply

        assertTrue("结论带 planId", result.text.contains(NEW_PLAN_ID))
        assertTrue("结论带默认勾选数", result.text.contains("默认勾选 1 项")) // a=30 是 keeper，b=10 默认勾选
        assertTrue("结论带类目名", result.text.contains("完全重复的照片 1 项"))
        assertTrue("结论带预计释放", result.text.contains("预计释放 10 B"))
        // 卡在结论返回前就已插进发起请求的会话
        assertEquals(listOf(SESSION to NEW_PLAN_ID), h.publisher.cards)
        assertTrue(h.publisher.notices.isEmpty())
        assertEquals(1, h.organize.loadCalls)
        assertEquals(CleanupPlanStatus.DRAFT, h.repository.plans.getValue(NEW_PLAN_ID).status)
    }

    @Test
    fun `prepare 超预算：先回正在生成，完成后才出卡`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val h = harness(organize = FakeOrganizeRepository(DUPLICATES, gate))

        val pending = async { h.tools.prepare(SESSION) }
        advanceTimeBy(OVER_BUDGET_MS)

        assertEquals(CleanupToolResult.Reply(CleanupToolTexts.PREPARING), pending.await())
        assertTrue("超预算返回时还没出卡", h.publisher.cards.isEmpty())
        assertTrue(h.publisher.notices.isEmpty())

        gate.complete(Unit)
        runCurrent()

        assertEquals(listOf(SESSION to NEW_PLAN_ID), h.publisher.cards)
        assertTrue(h.publisher.notices.isEmpty())
    }

    @Test
    fun `prepare 失败的结论不带原始异常信息`() = runTest {
        // [PRIVACY]：媒体库查询抛的异常文本里可能有 content:// uri，而结论会进 LLM 上下文——只带异常类名
        val h = harness(
            organize = FakeOrganizeRepository(DUPLICATES, null, SecurityException("content://media/external/photo/42")),
        )

        val result = h.tools.prepare(SESSION)

        val failure = result as CleanupToolResult.Failure
        assertFalse("不得带原始 message：${failure.message}", failure.message.contains("content://"))
        assertTrue(failure.message.contains("SecurityException"))
        assertTrue("失败不落草稿", h.repository.plans.isEmpty())
    }

    @Test
    fun `prepare 超预算且失败：补一张失败通知卡`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val h = harness(organize = FakeOrganizeRepository(DUPLICATES, gate, IOException("db closed")))

        val pending = async { h.tools.prepare(SESSION) }
        advanceTimeBy(OVER_BUDGET_MS)
        assertEquals(CleanupToolResult.Reply(CleanupToolTexts.PREPARING), pending.await())

        gate.complete(Unit)
        settle()

        assertEquals(listOf(SESSION to CleanupPlanNotice.FAILED), h.publisher.notices)
        assertTrue(h.publisher.cards.isEmpty())
        assertTrue("失败不落草稿", h.repository.plans.isEmpty())
    }

    @Test
    fun `prepare 超预算且方案为空：放弃草稿并补没有可清理内容通知卡`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val h = harness(organize = FakeOrganizeRepository(emptyList(), gate))

        val pending = async { h.tools.prepare(SESSION) }
        advanceTimeBy(OVER_BUDGET_MS)
        assertEquals(CleanupToolResult.Reply(CleanupToolTexts.PREPARING), pending.await())

        gate.complete(Unit)
        settle()

        assertEquals(CleanupPlanStatus.CANCELLED, h.repository.plans.getValue(NEW_PLAN_ID).status)
        assertEquals(listOf(NEW_PLAN_ID), h.repository.discardCalls)
        assertEquals(listOf(SESSION to CleanupPlanNotice.NOTHING_TO_CLEAN), h.publisher.notices)
        assertTrue(h.publisher.cards.isEmpty())
    }

    @Test
    fun `prepare 进行中再次调用：不重复生成、不出第二张卡`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val h = harness(organize = FakeOrganizeRepository(DUPLICATES, gate))

        val pending = async { h.tools.prepare(SESSION) }
        advanceTimeBy(OVER_BUDGET_MS)
        assertEquals(CleanupToolResult.Reply(CleanupToolTexts.PREPARING), pending.await())

        // 生成还在进行：第二次调用直接回「正在生成」，不再起第二次生成
        assertEquals(CleanupToolResult.Reply(CleanupToolTexts.PREPARING), h.tools.prepare(SESSION))
        assertEquals(1, h.organize.loadCalls)

        gate.complete(Unit)
        settle()

        assertEquals(listOf(SESSION to NEW_PLAN_ID), h.publisher.cards)
        assertEquals(1, h.organize.loadCalls)
    }

    @Test
    fun `慢路径里另一个会话再来问，完成后那个会话也补一张卡`() = runTest {
        // 大库：会话 A 发起的生成超过 8 s 预算（先回「正在生成」）；用户开了新会话 B 再问——B 也被承诺
        // 「完成后方案卡会自动出现在聊天里」，卡必须也落到 B，不能只记得发起方那一个会话
        val gate = CompletableDeferred<Unit>()
        val h = harness(organize = FakeOrganizeRepository(DUPLICATES, gate))

        val pending = async { h.tools.prepare(SESSION) }
        advanceTimeBy(OVER_BUDGET_MS)
        assertEquals(CleanupToolResult.Reply(CleanupToolTexts.PREPARING), pending.await())
        assertEquals(CleanupToolResult.Reply(CleanupToolTexts.PREPARING), h.tools.prepare(OTHER_SESSION))

        gate.complete(Unit)
        settle()

        assertEquals(listOf(SESSION to NEW_PLAN_ID, OTHER_SESSION to NEW_PLAN_ID), h.publisher.cards)
        assertTrue(h.publisher.notices.isEmpty())
        assertEquals(1, h.organize.loadCalls) // 同一份方案，不重复生成
    }

    @Test
    fun `慢路径失败时两个会话都收到失败通知`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val h = harness(organize = FakeOrganizeRepository(DUPLICATES, gate, IOException("db closed")))

        val pending = async { h.tools.prepare(SESSION) }
        advanceTimeBy(OVER_BUDGET_MS)
        assertEquals(CleanupToolResult.Reply(CleanupToolTexts.PREPARING), pending.await())
        assertEquals(CleanupToolResult.Reply(CleanupToolTexts.PREPARING), h.tools.prepare(OTHER_SESSION))

        gate.complete(Unit)
        settle()

        assertEquals(
            listOf(SESSION to CleanupPlanNotice.FAILED, OTHER_SESSION to CleanupPlanNotice.FAILED),
            h.publisher.notices,
        )
        assertTrue(h.publisher.cards.isEmpty())
        assertTrue("失败不落草稿", h.repository.plans.isEmpty())
    }

    @Test
    fun `同一会话再来问不重复出卡`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val h = harness(organize = FakeOrganizeRepository(DUPLICATES, gate))

        val pending = async { h.tools.prepare(SESSION) }
        advanceTimeBy(OVER_BUDGET_MS)
        assertEquals(CleanupToolResult.Reply(CleanupToolTexts.PREPARING), pending.await())
        assertEquals(CleanupToolResult.Reply(CleanupToolTexts.PREPARING), h.tools.prepare(SESSION))

        gate.complete(Unit)
        settle()

        assertEquals(listOf(SESSION to NEW_PLAN_ID), h.publisher.cards)
        assertTrue(h.publisher.notices.isEmpty())
    }

    @Test
    fun `发起方在预算内被取消后同一会话再来问，不重复出卡`() = runTest {
        // 大库：发起方的生成还没超 8 s 预算，用户就点了停止（工具调用被取消）——它等不到「正在生成」的回复，
        // 生成却照常在后台跑。发起方必须在生成起飞时就登记在册：用户随后在同一会话再问一次，这一问不能再登记
        // 第二个结局协程，否则生成完成后出两张一模一样的卡
        val gate = CompletableDeferred<Unit>()
        val h = harness(organize = FakeOrganizeRepository(DUPLICATES, gate))

        val owner = launch { h.tools.prepare(SESSION) }
        enterBudgetWait() // 发起方跑进预算等待（生成挂在 loadItems 上）
        owner.cancel()
        owner.join()
        assertEquals(CleanupToolResult.Reply(CleanupToolTexts.PREPARING), h.tools.prepare(SESSION))

        gate.complete(Unit)
        settle()

        assertEquals(listOf(SESSION to NEW_PLAN_ID), h.publisher.cards)
        assertTrue(h.publisher.notices.isEmpty())
        assertEquals(1, h.organize.loadCalls)
    }

    @Test
    fun `发起方在预算内被取消且生成失败，仍补失败通知并放弃空草稿`() = runTest {
        // 生成失败：发起方被取消后没有别的协程在等这份结局，失败通知仍要补进它的会话（不许「说在生成然后没下文」）
        val failingGate = CompletableDeferred<Unit>()
        val failing = harness(organize = FakeOrganizeRepository(DUPLICATES, failingGate, IOException("db closed")))
        val failingOwner = launch { failing.tools.prepare(SESSION) }
        enterBudgetWait()
        failingOwner.cancel()
        failingOwner.join()

        failingGate.complete(Unit)
        settle()

        assertEquals(listOf(SESSION to CleanupPlanNotice.FAILED), failing.publisher.notices)
        assertTrue(failing.publisher.cards.isEmpty())
        assertTrue("失败不落草稿", failing.repository.plans.isEmpty())

        // 方案为空：同一会话再来问（PREPARING），生成结束后空草稿由发起方的结局协程放弃、只补一张通知卡
        val emptyGate = CompletableDeferred<Unit>()
        val empty = harness(organize = FakeOrganizeRepository(emptyList(), emptyGate))
        val emptyOwner = launch { empty.tools.prepare(SESSION) }
        enterBudgetWait()
        emptyOwner.cancel()
        emptyOwner.join()
        assertEquals(CleanupToolResult.Reply(CleanupToolTexts.PREPARING), empty.tools.prepare(SESSION))

        emptyGate.complete(Unit)
        settle()

        assertEquals(listOf(SESSION to CleanupPlanNotice.NOTHING_TO_CLEAN), empty.publisher.notices)
        assertTrue(empty.publisher.cards.isEmpty())
        assertEquals(CleanupPlanStatus.CANCELLED, empty.repository.plans.getValue(NEW_PLAN_ID).status)
        assertEquals(listOf(NEW_PLAN_ID), empty.repository.discardCalls)
    }

    @Test
    fun `prepare 平台不支持：回不支持文案，不触达协调器`() = runTest {
        val h = harness(supported = false)

        val result = h.tools.prepare(SESSION) as CleanupToolResult.Reply

        assertEquals(CleanupToolTexts.UNSUPPORTED, result.text)
        assertEquals(0, h.organize.loadCalls)
        assertTrue(h.repository.plans.isEmpty())
        assertTrue(h.repository.statusCalls.isEmpty())
        assertTrue(h.publisher.cards.isEmpty())
        assertTrue(h.publisher.notices.isEmpty())
    }

    @Test
    fun `prepare 把去重里用户改过的保留项并进保护信号`() = runTest {
        val h = harness(userKeptUris = setOf("b"))

        val result = h.tools.prepare(SESSION) as CleanupToolResult.Reply

        val plan = h.repository.plans.getValue(NEW_PLAN_ID)
        assertFalse("用户保留过的 b 不进默认勾选", "b" in plan.selectedUris)
        assertTrue(plan.groups.single().members.any { member -> member.uri == "b" && member.mustKeep })
        assertTrue("结论如实说没有勾选", result.text.contains("默认勾选 0 项"))
        assertEquals(listOf(SESSION to NEW_PLAN_ID), h.publisher.cards)
    }

    /** D5：结论按拿到方案那一刻的去重分析状态各说一句（分析中 / 过旧）；新鲜时不提。 */
    @Test
    fun `prepare 结论里说明重复照片分析的状态`() = runTest {
        // 新鲜（方案生成前刚分析过）：结论不提去重分析
        val fresh = harness()
        val freshText = (fresh.tools.prepare(SESSION) as CleanupToolResult.Reply).text
        assertFalse(freshText.contains(CleanupToolTexts.DEDUP_ANALYZING_NOTE))
        assertFalse(freshText.contains(CleanupToolTexts.DEDUP_STALE_NOTE))
        assertFalse(freshText.contains(CleanupToolTexts.DEDUP_UPDATABLE_NOTE))

        // 分析中：说明后台在分析、完成后方案自动更新；卡照常插进会话
        val analyzing = harness(signals = FakeSignals().apply { running.value = true })
        val analyzingText = (analyzing.tools.prepare(SESSION) as CleanupToolResult.Reply).text
        assertTrue(analyzingText.contains(CleanupToolTexts.DEDUP_ANALYZING_NOTE))
        assertFalse(analyzingText.contains(CleanupToolTexts.DEDUP_STALE_NOTE))
        assertEquals(listOf(SESSION to NEW_PLAN_ID), analyzing.publisher.cards)

        // 过旧（从没分析过、也没在跑）：说明这份方案暂时不含重复照片、后台分析已经启动
        val stale = harness(signals = FakeSignals())
        val staleText = (stale.tools.prepare(SESSION) as CleanupToolResult.Reply).text
        assertTrue(staleText.contains(CleanupToolTexts.DEDUP_STALE_NOTE))
        assertFalse(staleText.contains(CleanupToolTexts.DEDUP_ANALYZING_NOTE))
        assertEquals(listOf(SESSION to NEW_PLAN_ID), stale.publisher.cards)
    }

    // ── execute：只续跑带批准凭据的方案 ──

    @Test
    fun `execute 对被停止且批准过的方案续跑`() = runTest {
        // 用户批准后中途停止：CANCELLED，a 已在回收站；b、c 仍在库
        val h = harness(
            repository = InMemoryCleanupPlanRepository(
                draft(
                    id = "p1",
                    uris = listOf("a", "b", "c"),
                    executed = listOf("a"),
                    status = CleanupPlanStatus.CANCELLED,
                    approvedAt = NOW,
                ),
            ),
        )
        h.backend.library.remove("a")

        val result = h.tools.execute("p1") as CleanupToolResult.Reply

        assertEquals(CleanupToolTexts.STARTED, result.text)
        settle()
        val stored = h.repository.plans.getValue("p1")
        assertEquals(CleanupPlanStatus.COMPLETED, stored.status)
        assertEquals(listOf("a", "b", "c"), stored.executedUris) // 已执行的 a 不重复处理
        assertEquals(listOf(listOf("b", "c")), h.backend.silentBatches)
    }

    @Test
    fun `execute 对已批准但没启动的方案续跑`() = runTest {
        // 进程死在「批准」与「启动」之间：用户批准过这份清单，续跑就是把它执行完
        val h = harness(
            repository = InMemoryCleanupPlanRepository(
                draft(id = "p1", uris = listOf("a", "b"), status = CleanupPlanStatus.APPROVED, approvedAt = NOW - 1),
            ),
        )

        assertEquals(CleanupToolResult.Reply(CleanupToolTexts.STARTED), h.tools.execute("p1"))
        settle()

        val stored = h.repository.plans.getValue("p1")
        assertEquals(CleanupPlanStatus.COMPLETED, stored.status)
        assertEquals(listOf("a", "b"), stored.executedUris)
        assertEquals(NOW - 1, stored.approvedAt) // 续跑不重盖凭据
    }

    @Test
    fun `execute 空串取最近一份未结束的方案`() = runTest {
        val h = harness(
            repository = InMemoryCleanupPlanRepository(
                draft(id = "done", uris = listOf("a", "b"), executed = listOf("a", "b"), status = CleanupPlanStatus.COMPLETED),
                draft(id = "latest", uris = listOf("c", "d"), status = CleanupPlanStatus.APPROVED, approvedAt = NOW),
            ),
        )

        assertEquals(CleanupToolResult.Reply(CleanupToolTexts.STARTED), h.tools.execute(""))
        settle()

        assertEquals(listOf("c", "d"), h.repository.plans.getValue("latest").executedUris)
        assertEquals(CleanupPlanStatus.COMPLETED, h.repository.plans.getValue("done").status) // 终态方案不被选中
    }

    @Test
    fun `execute 空 planId 遇到被停止的方案先提示确认、不续跑`() = runTest {
        // 用户批准后中途停止（CANCELLED，凭据在）；几周后在新对话里说一句「继续」——模型不带 planId 调 execute。
        // 空串解析到的这份方案不是这次对话刚生成的：回复里点名它、让模型先向用户确认，不能悄悄接着回收
        val stopped = draft(
            id = "stopped",
            uris = listOf("a", "b", "c"),
            executed = listOf("a"),
            status = CleanupPlanStatus.CANCELLED,
            approvedAt = NOW,
        )
        val h = harness(repository = InMemoryCleanupPlanRepository(stopped))

        val result = h.tools.execute("") as CleanupToolResult.Reply

        assertTrue("回复点名这份方案与剩余数", result.text.contains("还剩 2 项未处理（planId: stopped）"))
        assertEquals(CleanupToolOutcomeTexts.stoppedNeedsConfirmation(stopped), result.text)
        assertNothingExecuted(h, "stopped")
        assertEquals(CleanupPlanStatus.CANCELLED, h.repository.plans.getValue("stopped").status)
        assertEquals(NOW, h.repository.plans.getValue("stopped").approvedAt) // 凭据保留：用户确认后带 planId 仍可续跑
    }

    @Test
    fun `execute 带上被停止方案的 planId 才续跑`() = runTest {
        // 用户批准后中途停止（CANCELLED，凭据在）；之后还有更新的作废草稿与已完成方案。模型带上它的 planId 调 execute
        // （空串解析到被停止的方案时先确认，见上一条）时要找到那份可续跑的，而不是回「还没有清理方案」
        val h = harness(
            repository = InMemoryCleanupPlanRepository(
                draft(
                    id = "stopped",
                    uris = listOf("a", "b", "c"),
                    executed = listOf("a"),
                    status = CleanupPlanStatus.CANCELLED,
                    approvedAt = NOW,
                ),
                draft(id = "discarded", status = CleanupPlanStatus.CANCELLED).copy(createdAt = NOW + 1),
                draft(id = "done", uris = listOf("d"), executed = listOf("d"), status = CleanupPlanStatus.COMPLETED)
                    .copy(createdAt = NOW + 2),
            ),
        )
        h.backend.library.remove("a")

        assertEquals(CleanupToolResult.Reply(CleanupToolTexts.STARTED), h.tools.execute("stopped"))
        settle()

        val stopped = h.repository.plans.getValue("stopped")
        assertEquals(CleanupPlanStatus.COMPLETED, stopped.status)
        assertEquals(listOf("a", "b", "c"), stopped.executedUris) // 已执行的 a 不重复处理
        assertEquals(listOf(listOf("b", "c")), h.backend.silentBatches)
        // 作废的草稿原样（删除红线：它永不被执行）
        assertEquals(CleanupPlanStatus.CANCELLED, h.repository.plans.getValue("discarded").status)
        assertNull(h.repository.plans.getValue("discarded").approvedAt)
    }

    @Test
    fun `execute 对没有剩余的被中断方案补记完成`() = runTest {
        // 停在「中途停止、其实已全部回收」的方案：勾选的都已在回收站，行却停在 CANCELLED——「执行吧」把它补成 COMPLETED
        val h = harness(
            repository = InMemoryCleanupPlanRepository(
                draft(
                    id = "p1",
                    uris = listOf("a", "b"),
                    executed = listOf("a", "b"),
                    status = CleanupPlanStatus.CANCELLED,
                    approvedAt = NOW,
                ),
            ),
        )
        h.backend.library.remove("a")
        h.backend.library.remove("b")

        assertEquals(CleanupToolResult.Reply(CleanupToolTexts.NOTHING_LEFT), h.tools.execute("p1"))
        settle()

        val row = h.repository.plans.getValue("p1")
        assertEquals(CleanupPlanStatus.COMPLETED, row.status)
        assertEquals(NOW, row.completedAt)
        assertEquals(listOf("a", "b"), row.executedUris)
        assertEquals(NOW, row.approvedAt) // 凭据不动
        assertEquals(
            listOf("p1" to CleanupPlanStatus.EXECUTING, "p1" to CleanupPlanStatus.COMPLETED),
            h.repository.statusCalls,
        )
        assertTrue("没有新东西可回收", h.backend.silentBatches.isEmpty())
        assertNull(h.controller.pendingRequest.value)
        assertEquals(setOf("c", "d", "e"), h.backend.library)
        assertFalse(h.executor.isRunning)
    }

    @Test
    fun `execute 已完成的方案回完成数字、不启动`() = runTest {
        val done = draft(id = "done", uris = listOf("a", "b"), executed = listOf("a", "b"), status = CleanupPlanStatus.COMPLETED)
        val h = harness(repository = InMemoryCleanupPlanRepository(done))

        val result = h.tools.execute("done") as CleanupToolResult.Reply

        assertEquals(CleanupToolTexts.done(done), result.text)
        assertTrue(result.text.contains("移入回收站 2 项"))
        assertTrue(result.text.contains("30 B")) // 10 + 20
        assertNothingExecuted(h, "done")
    }

    @Test
    fun `execute 执行中回进行中、不重复启动`() = runTest {
        val h = harness(repository = InMemoryCleanupPlanRepository(draft(id = "p1", uris = listOf("a", "b"))))
        h.backend.silentAvailable = false // p1 会卡在系统确认，占住执行器
        assertEquals(CleanupApproveResult.Started, h.coordinator.approve("p1"))
        settle()
        assertTrue(h.executor.isRunning)
        val statusBefore = h.repository.statusCalls.toList()

        val result = h.tools.execute("p1") as CleanupToolResult.Reply

        assertEquals(CleanupToolTexts.BUSY, result.text)
        assertEquals("没有第二次启动", statusBefore, h.repository.statusCalls)
        assertTrue(h.executor.isRunning)
        assertNotNull("原请求还在等系统确认", h.controller.pendingRequest.value)
        assertTrue(h.backend.silentBatches.isEmpty())
    }

    // ── storageStory ──

    @Test
    fun `storageStory 文本含三段占用、旧截图数、来源与预计可释放`() = runTest {
        val h = harness(organize = FakeOrganizeRepository(STORY_ITEMS))
        val story = StorageStory.of(STORY_ITEMS, OrganizeCategorizer.board(STORY_ITEMS, NOW), NOW)
        assertTrue("夹具本身要有可释放内容", story.reclaimBytes > 0)

        val result = h.tools.storageStory() as CleanupToolResult.Reply

        assertTrue(result.text.contains("照片 ${CleanupToolTexts.bytes(story.photoPartBytes)}（不含截图）"))
        assertTrue(result.text.contains("视频 ${CleanupToolTexts.bytes(story.videoPartBytes)}（不含录屏）"))
        assertTrue(result.text.contains("截图 ${CleanupToolTexts.bytes(story.screenshotPartBytes)}（含录屏）"))
        assertEquals(1, story.staleScreenshotCount)
        assertTrue(result.text.contains("一年以上的旧截图 1 张"))
        assertTrue(result.text.contains("相机"))
        assertTrue(result.text.contains("微信"))
        assertTrue(result.text.contains("预计可释放 ${CleanupToolTexts.bytes(story.reclaimBytes)}"))
        assertTrue(result.text.contains("prepare_cleanup_plan"))
        assertEquals(1, h.organize.loadCalls)
    }

    private companion object {
        /** 发起请求的聊天会话。 */
        const val SESSION = "session-1"

        /** 生成还在进行时又来问的另一个会话（用户开了新聊天）。 */
        const val OTHER_SESSION = "session-2"

        /** 推过工具内的等待预算（生产 8s；虚拟时间，不耗时）→ 走「先回正在生成」的慢路径。 */
        const val OVER_BUDGET_MS = ChatCleanupTools.PREPARE_BUDGET_MS + 1

        const val KB: Long = 1L shl 10
        const val MB: Long = 1L shl 20

        /** 存储叙事夹具：一组完全重复（DCIM）、一段 2 MB 视频、一张一年以上的 500 KB 截图、一张微信照片。 */
        val STORY_ITEMS: List<OrganizeItem> = listOf(
            dup("a", size = 30),
            dup("b", size = 10),
            media("v1", isVideo = true, captureDate = NOW, size = 2 * MB, path = "DCIM/Camera/v1.mp4"),
            media(
                "s1",
                isVideo = false,
                captureDate = NOW - StorageStory.STALE_SCREENSHOT_AGE_MS,
                size = 500 * KB,
                path = "Pictures/Screenshots/s1.png",
            ),
            wx("w1"),
        )

        private fun media(name: String, isVideo: Boolean, captureDate: Long, size: Long, path: String): OrganizeItem =
            OrganizeItem(
                uri = name,
                isVideo = isVideo,
                captureDate = captureDate,
                sizeBytes = size,
                relativePath = path,
                ocrText = null,
                pixelArea = null,
                labels = null,
                hasFace = false,
                aestheticScore = null,
                faceQualityScore = null,
            )
    }
}
