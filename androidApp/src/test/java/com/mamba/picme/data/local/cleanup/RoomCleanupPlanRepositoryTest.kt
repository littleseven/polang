package com.mamba.picme.data.local.cleanup

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.mamba.picme.data.local.AppDatabase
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
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * [RoomCleanupPlanRepository] 单测（Robolectric + Room 内存库，真实 DAO）。
 * 覆盖：save → observePlan 收到；updateStatus 落库且 completedAt 写入；appendExecuted 追加不丢勾选集；
 * cancelOtherDrafts 只作废别的草稿；latestOpenPlan 按 updatedAt 取最近一条未终态方案。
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
    fun `cancelOtherDrafts cancels only other drafts`() = runTest {
        val repository = repository()
        repository.save(plan("keep", status = CleanupPlanStatus.DRAFT))
        repository.save(plan("draft2", status = CleanupPlanStatus.DRAFT))
        repository.save(plan("approved", status = CleanupPlanStatus.APPROVED))
        repository.save(plan("executing", status = CleanupPlanStatus.EXECUTING))

        repository.cancelOtherDrafts(keepPlanId = "keep", now = 50L)

        assertEquals(CleanupPlanStatus.DRAFT, repository.getPlan("keep")?.status)
        assertEquals(CleanupPlanStatus.CANCELLED, repository.getPlan("draft2")?.status)
        assertEquals(50L, db.cleanupPlanDao().getById("draft2")?.updatedAt)
        assertEquals(CleanupPlanStatus.APPROVED, repository.getPlan("approved")?.status)
        assertEquals(CleanupPlanStatus.EXECUTING, repository.getPlan("executing")?.status)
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
