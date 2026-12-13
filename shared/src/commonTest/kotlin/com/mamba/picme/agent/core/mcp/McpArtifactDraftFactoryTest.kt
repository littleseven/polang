package com.mamba.picme.agent.core.mcp

import com.mamba.picme.agent.core.intent.IntentId
import com.mamba.picme.agent.core.model.context.ReplyLanguage
import com.mamba.picme.domain.artifact.ArtifactContent
import com.mamba.picme.domain.artifact.ArtifactTrustDomain
import com.mamba.picme.domain.artifact.RendererHint
import com.mamba.picme.domain.chat.MessagePart
import com.mamba.picme.domain.turn.TurnContext
import com.mamba.picme.domain.turn.TurnOrigin
import com.mamba.picme.domain.turn.TurnRuntimeOwner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class McpArtifactDraftFactoryTest {
    @Test fun thirdPartyAppUsesMcpPresenterAndOpaqueResultReference() {
        val context = TurnContext(
            "turn-1", "s1", TurnOrigin.TEXT, IntentId.OPEN_QA,
            TurnRuntimeOwner.LOCAL, null, ReplyLanguage.SIMPLIFIED_CHINESE,
        )
        val part = MessagePart.InteractiveApp(
            partId = "p0",
            toolCallId = "mcp-call-1",
            serverId = "weathersg",
            toolName = "map",
            internalToolName = "mcp_weathersg__map",
            resourceUri = "ui://weathersg/map",
            resourceHash = "hash",
            argumentsJson = "{}",
            resultText = "sunny",
            resultSnapshotId = "snapshot-1",
        )

        val draft = McpArtifactDraftFactory.create(context, part)

        assertEquals(ArtifactTrustDomain.THIRD_PARTY, draft.trustDomain)
        assertEquals(RendererHint.MCP_APPS, draft.rendererHint)
        assertEquals("turn-1", draft.originTurnId)
        assertEquals("s1", draft.sessionId)
        assertEquals("snapshot-1", (draft.content as ArtifactContent.Reference).ref)
        assertEquals("mcp-call-1", draft.artifactId)
        assertFalse(draft.content.toString().contains("<html>"))
    }

    @Test fun firstPartyPhotoMapKeepsMcpSandboxPresenter() {
        val part = MessagePart.InteractiveApp(
            partId = "p0",
            toolCallId = "mcp-call-1",
            serverId = "polang",
            serverOrigin = "local://polang",
            toolName = "map",
            internalToolName = "mcp_polang__map",
            resourceUri = "ui://polang/photo-map/v1.html",
            resourceHash = "hash",
            argumentsJson = "{}",
            resultText = "3 photos",
            resultSnapshotId = "snapshot-1",
        )
        val draft = McpArtifactDraftFactory.create(context(), part)

        assertEquals(ArtifactTrustDomain.FIRST_PARTY, draft.trustDomain)
        assertEquals(RendererHint.MCP_APPS, draft.rendererHint)
    }

    private fun context() = TurnContext(
        "turn-1", "s1", TurnOrigin.TEXT, IntentId.OPEN_QA,
        TurnRuntimeOwner.LOCAL, null, ReplyLanguage.SIMPLIFIED_CHINESE,
    )
}
