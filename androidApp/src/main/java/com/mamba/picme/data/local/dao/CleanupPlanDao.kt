package com.mamba.picme.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.mamba.picme.data.local.entity.CleanupPlanEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface CleanupPlanDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(plan: CleanupPlanEntity)

    /**
     * 只在行仍是草稿时改写明细 payload（勾选集随行）与 createdAt（D5：去重分析完成后原地重建草稿——同一个 id、
     * 生成时间取现在，方案页据此判断分析结果是否已并入）；`status` / `executedJson` 不碰。
     * 行不存在或已不是草稿返回 0 行——保存草稿绝不能覆盖执行态。
     */
    @Query(
        "UPDATE cleanup_plan SET payloadJson = :payloadJson, createdAt = :createdAt, updatedAt = :updatedAt " +
            "WHERE id = :id AND status = 'DRAFT'"
    )
    suspend fun updateDraftPayload(id: String, payloadJson: String, createdAt: Long, updatedAt: Long): Int

    @Query("SELECT * FROM cleanup_plan WHERE id = :id")
    fun observeById(id: String): Flow<CleanupPlanEntity?>

    @Query("SELECT * FROM cleanup_plan WHERE id = :id")
    suspend fun getById(id: String): CleanupPlanEntity?

    /**
     * 最近一份聊天可以继续的方案（对话「执行吧」不带 planId 时用）：未终态（DRAFT / APPROVED / EXECUTING），
     * 或被停止 / 被中断后仍带批准凭据的 CANCELLED（用户批准过，可续跑）；作废的草稿（CANCELLED 且 approvedAt 为 NULL）
     * 与 COMPLETED 不算。最近更新的优先。
     */
    @Query(
        "SELECT * FROM cleanup_plan WHERE status IN ('DRAFT', 'APPROVED', 'EXECUTING') " +
            "OR (status = 'CANCELLED' AND approvedAt IS NOT NULL) ORDER BY updatedAt DESC LIMIT 1"
    )
    suspend fun getLatestOpen(): CleanupPlanEntity?

    /**
     * 状态流转，顺带管批准凭据（`approvedAt`）：行变成 DRAFT、或从 DRAFT 变成别的状态，这一笔都把凭据清成 NULL；
     * 不经过草稿的流转（APPROVED → EXECUTING、EXECUTING → CANCELLED 中途停止、CANCELLED → EXECUTING 续跑）保留它。
     * `requireDraft = 1` 时写入以「行仍是草稿」为条件（放弃草稿用），否则任何行都可写；返回实际改动的行数。
     */
    @Query(
        "UPDATE cleanup_plan SET status = :status, updatedAt = :updatedAt, completedAt = :completedAt, " +
            "approvedAt = CASE WHEN :status = 'DRAFT' OR status = 'DRAFT' THEN NULL ELSE approvedAt END " +
            "WHERE id = :id AND (:requireDraft = 0 OR status = 'DRAFT')"
    )
    suspend fun updateStatus(
        id: String,
        status: String,
        updatedAt: Long,
        completedAt: Long?,
        requireDraft: Int,
    ): Int

    /** 执行期逐批追加：只动已执行集，不重写方案明细。 */
    @Query("UPDATE cleanup_plan SET executedJson = :executedJson, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateExecuted(id: String, executedJson: String, updatedAt: Long)

    /** 全部未终态方案（DRAFT / APPROVED / EXECUTING），最近更新的在前；作废同范围的旧草稿由调用方逐条 updateStatus。 */
    @Query(
        "SELECT * FROM cleanup_plan WHERE status IN ('DRAFT', 'APPROVED', 'EXECUTING') " +
            "ORDER BY updatedAt DESC"
    )
    suspend fun getOpen(): List<CleanupPlanEntity>

    /**
     * 批准：草稿 → APPROVED 并盖上批准时间（批准凭据，续跑只认它）。
     * 非草稿行返回 0——绝不把已作废 / 已完成的方案重新置为可执行。
     */
    @Query(
        "UPDATE cleanup_plan SET status = 'APPROVED', approvedAt = :now, updatedAt = :now, completedAt = NULL " +
            "WHERE id = :id AND status = 'DRAFT'"
    )
    suspend fun approve(id: String, now: Long): Int

    @Query("SELECT MAX(completedAt) FROM cleanup_plan WHERE status = 'COMPLETED'")
    suspend fun latestCompletedAt(): Long?

    @Query("SELECT EXISTS(SELECT 1 FROM cleanup_plan WHERE status = 'EXECUTING' LIMIT 1)")
    suspend fun hasActiveExecution(): Boolean

}
