package com.mamba.picme.server.agent

import com.mamba.picme.domain.artifact.ArtifactContent
import com.mamba.picme.domain.artifact.ArtifactDraft
import com.mamba.picme.domain.artifact.ArtifactKind
import com.mamba.picme.domain.artifact.ArtifactTrustDomain
import com.mamba.picme.domain.artifact.RendererHint
import com.mamba.picme.domain.chat.openui.OpenUiProgramSummary

internal object ServerArtifactFactory {
    fun genui(sessionId: String, turnId: String, program: String): ArtifactDraft = ArtifactDraft(
        artifactId = "genui-$turnId",
        sessionId = sessionId,
        kind = ArtifactKind.GENUI,
        slot = "response",
        revisionId = "r-${program.hashCode().toUInt().toString(16)}",
        content = ArtifactContent.Text(program, "application/x-openui"),
        rendererHint = RendererHint.OPENUI,
        fallbackSummary = OpenUiProgramSummary.extractFallbackSummary(program),
        trustDomain = ArtifactTrustDomain.FIRST_PARTY,
        originTurnId = turnId,
    )
}
