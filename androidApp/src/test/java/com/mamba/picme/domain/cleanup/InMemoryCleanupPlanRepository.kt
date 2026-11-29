package com.mamba.picme.domain.cleanup

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/**
 * 内存方案表（协调器 / 方案页 ViewModel 测试共用）：照 Room 语义——
 * [save] 只改 DRAFT 的明细、[approve] 只批准草稿并盖批准凭据、终态带完成时间、非终态清空 completedAt、
 * [appendExecuted] 去重追加。
 */
internal class InMemoryCleanupPlanRepository(vararg initial: CleanupPlan) : CleanupPlanRepository {
    private val table = MutableStateFlow(initial.associateBy { plan -> plan.id })
    private val updatedAt = initial.associate { plan -> plan.id to plan.createdAt }.toMutableMap()

    val plans: Map<String, CleanupPlan> get() = table.value
    val statusCalls = mutableListOf<Pair<String, CleanupPlanStatus>>()

    /** 被批准成功的 planId（按调用顺序）。 */
    val approveCalls = mutableListOf<String>()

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
            )
            // 非草稿：仓库记 warn 后静默不改
            else -> current
        }
        put(plan.id, next)
    }

    override suspend fun updateStatus(planId: String, status: CleanupPlanStatus, completedAt: Long?) {
        val current = plans[planId] ?: return
        statusCalls += planId to status
        put(
            planId,
            current.copy(
                status = status,
                completedAt = if (CleanupPlanOps.isTerminal(status)) completedAt ?: now else null,
            ),
        )
    }

    override suspend fun appendExecuted(planId: String, uris: List<String>) {
        val current = plans[planId] ?: return
        put(planId, current.copy(executedUris = (current.executedUris + uris).distinct()))
    }

    /** 最近一条未终态方案（DRAFT / APPROVED / EXECUTING），按 updatedAt 倒序——同 DAO getLatestOpen。 */
    override suspend fun latestOpenPlan(): CleanupPlan? = plans.values
        .filter { plan -> !CleanupPlanOps.isTerminal(plan.status) }
        .maxByOrNull { plan -> updatedAt.getValue(plan.id) }

    override suspend fun cancelOtherDrafts(keepPlanId: String, now: Long) {
        plans.values
            .filter { plan -> plan.status == CleanupPlanStatus.DRAFT && plan.id != keepPlanId }
            .forEach { plan -> put(plan.id, plan.copy(status = CleanupPlanStatus.CANCELLED, completedAt = now)) }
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
