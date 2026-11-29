package com.mamba.picme.features.gallery.cleanup

import com.mamba.picme.domain.cleanup.CleanupPlan
import com.mamba.picme.domain.cleanup.CleanupPlanOps
import com.mamba.picme.domain.cleanup.CleanupPlanStatus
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
        )
    }

    /** 任务行是本方案的、且正在 RUNNING，才算执行器在跑本方案（任务 id 对不上 / 没任务行 = 没在跑）。 */
    private fun UserTask?.isRunning(planId: String): Boolean =
        this != null && id == CleanupExecuteTaskAdapter.taskIdFor(planId) && status == UserTaskStatus.RUNNING
}
