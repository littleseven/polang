package com.mamba.picme.data.local.cleanup

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.mamba.picme.data.local.AppDatabase
import com.mamba.picme.data.local.entity.CleanupPlanEntity
import com.mamba.picme.domain.cleanup.CleanupPlan
import com.mamba.picme.domain.cleanup.CleanupPlanGroup
import com.mamba.picme.domain.cleanup.CleanupPlanMember
import com.mamba.picme.domain.cleanup.CleanupPlanStatus
import com.mamba.picme.domain.organize.AppSource
import com.mamba.picme.domain.organize.CleanupSuggestionKind
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * [RoomCleanupPlanRepository] 单测（Robolectric + Room 内存库，真实 DAO）。
 * 覆盖：save → observePlan 收到；save 只条件更新草稿行的 payload（执行态 / 草稿行的 status、executedJson 不碰）；
 * updateStatus 落库且终态 completedAt 由仓库派生（非终态清空）；appendExecuted 追加不丢勾选集、
 * 轨迹损坏时中止写入、方案不存在不建行；openPlans 列出全部未终态方案（最近更新在前，每个范围各留一份草稿时按范围在里面找）；
 * latestOpenPlan 取其中最近的一条。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class RoomCleanupPlanRepositoryTest {

    private lateinit var db: AppDatabase
    private var now = 0L

    @Before
    fun setup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun teardown() = db.close()

    @Test
    fun `save then observePlan emits the saved plan`() = runTest {
        val repository = repository()
        repository.save(plan("p1", status = CleanupPlanStatus.DRAFT))

        assertEquals(plan("p1", status = CleanupPlanStatus.DRAFT), repository.observePlan("p1").first())
        assertEquals(plan("p1", status = CleanupPlanStatus.DRAFT), repository.getPlan("p1"))
        assertNull(repository.getPlan("missing"))
    }

    @Test
    fun `updateStatus persists status and completedAt with the clock as updatedAt`() = runTest {
        val repository = repository()
        repository.save(plan("p1"))
        now = 42L

        repository.updateStatus("p1", CleanupPlanStatus.APPROVED)
        assertEquals(CleanupPlanStatus.APPROVED, repository.getPlan("p1")?.status)
        assertNull(repository.getPlan("p1")?.completedAt)

        now = 99L
        repository.updateStatus("p1", CleanupPlanStatus.COMPLETED, completedAt = 99L)
        val completed = repository.getPlan("p1")
        assertEquals(CleanupPlanStatus.COMPLETED, completed?.status)
        assertEquals(99L, completed?.completedAt)
        assertEquals(99L, db.cleanupPlanDao().getById("p1")?.updatedAt)
    }

    @Test
    fun `appendExecuted appends uris in order without touching the selection`() = runTest {
        val repository = repository()
        repository.save(plan("p1"))

        repository.appendExecuted("p1", listOf("content://x/1"))
        repository.appendExecuted("p1", listOf("content://x/2", "content://x/3"))
        // 重复追加同一 uri 不产生重复条目
        repository.appendExecuted("p1", listOf("content://x/1"))

        val executed = listOf("content://x/1", "content://x/2", "content://x/3")
        val reloaded = repository.getPlan("p1")
        assertEquals(executed, reloaded?.executedUris)
        assertEquals(setOf("content://x/1"), reloaded?.selectedUris)
        assertEquals(CleanupPlanStatus.DRAFT, reloaded?.status)
        assertEquals(CleanupPlanCodec.encodeExecuted(executed), db.cleanupPlanDao().getById("p1")?.executedJson)
        // 方案不存在：静默忽略
        repository.appendExecuted("missing", listOf("content://x/9"))
    }

    @Test
    fun `openPlans lists non-terminal plans newest first and drops cancelled drafts`() = runTest {
        val repository = repository()
        assertTrue(repository.openPlans().isEmpty())

        now = 10L
        repository.save(plan("older", status = CleanupPlanStatus.DRAFT))
        now = 20L
        repository.save(plan("newer", status = CleanupPlanStatus.APPROVED))
        now = 30L
        repository.save(plan("done", status = CleanupPlanStatus.COMPLETED))
        now = 40L
        repository.save(plan("cancelled", status = CleanupPlanStatus.CANCELLED))
        assertEquals(listOf("newer", "older"), repository.openPlans().map { plan -> plan.id })

        // 作废同范围的旧草稿走 updateStatus(CANCELLED)：终态带完成时间，之后不再出现在未终态清单里
        now = 50L
        repository.updateStatus("older", CleanupPlanStatus.CANCELLED)
        assertEquals(listOf("newer"), repository.openPlans().map { plan -> plan.id })
        assertEquals(50L, repository.getPlan("older")?.completedAt)
        assertEquals(50L, db.cleanupPlanDao().getById("older")?.updatedAt)
    }

    @Test
    fun `作废同范围的旧草稿时批准凭据一起清掉`() = runTest {
        val repository = repository()
        repository.save(plan("keep"))
        repository.save(plan("stale"))
        // 退回草稿时仍带着批准凭据的草稿（批准后输掉执行器的残留）：作废它时凭据必须一起走
        db.cleanupPlanDao().upsert(db.cleanupPlanDao().getById("stale")!!.copy(approvedAt = 7L))

        repository.updateStatus("stale", CleanupPlanStatus.CANCELLED)

        val stale = repository.getPlan("stale")
        assertEquals(CleanupPlanStatus.CANCELLED, stale?.status)
        assertNull(stale?.approvedAt)
        // 别的范围的草稿不在作废范围：整行不动
        assertEquals(CleanupPlanStatus.DRAFT, repository.getPlan("keep")?.status)
        assertNull(db.cleanupPlanDao().getById("keep")?.completedAt)
    }

    @Test
    fun `latestOpenPlan returns the most recently updated non-terminal plan`() = runTest {
        val repository = repository()
        assertNull(repository.latestOpenPlan())

        now = 10L
        repository.save(plan("older", status = CleanupPlanStatus.DRAFT))
        now = 20L
        repository.save(plan("newer", status = CleanupPlanStatus.APPROVED))
        now = 30L
        repository.save(plan("done", status = CleanupPlanStatus.COMPLETED))
        now = 40L
        repository.save(plan("cancelled", status = CleanupPlanStatus.CANCELLED))

        assertEquals("newer", repository.latestOpenPlan()?.id)

        now = 50L
        repository.updateStatus("newer", CleanupPlanStatus.COMPLETED, completedAt = 50L)
        now = 51L
        repository.updateStatus("older", CleanupPlanStatus.CANCELLED)
        assertNull(repository.latestOpenPlan())
    }

    @Test
    fun `latestOpenPlan also returns a stopped plan that carries the approval credential`() = runTest {
        val repository = repository()
        // 用户批准后中途停止：CANCELLED 但批准凭据还在——对话里「执行吧」不带 planId 也要能找到它续跑
        now = 10L
        repository.save(plan("stopped"))
        repository.approve("stopped", now = 11L)
        repository.updateStatus("stopped", CleanupPlanStatus.EXECUTING)
        repository.updateStatus("stopped", CleanupPlanStatus.CANCELLED)
        // 之后更新的作废草稿（从未批准、没有凭据）与已完成方案：都不算「聊天可以继续的方案」
        now = 20L
        repository.save(plan("discarded", status = CleanupPlanStatus.CANCELLED))
        now = 30L
        repository.save(plan("done", status = CleanupPlanStatus.COMPLETED))

        assertEquals("stopped", repository.latestOpenPlan()?.id)
        assertEquals(11L, repository.latestOpenPlan()?.approvedAt)

        // 续跑完（COMPLETED）之后不再返回
        now = 40L
        repository.updateStatus("stopped", CleanupPlanStatus.COMPLETED, completedAt = 40L)
        assertNull(repository.latestOpenPlan())
    }

    @Test
    fun `saving over an executing plan keeps status and executed uris`() = runTest {
        val repository = repository()
        val draft = plan("p1", status = CleanupPlanStatus.DRAFT)
        repository.save(draft)
        repository.updateStatus("p1", CleanupPlanStatus.EXECUTING)
        repository.appendExecuted("p1", listOf("content://x/1"))

        // 执行中再保存勾选（这里甚至想把 keeper 勾进去）：仓库只条件更新草稿行，执行态整行不动
        now = 1L
        repository.save(draft.copy(selectedUris = setOf("content://x/2")))

        val reloaded = repository.getPlan("p1")
        assertEquals(CleanupPlanStatus.EXECUTING, reloaded?.status)
        assertEquals(listOf("content://x/1"), reloaded?.executedUris)
        assertEquals(setOf("content://x/1"), reloaded?.selectedUris)
        assertEquals(0L, db.cleanupPlanDao().getById("p1")?.updatedAt)
    }

    @Test
    fun `saving over an existing draft row updates the payload and leaves status and executed uris alone`() = runTest {
        val repository = repository()
        db.cleanupPlanDao().upsert(
            CleanupPlanEntity(
                id = "p1", createdAt = 1L, updatedAt = 0L, status = "DRAFT",
                payloadJson = CleanupPlanCodec.encodePayload(plan("p1")),
                executedJson = CleanupPlanCodec.encodeExecuted(listOf("content://x/1")),
                completedAt = null,
            ),
        )

        // 行仍是草稿：勾选集落库；内存里的 status / executedUris 不写回各自的列
        now = 5L
        repository.save(plan("p1", status = CleanupPlanStatus.APPROVED).copy(selectedUris = emptySet()))

        val reloaded = repository.getPlan("p1")
        assertEquals(emptySet<String>(), reloaded?.selectedUris)
        assertEquals(CleanupPlanStatus.DRAFT, reloaded?.status)
        assertEquals(listOf("content://x/1"), reloaded?.executedUris)
        assertEquals(5L, db.cleanupPlanDao().getById("p1")?.updatedAt)
    }

    @Test
    fun `saving a rebuilt draft persists its refreshed createdAt`() = runTest {
        val repository = repository()
        repository.save(plan("p1"))
        assertEquals(1L, repository.getPlan("p1")?.createdAt)

        // D5：去重分析完成后原地重建草稿（同一个 id），createdAt 取现在——必须落库。
        // 方案页按行里的 createdAt 判断「分析是否在方案之后出了新结果」，不刷新就会一直提示可更新。
        now = 5L
        repository.save(plan("p1").copy(createdAt = 5L, selectedUris = emptySet()))

        val reloaded = repository.getPlan("p1")
        assertEquals(5L, reloaded?.createdAt)
        assertEquals(emptySet<String>(), reloaded?.selectedUris)
        assertEquals(CleanupPlanStatus.DRAFT, reloaded?.status)
        assertEquals(5L, db.cleanupPlanDao().getById("p1")?.updatedAt)
    }

    @Test
    fun `appendExecuted leaves a corrupt executed trail byte identical`() = runTest {
        val repository = repository()
        db.cleanupPlanDao().upsert(
            CleanupPlanEntity(
                id = "p1", createdAt = 1L, updatedAt = 1L, status = "EXECUTING",
                payloadJson = CleanupPlanCodec.encodePayload(plan("p1")), executedJson = "not json", completedAt = null,
            ),
        )

        repository.appendExecuted("p1", listOf("content://x/9"))

        // 损坏的轨迹原样保留（绝不被新 uri 覆盖成只剩新 uri），整行一个字节都不写
        assertEquals("not json", db.cleanupPlanDao().getById("p1")?.executedJson)
        assertEquals(1L, db.cleanupPlanDao().getById("p1")?.updatedAt)
    }

    @Test
    fun `appendExecuted for an unknown plan does not create a row`() = runTest {
        val repository = repository()
        repository.appendExecuted("missing", listOf("content://x/9"))
        assertNull(db.cleanupPlanDao().getById("missing"))
    }

    @Test
    fun `moving a completed plan back to executing clears completedAt`() = runTest {
        val repository = repository()
        repository.save(plan("p1"))
        now = 99L
        repository.updateStatus("p1", CleanupPlanStatus.COMPLETED, completedAt = 99L)
        assertEquals(99L, repository.getPlan("p1")?.completedAt)

        now = 100L
        repository.updateStatus("p1", CleanupPlanStatus.EXECUTING)

        val reloaded = repository.getPlan("p1")
        assertEquals(CleanupPlanStatus.EXECUTING, reloaded?.status)
        assertNull(reloaded?.completedAt)
    }

    @Test
    fun `terminal status without an explicit time is stamped with the clock`() = runTest {
        val repository = repository()
        repository.save(plan("done"))
        repository.save(plan("discarded"))

        now = 77L
        repository.updateStatus("done", CleanupPlanStatus.COMPLETED)
        now = 78L
        repository.updateStatus("discarded", CleanupPlanStatus.CANCELLED)

        assertEquals(77L, repository.getPlan("done")?.completedAt)
        assertEquals(78L, repository.getPlan("discarded")?.completedAt)
    }

    @Test
    fun `approve 只对草稿生效`() = runTest {
        val repository = repository()
        repository.save(plan("d"))
        repository.save(plan("gone", status = CleanupPlanStatus.CANCELLED))
        repository.save(plan("run", status = CleanupPlanStatus.EXECUTING))

        now = 42L
        assertTrue(repository.approve("d", now = 42L))
        val approved = repository.getPlan("d")
        assertEquals(CleanupPlanStatus.APPROVED, approved?.status)
        assertEquals(42L, approved?.approvedAt)
        assertNull(approved?.completedAt)
        assertEquals(42L, db.cleanupPlanDao().getById("d")?.updatedAt)

        // 非草稿行：返回 false，整行不动——绝不把已作废 / 执行中的方案重新置为可执行
        val cancelledRow = db.cleanupPlanDao().getById("gone")
        assertFalse(repository.approve("gone", now = 42L))
        assertEquals(CleanupPlanStatus.CANCELLED, repository.getPlan("gone")?.status)
        assertNull(repository.getPlan("gone")?.approvedAt)
        assertEquals(cancelledRow, db.cleanupPlanDao().getById("gone"))
        assertFalse(repository.approve("run", now = 42L))
        assertEquals(CleanupPlanStatus.EXECUTING, repository.getPlan("run")?.status)
        assertNull(repository.getPlan("run")?.approvedAt)

        // 行不存在
        assertFalse(repository.approve("missing", now = 42L))
        assertNull(db.cleanupPlanDao().getById("missing"))
    }

    @Test
    fun `停止执行保留凭据，退回草稿清凭据`() = runTest {
        val repository = repository()
        repository.save(plan("stopped"))
        repository.save(plan("reverted"))
        now = 1L
        assertTrue(repository.approve("stopped", now = 1L))
        assertTrue(repository.approve("reverted", now = 1L))

        // APPROVED → EXECUTING：不经过草稿，凭据保留
        repository.updateStatus("stopped", CleanupPlanStatus.EXECUTING)
        assertEquals(1L, repository.getPlan("stopped")?.approvedAt)

        // 中途停止：EXECUTING → CANCELLED，凭据保留——续跑只认它
        repository.updateStatus("stopped", CleanupPlanStatus.CANCELLED)
        val stopped = repository.getPlan("stopped")
        assertEquals(CleanupPlanStatus.CANCELLED, stopped?.status)
        assertEquals(1L, stopped?.approvedAt)

        // 批准后输掉执行器退回草稿：这一笔作废凭据——之后放弃 / 被新草稿作废都不会变成「可续跑」
        repository.updateStatus("reverted", CleanupPlanStatus.DRAFT)
        val reverted = repository.getPlan("reverted")
        assertEquals(CleanupPlanStatus.DRAFT, reverted?.status)
        assertNull(reverted?.approvedAt)
        assertNull(reverted?.completedAt)

        // 草稿带着凭据离开草稿态（如直接作废）：同样作废凭据
        db.cleanupPlanDao().upsert(db.cleanupPlanDao().getById("reverted")!!.copy(approvedAt = 7L))
        repository.updateStatus("reverted", CleanupPlanStatus.CANCELLED)
        assertNull(repository.getPlan("reverted")?.approvedAt)
    }

    @Test
    fun `放弃只对草稿生效`() = runTest {
        val repository = repository()
        repository.save(plan("d"))
        repository.save(plan("approved", status = CleanupPlanStatus.APPROVED))
        repository.save(plan("executing", status = CleanupPlanStatus.EXECUTING))
        repository.save(plan("done", status = CleanupPlanStatus.COMPLETED))
        repository.save(plan("gone", status = CleanupPlanStatus.CANCELLED))
        // 草稿行带着凭据（批准后输掉执行器退回草稿）：放弃要连凭据一起清
        db.cleanupPlanDao().upsert(db.cleanupPlanDao().getById("d")!!.copy(approvedAt = 7L))
        val others = listOf("approved", "executing", "done", "gone")
        val before = others.associateWith { id -> db.cleanupPlanDao().getById(id) }

        now = 42L
        assertTrue(repository.discardDraft("d"))
        val discarded = repository.getPlan("d")
        assertEquals(CleanupPlanStatus.CANCELLED, discarded?.status)
        assertEquals(42L, discarded?.completedAt)
        assertNull(discarded?.approvedAt)
        assertEquals(42L, db.cleanupPlanDao().getById("d")?.updatedAt)

        // 非草稿行：返回 false，整行一个字节都不动
        for (id in others) {
            assertFalse(repository.discardDraft(id))
            assertEquals(before.getValue(id), db.cleanupPlanDao().getById(id))
        }
        // 行不存在
        assertFalse(repository.discardDraft("missing"))
        assertNull(db.cleanupPlanDao().getById("missing"))
    }

    private fun TestScope.repository(): RoomCleanupPlanRepository =
        RoomCleanupPlanRepository(db.cleanupPlanDao(), StandardTestDispatcher(testScheduler), clock = { now })

    private fun plan(id: String, status: CleanupPlanStatus = CleanupPlanStatus.DRAFT): CleanupPlan = CleanupPlan(
        id = id,
        createdAt = 1L,
        groups = listOf(
            CleanupPlanGroup(
                category = CleanupSuggestionKind.APP_NOISE,
                sourceApp = AppSource.WECHAT,
                members = listOf(
                    CleanupPlanMember("content://x/1", 700L, 5L, keeper = false),
                    CleanupPlanMember("content://x/2", 300L, 6L, keeper = true),
                ),
                preselectedUris = setOf("content://x/1"),
            ),
        ),
        selectedUris = setOf("content://x/1"),
        status = status,
    )
}
