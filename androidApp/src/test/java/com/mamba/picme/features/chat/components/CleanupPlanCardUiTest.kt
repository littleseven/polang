package com.mamba.picme.features.chat.components

import com.mamba.picme.domain.chat.CleanupPlanNotice
import com.mamba.picme.domain.cleanup.CleanupPlan
import com.mamba.picme.domain.cleanup.CleanupPlanGroup
import com.mamba.picme.domain.cleanup.CleanupPlanMember
import com.mamba.picme.domain.cleanup.CleanupPlanStatus
import com.mamba.picme.domain.organize.CleanupSuggestionKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [CleanupPlanCardUi.stateOf] 单元测试（方案摘要卡的纯展示态映射，Compose 只读）。
 * 覆盖：草稿按类目汇总已勾选项（**同类目多组求和**——一个重复簇一组，绝不能 toMap 覆盖只留最后一组）；
 * 没勾选的类目不出行、大文件照片只在被勾选时出行；canOpen（已停止且批准过保留入口，作废的草稿没有）；
 * 通知卡 / 缺失方案 / 未读到 三态优先级；D5「分析完成」卡照常渲染方案并标「已更新」。
 */
class CleanupPlanCardUiTest {

    @Test
    fun `草稿按类目汇总已勾选项`() {
        // 两个完全重复组（同类目 EXACT_DUP，各勾 1 张：b=20、d=40）+ 聊天转存组（e=50、f=60 都勾）
        val plan = plan(
            groups = listOf(dupGroup("a", "b"), dupGroup("c", "d"), plainGroup(CleanupSuggestionKind.APP_NOISE, "e", "f")),
            selected = setOf("b", "d", "e", "f"),
        )

        val state = CleanupPlanCardUi.stateOf(notice = null, loaded = true, plan = plan) as CleanupPlanCardState.Ready

        // 两组 EXACT_DUP 合并成一行：count / bytes 相加（toMap 口径会丢成 1 张 / 20 或 40）
        assertEquals(
            listOf(
                CleanupPlanCardRow(category = CleanupSuggestionKind.EXACT_DUP, count = 2, bytes = 60L),
                CleanupPlanCardRow(category = CleanupSuggestionKind.APP_NOISE, count = 2, bytes = 110L),
            ),
            state.rows,
        )
        assertEquals(CleanupPlanStatus.DRAFT, state.status)
        assertEquals(4, state.selectedCount)
        assertEquals(170L, state.reclaimBytes)
        assertEquals(0, state.listedOnlyCount)
        assertEquals(0, state.processedCount)
        assertEquals(0L, state.freedBytes)
        assertFalse(state.everApproved)
        assertTrue(state.canOpen)
    }

    @Test
    fun `没有勾选的类目不出行；大文件照片只在被勾选时出行`() {
        val stale = plainGroup(CleanupSuggestionKind.STALE_SCREENSHOT, "s1", "s2")
        val large = plainGroup(CleanupSuggestionKind.LARGE_PHOTO, "x", "y")

        // 过期截图整组取消勾选 → 不出行；大文件照片默认只列出不勾选 → 不出行，但计入 listedOnlyCount
        val nothingPicked = plan(groups = listOf(stale, large), selected = emptySet())
        val draft = CleanupPlanCardUi.stateOf(null, true, nothingPicked) as CleanupPlanCardState.Ready
        assertEquals(emptyList<CleanupPlanCardRow>(), draft.rows)
        assertEquals(2, draft.listedOnlyCount)
        assertEquals(0, draft.selectedCount)
        assertEquals(0L, draft.reclaimBytes)

        // 大文件照片被勾了一张 → 出行，listedOnlyCount 只剩另一张
        val oneLarge = plan(groups = listOf(stale, large), selected = setOf("x"))
        val picked = CleanupPlanCardUi.stateOf(null, true, oneLarge) as CleanupPlanCardState.Ready
        assertEquals(listOf(CleanupPlanCardRow(CleanupSuggestionKind.LARGE_PHOTO, count = 1, bytes = 50L)), picked.rows)
        assertEquals(1, picked.listedOnlyCount)
    }

    @Test
    fun `已停止且批准过的方案保留入口，作废的草稿没有入口`() {
        val stoppedApproved = plan(status = CleanupPlanStatus.CANCELLED, approvedAt = APPROVED_AT)
        assertTrue(ready(stoppedApproved).canOpen)
        assertTrue(ready(stoppedApproved).everApproved)

        val cancelledDraft = plan(status = CleanupPlanStatus.CANCELLED, approvedAt = null)
        assertFalse(ready(cancelledDraft).canOpen)
        assertFalse(ready(cancelledDraft).everApproved)

        // 其余状态一律保留入口（草稿可进去批准；执行中 / 已完成可进去看进度与结果）
        CleanupPlanStatus.entries.filter { status -> status != CleanupPlanStatus.CANCELLED }.forEach { status ->
            assertTrue("status=$status", ready(plan(status = status)).canOpen)
        }
    }

