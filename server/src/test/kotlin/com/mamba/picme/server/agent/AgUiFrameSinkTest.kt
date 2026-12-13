package com.mamba.picme.server.agent

import com.mamba.picme.domain.chat.openui.OpenUiContract
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.StringWriter

/**
 * AG-UI 映射表测试：差分三态 / 终结去重三分支 / ACTION-OBSERVATION 配对锚 / CUSTOM 桥 / RUN 边界与收尾。
 */
class AgUiFrameSinkTest {

    private fun newSink(): Pair<AgUiFrameSink, StringWriter> {
        val w = StringWriter()
        return AgUiFrameSink(w, threadId = "sess-1", runId = "run-abc") to w
    }

    private fun framesOf(w: StringWriter): List<JsonObject> =
        w.toString().split("\n\n").filter { it.isNotBlank() }.map { block ->
            Json.parseToJsonElement(block.removePrefix("data: ").trim()).jsonObject
        }

    private fun typeOf(f: JsonObject) = f["type"]!!.jsonPrimitive.content

    private fun evt(id: Long, role: AgentEventRole, payload: AgentEventPayload) = AgentEvent(
        id = id, sessionId = "sess-1", type = payload.type(), source = AgentEventSource.AGENT,
        role = role, parentId = null, payload = payload, createdAt = 0L,
    )

    @Test
    fun `streaming text deltas diff extensions, reset non-extending prefixes, and deduplicate final messages`() = runTest {
        // Extension diff
        val (s1, w1) = newSink()
        s1.onProgramDelta("root = Mark")
        s1.onProgramDelta("root = Markdown")
        val f1 = framesOf(w1)
        assertEquals(listOf("TEXT_MESSAGE_START", "TEXT_MESSAGE_CONTENT", "TEXT_MESSAGE_CONTENT"), f1.map(::typeOf))
        assertEquals("stream-0", f1[0]["messageId"]!!.jsonPrimitive.content)
        assertEquals("down", f1[2]["delta"]!!.jsonPrimitive.content)

        // Non-extending prefix closes old block and starts new one
        val (s2, w2) = newSink()
        s2.onProgramDelta("root = Card")
        s2.onProgramDelta("// summary: 新轮")
        val f2 = framesOf(w2)
        assertEquals(listOf("TEXT_MESSAGE_START", "TEXT_MESSAGE_CONTENT", "TEXT_MESSAGE_END", "TEXT_MESSAGE_START", "TEXT_MESSAGE_CONTENT"), f2.map(::typeOf))
        assertEquals("stream-1", f2[3]["messageId"]!!.jsonPrimitive.content)

        // Final message equal to streamed accumulation only closes block
        val (s3, w3) = newSink()
        s3.onProgramDelta("root = Markdown(\"hi\")")
        s3.onAgentEvent(evt(50, AgentEventRole.ASSISTANT, AgentEventPayload.Message("root = Markdown(\"hi\")")))
        assertEquals(listOf("TEXT_MESSAGE_START", "TEXT_MESSAGE_CONTENT", "TEXT_MESSAGE_END"), framesOf(w3).map(::typeOf))

        // Final message rewritten by fallback emits fresh triad
        val (s4, w4) = newSink()
        s4.onProgramDelta("这不是程序")
        s4.onAgentEvent(evt(51, AgentEventRole.ASSISTANT, AgentEventPayload.Message("root = Markdown(\"这不是程序\")")))
        val f4 = framesOf(w4)
        assertEquals(listOf("TEXT_MESSAGE_START", "TEXT_MESSAGE_CONTENT", "TEXT_MESSAGE_END", "TEXT_MESSAGE_START", "TEXT_MESSAGE_CONTENT", "TEXT_MESSAGE_END"), f4.map(::typeOf))
        assertEquals("evt-51", f4[3]["messageId"]!!.jsonPrimitive.content)

        // Final message without streaming emits plain triad
        val (s5, w5) = newSink()
        s5.onAgentEvent(evt(52, AgentEventRole.ASSISTANT, AgentEventPayload.Message("root = Markdown(\"x\")")))
        val f5 = framesOf(w5)
        assertEquals(listOf("TEXT_MESSAGE_START", "TEXT_MESSAGE_CONTENT", "TEXT_MESSAGE_END"), f5.map(::typeOf))
        assertEquals("evt-52", f5[0]["messageId"]!!.jsonPrimitive.content)
    }

