package com.mamba.picme.server.agent

import com.mamba.picme.agent.core.inference.remote.koog.CompactionSlots
import com.mamba.picme.agent.core.inference.remote.koog.KoogMessageMemory
import com.mamba.picme.agent.core.inference.remote.koog.SessionCompaction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 事件流 → LLM 视图投影（ADR-018 决策 1 的 Condenser 最小实现）。
 *
 * M1 规则：
 * - Message 事件按 role 列直映射（system/user/assistant）；
 * - Action/Observation/Finish 不进跨轮视图（当轮工具循环由 Koog 策略内存承载）；
 * - 最新一条 Condensation 的 summary 作为一条 system 消息插在最前（历史压缩的投影点）；
 *   被其覆盖（id <= upToEventId）的 Message 不再重复投影；
 * - 顺序保持事件序。
 *
 * M3 投影预算（2026-12-02）：旧回合 assistant OpenUI 程序只投影摘要行、总量按预算从旧到新丢。
 */
class AgentProjectionTest {

    private fun ev(
        id: Long,
        role: AgentEventRole,
        payload: AgentEventPayload,
        source: AgentEventSource = AgentEventSource.USER,
    ) = AgentEvent(id, "s1", payload.type(), source, role, null, payload, id)

    private fun program(summary: String) =
        "// summary: $summary\nroot = Column([Card([Markdown(\"大段程序正文 $summary\")])])"

    @Test
    fun `messages project by role in event order`() {
        val events = listOf(
            ev(1, AgentEventRole.SYSTEM, AgentEventPayload.Message("你是助手")),
            ev(2, AgentEventRole.USER, AgentEventPayload.Message("你好")),
            ev(3, AgentEventRole.ASSISTANT, AgentEventPayload.Message("你好呀"), AgentEventSource.AGENT),
        )
        val view = AgentProjection.project(events)
        assertEquals(
            listOf(
                ProjectedMessage.System("你是助手"),
                ProjectedMessage.User("你好"),
                ProjectedMessage.Assistant("你好呀"),
            ),
            view,
        )
    }

    @Test
    fun `action observation finish events are excluded from cross-turn view`() {
        val events = listOf(
            ev(2, AgentEventRole.USER, AgentEventPayload.Message("几点了")),
            ev(3, AgentEventRole.ASSISTANT, AgentEventPayload.Action("server_time", "{}", false), AgentEventSource.AGENT),
            ev(4, AgentEventRole.TOOL, AgentEventPayload.Observation(3, "12:00"), AgentEventSource.ENVIRONMENT),
            ev(5, AgentEventRole.ASSISTANT, AgentEventPayload.Message("12点"), AgentEventSource.AGENT),
            ev(6, AgentEventRole.ASSISTANT, AgentEventPayload.Finish("done"), AgentEventSource.AGENT),
        )
        val view = AgentProjection.project(events)
        assertEquals(
            listOf(
                ProjectedMessage.User("几点了"),
                ProjectedMessage.Assistant("12点"),
            ),
            view,
        )
    }

    @Test
    fun `latest condensation becomes leading system message and covers prior messages`() {
        val events = listOf(
            ev(1, AgentEventRole.SYSTEM, AgentEventPayload.Message("你是助手")),
            ev(2, AgentEventRole.USER, AgentEventPayload.Message("旧问题")),
            ev(3, AgentEventRole.ASSISTANT, AgentEventPayload.Message("旧回答"), AgentEventSource.AGENT),
            ev(4, AgentEventRole.SYSTEM, AgentEventPayload.Condensation("前文摘要：聊了旧问题", upToEventId = 3), AgentEventSource.AGENT),
            ev(5, AgentEventRole.USER, AgentEventPayload.Message("新问题")),
        )
        val view = AgentProjection.project(events)
        assertEquals(
            listOf(
                ProjectedMessage.System("你是助手"),
                ProjectedMessage.System("前文摘要：聊了旧问题"),
                ProjectedMessage.User("新问题"),
            ),
            view,
        )
    }

    @Test
    fun `only the latest condensation projects`() {
        val events = listOf(
            ev(1, AgentEventRole.USER, AgentEventPayload.Message("m1")),
            ev(2, AgentEventRole.SYSTEM, AgentEventPayload.Condensation("摘要A", upToEventId = 1), AgentEventSource.AGENT),
            ev(3, AgentEventRole.USER, AgentEventPayload.Message("m2")),
            ev(4, AgentEventRole.SYSTEM, AgentEventPayload.Condensation("摘要B", upToEventId = 3), AgentEventSource.AGENT),
            ev(5, AgentEventRole.USER, AgentEventPayload.Message("m3")),
        )
        val view = AgentProjection.project(events)
        assertEquals(
            listOf(
                ProjectedMessage.System("摘要B"),
                ProjectedMessage.User("m3"),
            ),
            view,
        )
    }

