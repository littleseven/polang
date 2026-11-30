package com.mamba.picme.domain.chat.cloud

import com.mamba.picme.domain.chat.ChatMessageType
import com.mamba.picme.domain.chat.MessagePart
import com.mamba.picme.domain.chat.MessagePartsCodec
import com.mamba.picme.domain.chat.ModelInputRole
import com.mamba.picme.domain.chat.PartState
import com.mamba.picme.domain.chat.updateOpenUiViewState
import com.mamba.picme.domain.chat.withOpenUiViewState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CloudTurnProjectionTest {

    private val program = "// summary: 统计\nroot = Card([])"

    private fun completedTurn(): CloudTurnReducer {
        val reducer = CloudTurnReducer()
        reducer.onEvent(CloudTurnEvent.AssistantText("导语"))
        reducer.onEvent(CloudTurnEvent.OpenUiCard(program, "统计"))
        reducer.onEvent(CloudTurnEvent.AssistantText("尾随"))
        reducer.onEvent(
            CloudTurnEvent.Done(
                promptTokens = 100,
                completionTokens = 50,
                elapsedMs = 2000,
                langVersion = 2,
            ),
        )
        return reducer
    }

    @Test
    fun persistedMessagesPreserveOrderAndAttachPerformanceToTheLastMessage() {
        val messages = completedTurn().state.persistedMessages(includeTrailingText = true)
        assertEquals(3, messages.size)
        assertTrue(messages[0].parts.single() is MessagePart.Text)
        assertTrue(messages[1].parts.single() is MessagePart.OpenUiCard)
        assertTrue(messages[2].parts.single() is MessagePart.Text)
        // 性能行挂回合末条（渲染在全部内容之后），不夹在导语与卡片之间
        assertNull(messages[0].performance)
        assertNull(messages[1].performance)
        assertNotNull(messages[2].performance)
        assertEquals(2, (messages[1].parts.single() as MessagePart.OpenUiCard).langVersion)
        assertEquals("统计", messages[1].preview)
        assertEquals("cloud_agent", messages[1].modelUsed)
        assertEquals(25f, messages[2].performance?.decodeSpeed)
    }

    @Test
    fun performanceLandsOnTheCardWhenTrailingTextIsDropped() {
        val messages = completedTurn().state.persistedMessages(includeTrailingText = false)
        assertEquals(2, messages.size)
        assertNull(messages[0].performance)
        assertNotNull(messages[1].performance)
        assertTrue(messages[1].parts.single() is MessagePart.OpenUiCard)
    }

    @Test
    fun failedTurnDropsTrailingTextButKeepsCardQueue() {
        val messages = completedTurn().state.persistedMessages(includeTrailingText = false)
        assertEquals(2, messages.size)
        assertEquals("导语", (messages[0].parts.single() as MessagePart.Text).markdown)
        assertTrue(messages[1].parts.single() is MessagePart.OpenUiCard)
    }

    @Test
    fun finalMessageProjectsToSharedChatMessage() {
        val final = completedTurn().state.persistedMessages(includeTrailingText = true)[1]
        val message = final.toChatMessage(id = "m1", timestamp = 1234L)
        val part = final.parts.single()
        assertEquals("m1", message.id)
        assertEquals(1234L, message.timestamp)
        assertEquals(ModelInputRole.ASSISTANT, message.role)
        assertEquals(ChatMessageType.OPENUI_CARD, message.type)
        assertEquals(MessagePartsCodec.encodePart(part), message.content)
        assertEquals(final.parts, message.parts)
        assertEquals(final.performance, message.performance)
    }

    @Test
    fun emptyUsageDoesNotProducePerformance() {
        val reducer = CloudTurnReducer()
        reducer.onEvent(CloudTurnEvent.AssistantText("回答"))
        reducer.onEvent(CloudTurnEvent.Done(promptTokens = 0, completionTokens = 0, elapsedMs = 100))
        val messages = reducer.state.persistedMessages(includeTrailingText = true)
        assertEquals(1, messages.size)
        assertNull(messages.single().performance)
    }

    @Test
    fun viewStateUpdatesTargetPartAndReprojectsContent() {
        val openUi = MessagePart.OpenUiCard(
            partId = "p0",
            program = program,
            fallbackSummary = "统计",
            viewState = "selected=old",
        )
        val trailing = MessagePart.Text(partId = "p1", markdown = "尾随", state = PartState.DONE)
        val original = CloudFinalMessage(
            parts = listOf(openUi, trailing),
            modelUsed = "cloud_agent",
            performance = null,
            preview = "统计",
        ).toChatMessage(id = "m1", timestamp = 1234L)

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
