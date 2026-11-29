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
        frames.forEach { frame ->
            translator.onFrame(frame, events::add, requests::add)
        }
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
    fun assistantTextAggregatesAndUserBlocksAreSkipped() {
        val out = translate(
            textBlock("u1", "user", "ignore") +
                textBlock("m1", "assistant", "你好，", "这是回答。") +
                runFinished(),
        )
        assertEquals(listOf(CloudTurnEvent.AssistantText("你好，这是回答。"), CloudTurnEvent.Done()), out.events)
        assertTrue(out.requests.isEmpty())
    }

    @Test
    fun streamedProgramEmitsDeltaThenSingleCard() {
        val program = "// summary: 统计\nroot = Card([Text(\"hi\")])"
        val out = translate(
            textBlock("stream-1", "assistant", "// summary: 统计\nroot = Card([", "Text(\"hi\")])") + runFinished(),
        )
        assertEquals(
            listOf(
                CloudTurnEvent.OpenUiCardDelta(program),
                CloudTurnEvent.OpenUiCard(program, "统计"),
                CloudTurnEvent.Done(),
            ),
            out.events,
        )
    }

    @Test
    fun singleChunkProgramEmitsCardWithoutDelta() {
        val program = "// summary: 统计\nroot = Card([Text(\"hi\")])"
        val out = translate(textBlock("m1", "assistant", program) + runFinished())
        assertEquals(listOf(CloudTurnEvent.OpenUiCard(program, "统计"), CloudTurnEvent.Done()), out.events)
    }

    @Test
    fun rewrittenStreamIsReplacedByAuthoritativeEvtBlock() {
        val streamed = "// summary: 统计\nroot = Card([Text(\"hi\")])"
        val normalized = "// summary: 统计\nroot = Card([Text(\"hi\"), Text(\"v2\")])"
        val out = translate(
            textBlock("stream-1", "assistant", "// summary: 统计\nroot = Card([", "Text(\"hi\")])") +
                textBlock("evt-7", "assistant", normalized) + runFinished(),
        )
        assertEquals(
            listOf(
                CloudTurnEvent.OpenUiCardDelta(streamed),
                CloudTurnEvent.OpenUiCard(normalized, "统计"),
                CloudTurnEvent.Done(),
            ),
            out.events,
        )
    }

    @Test
    fun streamCandidateFlushesBeforeToolCalls() {
        val out = translate(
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
            out.events,
        )
    }

    @Test
    fun programDraftBeforeToolCallIsSupersededAndNotEmittedAsCard() {
        val draft = "// summary: 统计\nroot = Card([Text(\"草稿\")])"
        val final = "// summary: 统计\nroot = Card([Text(\"终稿\")])"
        val out = translate(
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
            out.events,
        )
    }

    @Test
    fun programDraftFollowedByDeviceToolRequestIsSuperseded() {
        val out = translate(
            textBlock("stream-1", "assistant", "// summary: 统计\nroot = Card([", "Text(\"草稿\")])") +
                AgUiFrame.Custom(
                    "device_tool_request",
                    buildJsonObject {
                        put("request_id", "tr_1")
                        put("tool", "search_media")
                    },
                ) +
                runFinished(),
        )
        assertEquals(
            listOf(
                CloudTurnEvent.OpenUiCardDelta("// summary: 统计\nroot = Card([Text(\"草稿\")])"),
                CloudTurnEvent.ToolCall("search_media"),
                CloudTurnEvent.Done(),
            ),
            out.events,
        )
        assertEquals(listOf(CloudDeviceToolRequest("tr_1", "search_media", "{}")), out.requests)
    }

    @Test
    fun programStreamBlockFlushesBeforeLaterTextBlock() {
        val program = "// summary: 统计\nroot = Card([Text(\"hi\")])"
        val out = translate(
            textBlock("stream-1", "assistant", "// summary: 统计\nroot = Card([Text(\"hi\")])") +
                textBlock("m2", "assistant", "尾随") +
                runFinished(),
        )
        assertEquals(
            listOf(CloudTurnEvent.OpenUiCard(program, "统计"), CloudTurnEvent.AssistantText("尾随"), CloudTurnEvent.Done()),
            out.events,
        )
    }

    @Test
    fun programStreamBlockIsKeptWhenOnlyALateToolResultFollows() {
        val program = "// summary: 统计\nroot = Card([Text(\"hi\")])"
        val out = translate(
            textBlock("stream-1", "assistant", program) +
                AgUiFrame.ToolCallResult("act-0-result", "act-0", "渲染门控") +
                runFinished(),
        )
        assertEquals(listOf(CloudTurnEvent.OpenUiCard(program, "统计"), CloudTurnEvent.Done()), out.events)
    }

    @Test
    fun programDraftIsKeptWhenRunEndsRightAfterStreamBlock() {
        val streamed = "// summary: 统计\nroot = Card([Text(\"hi\")])"
        val out = translate(textBlock("stream-1", "assistant", streamed) + AgUiFrame.RunError("boom", code = null))
        assertEquals(
            listOf(CloudTurnEvent.OpenUiCard(streamed, "统计"), CloudTurnEvent.Error("boom")),
            out.events,
        )
    }

    @Test
    fun orphanToolResultIsSkipped() {
        val out = translate(listOf(AgUiFrame.ToolCallResult("act-0-result", "act-0", "渲染门控"), runFinished()))
        assertEquals(listOf(CloudTurnEvent.Done()), out.events)
    }

    @Test
    fun renderOpenUiToolArgsProduceCard() {
        val out = translate(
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
            out.events,
        )
    }

    @Test
    fun malformedToolArgsAreTolerated() {
        val out = translate(
            listOf(
                AgUiFrame.ToolCallStart("act-5", "render_ui_openui"),
                AgUiFrame.ToolCallArgs("act-5", "not-json"),
                AgUiFrame.ToolCallEnd("act-5"),
                runFinished(),
            ),
        )
        assertEquals(listOf(CloudTurnEvent.StepStarted(5L, "render_ui_openui"), CloudTurnEvent.Done()), out.events)
    }

    @Test
    fun deviceToolRequestPreservesArgsJson() {
        val args = buildJsonObject {
            put("query", "猫")
            put("limit", 5)
            put("favorite", true)
            put("nested", buildJsonObject { put("x", 1) })
        }
        val out = translate(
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
        assertEquals(listOf(CloudTurnEvent.ToolCall("search_media"), CloudTurnEvent.Done()), out.events)
        assertEquals(listOf(CloudDeviceToolRequest("tr_1", "search_media", args.toString())), out.requests)
    }

    @Test
    fun unknownCustomFrameIsIgnored() {
        val out = translate(listOf(AgUiFrame.Custom("future_custom", null), runFinished()))
        assertEquals(listOf(CloudTurnEvent.Done()), out.events)
        assertTrue(out.requests.isEmpty())
    }

    @Test
    fun runFinishedMetadataMapsToDone() {
        val out = translate(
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
        assertEquals(
            listOf(CloudTurnEvent.Done(1280, 96, 8432, 2)),
            out.events,
        )
    }

    @Test
    fun runErrorMapsToErrorEvent() {
        val out = translate(listOf(AgUiFrame.RunError("quota exhausted", code = null)))
        assertEquals(listOf(CloudTurnEvent.Error("quota exhausted")), out.events)
    }

    @Test
    fun malformedDeviceToolFramesAreIgnoredWithoutThrowing() {
        val translator = AgUiCloudTurnTranslator()
        val events = mutableListOf<CloudTurnEvent>()
        val requests = mutableListOf<CloudDeviceToolRequest>()
        val frames = listOf(
            AgUiFrame.Custom("device_tool_request", buildJsonObject { put("tool", "search_media") }),
            AgUiFrame.Custom(
                "device_tool_request",
                buildJsonObject {
                    put("request_id", "tr_bad")
                    put("tool", buildJsonObject { put("unexpected", true) })
                },
            ),
        )
        frames.forEach { translator.onFrame(it, events::add, requests::add) }
        assertTrue(events.isEmpty())
        assertTrue(requests.isEmpty())
    }

    @Test
    fun validDeviceToolRequestWithoutArgsUsesEmptyObject() {
        val out = translate(
            listOf(
                AgUiFrame.Custom(
                    "device_tool_request",
                    buildJsonObject {
                        put("request_id", "tr_1")
                        put("tool", "search_media")
                    },
                ),
            ),
        )
        assertEquals(listOf(CloudTurnEvent.ToolCall("search_media")), out.events)
        assertEquals(listOf(CloudDeviceToolRequest("tr_1", "search_media", "{}")), out.requests)
    }

    @Test
    fun nonScalarRunMetadataIsTolerated() {
        val out = translate(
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
        assertEquals(
            listOf(CloudTurnEvent.Done(promptTokens = null, completionTokens = 96, elapsedMs = 8432, langVersion = null)),
            out.events,
        )
    }
}
