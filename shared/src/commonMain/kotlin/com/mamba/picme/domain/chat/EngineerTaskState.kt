package com.mamba.picme.domain.chat

import kotlinx.serialization.Serializable

/**
 * 工程师模式任务卡状态。纯数据形状，双端 SSOT；状态迁移在 androidApp `EngineerTaskReducer`（消费 ClaudeEvent）。
 * org.json 序列化为平台边界，由 androidApp ChatModelCommonMainShim 提供（与 ClaudeAgentState 同口径）。
 */
enum class EngineerTaskStatus { RUNNING, AWAITING_CONTINUE, AWAITING_DELIVER, COMPLETED, FAILED }

/** 审批动作回填（US-9）：已继续 / 已放弃 / 已交付 / 暂不交付。 */
enum class EngineerTaskResolution { CONTINUED, ABANDONED, DELIVERED, DELIVER_SKIPPED }

@Serializable
data class EngineerTaskState(
    val taskId: String,
    val sourceText: String,
    val sid: String? = null,
    val status: EngineerTaskStatus = EngineerTaskStatus.RUNNING,
    val stage: String? = null,
    val recentStages: List<String> = emptyList(),
    val turns: Int = 0,
    val costCents: Int? = null,
    val startedAtMs: Long,
    val updatedAtMs: Long,
    val fileChangeCount: Int = 0,
    val truncatedReason: String? = null,
    val errorSummary: String? = null,
    val resultSummary: String? = null,
    val resolution: EngineerTaskResolution? = null,
    val deliverBranch: String? = null,
) {
    companion object {
        /** Room chat_messages.type 列值（TEXT 列，新增类型无需迁移）。 */
        const val ROOM_TYPE = "tool_task"
    }
}