    @Test
    fun `tool calls, observations, user messages, and custom device tool requests emit expected frames`() = runTest {
        // Action closes open text and emits tool call triad
        val (s1, w1) = newSink()
        s1.onProgramDelta("root = X")
        s1.onAgentEvent(evt(41, AgentEventRole.ASSISTANT, AgentEventPayload.Action("search_media", "{\"query\":\"海边\"}", reversible = false)))
        val f1 = framesOf(w1)
        assertEquals(listOf("TEXT_MESSAGE_START", "TEXT_MESSAGE_CONTENT", "TEXT_MESSAGE_END", "TOOL_CALL_START", "TOOL_CALL_ARGS", "TOOL_CALL_END"), f1.map(::typeOf))
        assertEquals("act-41", f1[3]["toolCallId"]!!.jsonPrimitive.content)
        assertEquals("{\"query\":\"海边\"}", f1[4]["delta"]!!.jsonPrimitive.content)

        // Observation pairs by action event id
        val (s2, w2) = newSink()
        s2.onAgentEvent(evt(42, AgentEventRole.TOOL, AgentEventPayload.Observation(actionEventId = 41, content = "找到 87 张")))
        val f2 = framesOf(w2).single()
        assertEquals("TOOL_CALL_RESULT", typeOf(f2))
        assertEquals("act-41", f2["toolCallId"]!!.jsonPrimitive.content)
        assertEquals("tool", f2["role"]!!.jsonPrimitive.content)

        // User message triad
        val (s3, w3) = newSink()
        s3.onAgentEvent(evt(10, AgentEventRole.USER, AgentEventPayload.Message("帮我找照片")))
        val f3 = framesOf(w3)
        assertEquals("user", f3[0]["role"]!!.jsonPrimitive.content)
        assertEquals("evt-10", f3[0]["messageId"]!!.jsonPrimitive.content)

        // Device tool request custom event
        val (s4, w4) = newSink()
        s4.onToolRequest(ToolRequestFrame("tr_ab12", "search_media", buildJsonObject { }, 120_000L))
        val f4 = framesOf(w4).single()
        assertEquals("CUSTOM", typeOf(f4))
        assertEquals("device_tool_request", f4["name"]!!.jsonPrimitive.content)
        assertEquals(120_000L, f4["value"]!!.jsonObject["timeout_ms"]!!.jsonPrimitive.long)
    }

    @Test
    fun `artifact final response uses the existing text codec without duplicate delivery`() = runTest {
        val (sink, writer) = newSink()
        val program = "root = Markdown(\"hello\")"
        sink.onProgramDelta(program)
        sink.onAgentEvent(evt(
            70,
            AgentEventRole.ASSISTANT,
            AgentEventPayload.Artifact(ServerArtifactFactory.genui("sess-1", "turn-1", program)),
        ))

        val frames = framesOf(writer)
        assertEquals(listOf("TEXT_MESSAGE_START", "TEXT_MESSAGE_CONTENT", "TEXT_MESSAGE_END"), frames.map(::typeOf))
        assertEquals(program, frames[1]["delta"]!!.jsonPrimitive.content)
    }

    @Test
    fun `run lifecycle emits start, finished usage metadata, error closure, and suppresses internal payloads`() = runTest {
        val (s1, w1) = newSink()
        s1.onTurnStart()
        val started = framesOf(w1).single()
        assertEquals("RUN_STARTED", typeOf(started))
        assertEquals("sess-1", started["threadId"]!!.jsonPrimitive.content)
        assertEquals("run-abc", started["runId"]!!.jsonPrimitive.content)

        val (s2, w2) = newSink()
        val usage = TurnUsage().apply { add(100, 20); finish(3456) }
        s2.onDone(usage)
        val done = framesOf(w2).single()
        assertEquals("RUN_FINISHED", typeOf(done))
        val meta = done["metadata"]!!.jsonObject
        assertEquals(3456L, meta["elapsed_ms"]!!.jsonPrimitive.long)
        assertEquals(100L, meta["prompt_tokens"]!!.jsonPrimitive.long)
        assertEquals(OpenUiContract.LANG_VERSION.toLong(), meta["openui_lang_version"]!!.jsonPrimitive.long)

        val (s3, w3) = newSink()
        s3.onProgramDelta("root = X")
        s3.onError("round_timeout", "round_timeout")
        val errFrames = framesOf(w3)
        assertEquals(listOf("TEXT_MESSAGE_START", "TEXT_MESSAGE_CONTENT", "TEXT_MESSAGE_END", "RUN_ERROR"), errFrames.map(::typeOf))
        assertEquals("round_timeout", errFrames[3]["code"]!!.jsonPrimitive.content)

        val (s4, w4) = newSink()
        s4.onAgentEvent(evt(60, AgentEventRole.SYSTEM, AgentEventPayload.Condensation("摘要", 59)))
        s4.onAgentEvent(evt(61, AgentEventRole.ASSISTANT, AgentEventPayload.HtmlCard("<html/>", "卡")))
        s4.onAgentEvent(evt(62, AgentEventRole.SYSTEM, AgentEventPayload.Finish("done")))
        assertEquals(emptyList<JsonObject>(), framesOf(w4))
    }
}
