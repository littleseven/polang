package com.mamba.picme.domain.turn

import com.mamba.picme.agent.core.intent.IntentId
import com.mamba.picme.agent.core.model.context.ReplyLanguage
import com.mamba.picme.domain.artifact.ArtifactContent
import com.mamba.picme.domain.artifact.ArtifactDraft
import com.mamba.picme.domain.artifact.ArtifactKind
import com.mamba.picme.domain.artifact.ArtifactTrustDomain
import com.mamba.picme.domain.artifact.RendererHint
import com.mamba.picme.domain.chat.MessagePart
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.test.runTest

class TurnProjectorTest {

    private val projector = TurnProjector()
    private val context = TurnContext(
        turnId = "turn-1",
        sessionId = "session-1",
        origin = TurnOrigin.TEXT,
        intent = IntentId.VIEW_PHOTOS,
        runtimeOwner = TurnRuntimeOwner.LOCAL,
        traceId = "trace-1",
        replyLanguage = ReplyLanguage.SIMPLIFIED_CHINESE,
    )

    @Test
    fun project_singlePhotoSlotUsesLatestDraftAndStableMessageId() = runTest {
        val buffer = TurnArtifactBuffer()
        buffer.put(draft(slot = "primary_photo_set", revisionId = "r1", summary = "old"))
        buffer.put(draft(slot = "primary_photo_set", revisionId = "r2", summary = "new"))
        buffer.put(draft(slot = "unexpected", artifactId = "other", summary = "ignored"))

        val presentation = projector.project(
            context = context,
            policy = DeliveryPolicy.singleSlot("primary_photo_set"),
            buffer = buffer,
            textParts = listOf(MessagePart.Text("txt-0", "找到了")),
            sources = emptyList(),
        )

        assertEquals("agent_turn-1", presentation.messageId)
        assertEquals(listOf("text", "data_artifact"), presentation.parts.map { it.wireType() })
        val ref = presentation.parts.filterIsInstance<MessagePart.ArtifactRef>().single()
        assertEquals("r2", ref.revisionId)
        assertEquals("new", ref.fallbackSummary)
        assertEquals(listOf("p0", "p1"), presentation.parts.map { it.partId })
    }

    @Test
    fun project_ordersTextArtifactsAndSourcesDeterministically() = runTest {
        val buffer = TurnArtifactBuffer()
        buffer.put(draft(slot = "details", artifactId = "a2", summary = "details"))
        buffer.put(draft(slot = "summary", artifactId = "a1", summary = "summary"))
        val source = MessagePart.SourceUrl("source-0", "src-1", "https://example.com")

        val first = projector.project(
            context,
            DeliveryPolicy.slots(listOf("summary", "details")),
            buffer,
            textParts = listOf(MessagePart.Text("txt-0", "正文")),
            sources = listOf(source),
        )
        val second = projector.project(
            context,
            DeliveryPolicy.slots(listOf("summary", "details")),
            buffer,
            textParts = listOf(MessagePart.Text("txt-0", "正文")),
            sources = listOf(source),
        )

        assertEquals(first, second)
        assertEquals(listOf("a1", "a2"), first.parts.filterIsInstance<MessagePart.ArtifactRef>().map { it.artifactId })
        assertEquals("source_url", first.parts.last().wireType())
        assertEquals(listOf("p0", "p1", "p2", "p3"), first.parts.map { it.partId })
    }

    @Test
    fun project_thirdPartyCannotRequestFirstPartyPresenter() = runTest {
        val buffer = TurnArtifactBuffer()
        buffer.put(
            draft(slot = "primary_photo_set", summary = "third party").copy(
                trustDomain = ArtifactTrustDomain.THIRD_PARTY,
                rendererHint = RendererHint.NATIVE_PHOTO_GRID,
            ),
        )

        val presentation = projector.project(
            context,
            DeliveryPolicy.singleSlot("primary_photo_set"),
            buffer,
            textParts = emptyList(),
            sources = emptyList(),
        )

        assertEquals("MCP_APPS", presentation.parts.filterIsInstance<MessagePart.ArtifactRef>().single().presentationHint)
    }

    @Test
    fun project_emptyAllowedArtifactStillReturnsText() = runTest {
        val presentation = projector.project(
            context,
            DeliveryPolicy.singleSlot("primary_photo_set"),
            TurnArtifactBuffer(),
            textParts = listOf(MessagePart.Text("txt-0", "没有找到")),
            sources = emptyList(),
        )

        assertEquals(listOf(MessagePart.Text("p0", "没有找到")), presentation.parts)
    }

    private fun draft(
        slot: String,
        artifactId: String = "a1",
        revisionId: String = "r1",
        summary: String,
    ) = ArtifactDraft(
        artifactId = artifactId,
        sessionId = context.sessionId,
        kind = ArtifactKind.PHOTO_SET,
        slot = slot,
        revisionId = revisionId,
        content = ArtifactContent.Reference("local://scan/abc#photos", "application/x-polang-photo-set"),
        rendererHint = RendererHint.NATIVE_PHOTO_GRID,
        fallbackSummary = summary,
        trustDomain = ArtifactTrustDomain.FIRST_PARTY,
        originTurnId = context.turnId,
        taskId = null,
    )

    private fun MessagePart.wireType(): String = when (this) {
        is MessagePart.Text -> "text"
        is MessagePart.ArtifactRef -> "data_artifact"
        is MessagePart.SourceUrl -> "source_url"
        else -> error("Unexpected test part: $this")
    }
}
