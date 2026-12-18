package com.mamba.picme.domain.cleanup

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/**
 * 内存方案表（协调器 / 方案页 ViewModel 测试共用）：照 Room 语义——
 * [save] 只改 DRAFT 的明细与 createdAt、[approve] 只批准草稿并盖批准凭据、终态带完成时间、非终态清空 completedAt、
 * 批准凭据随进出草稿作废（同 DAO updateStatus 的 CASE，见 [transition]）、[discardDraft] 只对草稿生效、
 * [appendExecuted] 去重追加。
 */
internal class InMemoryCleanupPlanRepository(vararg initial: CleanupPlan) : CleanupPlanRepository {
    private val table = MutableStateFlow(initial.associateBy { plan -> plan.id })
    private val updatedAt = initial.associate { plan -> plan.id to plan.createdAt }.toMutableMap()

    val plans: Map<String, CleanupPlan> get() = table.value
    val statusCalls = mutableListOf<Pair<String, CleanupPlanStatus>>()

    /** 被批准成功的 planId（按调用顺序）。 */
    val approveCalls = mutableListOf<String>()

    /** 经 [discardDraft] 作废成功的 planId（按调用顺序）。 */
    val discardCalls = mutableListOf<String>()

    /** 终态盖完成时间用的钟点（默认 [COMPLETED_AT]）。 */
    var now: Long = COMPLETED_AT

    override fun observePlan(planId: String): Flow<CleanupPlan?> = table.map { rows -> rows[planId] }

    override suspend fun getPlan(planId: String): CleanupPlan? = plans[planId]

    /** 同 DAO approve 单语句：只对草稿行生效；置 APPROVED、盖批准时间、清完成时间。 */
    override suspend fun approve(planId: String, now: Long): Boolean {
        val current = plans[planId] ?: return false
        if (current.status != CleanupPlanStatus.DRAFT) return false
        approveCalls += planId
        statusCalls += planId to CleanupPlanStatus.APPROVED
        put(planId, current.copy(status = CleanupPlanStatus.APPROVED, approvedAt = now, completedAt = null))
        return true
    }

    override suspend fun save(plan: CleanupPlan) {
        val current = plans[plan.id]
        val next = when {
            current == null -> plan
            current.status == CleanupPlanStatus.DRAFT -> current.copy(
                groups = plan.groups,
                selectedUris = plan.selectedUris,
                protectedCount = plan.protectedCount,
                // 同 DAO updateDraftPayload：原地重建草稿（D5）时 createdAt 一并写回
                createdAt = plan.createdAt,
            )
            // 非草稿：仓库记 warn 后静默不改
            else -> current
        }
        put(plan.id, next)
    }

    override suspend fun updateStatus(planId: String, status: CleanupPlanStatus, completedAt: Long?) {
        val current = plans[planId] ?: return
        transition(planId, current, status, completedAt)
    }

    /** 同 DAO discardDraft（requireDraft = 1）：只对草稿行生效，置终态 CANCELLED（带完成时间）。 */
    override suspend fun discardDraft(planId: String): Boolean {
        val current = plans[planId] ?: return false
        if (current.status != CleanupPlanStatus.DRAFT) return false
        discardCalls += planId
        transition(planId, current, CleanupPlanStatus.CANCELLED, now)
        return true
    }

    override suspend fun appendExecuted(planId: String, uris: List<String>) {
        val current = plans[planId] ?: return
        put(planId, current.copy(executedUris = (current.executedUris + uris).distinct()))
    }

    override suspend fun removeExecuted(planId: String, uris: List<String>) {
        val current = plans[planId] ?: return
        put(planId, current.copy(executedUris = current.executedUris - uris.toSet()))
    }

    /**
     * 最近一份聊天可以继续的方案，按 updatedAt 倒序——同 DAO getLatestOpen：未终态（DRAFT / APPROVED / EXECUTING），
     * 或带批准凭据的 CANCELLED（被停止、可续跑）；作废的草稿与 COMPLETED 不算。
     */
    override suspend fun latestOpenPlan(): CleanupPlan? = plans.values
        .filter { plan ->
            !CleanupPlanOps.isTerminal(plan.status) ||
                (plan.status == CleanupPlanStatus.CANCELLED && plan.approvedAt != null)
        }
        .maxByOrNull { plan -> updatedAt.getValue(plan.id) }

    /** 全部未终态方案（DRAFT / APPROVED / EXECUTING），最近更新的在前——同 DAO getOpen。 */
    override suspend fun openPlans(): List<CleanupPlan> = plans.values
        .filter { plan -> !CleanupPlanOps.isTerminal(plan.status) }
        .sortedByDescending { plan -> updatedAt.getValue(plan.id) }

    override suspend fun latestCompletedAt(): Long? = plans.values
        .filter { plan -> plan.status == CleanupPlanStatus.COMPLETED }
        .mapNotNull { plan -> plan.completedAt }
        .maxOrNull()

    override suspend fun hasActiveExecution(): Boolean = plans.values.any { plan ->
        plan.status == CleanupPlanStatus.EXECUTING
    }

    /**
     * 同 DAO updateStatus 的 CASE：行变成 DRAFT、或从 DRAFT 变成别的状态，这一笔作废批准凭据；
     * 不经过草稿的流转（APPROVED → EXECUTING、EXECUTING → CANCELLED 中途停止、CANCELLED → EXECUTING 续跑）保留。
     */
    private fun transition(planId: String, current: CleanupPlan, status: CleanupPlanStatus, completedAt: Long?) {
        val credentialKept = status != CleanupPlanStatus.DRAFT && current.status != CleanupPlanStatus.DRAFT
        statusCalls += planId to status
        put(
            planId,
            current.copy(
                status = status,
                approvedAt = if (credentialKept) current.approvedAt else null,
                completedAt = if (CleanupPlanOps.isTerminal(status)) completedAt ?: now else null,
            ),
        )
    }

    private fun put(planId: String, plan: CleanupPlan) {
        table.value = plans + (planId to plan)
        updatedAt[planId] = now
    }

    companion object {
        /** 测试基准钟点（2027-01-15 前后），与各测试的 NOW 对齐。 */
        const val COMPLETED_AT = 1_800_000_000_000L
    }
}
