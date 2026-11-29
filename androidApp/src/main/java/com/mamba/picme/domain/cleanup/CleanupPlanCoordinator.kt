package com.mamba.picme.domain.cleanup

import com.mamba.picme.core.common.Logger
import com.mamba.picme.domain.repository.OrganizeRepository
import com.mamba.picme.domain.usertask.CleanupExecuteTaskAdapter
import java.util.UUID
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/** 批准结果（拒绝原因供界面提示）。 */
sealed interface CleanupApproveResult {
    data object Started : CleanupApproveResult
    data class Rejected(val reason: CleanupRejectReason) : CleanupApproveResult
}

enum class CleanupRejectReason { NOT_FOUND, NOT_DRAFT, NOTHING_SELECTED, UNSUPPORTED, BUSY }

/**
 * AI 清理方案的用例层：生成草稿、批准、放弃、停止、续跑。批准是唯一闸门——
 * 这里之前的任何操作都不写媒体库；执行交给 [CleanupPlanExecutor]。
 */
class CleanupPlanCoordinator(
    private val plans: CleanupPlanRepository,
    private val organizeRepository: OrganizeRepository,
    private val protectionSource: CleanupProtectionSource,
    private val executor: CleanupPlanExecutor,
    private val silentTrash: suspend () -> Boolean,
    private val supported: () -> Boolean,
    private val ioDispatcher: CoroutineDispatcher,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {

    fun observePlan(planId: String): Flow<CleanupPlan?> = plans.observePlan(planId)

    /**
     * 按当前媒体库快照生成待审方案；同一时刻只保留一份草稿（其余作废）。
     * [userKeptUris] = 去重结果页里用户手动改过的保留项，并进保护信号后永不默认勾选。
     */
    suspend fun prepareDraft(userKeptUris: Set<String> = emptySet()): CleanupPlan = withContext(ioDispatcher) {
        val now = clock()
        val base = protectionSource.snapshot()
        val plan = CleanupPlanBuilder.build(
            items = organizeRepository.loadItems(),
            now = now,
            protections = base.copy(userKeptUris = base.userKeptUris + userKeptUris),
            id = newId(),
            createdAt = now,
        )
        plans.cancelOtherDrafts(plan.id, now)
        plans.save(plan)
        plan
    }

    /** 首页「方案详情」入口：30 分钟内已有草稿则复用，否则重新生成。 */
    suspend fun openPlan(userKeptUris: Set<String> = emptySet()): CleanupPlan {
        val now = clock()
        val draft = plans.latestOpenPlan()
        return if (draft != null && draft.status == CleanupPlanStatus.DRAFT && now - draft.createdAt <= DRAFT_TTL_MS) {
            draft
        } else {
            prepareDraft(userKeptUris)
        }
    }

    /** 草稿态下改勾选；其它状态忽略。 */
    suspend fun saveSelection(plan: CleanupPlan) = withContext(ioDispatcher) {
        if (plan.status == CleanupPlanStatus.DRAFT) plans.save(plan)
    }

    /**
     * 唯一的写闸门：只有草稿、勾选非空、平台支持回收站、且没有别的方案在跑才会启动执行。
     * 启动失败（执行器被占）时把方案退回草稿，用户稍后可再试。
     */
    suspend fun approve(planId: String): CleanupApproveResult {
        val plan = plans.getPlan(planId) ?: return CleanupApproveResult.Rejected(CleanupRejectReason.NOT_FOUND)
        if (plan.status != CleanupPlanStatus.DRAFT) return CleanupApproveResult.Rejected(CleanupRejectReason.NOT_DRAFT)
        if (plan.selectedUris.isEmpty()) return CleanupApproveResult.Rejected(CleanupRejectReason.NOTHING_SELECTED)
        if (!supported()) return CleanupApproveResult.Rejected(CleanupRejectReason.UNSUPPORTED)
        if (executor.isRunning) return CleanupApproveResult.Rejected(CleanupRejectReason.BUSY)
        plans.updateStatus(planId, CleanupPlanStatus.APPROVED)
        return if (executor.start(planId)) {
            CleanupApproveResult.Started
        } else {
            plans.updateStatus(planId, CleanupPlanStatus.DRAFT)
            CleanupApproveResult.Rejected(CleanupRejectReason.BUSY)
        }
    }

    /** 放弃草稿：置 CANCELLED（带完成时间）；非草稿不动。 */
    suspend fun discard(planId: String) {
        val plan = plans.getPlan(planId) ?: return
        if (plan.status == CleanupPlanStatus.DRAFT) plans.updateStatus(planId, CleanupPlanStatus.CANCELLED)
    }

    fun cancel(planId: String) = executor.cancel(planId)

    /** 续跑：被停止或被中断的方案，从剩余项继续；没有剩余返回 false。 */
    suspend fun retry(planId: String): Boolean {
        val plan = plans.getPlan(planId) ?: return false
        val resumable = plan.status == CleanupPlanStatus.EXECUTING || plan.status == CleanupPlanStatus.CANCELLED
        if (!resumable || CleanupPlanOps.remainingUris(plan).isEmpty()) return false
        if (executor.isRunning) return false
        plans.updateStatus(planId, CleanupPlanStatus.EXECUTING)
        return executor.start(planId)
    }

    /** 任务适配器的控制口。 */
    suspend fun control(action: String, planId: String) {
        when (action) {
            CleanupExecuteTaskAdapter.ACTION_CANCEL -> cancel(planId)
            CleanupExecuteTaskAdapter.ACTION_RETRY -> retry(planId)
            else -> Logger.w(TAG, "unknown cleanup control action: $action")
        }
    }

    /** 静默回收当前是否可用（方案页「去开启」提示用）。 */
    suspend fun silentTrashAvailable(): Boolean = silentTrash()

    companion object {
        /** 草稿保鲜期：媒体库在这期间大概率已变，超时重新生成。 */
        const val DRAFT_TTL_MS: Long = 30L * 60 * 1000
        private const val TAG = "PoLang:CleanupPlan"
    }
}
