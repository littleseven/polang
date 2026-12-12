package com.mamba.picme.domain.chat.streaming

import com.mamba.picme.agent.core.inference.remote.ChatStreamEvent
import com.mamba.picme.domain.chat.MessagePart
import com.mamba.picme.domain.chat.PartState
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * [ChatStreamTurnAdapter] 事件翻译钉桩：
 * 累计快照差分 / 非扩展换块 / 工具边界 / 思考链独立状态机 / RoundStarted / 端到端装配。
 */
class ChatStreamTurnAdapterTest {

    @Test
    fun `text snapshots diff into deltas handle non-extension rollover and reset`() {
        val adapter = ChatStreamTurnAdapter()
        assertEquals(
            listOf(TurnStreamEvent.TextStart("txt-0"), TurnStreamEvent.TextDelta("txt-0", "你好")),
            adapter.onEvent(ChatStreamEvent.TextSnapshot("你好")),
        )
        assertEquals(
            listOf(TurnStreamEvent.TextDelta("txt-0", "，世界")),
            adapter.onEvent(ChatStreamEvent.TextSnapshot("你好，世界")),
        )
        assertEquals(emptyList(), adapter.onEvent(ChatStreamEvent.TextSnapshot("你好，世界")))

        assertEquals(
            listOf(
                TurnStreamEvent.TextEnd("txt-0"),
                TurnStreamEvent.TextStart("txt-1"),
                TurnStreamEvent.TextDelta("txt-1", "第二轮"),
            ),
            adapter.onEvent(ChatStreamEvent.TextSnapshot("第二轮")),
        )

        adapter.reset()
        assertEquals(
            listOf(TurnStreamEvent.TextStart("txt-0"), TurnStreamEvent.TextDelta("txt-0", "新回合")),
            adapter.onEvent(ChatStreamEvent.TextSnapshot("新回合")),
        )
    }

    @Test
    fun `tool call started closes open text or reasoning blocks and advances ids`() {
        val withText = ChatStreamTurnAdapter()
        withText.onEvent(ChatStreamEvent.TextSnapshot("让我画个图"))
        assertEquals(
            listOf(
                TurnStreamEvent.TextEnd("txt-0"),
                TurnStreamEvent.ToolInputStart("call-0", "draw_chart"),
                TurnStreamEvent.ToolInputAvailable("call-0", """{"type":"bar"}"""),
            ),
            withText.onEvent(ChatStreamEvent.ToolCallStarted(toolName = "draw_chart", args = """{"type":"bar"}""")),
        )
        assertEquals(
            listOf(TurnStreamEvent.TextStart("txt-1"), TurnStreamEvent.TextDelta("txt-1", "后")),
            withText.onEvent(ChatStreamEvent.TextSnapshot("后")),
        )

        val bare = ChatStreamTurnAdapter()
        assertEquals(
            listOf(TurnStreamEvent.ToolInputStart("call-0", "search_media"), TurnStreamEvent.ToolInputAvailable("call-0", "")),
            bare.onEvent(ChatStreamEvent.ToolCallStarted(toolName = "search_media")),
        )

        val withReasoning = ChatStreamTurnAdapter()
        withReasoning.onEvent(ChatStreamEvent.ReasoningSnapshot("要搜索"))
        assertEquals(
            listOf(
                TurnStreamEvent.ReasoningEnd("rsn-0"),
                TurnStreamEvent.ToolInputStart("call-0", "web_search"),
                TurnStreamEvent.ToolInputAvailable("call-0", "{}"),
            ),
            withReasoning.onEvent(ChatStreamEvent.ToolCallStarted(toolName = "web_search", args = "{}")),
        )
    }

    @Test
    fun `reasoning snapshots diff independently from text blocks`() {
        val adapter = ChatStreamTurnAdapter()
        assertEquals(
            listOf(TurnStreamEvent.ReasoningStart("rsn-0"), TurnStreamEvent.ReasoningDelta("rsn-0", "先分析")),
            adapter.onEvent(ChatStreamEvent.ReasoningSnapshot("先分析")),
        )
        assertEquals(
            listOf(TurnStreamEvent.ReasoningDelta("rsn-0", "需求")),
            adapter.onEvent(ChatStreamEvent.ReasoningSnapshot("先分析需求")),
        )
        assertEquals(emptyList(), adapter.onEvent(ChatStreamEvent.ReasoningSnapshot("先分析需求")))

        adapter.onEvent(ChatStreamEvent.TextSnapshot("回答"))
        assertEquals(
            listOf(TurnStreamEvent.ReasoningDelta("rsn-0", "加深")),
            adapter.onEvent(ChatStreamEvent.ReasoningSnapshot("先分析需求加深")),
        )
        assertEquals(
            listOf(TurnStreamEvent.TextDelta("txt-0", "完毕")),
            adapter.onEvent(ChatStreamEvent.TextSnapshot("回答完毕")),
        )
    }

