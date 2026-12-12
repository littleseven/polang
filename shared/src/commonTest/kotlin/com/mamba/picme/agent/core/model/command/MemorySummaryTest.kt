package com.mamba.picme.agent.core.model.command

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * 回归：媒体命令历史回退原始 JSON（消除「[method] X」摘要对 LLM 输出格式的诱导）。
 */
class MemorySummaryTest {

    @Test
    fun `summarizeCommandsForMemory returns TextReply message and null for media navigation or empty`() {
        assertEquals("你好呀", summarizeCommandsForMemory(listOf(AgentCommand.TextReply(message = "你好呀"))))

        listOf(
            listOf(AgentCommand.SearchMedia(query = "海边")),
            listOf(AgentCommand.RefineMediaSearch(constraint = "日落")),
            listOf(AgentCommand.GetGallerySummary(includeDetails = false)),
            listOf(AgentCommand.SearchMedia(query = "海边"), AgentCommand.RefineMediaSearch(constraint = "日落")),
            listOf(AgentCommand.NavigateTo(destination = "gallery")),
            emptyList(),
        ).forEach { commands ->
            assertNull(summarizeCommandsForMemory(commands), "commands=$commands")
        }
    }
}
