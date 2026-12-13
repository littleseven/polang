package com.mamba.picme.features.chat

import com.mamba.picme.agent.core.intent.IntentId
import com.mamba.picme.agent.core.model.context.ReplyLanguage
import com.mamba.picme.domain.artifact.ArtifactContent
import com.mamba.picme.domain.artifact.ArtifactDraft
import com.mamba.picme.domain.chat.ConversationStore
import com.mamba.picme.domain.chat.MessagePart
import com.mamba.picme.domain.turn.TurnContext
import com.mamba.picme.domain.turn.TurnOrigin
import com.mamba.picme.domain.turn.TurnPresentation
import com.mamba.picme.domain.turn.TurnRuntimeOwner
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatTurnCoordinatorTest {
    private val store = RecordingConversationStore()
    private val coordinator = ChatTurnCoordinator(store)
    private val context = TurnContext(
        turnId = "turn-1",
        sessionId = "s1",
        origin = TurnOrigin.TEXT,
        intent = IntentId.RENDER_RICH_HTML,
        runtimeOwner = TurnRuntimeOwner.LOCAL,
        traceId = null,
        replyLanguage = ReplyLanguage.SIMPLIFIED_CHINESE,
    )

    @Test fun repeatedArtifactCommitsReplaceSameTurnMessage() = runTest {
        coordinator.beginTurn(context, "做两张卡片")
        coordinator.publish(htmlArtifact("r1", "old"))
        coordinator.publish(htmlArtifact("r2", "new"), modelUsed = "test-model")

        val latest = store.presentations.last()
        assertEquals("agent_turn-1", latest.messageId)
        assertEquals("test-model", latest.modelUsed)
        assertEquals("r2", latest.parts.filterIsInstance<MessagePart.ArtifactRef>().single().revisionId)
        assertEquals(listOf("a1", "a1"), store.committedDrafts.flatten().map { it.artifactId })
    }

    @Test fun finalTextJoinsArtifactInOneOrderedPresentation() = runTest {
        coordinator.beginTurn(context, "做卡片")
        coordinator.publish(htmlArtifact("r1", "html"))

        coordinator.finish(
            text = "已完成",
            deliverables = setOf(IntentId.RENDER_RICH_HTML),
            reasoning = emptyList(),
            sources = emptyList(),
            performance = null,
        )

        val latest = store.presentations.last()
        assertEquals(listOf("text", "data_artifact"), latest.parts.map {
            when (it) {
                is MessagePart.Text -> "text"
                is MessagePart.ArtifactRef -> "data_artifact"
                else -> "other"
            }
        })
        assertEquals("agent_turn-1", latest.messageId)
    }

    @Test fun photoResultProjectsOnlyPrimarySlotAfterRejectedRichDelivery() = runTest {
        coordinator.beginTurn(context.copy(intent = IntentId.VIEW_PHOTOS), "北京照片")
        coordinator.onToolResult("search_media", "找到 103 张\n数据句柄 handle: scan/abcdef123456")
        coordinator.publish(htmlArtifact("r1", "ignored"))
        coordinator.finish(
            text = "回复生成失败",
            deliverables = setOf(IntentId.VIEW_PHOTOS),
            reasoning = emptyList(),
            sources = emptyList(),
            performance = null,
            allowGenUi = false,
        )

        val latest = store.presentations.last()
        val ref = latest.parts.filterIsInstance<MessagePart.ArtifactRef>().single()
        assertEquals("北京照片 · 103 张", ref.fallbackSummary)
        assertEquals(listOf("primary_photo_set"), store.committedDrafts.last().map { it.slot })
        assertTrue(latest.parts.none { it is MessagePart.Text })
    }

    @Test fun cancelClearsTransientTurnState() = runTest {
        coordinator.beginTurn(context, "做卡片")
        coordinator.publish(htmlArtifact("r1", "html"))

        coordinator.clearTransientState()
        coordinator.beginTurn(context.copy(turnId = "turn-2"), "新回合")
        coordinator.finish("只有文本", emptySet(), emptyList(), emptyList(), null)

        val latest = store.presentations.last()
        assertEquals("agent_turn-2", latest.messageId)
        assertTrue(latest.parts.none { it is MessagePart.ArtifactRef })
    }

    private fun htmlArtifact(revisionId: String, text: String) = ArtifactDraft(
        artifactId = "a1",
        sessionId = context.sessionId,
        kind = com.mamba.picme.domain.artifact.ArtifactKind.HTML,
        slot = "html",
        revisionId = revisionId,
        content = ArtifactContent.Text(text, "text/html"),
        rendererHint = com.mamba.picme.domain.artifact.RendererHint.HTML,
        fallbackSummary = text,
        trustDomain = com.mamba.picme.domain.artifact.ArtifactTrustDomain.FIRST_PARTY,
        originTurnId = context.turnId,
        taskId = null,
    )

    private class RecordingConversationStore : ConversationStore {
        val presentations = mutableListOf<TurnPresentation>()
        val committedDrafts = mutableListOf<List<ArtifactDraft>>()
        override suspend fun appendUser(sessionId: String, text: String): String = "user-$text"
        override suspend fun appendUserParts(sessionId: String, parts: List<MessagePart>): String = "user"
        override suspend fun appendAgentText(sessionId: String, text: String, modelUsed: String?): String = "agent-$text"
        override suspend fun commitTurn(presentation: TurnPresentation, drafts: List<ArtifactDraft>): String {
            presentations += presentation
            committedDrafts += drafts
            return presentation.messageId
        }
        override suspend fun replaceParts(messageId: String, parts: List<MessagePart>): String = messageId
        override suspend fun replaceArtifact(messageId: String, draft: ArtifactDraft): String = messageId
        override suspend fun readArtifact(messageId: String): ArtifactDraft? = null
        override suspend fun searchTextHistory(sessionId: String, query: String, limit: Int) = emptyList<com.mamba.picme.domain.chat.ConversationHistoryEntry>()
        override suspend fun updateArtifactMetadata(
            messageId: String,
            artifactId: String,
            updates: Map<String, String>,
        ): String = messageId
    }
}
