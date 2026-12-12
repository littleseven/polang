package com.mamba.picme.domain.chat.cloud

import com.mamba.picme.domain.chat.streaming.AgUiFrame
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class AgUiCloudTurnTranslatorTest {

    private data class Output(
        val events: List<CloudTurnEvent>,
        val requests: List<CloudDeviceToolRequest>,
    )

    private fun translate(frames: List<AgUiFrame>): Output {
        val events = mutableListOf<CloudTurnEvent>()
        val requests = mutableListOf<CloudDeviceToolRequest>()
        val translator = AgUiCloudTurnTranslator()
        frames.forEach { frame -> translator.onFrame(frame, events::add, requests::add) }
        return Output(events, requests)
    }

    private fun textBlock(messageId: String, role: String, vararg chunks: String): List<AgUiFrame> =
        buildList {
            add(AgUiFrame.TextMessageStart(messageId, role))
            chunks.forEach { add(AgUiFrame.TextMessageContent(messageId, it)) }
            add(AgUiFrame.TextMessageEnd(messageId))
        }

    private fun runFinished() = AgUiFrame.RunFinished("s_1", "run-abc", metadata = null)

    @Test
    fun assistantTextAggregatesSkipsUserAndOrphanToolResultsAndFlushesBeforeTools() {
        val textOnly = translate(
            textBlock("u1", "user", "ignore") +
                textBlock("m1", "assistant", "你好，", "这是回答。") +
                runFinished(),
        )
        assertEquals(listOf(CloudTurnEvent.AssistantText("你好，这是回答。"), CloudTurnEvent.Done()), textOnly.events)
        assertTrue(textOnly.requests.isEmpty())

        val beforeTool = translate(
            textBlock("stream-1", "assistant", "我先搜一下") +
                AgUiFrame.ToolCallStart("act-11", "search_media") +
                AgUiFrame.ToolCallArgs("act-11", "{\"query\":\"猫\"}") +
                AgUiFrame.ToolCallEnd("act-11") +
                AgUiFrame.ToolCallResult("act-11-result", "act-11", "找到 3 张") +
                runFinished(),
        )
        assertEquals(
            listOf(
                CloudTurnEvent.AssistantText("我先搜一下"),
                CloudTurnEvent.StepStarted(11L, "search_media"),
                CloudTurnEvent.StepFinished(11L, true),
                CloudTurnEvent.Done(),
            ),
            beforeTool.events,
        )

        val orphan = translate(listOf(AgUiFrame.ToolCallResult("act-0-result", "act-0", "渲染门控"), runFinished()))
        assertEquals(listOf(CloudTurnEvent.Done()), orphan.events)
    }

    @Test
    fun openUiProgramStreamingAuthoritativeReplacementAndFlushOrdering() {
        val program = "// summary: 统计\nroot = Card([Text(\"hi\")])"
        val normalized = "// summary: 统计\nroot = Card([Text(\"hi\"), Text(\"v2\")])"

        assertEquals(
            listOf(CloudTurnEvent.OpenUiCardDelta(program), CloudTurnEvent.OpenUiCard(program, "统计"), CloudTurnEvent.Done()),
            translate(textBlock("stream-1", "assistant", "// summary: 统计\nroot = Card([", "Text(\"hi\")])") + runFinished()).events,
        )
        assertEquals(
            listOf(CloudTurnEvent.OpenUiCard(program, "统计"), CloudTurnEvent.Done()),
            translate(textBlock("m1", "assistant", program) + runFinished()).events,
        )
        assertEquals(
            listOf(CloudTurnEvent.OpenUiCardDelta(program), CloudTurnEvent.OpenUiCard(normalized, "统计"), CloudTurnEvent.Done()),
            translate(
                textBlock("stream-1", "assistant", "// summary: 统计\nroot = Card([", "Text(\"hi\")])") +
                    textBlock("evt-7", "assistant", normalized) + runFinished(),
            ).events,
        )
        assertEquals(
            listOf(CloudTurnEvent.OpenUiCard(program, "统计"), CloudTurnEvent.AssistantText("尾随"), CloudTurnEvent.Done()),
            translate(textBlock("stream-1", "assistant", program) + textBlock("m2", "assistant", "尾随") + runFinished()).events,
        )
        assertEquals(
            listOf(CloudTurnEvent.OpenUiCard(program, "统计"), CloudTurnEvent.Done()),
            translate(
                textBlock("stream-1", "assistant", program) +
                    AgUiFrame.ToolCallResult("act-0-result", "act-0", "渲染门控") + runFinished(),
            ).events,
        )
        assertEquals(
            listOf(CloudTurnEvent.OpenUiCard(program, "统计"), CloudTurnEvent.Error("boom")),
            translate(textBlock("stream-1", "assistant", program) + AgUiFrame.RunError("boom", code = null)).events,
        )
    }

    @Test
    fun programDraftBeforeToolCallOrDeviceToolRequestIsSuperseded() {
        val draft = "// summary: 统计\nroot = Card([Text(\"草稿\")])"
        val final = "// summary: 统计\nroot = Card([Text(\"终稿\")])"
        val supersededByTool = translate(
            textBlock("stream-1", "assistant", "// summary: 统计\nroot = Card([", "Text(\"草稿\")])") +
                AgUiFrame.ToolCallStart("act-12", "run_gallery_script") +
                AgUiFrame.ToolCallArgs("act-12", "{}") +
                AgUiFrame.ToolCallEnd("act-12") +
                AgUiFrame.ToolCallResult("act-12-result", "act-12", "ok") +
                textBlock("stream-2", "assistant", "// summary: 统计\nroot = Card([", "Text(\"终稿\")])") +
                textBlock("evt-20", "assistant", final) +
                runFinished(),
        )
        assertEquals(
            listOf(
                CloudTurnEvent.OpenUiCardDelta(draft),
                CloudTurnEvent.StepStarted(12L, "run_gallery_script"),
                CloudTurnEvent.StepFinished(12L, true),
                CloudTurnEvent.OpenUiCardDelta(final),
                CloudTurnEvent.OpenUiCard(final, "统计"),
                CloudTurnEvent.Done(),
            ),
            supersededByTool.events,
        )

        val supersededByDevice = translate(
            textBlock("stream-1", "assistant", "// summary: 统计\nroot = Card([", "Text(\"草稿\")])") +
                AgUiFrame.Custom("device_tool_request", buildJsonObject { put("request_id", "tr_1"); put("tool", "search_media") }) +
                runFinished(),
        )
        assertEquals(
            listOf(CloudTurnEvent.OpenUiCardDelta(draft), CloudTurnEvent.ToolCall("search_media"), CloudTurnEvent.Done()),
            supersededByDevice.events,
        )
        assertEquals(listOf(CloudDeviceToolRequest("tr_1", "search_media", "{}")), supersededByDevice.requests)
    }

    @Test
    fun renderOpenUiToolArgsProduceCardAndTolerateMalformedJson() {
        val valid = translate(
            listOf(
                AgUiFrame.ToolCallStart("act-4", "render_ui_openui"),
                AgUiFrame.ToolCallArgs("act-4", "{\"program\":\"root = Card([])\",\"fallbackSummary\":\"327 张\"}"),
                AgUiFrame.ToolCallEnd("act-4"),
                runFinished(),
            ),
        )
        assertEquals(
            listOf(
                CloudTurnEvent.StepStarted(4L, "render_ui_openui"),
                CloudTurnEvent.OpenUiCard("root = Card([])", "327 张"),
                CloudTurnEvent.Done(),
            ),
            valid.events,
        )

        val malformed = translate(
            listOf(
                AgUiFrame.ToolCallStart("act-5", "render_ui_openui"),
                AgUiFrame.ToolCallArgs("act-5", "not-json"),
                AgUiFrame.ToolCallEnd("act-5"),
                runFinished(),
            ),
        )
        assertEquals(listOf(CloudTurnEvent.StepStarted(5L, "render_ui_openui"), CloudTurnEvent.Done()), malformed.events)
    }

    @Test
    fun deviceToolRequestPreservesArgsDefaultsEmptyAndIgnoresMalformedOrUnknownCustom() {
        val args = buildJsonObject {
            put("query", "猫")
            put("limit", 5)
            put("favorite", true)
            put("nested", buildJsonObject { put("x", 1) })
        }
        val withArgs = translate(
            listOf(
                AgUiFrame.Custom(
                    "device_tool_request",
                    buildJsonObject {
                        put("request_id", "tr_1")
                        put("tool", "search_media")
                        put("args", args)
                        put("timeout_ms", 120000)
                    },
                ),
                runFinished(),
            ),
        )
        assertEquals(listOf(CloudTurnEvent.ToolCall("search_media"), CloudTurnEvent.Done()), withArgs.events)
        assertEquals(listOf(CloudDeviceToolRequest("tr_1", "search_media", args.toString())), withArgs.requests)

        val noArgs = translate(
            listOf(AgUiFrame.Custom("device_tool_request", buildJsonObject { put("request_id", "tr_1"); put("tool", "search_media") })),
        )
        assertEquals(listOf(CloudDeviceToolRequest("tr_1", "search_media", "{}")), noArgs.requests)

        val ignored = translate(
            listOf(
                AgUiFrame.Custom("device_tool_request", buildJsonObject { put("tool", "search_media") }),
                AgUiFrame.Custom("device_tool_request", buildJsonObject { put("request_id", "tr_bad"); put("tool", buildJsonObject { put("unexpected", true) }) }),
                AgUiFrame.Custom("future_custom", null),
                runFinished(),
            ),
        )
        assertEquals(listOf(CloudTurnEvent.Done()), ignored.events)
        assertTrue(ignored.requests.isEmpty())
    }

    @Test
    fun runFinishedMetadataAndRunErrorMapWithNonScalarTolerance() {
        val full = translate(
            listOf(
                AgUiFrame.RunFinished(
                    "s_1",
                    "run-abc",
                    buildJsonObject {
                        put("prompt_tokens", 1280)
                        put("completion_tokens", 96)
                        put("elapsed_ms", 8432)
                        put("openui_lang_version", 2)
                    },
                ),
            ),
        )
        assertEquals(listOf(CloudTurnEvent.Done(1280, 96, 8432, 2)), full.events)

        val nonScalar = translate(
            listOf(
                AgUiFrame.RunFinished(
                    "s_1",
                    "run-abc",
                    buildJsonObject {
                        put("prompt_tokens", buildJsonObject { put("bad", true) })
                        put("completion_tokens", "96")
                        put("elapsed_ms", 8432)
                        put("openui_lang_version", buildJsonObject { put("bad", true) })
                    },
                ),
            ),
        )
        assertEquals(listOf(CloudTurnEvent.Done(null, 96, 8432, null)), nonScalar.events)

        assertEquals(
            listOf(CloudTurnEvent.Error("quota exhausted")),
            translate(listOf(AgUiFrame.RunError("quota exhausted", code = null))).events,
        )
    }
}
