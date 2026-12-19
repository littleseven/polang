package com.mamba.picme.features.gallery.cleanup

import com.mamba.picme.domain.cleanup.CleanupPlanStatus
import com.mamba.picme.domain.cleanup.DedupCoverage
import com.mamba.picme.domain.cleanup.NOW
import com.mamba.picme.domain.cleanup.draft
import com.mamba.picme.domain.usertask.UserTask
import com.mamba.picme.domain.usertask.UserTaskAction
import com.mamba.picme.domain.usertask.UserTaskDestination
import com.mamba.picme.domain.usertask.UserTaskErrorCode
import com.mamba.picme.domain.usertask.UserTaskKind
import com.mamba.picme.domain.usertask.UserTaskStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 方案 → 底栏形态的纯映射（删除路径 UI：被放弃的草稿永不给续跑）。 */
class CleanupPlanUiMapperTest {

    private val now = 1L

    private fun task(
        id: String,
        status: UserTaskStatus = UserTaskStatus.RUNNING,
        progress: Float? = null,
        text: String? = null,
    ): UserTask = UserTask(
        id = id,
        kind = UserTaskKind.CLEANUP_EXECUTE,
        displayName = null,
        status = status,
        progress = progress,
        progressText = text,
        etaMs = null,
        errorCode = null,
        errorDetail = null,
        supportedActions = setOf(UserTaskAction.CANCEL),
        destination = UserTaskDestination.CLEANUP_PLAN,
        updatedAt = NOW,
    )

    @Test
    fun `draft executing and completed states map bottom bar silent hint and protected count`() {
        val enabled = CleanupPlanUiMapper.map(draft(id = "p").copy(protectedCount = 4), task = null, silentAvailable = true, supported = true)
        val approve = enabled.bottomBar as CleanupPlanBottomBar.Approve
        assertEquals(2, approve.selectedCount)
        assertEquals(30L, approve.reclaimBytes)
        assertTrue(approve.enabled)
        assertEquals(CleanupPlanStatus.DRAFT, enabled.status)
        assertEquals(4, enabled.protectedCount)
        assertFalse(enabled.showSilentHint)

        assertFalse(
            (CleanupPlanUiMapper.map(
                draft(id = "p", uris = emptyList()),
                task = null,
                silentAvailable = true,
                supported = true,
            ).bottomBar as CleanupPlanBottomBar.Approve).enabled,
        )
        assertFalse(
            (CleanupPlanUiMapper.map(
                draft(id = "p"),
                task = null,
                silentAvailable = true,
                supported = false,
            ).bottomBar as CleanupPlanBottomBar.Approve).enabled,
        )
        assertTrue(CleanupPlanUiMapper.map(draft(id = "p"), task = null, silentAvailable = false, supported = true).showSilentHint)

        val executingPlan = draft(id = "p", status = CleanupPlanStatus.EXECUTING, approvedAt = now)
        assertFalse(CleanupPlanUiMapper.map(executingPlan, task = null, silentAvailable = false, supported = true).showSilentHint)

        val running = CleanupPlanUiMapper.map(
            executingPlan,
            task = task(id = "cleanup:p", progress = 0.5f, text = "1/2"),
            silentAvailable = true,
            supported = true,
        )
        val runningBar = running.bottomBar as CleanupPlanBottomBar.Running
        assertEquals("1/2", runningBar.progressText)
        assertFalse(runningBar.indeterminate)

        val waitingBar = CleanupPlanUiMapper.map(
            executingPlan,
            task = task(id = "cleanup:p"),
            silentAvailable = true,
            supported = true,
        ).bottomBar as CleanupPlanBottomBar.Running
        assertNull(waitingBar.progressText)
        assertTrue(waitingBar.indeterminate)

        val completed = draft(id = "p", status = CleanupPlanStatus.COMPLETED, approvedAt = now, executed = listOf("a", "b"))
        val done = CleanupPlanUiMapper.map(
            completed,
            task = null,
            silentAvailable = true,
            supported = true,
            partialFailures = 1,
        ).bottomBar as CleanupPlanBottomBar.Done
        assertEquals(30L, done.freedBytes)
        assertEquals(2, done.trashedCount)
        assertEquals(1, done.failedCount)
        assertEquals(
            0,
            (CleanupPlanUiMapper.map(
                completed,
                task = null,
                silentAvailable = true,
                supported = true,
            ).bottomBar as CleanupPlanBottomBar.Done).failedCount,
        )
    }

