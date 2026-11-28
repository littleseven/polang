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
    val performance = done.toLlmPerformanceOrNull()
    var performanceAssigned = false

    fun performanceForFirst(): LlmPerformance? = if (!performanceAssigned) {
        performanceAssigned = true
        performance
    } else {
        null
    }

    return buildList {
        openUiFlushes.forEach { flush ->
            if (flush.leadingText.isNotBlank()) {
                add(textFinalMessage(flush.leadingText, performanceForFirst()))
            }
            add(openUiFinalMessage(flush.card, done?.langVersion, performanceForFirst()))
        }
        if (includeTrailingText && answer.isNotBlank()) {
            add(textFinalMessage(answer, performanceForFirst()))
        }
    }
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

private fun textFinalMessage(text: String, performance: LlmPerformance?) = CloudFinalMessage(
    parts = listOf(MessagePart.Text(partId = "p0", markdown = text, state = PartState.DONE)),
    modelUsed = CLOUD_AGENT_MODEL_USED,
    performance = performance,
    preview = text,
)

private fun openUiFinalMessage(
    card: CloudTurnEvent.OpenUiCard,
    langVersion: Int?,
    performance: LlmPerformance?,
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
    performance = performance,
    preview = card.fallbackSummary,
)
