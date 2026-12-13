package com.mamba.picme.features.chat.artifacts

import com.mamba.picme.agent.core.intent.IntentId
import com.mamba.picme.agent.core.model.context.ReplyLanguage
import com.mamba.picme.domain.artifact.ArtifactContent
import com.mamba.picme.domain.artifact.ArtifactDraft
import com.mamba.picme.domain.artifact.ArtifactKind
import com.mamba.picme.domain.artifact.ArtifactTrustDomain
import com.mamba.picme.domain.artifact.RendererHint
import com.mamba.picme.domain.turn.TurnContext
import com.mamba.picme.domain.turn.TurnOrigin
import com.mamba.picme.domain.turn.TurnRuntimeOwner

class TaskArtifactDelivery(
    private val deliverDetached: suspend (TurnContext, ArtifactDraft) -> String,
    private val language: suspend () -> ReplyLanguage,
) {
    suspend fun publish(
        sessionId: String,
        taskId: String,
        kind: ArtifactKind,
        content: ArtifactContent,
        rendererHint: RendererHint,
        summary: String,
        metadata: Map<String, String> = emptyMap(),
    ): String {
        val turnId = "task-$taskId-${kind.name.lowercase()}"
        val context = TurnContext(
            turnId = turnId,
            sessionId = sessionId,
            origin = TurnOrigin.TASK,
            intent = IntentId.OPEN_QA,
            runtimeOwner = TurnRuntimeOwner.LOCAL,
            traceId = null,
            replyLanguage = language(),
        )
        val revisionSeed = content.toString() + metadata.toString()
        val draft = ArtifactDraft(
            artifactId = "${kind.name.lowercase()}-$taskId",
            sessionId = sessionId,
            kind = kind,
            slot = kind.name.lowercase(),
            revisionId = "r-${revisionSeed.hashCode().toUInt().toString(16)}",
            content = content,
            rendererHint = rendererHint,
            fallbackSummary = summary,
            trustDomain = ArtifactTrustDomain.FIRST_PARTY,
            originTurnId = turnId,
            taskId = taskId,
            metadata = metadata,
        )
        return deliverDetached(context, draft)
    }
}
