package com.mamba.picme.server.agent

import com.mamba.picme.agent.core.inference.remote.koog.CompactionSlots
import com.mamba.picme.agent.core.inference.remote.koog.KoogMessageMemory
import com.mamba.picme.agent.core.inference.remote.koog.SessionCompaction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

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
    fun `messages project in order, exclude action observation finish, and handle empty history`() {
        assertEquals(emptyList<ProjectedMessage>(), AgentProjection.project(emptyList()))

        val events = listOf(
            ev(1, AgentEventRole.SYSTEM, AgentEventPayload.Message("你是助手")),
            ev(2, AgentEventRole.USER, AgentEventPayload.Message("几点了")),
            ev(3, AgentEventRole.ASSISTANT, AgentEventPayload.Action("server_time", "{}", false), AgentEventSource.AGENT),
            ev(4, AgentEventRole.TOOL, AgentEventPayload.Observation(3, "12:00"), AgentEventSource.ENVIRONMENT),
            ev(5, AgentEventRole.ASSISTANT, AgentEventPayload.Message("12点"), AgentEventSource.AGENT),
            ev(6, AgentEventRole.ASSISTANT, AgentEventPayload.Finish("done"), AgentEventSource.AGENT),
        )
        assertEquals(
            listOf(
                ProjectedMessage.System("你是助手"),
                ProjectedMessage.User("几点了"),
                ProjectedMessage.Assistant("12点"),
            ),
            AgentProjection.project(events),
        )
    }

    @Test
    fun `condensation projects latest summary, covers prior messages, and renders encoded slots`() {
        val multi = listOf(
            ev(1, AgentEventRole.SYSTEM, AgentEventPayload.Message("你是助手")),
            ev(2, AgentEventRole.USER, AgentEventPayload.Message("m1")),
            ev(3, AgentEventRole.SYSTEM, AgentEventPayload.Condensation("摘要A", upToEventId = 2), AgentEventSource.AGENT),
            ev(4, AgentEventRole.USER, AgentEventPayload.Message("m2")),
            ev(5, AgentEventRole.SYSTEM, AgentEventPayload.Condensation("摘要B", upToEventId = 4), AgentEventSource.AGENT),
            ev(6, AgentEventRole.USER, AgentEventPayload.Message("m3")),
        )
        assertEquals(
            listOf(ProjectedMessage.System("你是助手"), ProjectedMessage.System("摘要B"), ProjectedMessage.User("m3")),
            AgentProjection.project(multi),
        )

        val compaction = SessionCompaction(1, CompactionSlots(intent = "看照片", decisions = listOf("按周分组")), 2, 0L)
        val encoded = listOf(
            ev(1, AgentEventRole.USER, AgentEventPayload.Message("旧问题")),
            ev(2, AgentEventRole.ASSISTANT, AgentEventPayload.Message("旧回答"), AgentEventSource.AGENT),
            ev(3, AgentEventRole.SYSTEM, AgentEventPayload.Condensation(SessionCompaction.encode(compaction), upToEventId = 2), AgentEventSource.AGENT),
            ev(4, AgentEventRole.USER, AgentEventPayload.Message("新问题")),
        )
        val view = AgentProjection.project(encoded)
        assertEquals(ProjectedMessage.System("会话意图：看照片\n已做决定：\n- 按周分组"), view.first())
        assertEquals(ProjectedMessage.User("新问题"), view.last())
        assertEquals("前文摘要：聊了旧问题", AgentProjection.renderSummary("前文摘要：聊了旧问题"))
    }

    @Test
    fun `projection ages old openui programs, keeps plain text, and drops oldest over budget`() {
        val fiveTurns = buildList {
            for (i in 1..5) {
                add(ev(i * 2L, AgentEventRole.USER, AgentEventPayload.Message("第${i}问")))
                add(ev(i * 2L + 1, AgentEventRole.ASSISTANT, AgentEventPayload.Message(program("第${i}轮卡")), AgentEventSource.AGENT))
            }
        }
        val aged = AgentProjection.project(fiveTurns, budgetTokens = Int.MAX_VALUE).filterIsInstance<ProjectedMessage.Assistant>()
        assertEquals("[已展示卡片] 第1轮卡", aged[0].content)
        assertEquals("[已展示卡片] 第2轮卡", aged[1].content)
        assertEquals(program("第3轮卡"), aged[2].content)
        assertEquals(program("第5轮卡"), aged[4].content)

        val plain = listOf(
            ev(1, AgentEventRole.USER, AgentEventPayload.Message("q1")),
            ev(2, AgentEventRole.ASSISTANT, AgentEventPayload.Message("纯文本回答"), AgentEventSource.AGENT),
            ev(3, AgentEventRole.USER, AgentEventPayload.Message("q2")),
            ev(4, AgentEventRole.ASSISTANT, AgentEventPayload.Message("另一段纯文本"), AgentEventSource.AGENT),
            ev(5, AgentEventRole.USER, AgentEventPayload.Message("q3")),
        )
        assertEquals(ProjectedMessage.Assistant("纯文本回答"), AgentProjection.project(plain, budgetTokens = Int.MAX_VALUE)[1])

        val overBudget = buildList {
            add(ev(1, AgentEventRole.SYSTEM, AgentEventPayload.Message("你是助手")))
            for (i in 1..10) {
                add(ev(i * 2L, AgentEventRole.USER, AgentEventPayload.Message("问题$i " + "细节".repeat(200))))
            }
            add(ev(99, AgentEventRole.ASSISTANT, AgentEventPayload.Message("最新回复"), AgentEventSource.AGENT))
        }
        val trimmed = AgentProjection.project(overBudget, budgetTokens = 1000)
        assertEquals(ProjectedMessage.System("你是助手"), trimmed.first())
        assertEquals(ProjectedMessage.Assistant("最新回复"), trimmed.last())
        assertTrue(trimmed.size < 11)
        assertTrue(trimmed.sumOf { KoogMessageMemory.estimateTokens(it.content) } <= 1000)
    }

    @Test
    fun `artifact projects summary without exposing its program to later model turns`() {
        val artifact = ServerArtifactFactory.genui("s1", "turn-1", program("照片卡"))
        val projected = AgentProjection.project(listOf(
            ev(1, AgentEventRole.USER, AgentEventPayload.Message("看照片")),
            ev(2, AgentEventRole.ASSISTANT, AgentEventPayload.Artifact(artifact), AgentEventSource.AGENT),
        ))

        assertEquals(ProjectedMessage.Assistant("[已展示卡片] 照片卡"), projected.last())
    }
}
