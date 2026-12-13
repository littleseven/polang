package com.mamba.picme.domain.chat

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * ChatHistoryStoreCodec 契约测试：
 * envelope v6 版本门禁 / round-trip 等值 / parts-first 投影与回填 / 结构化重建 / 损坏与前向兼容兜底。
 */
class IosChatHistoryStoreCodecTest {

    @Test
    fun encodeWrapsEnvelopeAndRoundTripsAllMessageKinds() {
        val task = EngineerTaskState(taskId = "t1", sourceText = "任务", startedAtMs = 100L, updatedAtMs = 200L)
        val gacha = testGachaGroup()
        val messages = listOf(
            testTextMessage(),
            ChatMessage(
                id = "m2",
                type = ChatMessageType.IMAGE_TEXT,
                content = "看这张",
                role = ModelInputRole.USER,
                imageUri = "file:///img.jpg",
                imageSaved = false,
                parts = listOf(MessagePart.Image("p0", ref = "file:///img.jpg"), MessagePart.Text("p1", "看这张", PartState.DONE)),
            ),
            ChatMessage(
                id = "c1",
                type = ChatMessageType.CHART,
                content = "<svg/>",
                role = ModelInputRole.ASSISTANT,
                chartSvg = "<svg/>",
                parts = listOf(MessagePart.Chart("p0", svg = "<svg/>")),
            ),
            ChatMessage(
                id = "h1",
                type = ChatMessageType.HTML_CARD,
                content = "<div>card</div>",
                role = ModelInputRole.ASSISTANT,
                htmlContent = "<div>card</div>",
                htmlCardMeta = HtmlCardMeta(display = "inline", summary = "s"),
                parts = listOf(MessagePart.HtmlCard("p0", html = "<div>card</div>", meta = HtmlCardMeta(display = "inline", summary = "s"))),
            ),
            ChatMessage(
                id = "t1",
                type = ChatMessageType.TASK_CARD,
                content = "",
                role = ModelInputRole.ASSISTANT,
                engineerTask = task,
                parts = listOf(MessagePart.TaskCard("p0", toolCallId = "t1", state = ToolPartState.INPUT_AVAILABLE, task = task)),
            ),
            ChatMessage(
                id = "g1",
                type = ChatMessageType.OPTIMIZE_CANDIDATES,
                content = "",
                role = ModelInputRole.ASSISTANT,
                optimizeCandidates = gacha,
                parts = listOf(MessagePart.OptimizeCandidates("p0", group = gacha)),
            ),
            ChatMessage(
                id = "a1",
                type = ChatMessageType.TEXT,
                content = "artifact",
                role = ModelInputRole.ASSISTANT,
                parts = listOf(MessagePart.ArtifactRef("p0", "a1", "r1", "103 photos")),
            ),
            ChatMessage(
                id = "ou1",
                type = ChatMessageType.OPENUI_CARD,
                content = "part json",
                role = ModelInputRole.ASSISTANT,
                modelUsed = "cloud_agent",
                parts = listOf(
                    MessagePart.OpenUiCard("p0", "root = Card([Text(\"hi\")])", "hi", viewState = "selected=a", langVersion = 2),
                ),
            ),
        )
        val encoded = ChatHistoryStoreCodec.encode(messages)
        assertTrue("\"version\":${ChatHistoryStoreCodec.FILE_VERSION}" in encoded)
        assertTrue("\"messages\":[" in encoded)
        assertTrue("\"type\":\"image\"" in encoded && "\"role\":\"user\"" in encoded)
        val decoded = assertNotNull(ChatHistoryStoreCodec.decode(encoded))
        assertEquals(messages, decoded)
        assertEquals(2, (decoded.last().parts.single() as MessagePart.OpenUiCard).langVersion)
    }

    @Test
    fun partsFirstBackfillReasoningAnchorAndTransientStripping() {
        val chartOnlyParts = ChatMessage(
            id = "c2",
            type = ChatMessageType.CHART,
            content = "",
            role = ModelInputRole.ASSISTANT,
            parts = listOf(MessagePart.Chart("p0", svg = "<svg x/>")),
        )
        val encodedChart = ChatHistoryStoreCodec.encode(listOf(chartOnlyParts))
        assertTrue("\"chartSvg\":\"<svg x/>\"" in encodedChart)
        assertEquals("<svg x/>", assertNotNull(ChatHistoryStoreCodec.decode(encodedChart)).single().chartSvg)

        val reasoningChart = ChatMessage(
            id = "rc1",
            type = ChatMessageType.CHART,
            content = "",
            role = ModelInputRole.ASSISTANT,
            parts = listOf(MessagePart.Reasoning("p0", "先想"), MessagePart.Chart("p1", svg = "<svg rc/>")),
        )
        val restoredRc = assertNotNull(ChatHistoryStoreCodec.decode(ChatHistoryStoreCodec.encode(listOf(reasoningChart)))).single()
        assertEquals(ChatMessageType.CHART, restoredRc.type)
        assertEquals("<svg rc/>", restoredRc.chartSvg)
        assertEquals(2, restoredRc.parts.size)

        val transient = ChatMessage(
            id = "m3",
            type = ChatMessageType.TEXT,
            content = "streaming",
            role = ModelInputRole.ASSISTANT,
            isStreaming = true,
            showCursor = true,
            isThinking = true,
            gachaInteractive = true,
            parts = listOf(MessagePart.Text("p0", "streaming", PartState.DONE)),
        )
        val restoredT = assertNotNull(ChatHistoryStoreCodec.decode(ChatHistoryStoreCodec.encode(listOf(transient)))).single()
        assertEquals(false, restoredT.isStreaming)
        assertEquals(false, restoredT.showCursor)
        assertEquals(false, restoredT.isThinking)
        assertEquals(false, restoredT.gachaInteractive)
    }

