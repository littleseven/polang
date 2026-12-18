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
    fun `save observes plan, refreshes draft payload and createdAt, and ignores executing rows`() = runTest {
        val repository = repository()
        val initial = plan("p1", status = CleanupPlanStatus.DRAFT)
        repository.save(initial)
        assertEquals(initial, repository.observePlan("p1").first())
        assertNull(repository.getPlan("missing"))

        // Updating draft updates payload + createdAt while keeping status/executedUris columns intact
        now = 5L
        repository.appendExecuted("p1", listOf("content://x/1"))
        repository.save(plan("p1", status = CleanupPlanStatus.APPROVED).copy(createdAt = 5L, selectedUris = emptySet()))
        val updatedDraft = repository.getPlan("p1")!!
        assertEquals(5L, updatedDraft.createdAt)
        assertEquals(emptySet<String>(), updatedDraft.selectedUris)
        assertEquals(CleanupPlanStatus.DRAFT, updatedDraft.status)
        assertEquals(listOf("content://x/1"), updatedDraft.executedUris)

        // Executing row is untouched by save
        repository.updateStatus("p1", CleanupPlanStatus.EXECUTING)
        val beforeExec = db.cleanupPlanDao().getById("p1")
        now = 10L
        repository.save(initial.copy(selectedUris = setOf("content://x/2")))
        assertEquals(beforeExec, db.cleanupPlanDao().getById("p1"))
    }

    @Test
    fun `updateStatus stamps or clears completedAt and manages approval credential`() = runTest {
        val repository = repository()
        repository.save(plan("p1"))
        now = 42L
        repository.updateStatus("p1", CleanupPlanStatus.APPROVED)
        assertNull(repository.getPlan("p1")?.completedAt)

        now = 77L
        repository.updateStatus("p1", CleanupPlanStatus.COMPLETED)
        assertEquals(77L, repository.getPlan("p1")?.completedAt)

        now = 100L
        repository.updateStatus("p1", CleanupPlanStatus.EXECUTING)
        assertNull(repository.getPlan("p1")?.completedAt)

        // Stopped executing keeps approvedAt; reverting to DRAFT or cancelling DRAFT clears approvedAt
        repository.save(plan("stopped"))
        repository.save(plan("reverted"))
        assertTrue(repository.approve("stopped", now = 1L))
        assertTrue(repository.approve("reverted", now = 1L))
        repository.updateStatus("stopped", CleanupPlanStatus.EXECUTING)
        repository.updateStatus("stopped", CleanupPlanStatus.CANCELLED)
        assertEquals(1L, repository.getPlan("stopped")?.approvedAt)

        repository.updateStatus("reverted", CleanupPlanStatus.DRAFT)
        assertNull(repository.getPlan("reverted")?.approvedAt)
        db.cleanupPlanDao().upsert(db.cleanupPlanDao().getById("reverted")!!.copy(approvedAt = 7L))
        repository.updateStatus("reverted", CleanupPlanStatus.CANCELLED)
        assertNull(repository.getPlan("reverted")?.approvedAt)
    }

    @Test
    fun `appendExecuted deduplicates in order, preserves corrupt trail, and ignores missing rows`() = runTest {
        val repository = repository()
        repository.save(plan("p1"))
        repository.appendExecuted("p1", listOf("content://x/1"))
        repository.appendExecuted("p1", listOf("content://x/2", "content://x/3", "content://x/1"))
        val expected = listOf("content://x/1", "content://x/2", "content://x/3")
        assertEquals(expected, repository.getPlan("p1")?.executedUris)
        assertEquals(setOf("content://x/1"), repository.getPlan("p1")?.selectedUris)

        repository.appendExecuted("missing", listOf("content://x/9"))
        assertNull(db.cleanupPlanDao().getById("missing"))

        db.cleanupPlanDao().upsert(
            CleanupPlanEntity(
                id = "bad", createdAt = 1L, updatedAt = 1L, status = "EXECUTING",
                payloadJson = CleanupPlanCodec.encodePayload(plan("bad")), executedJson = "not json", completedAt = null,
            ),
        )
        repository.appendExecuted("bad", listOf("content://x/9"))
        assertEquals("not json", db.cleanupPlanDao().getById("bad")?.executedJson)
        assertEquals(1L, db.cleanupPlanDao().getById("bad")?.updatedAt)
    }

    @Test
    fun `openPlans and latestOpenPlan order non-terminal plans and include resumable stopped plans`() = runTest {
        val repository = repository()
        assertTrue(repository.openPlans().isEmpty())
        assertNull(repository.latestOpenPlan())

        now = 10L; repository.save(plan("older", status = CleanupPlanStatus.DRAFT))
        now = 20L; repository.save(plan("newer", status = CleanupPlanStatus.APPROVED))
        now = 30L; repository.save(plan("done", status = CleanupPlanStatus.COMPLETED))
        now = 40L; repository.save(plan("cancelled", status = CleanupPlanStatus.CANCELLED))
        assertEquals(listOf("newer", "older"), repository.openPlans().map { it.id })
        assertEquals("newer", repository.latestOpenPlan()?.id)

        now = 50L; repository.updateStatus("newer", CleanupPlanStatus.COMPLETED, completedAt = 50L)
        now = 51L; repository.updateStatus("older", CleanupPlanStatus.CANCELLED)
        assertNull(repository.latestOpenPlan())

        // Resumable stopped plan (CANCELLED with approvedAt) is returned by latestOpenPlan until completed
        now = 60L; repository.save(plan("stopped"))
        repository.approve("stopped", now = 61L)
        repository.updateStatus("stopped", CleanupPlanStatus.EXECUTING)
        repository.updateStatus("stopped", CleanupPlanStatus.CANCELLED)
        assertEquals("stopped", repository.latestOpenPlan()?.id)
        assertEquals(61L, repository.latestOpenPlan()?.approvedAt)
        now = 70L; repository.updateStatus("stopped", CleanupPlanStatus.COMPLETED, completedAt = 70L)
        assertNull(repository.latestOpenPlan())
    }

    @Test
    fun `approve and discardDraft only mutate DRAFT rows`() = runTest {
        val repository = repository()
        repository.save(plan("d1"))
        repository.save(plan("d2"))
        repository.save(plan("gone", status = CleanupPlanStatus.CANCELLED))
        repository.save(plan("run", status = CleanupPlanStatus.EXECUTING))
        repository.save(plan("approved", status = CleanupPlanStatus.APPROVED))
        repository.save(plan("done", status = CleanupPlanStatus.COMPLETED))

        now = 42L
        assertTrue(repository.approve("d1", now = 42L))
        assertEquals(CleanupPlanStatus.APPROVED, repository.getPlan("d1")?.status)
        assertEquals(42L, repository.getPlan("d1")?.approvedAt)
        assertFalse(repository.approve("gone", now = 42L))
        assertFalse(repository.approve("run", now = 42L))
        assertFalse(repository.approve("missing", now = 42L))

        db.cleanupPlanDao().upsert(db.cleanupPlanDao().getById("d2")!!.copy(approvedAt = 7L))
        val nonDraftIds = listOf("approved", "run", "done", "gone")
        val beforeRows = nonDraftIds.associateWith { id -> db.cleanupPlanDao().getById(id) }
        assertTrue(repository.discardDraft("d2"))
        assertEquals(CleanupPlanStatus.CANCELLED, repository.getPlan("d2")?.status)
        assertNull(repository.getPlan("d2")?.approvedAt)
        nonDraftIds.forEach { id ->
            assertFalse(repository.discardDraft(id))
            assertEquals(beforeRows.getValue(id), db.cleanupPlanDao().getById(id))
        }
        assertFalse(repository.discardDraft("missing"))
    }

    @Test
    fun `latest completion and active execution drive reminder suppression`() = runTest {
        val repository = repository()
        assertNull(repository.latestCompletedAt())
        assertFalse(repository.hasActiveExecution())

        repository.save(plan("done", status = CleanupPlanStatus.COMPLETED))
        now = 88L
        repository.updateStatus("done", CleanupPlanStatus.COMPLETED)
        assertEquals(88L, repository.latestCompletedAt())

        repository.save(plan("running", status = CleanupPlanStatus.EXECUTING))
        assertTrue(repository.hasActiveExecution())
    }

    private fun TestScope.repository(): RoomCleanupPlanRepository =
        RoomCleanupPlanRepository(
            dao = db.cleanupPlanDao(),
            routineDao = db.routineCleanupPlanDao(),
            ioDispatcher = StandardTestDispatcher(testScheduler),
            clock = { now },
        )

    private fun plan(id: String, status: CleanupPlanStatus = CleanupPlanStatus.DRAFT): CleanupPlan = CleanupPlan(
        id = id, createdAt = 1L,
        groups = listOf(
            CleanupPlanGroup(
                category = CleanupSuggestionKind.APP_NOISE, sourceApp = AppSource.WECHAT,
                members = listOf(
                    CleanupPlanMember("content://x/1", 700L, 5L, keeper = false),
                    CleanupPlanMember("content://x/2", 300L, 6L, keeper = true),
                ),
                preselectedUris = setOf("content://x/1"),
            ),
        ),
        selectedUris = setOf("content://x/1"), status = status,
    )
}
