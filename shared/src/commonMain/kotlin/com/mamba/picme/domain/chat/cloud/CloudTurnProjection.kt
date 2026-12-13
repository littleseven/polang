package com.mamba.picme.domain.chat.cloud

import com.mamba.picme.domain.artifact.ArtifactContent
import com.mamba.picme.domain.artifact.ArtifactDraft
import com.mamba.picme.domain.artifact.ArtifactKind
import com.mamba.picme.domain.artifact.ArtifactTrustDomain
import com.mamba.picme.domain.artifact.RendererHint
import com.mamba.picme.domain.chat.LlmPerformance
import com.mamba.picme.domain.chat.MessagePart
import com.mamba.picme.domain.turn.TurnContext
import com.mamba.picme.domain.turn.TurnPresentation
import com.mamba.picme.domain.turn.TurnProjector

const val CLOUD_AGENT_MODEL_USED = "cloud_agent"

data class CloudProjectionResult(
    val presentation: TurnPresentation,
    val drafts: List<ArtifactDraft>,
)

fun CloudTurnState.projectTurn(
    context: TurnContext,
    includeTrailingText: Boolean,
    hybridLocalSteps: Int? = null,
): CloudProjectionResult {
    val drafts = artifactFlushes.mapIndexed { index, flush ->
        val artifactId = "cloud-${context.turnId}-$index"
        when (val artifact = flush.artifact) {
            is CloudTurnEvent.OpenUiCard -> ArtifactDraft(
                artifactId = artifactId,
                sessionId = context.sessionId,
                kind = ArtifactKind.GENUI,
                slot = "response",
                revisionId = "r-${artifact.program.hashCode().toUInt().toString(16)}",
                content = ArtifactContent.Text(artifact.program, "application/x-openui"),
                rendererHint = RendererHint.OPENUI,
                fallbackSummary = artifact.fallbackSummary,
                trustDomain = ArtifactTrustDomain.FIRST_PARTY,
                originTurnId = context.turnId,
                taskId = null,
                metadata = mapOf("langVersion" to (done?.langVersion?.toString() ?: "")),
            )
            is CloudTurnEvent.HtmlCard -> ArtifactDraft(
                artifactId = artifactId,
                sessionId = context.sessionId,
                kind = ArtifactKind.HTML,
                slot = "html",
                revisionId = "r-${artifact.html.hashCode().toUInt().toString(16)}",
                content = ArtifactContent.Text(artifact.html, "text/html"),
                rendererHint = RendererHint.HTML,
                fallbackSummary = artifact.summary,
                trustDomain = ArtifactTrustDomain.FIRST_PARTY,
                originTurnId = context.turnId,
                taskId = null,
                metadata = mapOf("summary" to artifact.summary),
            )
        }
    }
    val content = buildList {
        artifactFlushes.forEachIndexed { index, flush ->
            if (flush.leadingText.isNotBlank()) add(MessagePart.Text("txt-leading-$index", flush.leadingText))
            val draft = drafts[index]
            add(
                MessagePart.ArtifactRef(
                    partId = "artifact-$index",
                    artifactId = draft.artifactId,
                    revisionId = draft.revisionId,
                    fallbackSummary = draft.fallbackSummary,
                    presentationHint = draft.rendererHint.name,
                ),
            )
        }
        if (includeTrailingText && answer.isNotBlank()) add(MessagePart.Text("txt-trailing", answer))
    }
    val performance = done.toLlmPerformanceOrNull()?.copy(hybridLocalSteps = hybridLocalSteps)
    return CloudProjectionResult(
        presentation = TurnProjector().projectContent(context, content, performance)
            .copy(modelUsed = CLOUD_AGENT_MODEL_USED),
        drafts = drafts,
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
