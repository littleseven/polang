package com.mamba.picme.domain.chat.cloud

import com.mamba.picme.agent.core.intent.IntentId
import com.mamba.picme.agent.core.model.context.ReplyLanguage
import com.mamba.picme.domain.artifact.ArtifactContent
import com.mamba.picme.domain.chat.ChatMessage
import com.mamba.picme.domain.chat.ChatMessageType
import com.mamba.picme.domain.chat.MessagePart
import com.mamba.picme.domain.chat.MessagePartsCodec
import com.mamba.picme.domain.chat.ModelInputRole
import com.mamba.picme.domain.chat.PartState
import com.mamba.picme.domain.chat.updateOpenUiViewState
import com.mamba.picme.domain.chat.withOpenUiViewState
import com.mamba.picme.domain.turn.TurnContext
import com.mamba.picme.domain.turn.TurnOrigin
import com.mamba.picme.domain.turn.TurnRuntimeOwner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CloudTurnProjectionTest {
    private val program = "// summary: 统计\nroot = Card([])"
    private val context = TurnContext(
        "turn-cloud", "s1", TurnOrigin.TEXT, IntentId.OPEN_QA,
        TurnRuntimeOwner.CLOUD, null, ReplyLanguage.SIMPLIFIED_CHINESE,
    )

    private fun completedTurn(): CloudTurnReducer = CloudTurnReducer().apply {
        onEvent(CloudTurnEvent.AssistantText("导语"))
        onEvent(CloudTurnEvent.OpenUiCard(program, "统计"))
        onEvent(CloudTurnEvent.AssistantText("尾随"))
        onEvent(CloudTurnEvent.Done(100, 50, 2000, 2))
    }

    @Test
    fun turnProjectionUsesOneStableMessageWithOrderedArtifact() {
        val projected = completedTurn().state.projectTurn(context, includeTrailingText = true)

        assertEquals("agent_turn-cloud", projected.presentation.messageId)
        assertEquals(listOf("text", "data_artifact", "text"), projected.presentation.parts.map {
            when (it) {
                is MessagePart.Text -> "text"
                is MessagePart.ArtifactRef -> "data_artifact"
                else -> "other"
            }
        })
        assertEquals(1, projected.drafts.size)
        assertEquals(program, (projected.drafts.single().content as ArtifactContent.Text).value)
        assertEquals("2", projected.drafts.single().metadata["langVersion"])
        assertEquals(CLOUD_AGENT_MODEL_USED, projected.presentation.modelUsed)
        assertEquals(25f, projected.presentation.performance?.decodeSpeed)
        assertEquals(projected.presentation, completedTurn().state.projectTurn(context, true).presentation)
    }

    @Test
    fun performanceSurvivesWhenTrailingTextIsDropped() {
        val projected = completedTurn().state.projectTurn(context, includeTrailingText = false)

        assertEquals(2, projected.presentation.parts.size)
        assertNotNull(projected.presentation.performance)
        assertEquals("导语", (projected.presentation.parts[0] as MessagePart.Text).markdown)
        assertTrue(projected.presentation.parts[1] is MessagePart.ArtifactRef)
    }

    @Test
    fun emptyUsageDoesNotProducePerformance() {
        val reducer = CloudTurnReducer().apply {
            onEvent(CloudTurnEvent.AssistantText("回答"))
            onEvent(CloudTurnEvent.Done(promptTokens = 0, completionTokens = 0, elapsedMs = 100))
        }
        val projected = reducer.state.projectTurn(context, includeTrailingText = true)

        assertEquals(1, projected.presentation.parts.size)
        assertNull(projected.presentation.performance)
    }

    @Test
    fun viewStateUpdatesTargetPartAndReprojectsContent() {
        val openUi = MessagePart.OpenUiCard("p0", program, "统计", viewState = "selected=old")
        val trailing = MessagePart.Text("p1", "尾随", PartState.DONE)
        val original = ChatMessage(
            id = "m1",
            type = ChatMessageType.OPENUI_CARD,
            content = MessagePartsCodec.encodePart(openUi),
            role = ModelInputRole.ASSISTANT,
            timestamp = 1234L,
            parts = listOf(openUi, trailing),
        )

        val updatedParts = updateOpenUiViewState(original.parts, "p0", "selected=new")
        val updated = original.withOpenUiViewState("p0", "selected=new")
        val updatedOpenUi = updatedParts.filterIsInstance<MessagePart.OpenUiCard>().single()

        assertEquals(updatedParts, updated.parts)
        assertEquals("selected=new", updatedOpenUi.viewState)
        assertEquals(trailing, updated.parts[1])
        assertNotEquals(original.content, updated.content)
        assertEquals(MessagePartsCodec.encodePart(updatedOpenUi), updated.content)
        assertEquals(ChatMessageType.OPENUI_CARD, updated.type)
        assertEquals(original.parts, updateOpenUiViewState(original.parts, "missing", "ignored"))
    }
}
