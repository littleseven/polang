package com.mamba.picme.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * AI 清理方案（Agent 清理 spec §5）：身份落库，进程重启可见。
 * 明细（分组 / 成员 / 勾选集）整体序列化进 [payloadJson]；[executedJson] 单列，执行期逐批追加。
 * `status` 存 `CleanupPlanStatus.name`；[approvedAt] = 批准凭据（续跑只认它，作废的草稿永远为 null）。不进 Tag 备份（与 `user_task` 同例）。
 */
@Entity(tableName = "cleanup_plan")
data class CleanupPlanEntity(
    @PrimaryKey
    val id: String,
    val createdAt: Long,
    val updatedAt: Long,
    val status: String,
    val payloadJson: String,
    val executedJson: String,
    val approvedAt: Long? = null,
    val completedAt: Long?,
)