    @Test
    fun `stopped discarded approved and interrupted states enforce retry and discarded flags`() {
        val stopped = CleanupPlanUiMapper.map(
            draft(id = "p", status = CleanupPlanStatus.CANCELLED, approvedAt = now, executed = listOf("a")),
            task = null, silentAvailable = true, supported = true,
        )
        val stoppedBar = stopped.bottomBar as CleanupPlanBottomBar.Stopped
        assertTrue(stoppedBar.canRetry)
        assertFalse(stoppedBar.interrupted)
        assertFalse(stoppedBar.discarded)
        assertFalse(stopped.discarded)
        assertEquals(1, stoppedBar.trashedCount)

        val drained = CleanupPlanUiMapper.map(
            draft(id = "p", status = CleanupPlanStatus.CANCELLED, approvedAt = now, executed = listOf("a", "b")),
            task = null, silentAvailable = true, supported = true,
        )
        assertFalse((drained.bottomBar as CleanupPlanBottomBar.Stopped).canRetry)

        val discarded = CleanupPlanUiMapper.map(
            draft(id = "p", status = CleanupPlanStatus.CANCELLED, approvedAt = null),
            task = null, silentAvailable = true, supported = true,
        )
        val discardedBar = discarded.bottomBar as CleanupPlanBottomBar.Stopped
        assertFalse(discardedBar.canRetry)
        assertTrue(discardedBar.discarded)
        assertTrue(discarded.discarded)
        assertFalse(discardedBar.interrupted)
        assertEquals(0, discardedBar.trashedCount)
        assertFalse(CleanupPlanUiMapper.map(draft(id = "p"), task = null, silentAvailable = true, supported = true).discarded)

        val approvedBar = CleanupPlanUiMapper.map(
            draft(id = "p", status = CleanupPlanStatus.APPROVED, approvedAt = now),
            task = null, silentAvailable = true, supported = true,
        ).bottomBar as CleanupPlanBottomBar.Stopped
        assertTrue(approvedBar.canRetry)
        assertFalse(approvedBar.discarded)
        assertFalse(approvedBar.interrupted)

        val executing = draft(id = "p", status = CleanupPlanStatus.EXECUTING, approvedAt = now, executed = listOf("a"))
        listOf(
            null,
            task(id = "cleanup:other", progress = 0.5f, text = "1/2"),
            task(id = "cleanup:p", status = UserTaskStatus.FAILED),
        ).forEach { t ->
            val bar = CleanupPlanUiMapper.map(executing, task = t, silentAvailable = true, supported = true).bottomBar as CleanupPlanBottomBar.Stopped
            assertTrue(bar.interrupted)
            assertTrue(bar.canRetry)
        }
    }

    @Test
    fun `dedup banner maps coverage only in draft status`() {
        val expectedByCoverage = mapOf(
            DedupCoverage.Fresh to null,
            DedupCoverage.Analyzing to CleanupPlanDedupBanner.ANALYZING,
            DedupCoverage.Stale to CleanupPlanDedupBanner.STALE,
            DedupCoverage.Updatable to CleanupPlanDedupBanner.UPDATABLE,
        )
        expectedByCoverage.forEach { (coverage, expected) ->
            val state = CleanupPlanUiMapper.map(draft(id = "p"), task = null, silentAvailable = true, supported = true, dedupCoverage = coverage)
            assertEquals("coverage=$coverage", expected, state.dedupBanner)
        }
        assertNull(CleanupPlanUiMapper.map(draft(id = "p"), task = null, silentAvailable = true, supported = true).dedupBanner)

        CleanupPlanStatus.entries.filter { it != CleanupPlanStatus.DRAFT }.forEach { status ->
            expectedByCoverage.keys.forEach { coverage ->
                val state = CleanupPlanUiMapper.map(
                    draft(id = "p", status = status),
                    task = null,
                    silentAvailable = true,
                    supported = true,
                    dedupCoverage = coverage,
                )
                assertNull("status=$status coverage=$coverage", state.dedupBanner)
            }
        }
    }

    @Test
    fun `partialFailureCount and event message lookup cover all branches`() {
        val base = task(id = "cleanup:p", status = UserTaskStatus.COMPLETED)
        assertEquals(0, null.partialFailureCount())
        assertEquals(0, base.partialFailureCount())
        assertEquals(3, base.copy(errorCode = UserTaskErrorCode.PARTIAL_FAILURES, errorDetail = "3").partialFailureCount())
        assertEquals(0, base.copy(errorCode = UserTaskErrorCode.PARTIAL_FAILURES, errorDetail = "x").partialFailureCount())
        assertEquals(0, base.copy(errorCode = UserTaskErrorCode.PROCESS_TERMINATED, errorDetail = "3").partialFailureCount())

        val messages = CleanupPlanMessages(
            busy = "busy",
            nothingSelected = "nothing",
            unsupported = "unsupported",
            notFound = "notFound",
            notDraft = "notDraft",
            expired = "expired",
            actionFailed = "actionFailed",
        )
        mapOf(
            CleanupPlanEvent.BUSY to "busy",
            CleanupPlanEvent.NOTHING_SELECTED to "nothing",
            CleanupPlanEvent.UNSUPPORTED to "unsupported",
            CleanupPlanEvent.NOT_FOUND to "notFound",
            CleanupPlanEvent.NOT_DRAFT to "notDraft",
            CleanupPlanEvent.EXPIRED to "expired",
            CleanupPlanEvent.FAILED to "actionFailed",
        ).forEach { (event, expected) ->
            assertEquals(expected, messages.text(event))
        }
    }
}
