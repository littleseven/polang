package com.mamba.picme.domain.chat.streaming

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * AG-UI 解码器测试：SSE 解析容错 + adapter 映射 + iOS 桥接预序列化出口。
 */
class AgUiDecoderTest {

    @Test
    fun `AgUiSseParser decodes valid frames and tolerates unknown or malformed blocks`() {
        val exactCases = listOf(
            """data: {"type":"RUN_STARTED","threadId":"s1","runId":"r1"}""" to AgUiFrame.RunStarted("s1", "r1"),
            """data: {"type":"TEXT_MESSAGE_START","messageId":"m1","role":"assistant"}""" to AgUiFrame.TextMessageStart("m1", "assistant"),
            """data: {"type":"TEXT_MESSAGE_CONTENT","messageId":"m1","delta":"你好"}""" to AgUiFrame.TextMessageContent("m1", "你好"),
            """data: {"type":"TEXT_MESSAGE_END","messageId":"m1"}""" to AgUiFrame.TextMessageEnd("m1"),
            """data: {"type":"TOOL_CALL_START","toolCallId":"act-1","toolCallName":"search_media"}""" to AgUiFrame.ToolCallStart("act-1", "search_media"),
            """data: {"type":"TOOL_CALL_ARGS","toolCallId":"act-1","delta":"{\"q\":\"x\"}"}""" to AgUiFrame.ToolCallArgs("act-1", "{\"q\":\"x\"}"),
            """data: {"type":"TOOL_CALL_END","toolCallId":"act-1"}""" to AgUiFrame.ToolCallEnd("act-1"),
            """data: {"type":"TOOL_CALL_RESULT","messageId":"act-1-result","toolCallId":"act-1","content":"找到 3 张"}""" to AgUiFrame.ToolCallResult("act-1-result", "act-1", "找到 3 张"),
            """data: {"type":"RUN_ERROR","message":"round_timeout","code":"round_timeout"}""" to AgUiFrame.RunError("round_timeout", "round_timeout"),
        )
        for ((raw, expected) in exactCases) {
            assertEquals(expected, AgUiSseParser.parseBlock(raw), raw)
        }

        val custom = assertIs<AgUiFrame.Custom>(
            AgUiSseParser.parseBlock("""data: {"type":"CUSTOM","name":"device_tool_request","value":{"request_id":"tr_1"}}"""),
        )
        assertEquals("device_tool_request", custom.name)
        assertEquals("tr_1", custom.value?.get("request_id")?.toString()?.trim('"'))

        val finished = assertIs<AgUiFrame.RunFinished>(
            AgUiSseParser.parseBlock("""data: {"type":"RUN_FINISHED","threadId":"s1","runId":"r1","metadata":{"elapsed_ms":100}}"""),
        )
        assertEquals(100, finished.metadata?.get("elapsed_ms")?.toString()?.toInt())

        val ignoredBlocks = listOf(
            """data: {"type":"STATE_DELTA","delta":[]}""",
            """data: {not json""",
            "",
            """data: {"type":"TEXT_MESSAGE_CONTENT"}""",
            ": comment",
        )
        for (raw in ignoredBlocks) {
            assertNull(AgUiSseParser.parseBlock(raw), raw)
        }
    }

    @Test
    fun `AgUiTurnAdapter maps assistant text and tool args while skipping user lifecycle and custom frames`() {
        val adapter = AgUiTurnAdapter()
        assertEquals(listOf(TurnStreamEvent.TextStart("stream-0")), adapter.onFrame(AgUiFrame.TextMessageStart("stream-0", "assistant")))
        assertEquals(listOf(TurnStreamEvent.TextDelta("stream-0", "root = ")), adapter.onFrame(AgUiFrame.TextMessageContent("stream-0", "root = ")))
        assertEquals(listOf(TurnStreamEvent.TextEnd("stream-0")), adapter.onFrame(AgUiFrame.TextMessageEnd("stream-0")))

        assertEquals(emptyList(), adapter.onFrame(AgUiFrame.TextMessageStart("evt-1", "user")))
        assertEquals(emptyList(), adapter.onFrame(AgUiFrame.TextMessageContent("evt-1", "帮我找照片")))
        assertEquals(emptyList(), adapter.onFrame(AgUiFrame.TextMessageEnd("evt-1")))

        assertEquals(listOf(TurnStreamEvent.ToolInputStart("act-9", "render_html")), adapter.onFrame(AgUiFrame.ToolCallStart("act-9", "render_html")))
        assertEquals(listOf(TurnStreamEvent.ToolInputDelta("act-9", "{\"html\":\"<p>")), adapter.onFrame(AgUiFrame.ToolCallArgs("act-9", "{\"html\":\"<p>")))
        assertEquals(listOf(TurnStreamEvent.ToolInputDelta("act-9", "hi</p>\"}")), adapter.onFrame(AgUiFrame.ToolCallArgs("act-9", "hi</p>\"}")))
        assertEquals(listOf(TurnStreamEvent.ToolInputAvailable("act-9", "{\"html\":\"<p>hi</p>\"}")), adapter.onFrame(AgUiFrame.ToolCallEnd("act-9")))

        val noOpFrames = listOf(
            AgUiFrame.RunStarted("s", "r"),
            AgUiFrame.RunFinished("s", "r", null),
            AgUiFrame.RunError("boom", null),
            AgUiFrame.Custom("device_tool_request", null),
            AgUiFrame.ToolCallResult("m", "act-1", "ok"),
        )
        for (frame in noOpFrames) {
            assertEquals(emptyList(), adapter.onFrame(frame), "$frame")
        }
    }

    @Test
    fun `bridge helpers serialize custom value and run finished metadata to json strings`() {
        val customJson = AgUiFrame.Custom(
            "device_tool_request",
            buildJsonObject { put("request_id", "r-1"); put("tool_name", "search_media") },
        ).valueAsJsonString()
        assertTrue(customJson != null && "\"request_id\":\"r-1\"" in customJson && "\"tool_name\":\"search_media\"" in customJson)
        assertNull(AgUiFrame.Custom("device_tool_request", null).valueAsJsonString())

        val metaJson = AgUiFrame.RunFinished("s", "r", buildJsonObject { put("elapsed_ms", 123) }).metadataAsJsonString()
        assertTrue(metaJson != null && "\"elapsed_ms\":123" in metaJson)
        assertNull(AgUiFrame.RunFinished("s", "r", null).metadataAsJsonString())
    }
}
