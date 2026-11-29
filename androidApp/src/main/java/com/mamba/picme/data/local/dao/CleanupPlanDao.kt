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
     * 只在行仍是草稿时改写明细 payload（勾选集随行）；`status` / `executedJson` 不碰。
     * 行不存在或已不是草稿返回 0 行——保存草稿绝不能覆盖执行态。
     */
    @Query("UPDATE cleanup_plan SET payloadJson = :payloadJson, updatedAt = :updatedAt WHERE id = :id AND status = 'DRAFT'")
    suspend fun updateDraftPayload(id: String, payloadJson: String, updatedAt: Long): Int

    @Query("SELECT * FROM cleanup_plan WHERE id = :id")
    fun observeById(id: String): Flow<CleanupPlanEntity?>

    @Query("SELECT * FROM cleanup_plan WHERE id = :id")
    suspend fun getById(id: String): CleanupPlanEntity?

    /** 最近一条未终态方案（DRAFT / APPROVED / EXECUTING），首页「方案详情」入口复用。 */
    @Query(
        "SELECT * FROM cleanup_plan WHERE status IN ('DRAFT', 'APPROVED', 'EXECUTING') " +
            "ORDER BY updatedAt DESC LIMIT 1"
    )
    suspend fun getLatestOpen(): CleanupPlanEntity?

    @Query(
        "UPDATE cleanup_plan SET status = :status, updatedAt = :updatedAt, completedAt = :completedAt " +
            "WHERE id = :id"
    )
    suspend fun updateStatus(id: String, status: String, updatedAt: Long, completedAt: Long?)

    /** 执行期逐批追加：只动已执行集，不重写方案明细。 */
    @Query("UPDATE cleanup_plan SET executedJson = :executedJson, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateExecuted(id: String, executedJson: String, updatedAt: Long)

    /** 同一时刻只保留一份待审方案；被作废的草稿即终态，盖上完成时间。 */
    @Query(
        "UPDATE cleanup_plan SET status = 'CANCELLED', updatedAt = :now, completedAt = :now " +
            "WHERE status = 'DRAFT' AND id != :keepId"
    )
    suspend fun cancelOtherDrafts(keepId: String, now: Long)

    /**
     * 批准：草稿 → APPROVED 并盖上批准时间（批准凭据，续跑只认它）。
     * 非草稿行返回 0——绝不把已作废 / 已完成的方案重新置为可执行。
     */
    @Query(
        "UPDATE cleanup_plan SET status = 'APPROVED', approvedAt = :now, updatedAt = :now, completedAt = NULL " +
            "WHERE id = :id AND status = 'DRAFT'"
    )
    suspend fun approve(id: String, now: Long): Int
}
