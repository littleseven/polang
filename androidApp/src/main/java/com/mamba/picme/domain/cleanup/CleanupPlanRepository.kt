package com.mamba.picme.domain.cleanup

import kotlinx.coroutines.flow.Flow

/** 清理方案仓库（身份落库；实现见 data/local/cleanup）。 */
interface CleanupPlanRepository {
    fun observePlan(planId: String): Flow<CleanupPlan?>
    suspend fun getPlan(planId: String): CleanupPlan?
    /**
     * 保存草稿：没有行就整行插入；有行就只在行仍是 DRAFT 时改写明细（勾选集）与 createdAt（原地重建时刷新）。
     * `status` 与已执行集永不被 [save] 覆盖——执行中保存只是静默不生效（记一条 warn）。
     */
    suspend fun save(plan: CleanupPlan)
    /** 终态（COMPLETED / CANCELLED）没传 [completedAt] 就由仓库盖时间戳；非终态流转一律清空它。 */
    suspend fun updateStatus(planId: String, status: CleanupPlanStatus, completedAt: Long? = null)
    /**
     * 批准 = 盖批准凭据（`approvedAt = now`）并置 APPROVED；只有草稿能被批准，返回 false = 行不存在或已不是草稿。
     * 原子单语句：绝不把已作废 / 已完成的方案重新置为可执行。
     */
    suspend fun approve(planId: String, now: Long): Boolean
    /**
     * 放弃草稿 = 置 CANCELLED（带完成时间）并作废批准凭据；只有仍是草稿的行生效，返回 false = 行不存在或已不是草稿。
     * 单语句、以「仍是草稿」为写条件：绝不作废已批准 / 执行中的方案。
     */
    suspend fun discardDraft(planId: String): Boolean
    /**
     * 执行期逐批追加已回收 uri。方案行不存在、或已执行轨迹损坏时不写入（分别记 warn / error），
     * 绝不拿新 uri 覆盖一条损坏的轨迹。
     */
    suspend fun appendExecuted(planId: String, uris: List<String>)
    /**
     * 撤销恢复后从已执行集移除已恢复 uri（2026-12-05 战报卡「撤销」）：读现有轨迹、减去 [uris] 后整列重写。
     * 方案行不存在、或已执行轨迹损坏时不写入（同 [appendExecuted] 口径，绝不用新值覆盖损坏轨迹）。
     */
    suspend fun removeExecuted(planId: String, uris: List<String>)
    /**
     * 最近一份聊天可以继续的方案（对话「执行吧」不带 planId 时用）：未终态，或带批准凭据的 CANCELLED（被停止、可续跑）；
     * 作废的草稿（没有凭据的 CANCELLED）与 COMPLETED 不算。没有则 null。
     */
    suspend fun latestOpenPlan(): CleanupPlan?
    /** 全部未终态方案（DRAFT / APPROVED / EXECUTING），最近更新的在前；每个范围各留一份草稿，按范围在这里面找。 */
    suspend fun openPlans(): List<CleanupPlan>

    /** 最近一次完成清理的时间；周期提醒用它做完成冷却，不读取或暴露媒体明细。 */
    suspend fun latestCompletedAt(): Long?

    /** 是否有正在执行的清理；执行中不生成新的周期提醒。 */
    suspend fun hasActiveExecution(): Boolean
}