    @Test
    fun decodeRebuildsMissingPartsFromStructuredFlatFields() {
        val openUiPartJson = """{"partId":"p0","program":"root = Card([Text(\"x\")])","fallbackSummary":"x"}"""
        val json = """
            {"version":6,"messages":[
              {"id":"m4","type":"image","role":"user","content":"说明文字","timestamp":1,"imageUri":"file:///a.jpg"},
              {"id":"c3","type":"tool_chart","role":"agent","content":"","timestamp":2,"chartSvg":"<svg y/>"},
              {"id":"b1","type":"tool_browser","role":"agent",
               "content":"{\"type\":\"tool_browser\",\"partId\":\"p0\",\"sessionId\":\"s1\",\"currentUrl\":\"https://example.com\",\"pageTitle\":\"Example\"}",
               "timestamp":3},
              {"id":"o1","type":"data_genui_program","role":"agent","content":${encodeRawJsonString(openUiPartJson)},"timestamp":4}
            ]}
        """.trimIndent()
        val decoded = assertNotNull(ChatHistoryStoreCodec.decode(json))
        assertEquals(ChatMessageType.IMAGE_TEXT, decoded[0].type)
        assertIs<MessagePart.Image>(decoded[0].parts[0])
        assertIs<MessagePart.Text>(decoded[0].parts[1])

        assertEquals(ChatMessageType.CHART, decoded[1].type)
        assertEquals(ToolPartState.OUTPUT_AVAILABLE, (decoded[1].parts.single() as MessagePart.Chart).state)

        assertEquals("s1", assertIs<MessagePart.BrowserLive>(decoded[2].parts.single()).sessionId)

        assertEquals(ChatMessageType.OPENUI_CARD, decoded[3].type)
        assertEquals("root = Card([Text(\"x\")])", assertIs<MessagePart.OpenUiCard>(decoded[3].parts.single()).program)
    }

    @Test
    fun decodeIsolatesUnknownPartsAndDegradesCorruptedOrRetiredRows() {
        val json = """
            {"version":6,"messages":[
              {"id":"m5","type":"future_type","role":"agent","content":"原文","timestamp":1},
              {"id":"m6","type":"text","role":"agent","content":"hi","timestamp":2,
               "parts":[{"type":"text","partId":"p0","markdown":"hi","state":"DONE"},
                        {"type":"tool_video_edit","partId":"p1","fallbackSummary":"视频结果"}]},
              {"id":"m7","type":"tool_future","role":"agent",
               "content":"{\"type\":\"tool_future\",\"partId\":\"p0\",\"fallbackSummary\":\"摘要\"}","timestamp":3},
              {"id":"b","type":"data_media_results","role":"agent","content":"找到 3 张","timestamp":4,
               "parts":[{"type":"data_media_results","partId":"p0","mediaIds":[1,2,3],"total":3}]},
              {"id":"bad","type":"tool_task","role":"agent","content":"任务卡缺 engineerTask","timestamp":5}
            ]}
        """.trimIndent()
        val decoded = assertNotNull(ChatHistoryStoreCodec.decode(json))
        assertEquals(listOf("m5", "m6", "m7", "b", "bad"), decoded.map { it.id })
        assertEquals("原文", (decoded[0].parts.single() as MessagePart.Text).markdown)
        assertEquals(MessagePart.Tombstone("p1", originalType = "tool_video_edit", summary = "视频结果"), decoded[1].parts[1])
        assertEquals(MessagePart.Tombstone("p0", originalType = "tool_future", summary = "摘要"), decoded[2].parts.single())
        assertEquals(MessagePart.Tombstone("p0", originalType = "data_media_results"), decoded[3].parts.single())
        assertEquals(ChatMessageType.TEXT, decoded[4].type)
        assertEquals("任务卡缺 engineerTask", decoded[4].content)
    }

    @Test
    fun decodeRejectsBlankCorruptedLegacyAndOldVersionEnvelopes() {
        val invalidInputs = listOf(
            null,
            "",
            "not json",
            "{\"partial\":",
            """[{"id":"m1","type":"text","role":"agent","content":"hi","timestamp":1,"parts":[{"type":"text","partId":"p0","markdown":"hi","state":"DONE"}]}]""",
            """[{"id":"123","role":"user","text":"老格式","timestamp":"2026-01-01T00:00:00Z","isStreaming":false,"isThinking":false,"isToolCalling":false,"mediaIds":[]}]""",
            """{"version":5,"messages":[{"id":"m1","type":"text","role":"agent","content":"hi","timestamp":1}]}""",
        )
        for (input in invalidInputs) {
            assertNull(ChatHistoryStoreCodec.decode(input), "expected null for: $input")
        }
    }

    private fun encodeRawJsonString(raw: String): String =
        kotlinx.serialization.json.JsonPrimitive(raw).toString()

    private fun testTextMessage(): ChatMessage = ChatMessage(
        id = "m1",
        type = ChatMessageType.TEXT,
        content = "hello",
        role = ModelInputRole.ASSISTANT,
        modelUsed = "test-model",
        parts = listOf(MessagePart.Text("p0", "hello", PartState.DONE)),
    )

    private fun testGachaGroup(): OptimizeCandidateGroup = OptimizeCandidateGroup(
        sourceImageUri = "file:///src.jpg",
        scene = "portrait",
        recommendedIndex = 0,
        candidates = listOf(
            OptimizeCandidateGroup.Candidate(direction = "自然", thumbPath = "file:///t0.jpg"),
            OptimizeCandidateGroup.Candidate(direction = "冷白", thumbPath = "file:///t1.jpg", nimaScore = 4.2f),
        ),
        usedFingerprints = emptyList(),
        drawIndex = 0,
    )
}
