package com.mamba.picme.features.chat.artifacts

import com.mamba.picme.domain.artifact.ArtifactDraft
import com.mamba.picme.domain.artifact.StandardArtifactDraftFactory
import com.mamba.picme.domain.chat.OptimizeCandidateGroup
import com.mamba.picme.domain.turn.TurnContext

object ArtifactDraftFactories {
    fun html(context: TurnContext, html: String, summary: String?, display: String? = null): ArtifactDraft =
        StandardArtifactDraftFactory.html(context, html, summary, display)

    fun chart(context: TurnContext, svg: String): ArtifactDraft = StandardArtifactDraftFactory.chart(context, svg)

    fun genui(context: TurnContext, program: String): ArtifactDraft = StandardArtifactDraftFactory.genui(context, program)

    fun media(context: TurnContext, uri: String, saved: Boolean): ArtifactDraft =
        StandardArtifactDraftFactory.media(context, uri, saved)

    fun editResult(
        context: TurnContext,
        uri: String,
        description: String,
        suggestions: List<String>,
    ): ArtifactDraft = StandardArtifactDraftFactory.editResult(context, uri, description, suggestions)

    fun optimize(context: TurnContext, messageId: String, group: OptimizeCandidateGroup): ArtifactDraft =
        StandardArtifactDraftFactory.optimize(context, messageId, group)
}