    @Test
    fun `通知卡与缺失方案`() {
        // notice 非 null → 通知卡（即便方案流还没到，也优先于 Loading）
        assertEquals(
            CleanupPlanCardState.Notice(CleanupPlanNotice.FAILED),
            CleanupPlanCardUi.stateOf(CleanupPlanNotice.FAILED, loaded = false, plan = null),
        )
        assertEquals(
            CleanupPlanCardState.Notice(CleanupPlanNotice.NOTHING_TO_CLEAN),
            CleanupPlanCardUi.stateOf(CleanupPlanNotice.NOTHING_TO_CLEAN, loaded = true, plan = null),
        )
        // 读到 null 才算「方案不存在」；未读到 = Loading
        assertEquals(CleanupPlanCardState.Missing, CleanupPlanCardUi.stateOf(null, loaded = true, plan = null))
        assertEquals(CleanupPlanCardState.Loading, CleanupPlanCardUi.stateOf(null, loaded = false, plan = null))
        // 读到方案 → Ready（即便首帧未到的标记还在，以已读到的方案为准）
        val readyState = CleanupPlanCardUi.stateOf(null, loaded = true, plan = plan())
        assertTrue(readyState is CleanupPlanCardState.Ready)
    }

    // ── D5：「分析完成，方案已更新」卡照常渲染方案并标「已更新」 ──

    @Test
    fun `ANALYSIS_DONE 且方案已读到 → Ready 且 updated`() {
        val state =
            CleanupPlanCardUi.stateOf(CleanupPlanNotice.ANALYSIS_DONE, loaded = true, plan = plan()) as CleanupPlanCardState.Ready

        assertTrue(state.updated)
        assertEquals(CleanupPlanStatus.DRAFT, state.status)
        assertEquals(listOf(CleanupPlanCardRow(CleanupSuggestionKind.EXACT_DUP, count = 1, bytes = 20L)), state.rows)
        assertTrue("草稿可进去批准：入口照常", state.canOpen)

        // 普通方案卡（没有 notice）不是更新态
        assertFalse(ready(plan()).updated)

        // 还没读到：转圈，而不是当成「方案不存在」
        assertEquals(
            CleanupPlanCardState.Loading,
            CleanupPlanCardUi.stateOf(CleanupPlanNotice.ANALYSIS_DONE, loaded = false, plan = null),
        )
    }

    @Test
    fun `ANALYSIS_DONE 但方案不存在 → Missing`() {
        assertEquals(
            CleanupPlanCardState.Missing,
            CleanupPlanCardUi.stateOf(CleanupPlanNotice.ANALYSIS_DONE, loaded = true, plan = null),
        )
    }

    @Test
    fun `执行进度与释放量取自方案`() {
        // 已回收 b、e：processedCount = executedUris 数，freedBytes = 已回收成员字节和；protectedCount 透传
        val plan = CleanupPlan(
            id = "plan-1",
            createdAt = 1L,
            groups = listOf(dupGroup("a", "b"), plainGroup(CleanupSuggestionKind.APP_NOISE, "e", "f")),
            selectedUris = setOf("b", "e", "f"),
            executedUris = listOf("b", "e"),
            protectedCount = 3,
            status = CleanupPlanStatus.EXECUTING,
            approvedAt = APPROVED_AT,
        )

        val state = ready(plan)

        assertEquals(2, state.processedCount)
        assertEquals(70L, state.freedBytes)
        // 勾选 b(20)+e(50)+f(60)
        assertEquals(130L, state.reclaimBytes)
        assertEquals(3, state.protectedCount)
        assertEquals(CleanupPlanStatus.EXECUTING, state.status)
        assertTrue(state.everApproved)
    }

    private fun ready(plan: CleanupPlan) = CleanupPlanCardUi.stateOf(null, true, plan) as CleanupPlanCardState.Ready

    /** 重复组：[keeper] 保留，[other] 为可回收成员。 */
    private fun dupGroup(keeper: String, other: String) = CleanupPlanGroup(
        category = CleanupSuggestionKind.EXACT_DUP,
        sourceApp = null,
        members = listOf(member(keeper, keeper = true), member(other)),
        preselectedUris = setOf(other),
    )

    private fun plainGroup(kind: CleanupSuggestionKind, first: String, second: String) = CleanupPlanGroup(
        category = kind,
        sourceApp = null,
        members = listOf(member(first), member(second)),
        preselectedUris = setOf(first, second),
    )

    private fun member(uri: String, keeper: Boolean = false) = CleanupPlanMember(
        uri = uri,
        sizeBytes = SIZE_BY_URI.getValue(uri),
        captureDate = 0L,
        keeper = keeper,
    )

    private fun plan(
        groups: List<CleanupPlanGroup> = listOf(dupGroup("a", "b")),
        selected: Set<String> = setOf("b"),
        status: CleanupPlanStatus = CleanupPlanStatus.DRAFT,
        approvedAt: Long? = null,
    ) = CleanupPlan(
        id = "plan-1",
        createdAt = 1L,
        groups = groups,
        selectedUris = selected,
        status = status,
        approvedAt = approvedAt,
    )

    private companion object {
        const val APPROVED_AT = 5L

        /** a=10 b=20 c=30 d=40 e=50 f=60 s1=70 s2=80 x=50 y=60（字节）。 */
        val SIZE_BY_URI = mapOf(
            "a" to 10L, "b" to 20L, "c" to 30L, "d" to 40L, "e" to 50L, "f" to 60L,
            "s1" to 70L, "s2" to 80L, "x" to 50L, "y" to 60L,
        )
    }
}
