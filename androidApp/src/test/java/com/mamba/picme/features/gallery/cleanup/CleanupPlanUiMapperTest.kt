package com.mamba.picme.features.gallery.cleanup

import com.mamba.picme.domain.cleanup.CleanupPlan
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

    @Test
    fun `草稿态给出批准栏且勾选为空时不可批准`() {
        val enabled = CleanupPlanUiMapper.map(draft(id = "p"), task = null, silentAvailable = true, supported = true)
        val approve = enabled.bottomBar as CleanupPlanBottomBar.Approve
        assertEquals(2, approve.selectedCount)
        assertEquals(30L, approve.reclaimBytes) // 10 + 20
        assertTrue(approve.enabled)
        assertEquals(CleanupPlanStatus.DRAFT, enabled.status)
        assertEquals(2, enabled.selectedCount)
        assertFalse(enabled.showSilentHint)

        val empty = draft(id = "p", uris = emptyList())
        val disabled = CleanupPlanUiMapper.map(empty, task = null, silentAvailable = true, supported = true)
        assertFalse((disabled.bottomBar as CleanupPlanBottomBar.Approve).enabled)

        // 平台不支持回收站：同样禁用批准
        val unsupported = CleanupPlanUiMapper.map(draft(id = "p"), task = null, silentAvailable = true, supported = false)
        assertFalse((unsupported.bottomBar as CleanupPlanBottomBar.Approve).enabled)
    }

    @Test
    fun `静默不可用时草稿态显示去开启提示`() {
        val hint = CleanupPlanUiMapper.map(draft(id = "p"), task = null, silentAvailable = false, supported = true)
        assertTrue(hint.showSilentHint)
        assertEquals(0, hint.protectedCount)

        // 非草稿态不提示（已经没有「清理无需逐次确认」可开）
        val running = draft(id = "p", status = CleanupPlanStatus.EXECUTING, approvedAt = now)
        val noHint = CleanupPlanUiMapper.map(running, task = null, silentAvailable = false, supported = true)
        assertFalse(noHint.showSilentHint)
    }

    @Test
    fun `执行中映射为进度栏且等待确认时进度为不定`() {
        val plan = draft(id = "p", status = CleanupPlanStatus.EXECUTING, approvedAt = now)
        val running = CleanupPlanUiMapper.map(
            plan,
            task = task(id = "cleanup:p", progress = 0.5f, text = "1/2"),
            silentAvailable = true,
            supported = true,
        )
        val bar = running.bottomBar as CleanupPlanBottomBar.Running
        assertEquals("1/2", bar.progressText)
        assertFalse(bar.indeterminate)

        // 等待系统确认：进度为 null → 不定态
        val waiting = CleanupPlanUiMapper.map(
            plan,
            task = task(id = "cleanup:p", progress = null, text = null),
            silentAvailable = true,
            supported = true,
        )
        val waitingBar = waiting.bottomBar as CleanupPlanBottomBar.Running
        assertNull(waitingBar.progressText)
        assertTrue(waitingBar.indeterminate)
    }

    @Test
    fun `完成后给出分享栏并带上失败数`() {
        val plan = draft(id = "p", status = CleanupPlanStatus.COMPLETED, approvedAt = now, executed = listOf("a", "b"))
        val state = CleanupPlanUiMapper.map(plan, task = null, silentAvailable = true, supported = true, partialFailures = 1)
        val done = state.bottomBar as CleanupPlanBottomBar.Done
        assertEquals(30L, done.freedBytes)
        assertEquals(2, done.trashedCount)
        assertEquals(1, done.failedCount)

        // 没有失败数：默认 0
        val clean = CleanupPlanUiMapper.map(plan, task = null, silentAvailable = true, supported = true)
        assertEquals(0, (clean.bottomBar as CleanupPlanBottomBar.Done).failedCount)
    }

    @Test
    fun `被停止且还有剩余时可续跑，已完成不可续跑`() {
        // 用户批准后被停止，还剩 b 没处理 → 可续跑
        val stopped = draft(
            id = "p",
            status = CleanupPlanStatus.CANCELLED,
            approvedAt = now,
            executed = listOf("a"),
        )
        val state = CleanupPlanUiMapper.map(stopped, task = null, silentAvailable = true, supported = true)
        val bar = state.bottomBar as CleanupPlanBottomBar.Stopped
        assertTrue(bar.canRetry)
        assertFalse(bar.interrupted)
        assertFalse(bar.discarded)
        assertEquals(1, bar.trashedCount)

        // 全部处理完的停止态：没有剩余，不续跑
        val drained = draft(id = "p", status = CleanupPlanStatus.CANCELLED, approvedAt = now, executed = listOf("a", "b"))
        val drainedState = CleanupPlanUiMapper.map(drained, task = null, silentAvailable = true, supported = true)
        assertFalse((drainedState.bottomBar as CleanupPlanBottomBar.Stopped).canRetry)

        // 已完成：走 Done 栏，不是 Stopped
        val completed = draft(id = "p", status = CleanupPlanStatus.COMPLETED, approvedAt = now, executed = listOf("a", "b"))
        val completedState = CleanupPlanUiMapper.map(completed, task = null, silentAvailable = true, supported = true)
        assertTrue(completedState.bottomBar is CleanupPlanBottomBar.Done)
    }

    @Test
    fun `被放弃的草稿不显示续跑并给出中性的结束栏`() {
        // 放弃的草稿同为 CANCELLED，但 approvedAt == null：什么都没跑过
        val discarded = draft(id = "p", status = CleanupPlanStatus.CANCELLED, approvedAt = null)
        val state = CleanupPlanUiMapper.map(discarded, task = null, silentAvailable = true, supported = true)
        val bar = state.bottomBar as CleanupPlanBottomBar.Stopped
        assertFalse(bar.canRetry)
        assertTrue(bar.discarded)
        assertFalse(bar.interrupted)
        assertEquals(0, bar.trashedCount)
    }

    @Test
    fun `被放弃的草稿的摘要态标为已放弃，其它状态不标`() {
        // 真机：放弃后摘要卡仍写「已勾选 2 项 · 移入回收站」，像还有一次待执行的清理
        val discarded = draft(id = "p", status = CleanupPlanStatus.CANCELLED, approvedAt = null)
        assertTrue(CleanupPlanUiMapper.map(discarded, task = null, silentAvailable = true, supported = true).discarded)

        // 被停止的执行（批准过）与草稿都不是「已放弃」
        val stopped = draft(id = "p", status = CleanupPlanStatus.CANCELLED, approvedAt = now)
        assertFalse(CleanupPlanUiMapper.map(stopped, task = null, silentAvailable = true, supported = true).discarded)
        assertFalse(CleanupPlanUiMapper.map(draft(id = "p"), task = null, silentAvailable = true, supported = true).discarded)
    }

    @Test
    fun `已批准但没启动的方案可续跑`() {
        // 进程死在批准与启动之间：APPROVED 且凭据在 → 用户批准过这份清单，可续跑
        val approved = draft(id = "p", status = CleanupPlanStatus.APPROVED, approvedAt = now)
        val state = CleanupPlanUiMapper.map(approved, task = null, silentAvailable = true, supported = true)
        val bar = state.bottomBar as CleanupPlanBottomBar.Stopped
        assertTrue(bar.canRetry)
        assertFalse(bar.discarded)
        assertFalse(bar.interrupted)
    }

    @Test
    fun `执行中但执行器没在跑视为被中断可续跑`() {
        // 方案 EXECUTING 而任务行不是 RUNNING（没任务行 = 进程被杀）：视为被中断
        val plan = draft(id = "p", status = CleanupPlanStatus.EXECUTING, approvedAt = now, executed = listOf("a"))
        val orphan = CleanupPlanUiMapper.map(plan, task = null, silentAvailable = true, supported = true)
        val orphanBar = orphan.bottomBar as CleanupPlanBottomBar.Stopped
        assertTrue(orphanBar.interrupted)
        assertTrue(orphanBar.canRetry)

        // 任务行是别的方案的（planId 对不上）：同样视为没在跑本方案
        val other = CleanupPlanUiMapper.map(
            plan,
            task = task(id = "cleanup:other", progress = 0.5f, text = "1/2"),
            silentAvailable = true,
            supported = true,
        )
        assertTrue((other.bottomBar as CleanupPlanBottomBar.Stopped).interrupted)

        // 任务行 FAILED(PROCESS_TERMINATED)：也不是 RUNNING → 被中断
        val failedTask = task(id = "cleanup:p", status = UserTaskStatus.FAILED)
        val failed = CleanupPlanUiMapper.map(plan, task = failedTask, silentAvailable = true, supported = true)
        assertTrue((failed.bottomBar as CleanupPlanBottomBar.Stopped).interrupted)
    }

    /** 任务中心同一条任务行（照 UserTaskRegistry 的形态直接构造）。 */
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
    fun `partialFailureCount 只在 PARTIAL_FAILURES 且 detail 可解析时计数`() {
        val base = task(id = "cleanup:p", status = UserTaskStatus.COMPLETED)
        assertEquals(0, null.partialFailureCount())
        assertEquals(0, base.partialFailureCount())
        assertEquals(3, base.copy(errorCode = UserTaskErrorCode.PARTIAL_FAILURES, errorDetail = "3").partialFailureCount())
        assertEquals(0, base.copy(errorCode = UserTaskErrorCode.PARTIAL_FAILURES, errorDetail = "x").partialFailureCount())
        assertEquals(0, base.copy(errorCode = UserTaskErrorCode.PROCESS_TERMINATED, errorDetail = "3").partialFailureCount())
    }

    @Test
    fun `事件文案查表覆盖全部事件`() {
        val messages = CleanupPlanMessages(
            busy = "busy",
            nothingSelected = "nothing",
            unsupported = "unsupported",
            notFound = "notFound",
            notDraft = "notDraft",
            expired = "expired",
            actionFailed = "actionFailed",
        )
        assertEquals("busy", messages.text(CleanupPlanEvent.BUSY))
        assertEquals("nothing", messages.text(CleanupPlanEvent.NOTHING_SELECTED))
        assertEquals("unsupported", messages.text(CleanupPlanEvent.UNSUPPORTED))
        assertEquals("notFound", messages.text(CleanupPlanEvent.NOT_FOUND))
        assertEquals("notDraft", messages.text(CleanupPlanEvent.NOT_DRAFT))
        assertEquals("expired", messages.text(CleanupPlanEvent.EXPIRED))
        assertEquals("actionFailed", messages.text(CleanupPlanEvent.FAILED))
    }

    @Test
    fun `受保护计数透传`() {
        val plan: CleanupPlan = draft(id = "p").copy(protectedCount = 4)
        val state = CleanupPlanUiMapper.map(plan, task = null, silentAvailable = true, supported = true)
        assertEquals(4, state.protectedCount)
    }

    // ── D5：重复照片分析横幅（只属于草稿态） ──

    @Test
    fun `草稿在分析中显示分析中横幅`() {
        val state = CleanupPlanUiMapper.map(
            plan = draft(id = "p"),
            task = null,
            silentAvailable = true,
            supported = true,
            dedupCoverage = DedupCoverage.Analyzing,
        )

        assertEquals(CleanupPlanDedupBanner.ANALYZING, state.dedupBanner)
    }

    @Test
    fun `草稿结果过旧显示可开始分析的横幅`() {
        val state = CleanupPlanUiMapper.map(
            plan = draft(id = "p"),
            task = null,
            silentAvailable = true,
            supported = true,
            dedupCoverage = DedupCoverage.Stale,
        )

        assertEquals(CleanupPlanDedupBanner.STALE, state.dedupBanner)
    }

    @Test
    fun `有新结果显示可更新横幅`() {
        val state = CleanupPlanUiMapper.map(
            plan = draft(id = "p"),
            task = null,
            silentAvailable = true,
            supported = true,
            dedupCoverage = DedupCoverage.Updatable,
        )

        assertEquals(CleanupPlanDedupBanner.UPDATABLE, state.dedupBanner)
    }

    @Test
    fun `新鲜或非草稿不显示横幅`() {
        // 结果新鲜：不显示；不传覆盖状态（既有调用方 / 既有测试）默认就是新鲜
        val fresh = CleanupPlanUiMapper.map(
            plan = draft(id = "p"),
            task = null,
            silentAvailable = true,
            supported = true,
            dedupCoverage = DedupCoverage.Fresh,
        )
        assertNull(fresh.dedupBanner)
        assertNull(CleanupPlanUiMapper.map(draft(id = "p"), task = null, silentAvailable = true, supported = true).dedupBanner)

        // 横幅只属于草稿：已批准 / 执行中 / 完成 / 已结束一律不显示，哪怕信号是分析中、过旧或有新结果
        val coverages = listOf(DedupCoverage.Fresh, DedupCoverage.Analyzing, DedupCoverage.Stale, DedupCoverage.Updatable)
        CleanupPlanStatus.entries.filter { status -> status != CleanupPlanStatus.DRAFT }.forEach { status ->
            coverages.forEach { coverage ->
                val state = CleanupPlanUiMapper.map(
                    plan = draft(id = "p", status = status),
                    task = null,
                    silentAvailable = true,
                    supported = true,
                    dedupCoverage = coverage,
                )
                assertNull("status=$status coverage=$coverage", state.dedupBanner)
            }
        }
    }
}
