package com.mamba.picme.domain.chat.hybrid

import com.mamba.picme.agent.core.inference.remote.tool.CloudToolProjectionGate
import com.mamba.picme.domain.chat.ModelInputItem
import com.mamba.picme.domain.chat.ModelInputRole

/**
 * 端侧段 → 检查点（spec §11.2）。纯函数，端侧协调器在安全点调用。
 *
 * - 不含本地 system prompt：接收方用自家契约 prompt，只接对话史；
 * - 历史来自 Room 回灌投影（[ModelInputItem]）：孤儿 tool result（调用侧 part 已不在）与开头非 USER 的消息被剔除，
 *   保证 [HandoffCheckpoint.validate] 的配对/顺序规则可过；
 * - 本回合本地工具**有损**：`ChatStreamEvent` 只下发 ToolCallStarted、无工具输出事件，结果以占位文本进检查点
 *   （「结果保留在端侧，如需请经设备工具重取」），云端经设备工具桥按需重取——ToolCallFinished 流事件为后续改进项。
 */
object HandoffCheckpointFactory {

    /** 本地段采集到的一次工具调用（callId 协调器自拟，回合内唯一即可）；[resultText] 为真实结果（经出端闸清洗后入检查点）。 */
    data class LocalToolCall(val callId: String, val name: String, val args: String, val resultText: String? = null)

    const val LOCAL_RESULT_PLACEHOLDER = "[端侧已执行，结果保留在端侧；如需请经设备工具重新获取]"
    const val MAX_STEPS = 24
    const val MAX_ELAPSED_MS = 600_000L
    /** 单个工具结果进检查点的上限（云端上下文预算 + 出端体积）。 */
    const val MAX_RESULT_CHARS = 2_000

    fun build(
        sessionId: String,
        turnId: String,
        history: List<ModelInputItem>,
        userInput: String,
        toolCalls: List<LocalToolCall>,
        stepsUsed: Int,
        elapsedMs: Long,
    ): HandoffCheckpoint {
        val messages = ArrayList<CheckpointMessage>()
        for (item in history) {
            when (item) {
                is ModelInputItem.TextMessage -> messages += CheckpointMessage(
                    role = if (item.role == ModelInputRole.USER) CheckpointRole.USER else CheckpointRole.ASSISTANT,
                    // 历史里的本地引用（旧版本文本落库的 local:// 程序、路径）→ 整条省略而非让出端闸拒绝整份检查点
                    content = sanitizeText(item.text),
                )
                is ModelInputItem.ToolCall -> messages += CheckpointMessage(
                    role = CheckpointRole.ASSISTANT,
                    toolCalls = listOf(CheckpointToolCall(item.toolCallId, item.toolName, sanitizeArgs(item.argsSummary))),
                )
                is ModelInputItem.ToolResult -> messages += CheckpointMessage(
                    role = CheckpointRole.TOOL,
                    content = item.resultSummary.ifBlank { LOCAL_RESULT_PLACEHOLDER },
                    toolCallId = item.toolCallId,
                )
            }
        }
        messages += CheckpointMessage(CheckpointRole.USER, userInput)
        if (toolCalls.isNotEmpty()) {
            messages += CheckpointMessage(CheckpointRole.ASSISTANT, toolCalls = toolCalls.map { CheckpointToolCall(it.callId, it.name, sanitizeArgs(it.args)) })
            toolCalls.forEach {
                val text = it.resultText
                    ?.takeIf { t -> t.isNotBlank() && CloudToolProjectionGate.forbiddenHits(t).isEmpty() }
                    ?.take(MAX_RESULT_CHARS)
                    ?: LOCAL_RESULT_PLACEHOLDER
                messages += CheckpointMessage(CheckpointRole.TOOL, text, toolCallId = it.callId)
            }
        }
        val sanitized = sanitize(messages)
        val completed = sanitized.flatMap { it.toolCalls }.map { it.id }
        return HandoffCheckpoint(
            sessionId = sessionId,
            turnId = turnId,
            nextEpoch = 2,
            stepIndex = stepsUsed,
            modelMessages = sanitized,
            lastCommittedEventSeq = 0,
            completedToolCallIds = completed,
            budget = TurnBudget(MAX_STEPS, stepsUsed, MAX_ELAPSED_MS, elapsedMs),
            openUiCorrectionsUsed = 0,
        )
    }

    const val OMITTED_HISTORY_TEXT = "[端侧历史消息含本地引用，已省略]"
    const val OMITTED_ARGS = "{\"omitted\":\"local references\"}"

    /** 含禁出模式的历史文本 → 整条省略占位（历史里的本地引用不应永久封死该会话的移交）。 */
    fun sanitizeText(text: String): String =
        if (CloudToolProjectionGate.forbiddenHits(text).isEmpty()) text else OMITTED_HISTORY_TEXT

    /** 含禁出模式的工具参数 → 占位 JSON（云端拿不到参数细节，但回合仍可续跑）。 */
    fun sanitizeArgs(args: String): String =
        if (CloudToolProjectionGate.forbiddenHits(args).isEmpty()) args else OMITTED_ARGS

    /**
     * 剔除孤儿 tool result（配对调用缺失）、无结果的 tool call（Room 投影只留调用侧时——否则检查点携带
     * pending 调用被安全点规则拒绝）与开头的非 USER/SYSTEM 消息；空 assistant 文本也剔除。
     */
    private fun sanitize(messages: List<CheckpointMessage>): List<CheckpointMessage> {
        val callIds = messages.flatMap { it.toolCalls }.map { it.id }.toSet()
        val answered = messages.filter { it.role == CheckpointRole.TOOL }.mapNotNull { it.toolCallId }.toSet()
        val paired = messages.mapNotNull { m ->
            when {
                m.role == CheckpointRole.TOOL && m.toolCallId !in callIds -> null
                m.role == CheckpointRole.ASSISTANT -> {
                    val kept = m.toolCalls.filter { it.id in answered }
                    when {
                        m.content.isBlank() && kept.isEmpty() -> null
                        kept.size == m.toolCalls.size -> m
                        else -> m.copy(toolCalls = kept)
                    }
                }
                else -> m
            }
        }
        val start = paired.indexOfFirst { it.role == CheckpointRole.USER || it.role == CheckpointRole.SYSTEM }
        return if (start <= 0) paired else paired.drop(start)
    }
}
