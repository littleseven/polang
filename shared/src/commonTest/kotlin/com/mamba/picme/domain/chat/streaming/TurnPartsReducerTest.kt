package com.mamba.picme.domain.chat.streaming

import com.mamba.picme.domain.chat.MessagePart
import com.mamba.picme.domain.chat.PartState
import com.mamba.picme.domain.chat.ToolPartState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * [TurnPartsReducer] turn parts 快照装配状态机钉桩：
 * 文本/思考链三段式与 DONE 不可变 / source 尾区 / 工具占位、原位填充与错误轨 / reset。
 */
class TurnPartsReducerTest {

    @Test
    fun `text block lifecycle handles start delta end idempotency auto-open done immutability and snapshot isolation`() {
        val reducer = TurnPartsReducer()
        reducer.apply(TurnStreamEvent.TextStart("txt-0"))
        val snap1 = reducer.apply(TurnStreamEvent.TextDelta("txt-0", "你好"))
        reducer.apply(TurnStreamEvent.TextStart("txt-0")) // idempotent
        reducer.apply(TurnStreamEvent.TextDelta("txt-0", "，世界"))
        assertEquals("你好", (snap1[0] as MessagePart.Text).markdown)
        val done = reducer.apply(TurnStreamEvent.TextEnd("txt-0"))
        assertEquals(listOf(MessagePart.Text("txt-0", "你好，世界", PartState.DONE)), done)
        assertEquals(done, reducer.apply(TurnStreamEvent.TextDelta("txt-0", "篡改")))

        val autoOpen = TurnPartsReducer()
        assertEquals(
            listOf(MessagePart.Text("txt-0", "孤儿 delta", PartState.STREAMING)),
            autoOpen.apply(TurnStreamEvent.TextDelta("txt-0", "孤儿 delta")),
        )
    }

    @Test
    fun `reasoning block lifecycle mirrors text and always orders before main zone`() {
        val reducer = TurnPartsReducer()
        reducer.apply(TurnStreamEvent.ReasoningStart("rsn-0"))
        reducer.apply(TurnStreamEvent.ReasoningDelta("rsn-0", "用户想要"))
        reducer.apply(TurnStreamEvent.ReasoningStart("rsn-0")) // idempotent
        val streaming = reducer.apply(TurnStreamEvent.ReasoningDelta("rsn-0", "最新海报"))
        assertEquals(listOf(MessagePart.Reasoning("rsn-0", "用户想要最新海报", PartState.STREAMING)), streaming)
        val done = reducer.apply(TurnStreamEvent.ReasoningEnd("rsn-0"))
        assertEquals(listOf(MessagePart.Reasoning("rsn-0", "用户想要最新海报", PartState.DONE)), done)
        assertEquals(done, reducer.apply(TurnStreamEvent.ReasoningDelta("rsn-0", "篡改")))

        val naturalOrder = TurnPartsReducer()
        naturalOrder.apply(TurnStreamEvent.ReasoningDelta("rsn-0", "思考"))
        naturalOrder.apply(TurnStreamEvent.TextDelta("txt-0", "回答"))
        assertEquals(
            listOf(
                MessagePart.Reasoning("rsn-0", "思考", PartState.STREAMING),
                MessagePart.Text("txt-0", "回答", PartState.STREAMING),
            ),
            naturalOrder.parts,
        )

        val reversedOrder = TurnPartsReducer()
        reversedOrder.apply(TurnStreamEvent.TextDelta("txt-0", "先到正文"))
        reversedOrder.apply(TurnStreamEvent.ReasoningDelta("rsn-0", "后到思考"))
        assertEquals(
            listOf(
                MessagePart.Reasoning("rsn-0", "后到思考", PartState.STREAMING),
                MessagePart.Text("txt-0", "先到正文", PartState.STREAMING),
            ),
            reversedOrder.parts,
        )
    }

    @Test
    fun `sources stay in tail zone with unique re-stamped ids and ignore empty`() {
        val reducer = TurnPartsReducer()
        reducer.apply(TurnStreamEvent.SourcesAvailable(listOf(MessagePart.SourceUrl("dup", "u1", "https://a.com", "A"))))
        reducer.apply(TurnStreamEvent.TextDelta("txt-0", "终稿正文"))
        reducer.apply(TurnStreamEvent.ToolInputStart("call-0", TurnPartsReducer.TOOL_DRAW_CHART))
        reducer.apply(TurnStreamEvent.ToolOutputAvailable("call-0", MessagePart.Chart("call-0", "<svg/>")))
        reducer.apply(TurnStreamEvent.SourcesAvailable(emptyList()))
        val parts = reducer.apply(
            TurnStreamEvent.SourcesAvailable(listOf(MessagePart.SourceUrl("dup", "u2", "https://b.com"))),
        )
        assertEquals(
            listOf(
                MessagePart.Text("txt-0", "终稿正文", PartState.STREAMING),
                MessagePart.Chart("call-0", "<svg/>"),
                MessagePart.SourceUrl("src-0", "u1", "https://a.com", "A"),
                MessagePart.SourceUrl("src-1", "u2", "https://b.com"),
            ),
            parts,
        )
    }

