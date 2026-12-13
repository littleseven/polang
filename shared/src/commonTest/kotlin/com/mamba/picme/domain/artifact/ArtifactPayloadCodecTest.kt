package com.mamba.picme.domain.artifact

import com.mamba.picme.domain.chat.MessagePart
import com.mamba.picme.domain.chat.MessagePartsCodec
import com.mamba.picme.domain.chat.OptimizeCandidateGroup
import com.mamba.picme.domain.chat.ToolPartState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ArtifactPayloadCodecTest {
    @Test
    fun decodesOptimizeAndRejectsCorruptPayload() {
        val group = OptimizeCandidateGroup(
            sourceImageUri = "file:///source.jpg",
            scene = "portrait",
            recommendedIndex = 0,
            candidates = listOf(OptimizeCandidateGroup.Candidate(direction = "base", thumbPath = "file:///0.jpg")),
            usedFingerprints = emptyList(),
            drawIndex = 0,
        )

        assertEquals(group, ArtifactPayloadCodec.optimizeCandidates(ArtifactPayloadCodec.encodeOptimizeCandidates(group)))
        assertNull(ArtifactPayloadCodec.optimizeCandidates("not-json"))
    }

    @Test
    fun restoresCleanupAndBrowserPartsWithoutExecutingAnything() {
        val report = MessagePart.CleanupReport("p0", "plan-1", 1024, 2, 3, mapOf("DUPLICATE" to 2), 123)
        val browser = MessagePart.BrowserLive(
            partId = "p0",
            sessionId = "browser-1",
            state = ToolPartState.OUTPUT_AVAILABLE,
            currentUrl = "https://example.com",
            pageTitle = "Example",
            resultSummary = "done",
        )

        assertEquals(report, ArtifactPayloadCodec.cleanupReport(MessagePartsCodec.encodePart(report)))
        assertEquals(browser, ArtifactPayloadCodec.browserSnapshot(MessagePartsCodec.encodePart(browser)))
        assertNull(ArtifactPayloadCodec.cleanupReport("[]"))
        assertNull(ArtifactPayloadCodec.browserSnapshot("{}"))
    }

    @Test
    fun reconstructsInteractiveAppOnlyFromCompleteTrustedMetadata() {
        val part = MessagePart.InteractiveApp(
            partId = "p0",
            toolCallId = "mcp-1",
            serverId = "weather",
            toolName = "show_weather",
            internalToolName = "mcp_weather__show_weather",
            resourceUri = "ui://weather/app",
            resourceHash = "abc",
            argumentsJson = "{}",
            resultText = "sunny",
            resultSnapshotId = "result-1",
            summary = "sunny",
            serverOrigin = "https://weather.example",
        )
        val draft = com.mamba.picme.agent.core.mcp.McpArtifactDraftFactory.create(testContext(), part)

        assertEquals(part, ArtifactPayloadCodec.interactiveApp("p0", draft.metadata))
        assertNull(ArtifactPayloadCodec.interactiveApp("p0", draft.metadata - "resourceUri"))
    }

    private fun testContext() = com.mamba.picme.domain.turn.TurnContext(
        turnId = "turn-1",
        sessionId = "session-1",
        origin = com.mamba.picme.domain.turn.TurnOrigin.TEXT,
        intent = com.mamba.picme.agent.core.intent.IntentId.OPEN_QA,
        runtimeOwner = com.mamba.picme.domain.turn.TurnRuntimeOwner.LOCAL,
        traceId = null,
        replyLanguage = com.mamba.picme.agent.core.model.context.ReplyLanguage.ENGLISH,
    )
}
