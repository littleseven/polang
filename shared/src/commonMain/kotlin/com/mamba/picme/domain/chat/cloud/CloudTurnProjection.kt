package com.mamba.picme.domain.chat.cloud

import com.mamba.picme.domain.chat.ChatMessage
import com.mamba.picme.domain.chat.ChatMessageType
import com.mamba.picme.domain.chat.LlmPerformance
import com.mamba.picme.domain.chat.MessagePart
import com.mamba.picme.domain.chat.ModelInputRole
import com.mamba.picme.domain.chat.PartState
import com.mamba.picme.domain.chat.nowEpochMillis
import com.mamba.picme.domain.chat.primaryPartOf
import com.mamba.picme.domain.chat.projectChatRow

const val CLOUD_AGENT_MODEL_USED = "cloud_agent"

data class CloudFinalMessage(
    val parts: List<MessagePart>,
    val modelUsed: String,
    val performance: LlmPerformance?,
    val preview: String,
)

fun CloudTurnState.persistedMessages(includeTrailingText: Boolean): List<CloudFinalMessage> {
    val messages = buildList {
        openUiFlushes.forEach { flush ->
            if (flush.leadingText.isNotBlank()) {
                add(textFinalMessage(flush.leadingText))
            }
            add(openUiFinalMessage(flush.card, done?.langVersion))
        }
        if (includeTrailingText && answer.isNotBlank()) {
            add(textFinalMessage(answer))
        }
    }
    // 性能行是整轮统计（prompt/decode tokens、耗时），挂在回合**最后一条**消息上，渲染在全部内容之后。
    // 原挂首条：云端回合「导语文字 → 卡片 → 尾文」多消息落库时，统计行会夹在导语与卡片之间（2026-11-30 真机）。
    val performance = done.toLlmPerformanceOrNull() ?: return messages
    if (messages.isEmpty()) return messages
    return messages.dropLast(1) + messages.last().copy(performance = performance)
}

fun CloudFinalMessage.toChatMessage(
    id: String,
    timestamp: Long = nowEpochMillis(),
): ChatMessage {
    val primary = primaryPartOf(parts)
    return ChatMessage(
        id = id,
        type = when (primary) {
            is MessagePart.OpenUiCard -> ChatMessageType.OPENUI_CARD
            else -> ChatMessageType.TEXT
        },
        content = projectChatRow(parts, ModelInputRole.ASSISTANT).content,
        role = ModelInputRole.ASSISTANT,
        modelUsed = modelUsed,
        timestamp = timestamp,
        performance = performance,
        parts = parts,
    )
}

fun CloudTurnEvent.Done?.toLlmPerformanceOrNull(): LlmPerformance? {
    val done = this ?: return null
    val prompt = done.promptTokens ?: 0
    val completion = done.completionTokens ?: 0
    if (prompt <= 0 && completion <= 0) return null
    val elapsed = done.elapsedMs ?: 0
    return LlmPerformance(
        promptLen = prompt,
        decodeLen = completion,
        prefillTimeMs = 0,
        decodeTimeMs = elapsed,
        prefillSpeed = 0f,
        decodeSpeed = if (elapsed > 0 && completion > 0) completion.toFloat() / elapsed * 1000 else 0f,
        usedSandbox = false,
    )
}

private fun textFinalMessage(text: String) = CloudFinalMessage(
    parts = listOf(MessagePart.Text(partId = "p0", markdown = text, state = PartState.DONE)),
    modelUsed = CLOUD_AGENT_MODEL_USED,
    performance = null,
    preview = text,
)

private fun openUiFinalMessage(
    card: CloudTurnEvent.OpenUiCard,
    langVersion: Int?,
) = CloudFinalMessage(
    parts = listOf(
        MessagePart.OpenUiCard(
            partId = "p0",
            program = card.program,
            fallbackSummary = card.fallbackSummary,
            langVersion = langVersion,
        ),
    ),
    modelUsed = CLOUD_AGENT_MODEL_USED,
    performance = null,
    preview = card.fallbackSummary,
)
