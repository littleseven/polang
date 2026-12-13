package com.mamba.picme.domain.artifact

import com.mamba.picme.domain.chat.OptimizeCandidateGroup
import com.mamba.picme.domain.chat.openui.OpenUiProgramSummary
import com.mamba.picme.domain.turn.TurnContext

object StandardArtifactDraftFactory {
    fun html(context: TurnContext, html: String, summary: String?, display: String? = null): ArtifactDraft = draft(
        context = context,
        kind = ArtifactKind.HTML,
        slot = "html",
        content = ArtifactContent.Text(html, "text/html"),
        rendererHint = RendererHint.HTML,
        summary = summary?.ifBlank { null } ?: "HTML",
        metadata = buildMap {
            summary?.let { put("summary", it) }
            display?.let { put("display", it) }
        },
    )

    fun chart(context: TurnContext, svg: String): ArtifactDraft = draft(
        context = context,
        kind = ArtifactKind.CHART,
        slot = "chart",
        content = ArtifactContent.Text(svg, "image/svg+xml"),
        rendererHint = RendererHint.CHART,
        summary = "Chart",
    )

    fun genui(context: TurnContext, program: String): ArtifactDraft = draft(
        context = context,
        kind = ArtifactKind.GENUI,
        slot = "response",
        content = ArtifactContent.Text(program, "application/x-openui"),
        rendererHint = RendererHint.OPENUI,
        summary = OpenUiProgramSummary.extractFallbackSummary(program),
    )

    fun media(context: TurnContext, uri: String, saved: Boolean): ArtifactDraft = ArtifactDraft(
        artifactId = "media-${context.turnId}",
        sessionId = context.sessionId,
        kind = ArtifactKind.MEDIA,
        slot = "media",
        revisionId = revisionId(uri),
        content = ArtifactContent.Reference(uri, "image/*"),
        rendererHint = RendererHint.NATIVE_MEDIA,
        fallbackSummary = uri,
        trustDomain = ArtifactTrustDomain.FIRST_PARTY,
        originTurnId = context.turnId,
        metadata = mapOf("saved" to saved.toString()),
    )

    fun editResult(
        context: TurnContext,
        uri: String,
        description: String,
        suggestions: List<String>,
        saved: Boolean = false,
    ): ArtifactDraft = ArtifactDraft(
        artifactId = "edit-${context.turnId}",
        sessionId = context.sessionId,
        kind = ArtifactKind.EDIT_RESULT,
        slot = "edit_result",
        revisionId = revisionId(uri + description + suggestions.joinToString()),
        content = ArtifactContent.Reference(uri, "image/*"),
        rendererHint = RendererHint.NATIVE_EDIT_RESULT,
        fallbackSummary = description,
        trustDomain = ArtifactTrustDomain.FIRST_PARTY,
        originTurnId = context.turnId,
        metadata = mapOf(
            "description" to description,
            "suggestions" to suggestions.joinToString("\n"),
            "saved" to saved.toString(),
        ),
    )

    fun optimize(context: TurnContext, messageId: String, group: OptimizeCandidateGroup): ArtifactDraft {
        val json = ArtifactPayloadCodec.encodeOptimizeCandidates(group)
        return ArtifactDraft(
            artifactId = "optimize-$messageId",
            sessionId = context.sessionId,
            kind = ArtifactKind.OPTIMIZE_CANDIDATES,
            slot = "optimize_candidates",
            revisionId = revisionId(json),
            content = ArtifactContent.Text(json, "application/json"),
            rendererHint = RendererHint.OPTIMIZE_CANDIDATES,
            fallbackSummary = group.scene,
            trustDomain = ArtifactTrustDomain.FIRST_PARTY,
            originTurnId = context.turnId,
            metadata = mapOf("messageId" to messageId),
        )
    }

    private fun draft(
        context: TurnContext,
        kind: ArtifactKind,
        slot: String,
        content: ArtifactContent.Text,
        rendererHint: RendererHint,
        summary: String,
        metadata: Map<String, String> = emptyMap(),
    ) = ArtifactDraft(
        artifactId = "${kind.name.lowercase()}-${context.turnId}",
        sessionId = context.sessionId,
        kind = kind,
        slot = slot,
        revisionId = revisionId(content.value),
        content = content,
        rendererHint = rendererHint,
        fallbackSummary = summary,
        trustDomain = ArtifactTrustDomain.FIRST_PARTY,
        originTurnId = context.turnId,
        metadata = metadata,
    )

    private fun revisionId(content: String): String = "r-${content.hashCode().toUInt().toString(16)}"
}
