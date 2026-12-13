package com.mamba.picme.agent.core.mcp

import com.mamba.picme.domain.artifact.ArtifactContent
import com.mamba.picme.domain.artifact.ArtifactDraft
import com.mamba.picme.domain.artifact.ArtifactKind
import com.mamba.picme.domain.artifact.ArtifactTrustDomain
import com.mamba.picme.domain.artifact.RendererHint
import com.mamba.picme.domain.chat.MessagePart
import com.mamba.picme.domain.turn.TurnContext

object McpArtifactDraftFactory {
    fun create(context: TurnContext, part: MessagePart.InteractiveApp): ArtifactDraft {
        val firstParty = part.serverId == "polang" && part.serverOrigin == "local://polang"
        return ArtifactDraft(
            artifactId = part.toolCallId,
            sessionId = context.sessionId,
            kind = ArtifactKind.MCP_APP,
            slot = "mcp_app",
            revisionId = "r-${part.resourceHash}",
            content = ArtifactContent.Reference(part.resultSnapshotId, "application/json"),
            rendererHint = RendererHint.MCP_APPS,
            fallbackSummary = part.summary ?: part.resultText,
            trustDomain = if (firstParty) ArtifactTrustDomain.FIRST_PARTY else ArtifactTrustDomain.THIRD_PARTY,
            originTurnId = context.turnId,
            taskId = null,
            metadata = buildMap {
                put("partId", part.partId)
                put("toolCallId", part.toolCallId)
                put("serverId", part.serverId)
                put("serverOrigin", part.serverOrigin)
                put("toolName", part.toolName)
                put("internalToolName", part.internalToolName)
                put("resourceUri", part.resourceUri)
                put("resourceHash", part.resourceHash)
                put("argumentsJson", part.argumentsJson)
                put("inputSchemaJson", part.inputSchemaJson)
                put("resultText", part.resultText)
                put("resultSnapshotId", part.resultSnapshotId)
                put("displayMode", part.displayMode.name)
                part.modelContextText?.let { put("modelContextText", it) }
                part.measuredHeightPx?.let { put("measuredHeightPx", it.toString()) }
                part.summary?.let { put("summary", it) }
            },
        )
    }
}
