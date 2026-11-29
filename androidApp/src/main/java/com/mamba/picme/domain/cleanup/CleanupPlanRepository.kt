package com.mamba.picme.domain.cleanup

import kotlinx.coroutines.flow.Flow

/** 清理方案仓库（身份落库；实现见 data/local/cleanup）。 */
interface CleanupPlanRepository {
    fun observePlan(planId: String): Flow<CleanupPlan?>
    suspend fun getPlan(planId: String): CleanupPlan?
    suspend fun save(plan: CleanupPlan)
    suspend fun updateStatus(planId: String, status: CleanupPlanStatus, completedAt: Long? = null)
    /** 执行期逐批追加已回收 uri。 */
    suspend fun appendExecuted(planId: String, uris: List<String>)
    /** 最近一条未终态方案；没有则 null。 */
    suspend fun latestOpenPlan(): CleanupPlan?
    /** 作废除 [keepPlanId] 外的全部草稿。 */
    suspend fun cancelOtherDrafts(keepPlanId: String, now: Long)
}
