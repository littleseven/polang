package com.mamba.picme.domain.chat

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class InteractiveAppPartTest {
    @Test
    fun interactiveAppRoundTripsAndProjectsSmallTextRow() {
        val part = sampleInteractiveApp()

        val decoded = MessagePartsCodec.decode(MessagePartsCodec.encode(listOf(part)))!!.single()
        val row = projectChatRow(listOf(part), ModelInputRole.ASSISTANT)

        assertEquals(part, decoded)
        assertEquals("tool_interactive_app", row.type)
        assertEquals(part.resultText, row.content)
        assertTrue(row.partsJsonDoesNotContainLargeHtml())
    }

    @Test
    fun replayUsesOriginalArgumentsAndInternalNameWithoutHtml() {
        val part = sampleInteractiveApp()

        val items = listOf(part).toModelInput(ModelInputRole.ASSISTANT, "message-1")

        val call = assertIs<ModelInputItem.ToolCall>(items[0])
        val result = assertIs<ModelInputItem.ToolResult>(items[1])
        assertEquals(part.toolCallId, call.toolCallId)
        assertEquals(part.internalToolName, call.toolName)
        assertEquals(part.argumentsJson, call.argsSummary)
        assertEquals(part.resultText, result.resultSummary)
        assertFalse(items.joinToString().contains("<html>875kb</html>"))
    }

    @Test
    fun flattenUsesDedicatedInteractiveAppContentType() {
        val part = sampleInteractiveApp()
        val message = ChatMessage(
            id = "message-1",
            type = ChatMessageType.TEXT,
            content = "Singapore weather is sunny",
            role = ModelInputRole.ASSISTANT,
            timestamp = 1L,
            parts = listOf(part),
        )

        val items = flattenChatItems(listOf(message))

        assertEquals(ChatListItem.TYPE_INTERACTIVE_APP, items.single().contentType)
        assertEquals("message-1:p0", items.single().key)
    }

    private fun sampleInteractiveApp() = MessagePart.InteractiveApp(
        partId = "p0",
        toolCallId = "mcp-call-1",
        serverId = "weathersg",
        serverOrigin = "https://weathersg.sausheong.dev",
        toolName = "show_singapore_weather_map",
        internalToolName = "mcp_weathersg__show_singapore_weather_map",
        resourceUri = "ui://weathersg/map",
        resourceHash = "sha256:abc",
        argumentsJson = "{\"layer\":\"all\"}",
        inputSchemaJson = "{\"type\":\"object\",\"properties\":{\"layer\":{\"type\":\"string\",\"enum\":[\"all\"]}}}",
        resultText = "Singapore weather is sunny",
        resultSnapshotId = "result-1",
        summary = "Singapore map",
    )

    private fun ChatRowProjection.partsJsonDoesNotContainLargeHtml(): Boolean =
        !content.contains("<html>875kb</html>")
}