    @Test
    fun `tool placeholders track card and non-card calls and oldest pending lookup`() {
        val reducer = TurnPartsReducer()
        assertEquals(
            listOf(MessagePart.Chart(partId = "call-0", svg = "", state = ToolPartState.INPUT_STREAMING)),
            reducer.apply(TurnStreamEvent.ToolInputStart("call-0", TurnPartsReducer.TOOL_DRAW_CHART)),
        )
        reducer.apply(TurnStreamEvent.ToolInputStart("call-1", TurnPartsReducer.TOOL_RENDER_HTML))
        val afterAvail = reducer.apply(TurnStreamEvent.ToolInputAvailable("call-1", """{"html":"x"}"""))
        assertEquals(
            MessagePart.HtmlCard(partId = "call-1", html = "", state = ToolPartState.INPUT_AVAILABLE),
            afterAvail[1],
        )
        assertEquals(afterAvail, reducer.apply(TurnStreamEvent.ToolInputStart("call-2", "search_media")))
        assertEquals("call-0", reducer.oldestPendingToolCallId())
        assertEquals("call-2", reducer.oldestPendingToolCallId("search_media"))
        assertNull(reducer.oldestPendingToolCallId("unknown"))

        reducer.apply(TurnStreamEvent.ToolOutputAvailable("call-0", MessagePart.Chart("call-0", "<svg/>")))
        assertEquals("call-1", reducer.oldestPendingToolCallId())
    }

    @Test
    fun `tool output fills placeholder in place or appends for unplaced and script calls`() {
        val inPlace = TurnPartsReducer()
        inPlace.apply(TurnStreamEvent.TextDelta("txt-0", "前段"))
        inPlace.apply(TurnStreamEvent.ToolInputStart("call-0", TurnPartsReducer.TOOL_DRAW_CHART))
        inPlace.apply(TurnStreamEvent.TextDelta("txt-1", "后段"))
        val chart = MessagePart.Chart(partId = "call-0", svg = "<svg/>")
        assertEquals(
            listOf(
                MessagePart.Text("txt-0", "前段", PartState.STREAMING),
                chart,
                MessagePart.Text("txt-1", "后段", PartState.STREAMING),
            ),
            inPlace.apply(TurnStreamEvent.ToolOutputAvailable("call-0", chart)),
        )
        assertNull(inPlace.oldestPendingToolCallId())

        val unplaced = TurnPartsReducer()
        assertEquals(listOf(chart), unplaced.apply(TurnStreamEvent.ToolOutputAvailable("call-x", chart)))

        val script = TurnPartsReducer()
        script.apply(TurnStreamEvent.TextDelta("txt-0", "统计如下"))
        script.apply(TurnStreamEvent.ToolInputStart("call-0", TurnPartsReducer.TOOL_RUN_GALLERY_SCRIPT))
        assertEquals(
            listOf(MessagePart.Text("txt-0", "统计如下", PartState.STREAMING), chart),
            script.apply(TurnStreamEvent.ToolOutputAvailable("call-0", chart)),
        )
        assertNull(script.oldestPendingToolCallId())
    }

    @Test
    fun `tool output error marks card placeholder or records error for non-card tool`() {
        val cardReducer = TurnPartsReducer()
        cardReducer.apply(TurnStreamEvent.ToolInputStart("call-0", TurnPartsReducer.TOOL_DRAW_CHART))
        assertEquals(
            listOf(MessagePart.Chart(partId = "call-0", svg = "", state = ToolPartState.OUTPUT_ERROR)),
            cardReducer.apply(TurnStreamEvent.ToolOutputError("call-0", "JS 执行超时")),
        )
        assertEquals(mapOf("call-0" to "JS 执行超时"), cardReducer.toolErrors)
        assertNull(cardReducer.oldestPendingToolCallId())

        val scriptReducer = TurnPartsReducer()
        scriptReducer.apply(TurnStreamEvent.ToolInputStart("call-0", TurnPartsReducer.TOOL_RUN_GALLERY_SCRIPT))
        assertEquals(emptyList(), scriptReducer.apply(TurnStreamEvent.ToolOutputError("call-0", "SCRIPT_TIMEOUT")))
        assertEquals(mapOf("call-0" to "SCRIPT_TIMEOUT"), scriptReducer.toolErrors)
        assertNull(scriptReducer.oldestPendingToolCallId())
    }

    @Test
    fun `reset clears turn state`() {
        val reducer = TurnPartsReducer()
        reducer.apply(TurnStreamEvent.TextDelta("txt-0", "x"))
        reducer.apply(TurnStreamEvent.ToolInputStart("call-0", "draw_chart"))
        reducer.apply(TurnStreamEvent.ToolOutputError("call-0", "err"))
        reducer.reset()
        assertEquals(emptyList(), reducer.parts)
        assertEquals(emptyMap(), reducer.toolErrors)
        assertNull(reducer.oldestPendingToolCallId())
    }
}
