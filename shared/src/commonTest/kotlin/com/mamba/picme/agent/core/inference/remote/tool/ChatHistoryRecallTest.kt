package com.mamba.picme.agent.core.inference.remote.tool

import com.mamba.picme.agent.core.capability.BaseCapability
import com.mamba.picme.agent.core.model.command.AgentCommand
import com.mamba.picme.agent.core.model.context.AgentAction
import com.mamba.picme.agent.core.model.context.AgentContext
import com.mamba.picme.agent.core.model.context.AgentScene
import com.mamba.picme.agent.core.model.context.PageContext
import com.mamba.picme.agent.core.runtime.capability.CapabilityRegistry
import com.mamba.picme.agent.core.runtime.state.SceneManager
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * recall_chat_history 工具链单测：limit 钳制 / observation 组装 / @Tool 分发链。
 */
class ChatHistoryRecallTest {

    @Test
    fun `clampLimit and formatObservation handle empty lines per-line truncation and total budget`() {
        listOf(0 to 1, -5 to 1, 1 to 1, 20 to 20, 50 to 50, 999 to 50).forEach { (raw, expected) ->
            assertEquals(expected, ChatHistoryRecall.clampLimit(raw), "limit=$raw")
        }

        assertEquals("[历史召回] 共 0 条——当前会话没有匹配的文本历史", ChatHistoryRecall.formatObservation(emptyList()))

        val basic = ChatHistoryRecall.formatObservation(
            listOf(
                ChatHistoryRecall.HistoryLine("user", "找一下去年海边的照片", 100),
                ChatHistoryRecall.HistoryLine("agent", "找到了 12 张", 200),
            ),
        )
        assertEquals("[历史召回] 共 2 条（按时间正序）：\nuser: 找一下去年海边的照片\nagent: 找到了 12 张", basic)

        val longLine = ChatHistoryRecall.formatObservation(
            listOf(ChatHistoryRecall.HistoryLine("agent", "line1\nline2\n" + "a".repeat(300), 1)),
        )
        assertTrue(longLine.contains("line1 line2 ") && longLine.contains("a".repeat(188) + "…") && !longLine.contains("a".repeat(189)))

        val manyLines = (1..45).map { idx -> ChatHistoryRecall.HistoryLine("user", "msg-$idx-" + "x".repeat(180), idx.toLong()) }
        val budgeted = ChatHistoryRecall.formatObservation(manyLines)
        assertTrue(budgeted.startsWith("[历史召回] 共 45 条（按时间正序）：\n"))
        assertTrue(budgeted.contains("…<较早 ") && budgeted.contains("msg-45-") && !budgeted.contains("msg-1-") && budgeted.length < 4_500)
    }

    private class CapturedCommand(var command: AgentCommand? = null, var context: AgentContext? = null)

    private val captured = CapturedCommand()

    private val fakeCapability = object : BaseCapability() {
        override val name = "chat-history-fake-under-test"
        override val description = "fake"
        override fun activeScenes(): List<SceneManager.Scene> = listOf(SceneManager.Scene.CHAT)
        override fun supportedCommands(): List<String> = listOf("recall_chat_history")
        override suspend fun execute(command: AgentCommand, context: AgentContext, pageContext: PageContext?): Result<AgentAction> {
            captured.command = command
            captured.context = context
            return Result.success(AgentAction.TextReply(command.commandId, "OBSERVATION-FROM-FAKE"))
        }
    }

    @AfterTest
    fun tearDown() {
        CapabilityRegistry.getInstance().unregister(fakeCapability)
        ChatToolService.getInstance().chatSessionId = "default"
        captured.command = null
        captured.context = null
    }

    @Test
    fun `tool dispatch clamps limit forwards session id and preserves blank query`() = runTest {
        SceneManager.getInstance().transitionTo(SceneManager.Scene.CHAT)
        CapabilityRegistry.getInstance().register(fakeCapability)
        ChatToolService.getInstance().chatSessionId = "sess-42"

        assertEquals("OBSERVATION-FROM-FAKE", ChatToolService.getInstance().recallChatHistory(query = "过敏", limit = 999))
        val cmd1 = assertIs<AgentCommand.RecallChatHistory>(captured.command)
        assertEquals("过敏", cmd1.query)
        assertEquals(50, cmd1.limit)
        assertEquals(AgentScene.CHAT, captured.context?.scene)
        assertEquals("sess-42", captured.context?.memorySessionId)

        ChatToolService.getInstance().recallChatHistory(query = "", limit = 20)
        val cmd2 = assertIs<AgentCommand.RecallChatHistory>(captured.command)
        assertEquals("", cmd2.query)
        assertEquals(20, cmd2.limit)
        assertNull(captured.context?.traceId)
    }
}