    @Test
    fun `round started closes open blocks increments index beats extension heuristic and reducer ignores it`() {
        val adapter = ChatStreamTurnAdapter()
        adapter.onEvent(ChatStreamEvent.ReasoningSnapshot("思考"))
        adapter.onEvent(ChatStreamEvent.TextSnapshot("abc"))
        assertEquals(
            listOf(
                TurnStreamEvent.TextEnd("txt-0"),
                TurnStreamEvent.ReasoningEnd("rsn-0"),
                TurnStreamEvent.RoundStarted(0),
            ),
            adapter.onEvent(ChatStreamEvent.RoundStarted),
        )
        assertEquals(
            listOf(TurnStreamEvent.TextStart("txt-1"), TurnStreamEvent.TextDelta("txt-1", "abcd")),
            adapter.onEvent(ChatStreamEvent.TextSnapshot("abcd")),
        )
        assertEquals(
            listOf(TurnStreamEvent.ReasoningStart("rsn-1"), TurnStreamEvent.ReasoningDelta("rsn-1", "再想")),
            adapter.onEvent(ChatStreamEvent.ReasoningSnapshot("再想")),
        )

        val bare = ChatStreamTurnAdapter()
        assertEquals(listOf(TurnStreamEvent.RoundStarted(0)), bare.onEvent(ChatStreamEvent.RoundStarted))
        assertEquals(listOf(TurnStreamEvent.RoundStarted(1)), bare.onEvent(ChatStreamEvent.RoundStarted))

        val reducer = TurnPartsReducer()
        reducer.apply(TurnStreamEvent.TextStart("txt-0"))
        reducer.apply(TurnStreamEvent.TextDelta("txt-0", "内容"))
        val before = reducer.parts
        reducer.apply(TurnStreamEvent.RoundStarted(0))
        assertEquals(before, reducer.parts)
    }

    @Test
    fun `adapter plus reducer assemble full turns including reasoning text tool and sources`() {
        val adapter1 = ChatStreamTurnAdapter()
        val reducer1 = TurnPartsReducer()
        fun feed1(event: ChatStreamEvent) = adapter1.onEvent(event).forEach(reducer1::apply)
        feed1(ChatStreamEvent.TextSnapshot("统计如下"))
        feed1(ChatStreamEvent.ToolCallStarted(toolName = "draw_chart", args = "{}"))
        reducer1.apply(TurnStreamEvent.ToolOutputAvailable("call-0", MessagePart.Chart("call-0", "<svg/>")))
        feed1(ChatStreamEvent.TextSnapshot("以上"))
        assertEquals(listOf("txt-0", "call-0", "txt-1"), reducer1.parts.map { it.partId })

        val adapter2 = ChatStreamTurnAdapter()
        val reducer2 = TurnPartsReducer()
        fun feed2(event: ChatStreamEvent) = adapter2.onEvent(event).forEach(reducer2::apply)
        feed2(ChatStreamEvent.ReasoningSnapshot("查一下最新版本"))
        feed2(ChatStreamEvent.ToolCallStarted(toolName = "web_search", args = "{}"))
        reducer2.apply(TurnStreamEvent.SourcesAvailable(listOf(MessagePart.SourceUrl("", "https://a.com", "https://a.com", "A"))))
        feed2(ChatStreamEvent.TextSnapshot("最新版本是 2.0"))
        assertEquals(
            listOf(
                MessagePart.Reasoning("rsn-0", "查一下最新版本", PartState.DONE),
                MessagePart.Text("txt-0", "最新版本是 2.0", PartState.STREAMING),
                MessagePart.SourceUrl("src-0", "https://a.com", "https://a.com", "A"),
            ),
            reducer2.parts,
        )
    }
}
