package com.mamba.picme.features.chat.components

import com.mamba.picme.domain.chat.CleanupPlanNotice
import com.mamba.picme.domain.cleanup.CleanupCategory
import com.mamba.picme.domain.cleanup.CleanupPlan
import com.mamba.picme.domain.cleanup.CleanupPlanStatus

/** 方案摘要卡里的一行：类目 + 已勾选张数 + 已勾选字节。 */
internal data class CleanupPlanCardRow(val category: CleanupCategory, val count: Int, val bytes: Long)

/** 方案摘要卡的展示态（纯映射，Compose 只读）。 */
internal sealed interface CleanupPlanCardState {
    /** 方案还在读（Room 首帧未到）。 */
    data object Loading : CleanupPlanCardState
    /** 后台生成方案的结局通知（失败 / 没有可清理内容；「分析完成」带 planId，走 [Ready] 的 updated 态）。 */
    data class Notice(val notice: CleanupPlanNotice) : CleanupPlanCardState
    /** 方案行已不存在。 */
    data object Missing : CleanupPlanCardState
    data class Ready(
        val status: CleanupPlanStatus,
        val selectedCount: Int,
        val reclaimBytes: Long,
        val protectedCount: Int,
        val rows: List<CleanupPlanCardRow>,
        /** 只列出来、没被勾选的大文件照片数（草稿态的说明行用）。 */
        val listedOnlyCount: Int,
        /** 已移入回收站 / 执行清单总数。 */
        val processedCount: Int,
        val freedBytes: Long,
        /** 用户批准过：被停止的方案还能从卡进方案页续跑；作废的草稿没有下一屏可去。 */
        val everApproved: Boolean,
        /** D5「分析完成，方案已更新」卡：标题行下先出一行说明；其余照常渲染方案与入口。 */
        val updated: Boolean = false,
    ) : CleanupPlanCardState {
        val canOpen: Boolean get() = status != CleanupPlanStatus.CANCELLED || everApproved
    }
}

/**
 * 方案摘要卡的展示态映射。按类目汇总时**对同类目的全部分组求和**——一个方案里同类目可有多组
 *（每个重复簇各成一组、转存按来源分组），`toMap` / `associateBy` 会覆盖只留最后一组（Task 10 战报卡踩过）。
 */
internal object CleanupPlanCardUi {
    fun stateOf(notice: CleanupPlanNotice?, loaded: Boolean, plan: CleanupPlan?): CleanupPlanCardState = when {
        notice == CleanupPlanNotice.ANALYSIS_DONE -> analysisDone(loaded, plan)
        notice != null -> CleanupPlanCardState.Notice(notice)
        !loaded -> CleanupPlanCardState.Loading
        plan == null -> CleanupPlanCardState.Missing
        else -> ready(plan)
    }

    /**
     * 「分析完成，方案已更新」卡（D5）：带 planId，照常渲染方案并标「已更新」，不走纯文字的通知卡；
     * 未读到转圈，读到 null 才算「方案不存在」。
     */
    private fun analysisDone(loaded: Boolean, plan: CleanupPlan?): CleanupPlanCardState = when {
        !loaded -> CleanupPlanCardState.Loading
        plan == null -> CleanupPlanCardState.Missing
        else -> ready(plan).copy(updated = true)
    }

    private fun ready(plan: CleanupPlan): CleanupPlanCardState.Ready {
        val rows = CleanupCategory.entries.mapNotNull { category ->
            val chosen = plan.groups
                .filter { group -> group.category == category }
                .flatMap { group -> group.members }
                .filter { member -> member.uri in plan.selectedUris }
            if (chosen.isEmpty()) {
                null
            } else {
                CleanupPlanCardRow(category, chosen.size, chosen.sumOf { member -> member.sizeBytes })
            }
        }
        return CleanupPlanCardState.Ready(
            status = plan.status,
            selectedCount = plan.selectedUris.size,
            reclaimBytes = plan.totalReclaimBytes,
            protectedCount = plan.protectedCount,
            rows = rows,
            listedOnlyCount = listedOnly(plan),
            processedCount = plan.executedUris.size,
            freedBytes = plan.freedBytes,
            everApproved = plan.approvedAt != null,
        )
    }

    private fun listedOnly(plan: CleanupPlan): Int = plan.groups
        .asSequence()
        .filter { group -> group.category == CleanupCategory.LARGE_PHOTO }
        .flatMap { group -> group.members.asSequence() }
        .count { member -> member.uri !in plan.selectedUris }
}