    @Test
    fun `empty history projects empty`() {
        assertEquals(emptyList<ProjectedMessage>(), AgentProjection.project(emptyList()))
    }

    @Test
    fun `encoded condensation renders as readable slots while plain text passes through`() {
        // 滚动摘要落流的是编码的 SessionCompaction（可增量合并）；投影必须渲染成模型可读文本
        val compaction = SessionCompaction(1, CompactionSlots(intent = "看照片", decisions = listOf("按周分组")), 2, 0L)
        val encoded = AgentEventPayload.Condensation(summary = SessionCompaction.encode(compaction), upToEventId = 2)
        val events = listOf(
            ev(1, AgentEventRole.USER, AgentEventPayload.Message("旧问题")),
            ev(2, AgentEventRole.ASSISTANT, AgentEventPayload.Message("旧回答"), AgentEventSource.AGENT),
            ev(3, AgentEventRole.SYSTEM, encoded, AgentEventSource.AGENT),
            ev(4, AgentEventRole.USER, AgentEventPayload.Message("新问题")),
        )
        val view = AgentProjection.project(events)
        assertEquals(ProjectedMessage.System("会话意图：看照片\n已做决定：\n- 按周分组"), view.first())
        assertEquals(ProjectedMessage.User("新问题"), view.last())
        // 纯文本旧格式原样放行
        assertEquals("前文摘要：聊了旧问题", AgentProjection.renderSummary("前文摘要：聊了旧问题"))
    }

    // ── M3 投影预算 ──

    @Test
    fun `old assistant programs age to one summary line while recent turns stay verbatim`() {
        val events = buildList {
            for (i in 1..5) {
                add(ev(i * 2L, AgentEventRole.USER, AgentEventPayload.Message("第${i}问")))
                add(ev(i * 2L + 1, AgentEventRole.ASSISTANT, AgentEventPayload.Message(program("第${i}轮卡")), AgentEventSource.AGENT))
            }
        }
        // 预算给足，隔离老化与裁剪两个效应
        val view = AgentProjection.project(events, budgetTokens = Int.MAX_VALUE)
        val assistants = view.filterIsInstance<ProjectedMessage.Assistant>()
        assertEquals(5, assistants.size)
        assertEquals("[已展示卡片] 第1轮卡", assistants[0].content)
        assertEquals("[已展示卡片] 第2轮卡", assistants[1].content)
        // 近 3 个用户轮（第 3/4/5 问）原文投影，模型仍能引用刚展示过的卡
        assertEquals(program("第3轮卡"), assistants[2].content)
        assertEquals(program("第5轮卡"), assistants[4].content)
        assertEquals(5, view.count { it is ProjectedMessage.User })
    }

    @Test
    fun `non-program assistant replies are never aged`() {
        val events = listOf(
            ev(1, AgentEventRole.USER, AgentEventPayload.Message("q1")),
            ev(2, AgentEventRole.ASSISTANT, AgentEventPayload.Message("纯文本回答"), AgentEventSource.AGENT),
            ev(3, AgentEventRole.USER, AgentEventPayload.Message("q2")),
            ev(4, AgentEventRole.ASSISTANT, AgentEventPayload.Message("另一段纯文本"), AgentEventSource.AGENT),
            ev(5, AgentEventRole.USER, AgentEventPayload.Message("q3")),
        )
        val view = AgentProjection.project(events, budgetTokens = Int.MAX_VALUE)
        assertEquals(ProjectedMessage.Assistant("纯文本回答"), view[1])
    }

    @Test
    fun `projection drops oldest dialogue messages over budget but keeps head and latest`() {
        val events = buildList {
            add(ev(1, AgentEventRole.SYSTEM, AgentEventPayload.Message("你是助手")))
            for (i in 1..10) {
                // 每条 ≈ 400 CJK ≈ 400 估算 token
                add(ev(i * 2L, AgentEventRole.USER, AgentEventPayload.Message("问题$i " + "细节".repeat(200))))
            }
            add(ev(99, AgentEventRole.ASSISTANT, AgentEventPayload.Message("最新回复"), AgentEventSource.AGENT))
        }
        val view = AgentProjection.project(events, budgetTokens = 1000)
        assertEquals("头部 system 恒保留", ProjectedMessage.System("你是助手"), view.first())
        assertEquals("最新一条永不丢", ProjectedMessage.Assistant("最新回复"), view.last())
        assertTrue("超预算应丢旧消息: ${view.size}", view.size < 11)
        val total = view.sumOf { KoogMessageMemory.estimateTokens(it.content) }
        assertTrue("总量应落回预算内: $total", total <= 1000)
    }
}
