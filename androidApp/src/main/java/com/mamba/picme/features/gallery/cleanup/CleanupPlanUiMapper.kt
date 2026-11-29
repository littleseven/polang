package com.mamba.picme.features.gallery.cleanup

import com.mamba.picme.domain.cleanup.CleanupPlan
import com.mamba.picme.domain.cleanup.CleanupPlanOps
import com.mamba.picme.domain.cleanup.CleanupPlanStatus
import com.mamba.picme.domain.cleanup.DedupCoverage
import com.mamba.picme.domain.usertask.CleanupExecuteTaskAdapter
import com.mamba.picme.domain.usertask.UserTask
import com.mamba.picme.domain.usertask.UserTaskStatus

/** 方案页底栏形态（纯数据，界面只负责渲染）。 */
sealed interface CleanupPlanBottomBar {
    data class Approve(val selectedCount: Int, val reclaimBytes: Long, val enabled: Boolean) : CleanupPlanBottomBar
    data class Running(val progressText: String?, val indeterminate: Boolean) : CleanupPlanBottomBar
    data class Done(val freedBytes: Long, val trashedCount: Int, val failedCount: Int) : CleanupPlanBottomBar
    data class Stopped(
        val trashedCount: Int,
        val interrupted: Boolean,
        val canRetry: Boolean,
        /** 被放弃的草稿（从未批准）：什么都没跑过，只给中性的「方案已结束」+ 完成。 */
        val discarded: Boolean = false,
    ) : CleanupPlanBottomBar
}

/** 方案页的重复照片分析横幅（Agent 清理 spec §15 D5）；与 [CleanupPlanBottomBar] 同为 [CleanupPlanUiState] 的纯数据形态。 */
enum class CleanupPlanDedupBanner { ANALYZING, STALE, UPDATABLE }

data class CleanupPlanUiState(
    val status: CleanupPlanStatus,
    val selectedCount: Int,
    val reclaimBytes: Long,
    val protectedCount: Int,
    /** 草稿态且静默回收不可用：显示「去开启」提示。 */
    val showSilentHint: Boolean,
    val bottomBar: CleanupPlanBottomBar,
    /** 被放弃的草稿（从未批准）：摘要卡不再写「已勾选 N 项 · 移入回收站」，改说「已放弃，没有清理任何内容」。 */
    val discarded: Boolean = false,
    /** 草稿态下，重复照片分析相对这份方案的提示（null = 不显示）。 */
    val dedupBanner: CleanupPlanDedupBanner? = null,
)

/**
 * 方案 → 界面状态（纯函数）。执行态读的是任务中心同一条任务（[task]）：
 * 方案 EXECUTING 而任务不在 RUNNING = 上次执行被进程终止打断（可续跑）。
 */
object CleanupPlanUiMapper {

    fun map(
        plan: CleanupPlan,
        task: UserTask?,
        silentAvailable: Boolean,
        supported: Boolean,
        partialFailures: Int = 0,
        /** 重复照片分析相对这份方案的状态（D5）：只决定草稿态的横幅，默认新鲜 = 不显示。 */
        dedupCoverage: DedupCoverage = DedupCoverage.Fresh,
    ): CleanupPlanUiState {
        val running = plan.status == CleanupPlanStatus.EXECUTING && task.isRunning(plan.id)
        val interrupted = plan.status == CleanupPlanStatus.EXECUTING && !running
        // 续跑只认批准凭据：被放弃的草稿也是 CANCELLED，但没人批准过它，永不显示「继续清理」
        val stopped = plan.status == CleanupPlanStatus.CANCELLED
        val discarded = stopped && !CleanupPlanOps.isResumable(plan)
        val canRetry = (interrupted || stopped || plan.status == CleanupPlanStatus.APPROVED) &&
            CleanupPlanOps.isResumable(plan) &&
            CleanupPlanOps.remainingUris(plan).isNotEmpty()
        val bottomBar = when {
            plan.status == CleanupPlanStatus.DRAFT -> CleanupPlanBottomBar.Approve(
                selectedCount = plan.selectedUris.size,
                reclaimBytes = plan.totalReclaimBytes,
                enabled = plan.selectedUris.isNotEmpty() && supported,
            )
            running -> CleanupPlanBottomBar.Running(
                progressText = task?.progressText,
                indeterminate = task?.progress == null,
            )
            plan.status == CleanupPlanStatus.COMPLETED -> CleanupPlanBottomBar.Done(
                freedBytes = plan.freedBytes,
                trashedCount = plan.executedUris.size,
                failedCount = partialFailures,
            )
            else -> CleanupPlanBottomBar.Stopped(
                trashedCount = plan.executedUris.size,
                interrupted = interrupted,
                canRetry = canRetry,
                discarded = discarded,
            )
        }
        return CleanupPlanUiState(
            status = plan.status,
            selectedCount = plan.selectedUris.size,
            reclaimBytes = plan.totalReclaimBytes,
            protectedCount = plan.protectedCount,
            showSilentHint = plan.status == CleanupPlanStatus.DRAFT && !silentAvailable,
            bottomBar = bottomBar,
            discarded = discarded,
            dedupBanner = dedupBanner(plan, dedupCoverage),
        )
    }

    /** 横幅只属于草稿：已批准 / 执行中 / 完成 / 已结束一律不显示，分析状态再怎么变也不提。 */
    private fun dedupBanner(plan: CleanupPlan, dedupCoverage: DedupCoverage): CleanupPlanDedupBanner? =
        if (plan.status != CleanupPlanStatus.DRAFT) {
            null
        } else {
            when (dedupCoverage) {
                DedupCoverage.Analyzing -> CleanupPlanDedupBanner.ANALYZING
                DedupCoverage.Stale -> CleanupPlanDedupBanner.STALE
                DedupCoverage.Updatable -> CleanupPlanDedupBanner.UPDATABLE
                DedupCoverage.Fresh -> null
            }
        }

    /** 任务行是本方案的、且正在 RUNNING，才算执行器在跑本方案（任务 id 对不上 / 没任务行 = 没在跑）。 */
    private fun UserTask?.isRunning(planId: String): Boolean =
        this != null && id == CleanupExecuteTaskAdapter.taskIdFor(planId) && status == UserTaskStatus.RUNNING
}
