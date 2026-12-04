package com.mamba.picme.domain.chat.hybrid

import kotlinx.serialization.Serializable

/** 规范模型历史角色（不是 Room UI 消息、不是 Koog 内部类型）。 */
@Serializable
enum class CheckpointRole { SYSTEM, USER, ASSISTANT, TOOL }

@Serializable
data class CheckpointToolCall(val id: String, val name: String, val argsJson: String)

/** assistant 携 [toolCalls]；TOOL 携 [toolCallId]（与调用严格配对，见 [HandoffCheckpoint.validate]）。 */
@Serializable
data class CheckpointMessage(
    val role: CheckpointRole,
    val content: String = "",
    val toolCalls: List<CheckpointToolCall> = emptyList(),
    val toolCallId: String? = null,
)

/** 安全点不变式违例码（有序去重，`detail` = 首条）。 */
object CheckpointViolation {
    const val UNSUPPORTED_PROTOCOL = "unsupported_protocol"
    const val SESSION_MISMATCH = "session_mismatch"
    const val TURN_MISMATCH = "turn_mismatch"
    const val EPOCH_MISMATCH = "epoch_mismatch"
    const val DUPLICATE_TOOL_CALL_ID = "duplicate_tool_call_id"
    const val ORPHAN_TOOL_RESULT = "orphan_tool_result"
    const val PENDING_TOOL_CALLS = "pending_tool_calls"
    const val EMPTY_HISTORY = "empty_history"
    const val INVALID_ORDER = "invalid_order"
    const val COMPLETED_IDS_INCOMPLETE = "completed_ids_incomplete"
    const val BUDGET_INVALID = "budget_invalid"
    const val BUDGET_EXHAUSTED = "budget_exhausted"
}

/**
 * 移交检查点信封：只依赖原始值类型，接收方从「下一次 LLM 调用」恢复（不序列化 Koog 协程状态）。
 * 安全点不变式从 [modelMessages] 结构推导——`pendingToolCalls = ∅` 不信任发送方自报布尔。
 * `hash()` 为派生值（字段自哈希会循环）。
 */
@Serializable
data class HandoffCheckpoint(
    val protocolVersion: Int = PROTOCOL_VERSION,
    val sessionId: String,
    val turnId: String,
    val nextEpoch: Long,
    val stepIndex: Int,
    val modelMessages: List<CheckpointMessage>,
    val lastCommittedEventSeq: Long,
    val completedToolCallIds: List<String>,
    val budget: TurnBudget,
    val openUiCorrectionsUsed: Int,
    val committedProgramText: String? = null,
) {
    /** 返回违例码列表；空 = 处于安全点、可移交。 */
    fun validate(lease: RunLease): List<String> {
        val v = LinkedHashSet<String>()
        if (protocolVersion != PROTOCOL_VERSION) v += CheckpointViolation.UNSUPPORTED_PROTOCOL
        if (sessionId != lease.sessionId) v += CheckpointViolation.SESSION_MISMATCH
        if (turnId != lease.turnId) v += CheckpointViolation.TURN_MISMATCH
        if (nextEpoch != lease.epoch + 1) v += CheckpointViolation.EPOCH_MISMATCH

        val called = HashSet<String>()
        val answered = HashSet<String>()
        for (m in modelMessages) {
            if (m.role == CheckpointRole.ASSISTANT) {
                for (c in m.toolCalls) if (!called.add(c.id)) v += CheckpointViolation.DUPLICATE_TOOL_CALL_ID
            }
            if (m.role == CheckpointRole.TOOL) {
                val id = m.toolCallId
                if (id == null || !called.contains(id) || !answered.add(id)) v += CheckpointViolation.ORPHAN_TOOL_RESULT
            }
        }
        if (called.any { it !in answered }) v += CheckpointViolation.PENDING_TOOL_CALLS
        if (!called.all { it in completedToolCallIds }) v += CheckpointViolation.COMPLETED_IDS_INCOMPLETE
        if (modelMessages.isEmpty() || modelMessages.all { it.content.isBlank() && it.toolCalls.isEmpty() }) {
            v += CheckpointViolation.EMPTY_HISTORY
        }
        val first = modelMessages.firstOrNull()
        if (first != null && first.role != CheckpointRole.SYSTEM && first.role != CheckpointRole.USER) v += CheckpointViolation.INVALID_ORDER
        if (modelMessages.drop(1).any { it.role == CheckpointRole.SYSTEM }) v += CheckpointViolation.INVALID_ORDER
        if (first?.role == CheckpointRole.SYSTEM && modelMessages.size == 1) v += CheckpointViolation.INVALID_ORDER
        if (!budget.valid || openUiCorrectionsUsed < 0) v += CheckpointViolation.BUDGET_INVALID
        else if (budget.exhausted) v += CheckpointViolation.BUDGET_EXHAUSTED
        return v.toList()
    }

    /** 出端闸扫描面：全部可能携带本地敏感信息的文本。 */
    fun textSurfaces(): List<String> = buildList {
        modelMessages.forEach { m ->
            if (m.content.isNotEmpty()) add(m.content)
            m.toolCalls.forEach { add(it.argsJson) }
        }
        committedProgramText?.let { add(it) }
    }

    fun canonicalJson(): String = HandoffCheckpointCodec.encode(this)

    fun hash(): String = Sha256.hex(canonicalJson())

    companion object {
        const val PROTOCOL_VERSION = 1
        const val MAX_CANONICAL_BYTES = 1 shl 20
    }
}
