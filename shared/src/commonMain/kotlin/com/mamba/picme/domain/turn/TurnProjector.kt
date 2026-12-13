package com.mamba.picme.domain.turn

import com.mamba.picme.domain.chat.LlmPerformance
import com.mamba.picme.domain.chat.MessagePart

class TurnProjector {
    suspend fun project(
        context: TurnContext,
        policy: DeliveryPolicy,
        buffer: TurnArtifactBuffer,
        textParts: List<MessagePart.Text>,
        sources: List<MessagePart>,
        performance: LlmPerformance? = null,
        reasoning: List<MessagePart.Reasoning> = emptyList(),
    ): TurnPresentation {
        val drafts = buffer.drafts().associateBy { it.slot }
        val parts = buildList {
            var nextPart = 0
            fun nextId(): String = "p${nextPart++}"
            reasoning.forEach { add(it.copy(partId = nextId())) }
            textParts.forEach { text -> add(text.copy(partId = nextId())) }
            policy.allowedSlots.mapNotNull(drafts::get).forEach { draft ->
                add(
                    MessagePart.ArtifactRef(
                        partId = nextId(),
                        artifactId = draft.artifactId,
                        revisionId = draft.revisionId,
                        fallbackSummary = draft.fallbackSummary,
                        presentationHint = if (draft.trustDomain == com.mamba.picme.domain.artifact.ArtifactTrustDomain.THIRD_PARTY) {
                            com.mamba.picme.domain.artifact.RendererHint.MCP_APPS.name
                        } else {
                            draft.rendererHint.name
                        },
                    ),
                )
            }
            sources.forEach { source ->
                when (source) {
                    is MessagePart.SourceUrl -> add(source.copy(partId = nextId()))
                    is MessagePart.SourceDocument -> add(source.copy(partId = nextId()))
                    else -> error("Unsupported source part: ${source::class.simpleName}")
                }
            }
        }
        return TurnPresentation(
            turnId = context.turnId,
            sessionId = context.sessionId,
            parts = parts,
            performance = performance,
        )
    }
    fun projectContent(
        context: TurnContext,
        parts: List<MessagePart>,
        performance: LlmPerformance? = null,
    ): TurnPresentation {
        var nextPart = 0
        val normalized = parts.map { part ->
            val id = "p${nextPart++}"
            when (part) {
                is MessagePart.Text -> part.copy(partId = id)
                is MessagePart.Reasoning -> part.copy(partId = id)
                is MessagePart.ArtifactRef -> part.copy(partId = id)
                is MessagePart.SourceUrl -> part.copy(partId = id)
                is MessagePart.SourceDocument -> part.copy(partId = id)
                else -> error("Unsupported ordered content part: ${part::class.simpleName}")
            }
        }
        return TurnPresentation(context.turnId, context.sessionId, normalized, performance)
    }
}

data class TurnPresentation(
    val turnId: String,
    val sessionId: String,
    val parts: List<MessagePart>,
    val performance: LlmPerformance?,
    val timestamp: Long? = null,
    val metadata: Map<String, String> = emptyMap(),
    val modelUsed: String? = null,
) {
    val messageId: String get() = "agent_$turnId"
}
