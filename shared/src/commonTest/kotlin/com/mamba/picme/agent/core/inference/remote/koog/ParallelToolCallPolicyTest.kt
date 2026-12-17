package com.mamba.picme.agent.core.inference.remote.koog

import ai.koog.agents.core.dsl.extension.ToolCalls
import ai.koog.prompt.message.MessagePart
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ParallelToolCallPolicyTest {

    private fun calls(vararg tools: String) = ToolCalls(
        tools.mapIndexed { index, tool -> MessagePart.Tool.Call("call-$index", tool, "{}") },
    )

    @Test
    fun `multiple whitelisted read-only calls can run in parallel`() {
        assertTrue(
            ParallelToolCallPolicy.canParallelize(
                calls("recall_memory", "recall_chat_history"),
                ParallelToolCallPolicy.CHAT_READ_ONLY_TOOLS,
            ),
        )
    }

    @Test
    fun `empty single or unconfigured calls stay sequential`() {
        assertFalse(ParallelToolCallPolicy.canParallelize(calls(), ParallelToolCallPolicy.CHAT_READ_ONLY_TOOLS))
        assertFalse(
            ParallelToolCallPolicy.canParallelize(
                calls("recall_memory"),
                ParallelToolCallPolicy.CHAT_READ_ONLY_TOOLS,
            ),
        )
        assertFalse(ParallelToolCallPolicy.canParallelize(calls("recall_memory", "recall_chat_history"), emptySet()))
    }

    @Test
    fun `write unknown stateful and external tools stay sequential`() {
        listOf(
            calls("recall_memory", "delete_media"),
            calls("recall_memory", "search_media"),
            calls("recall_memory", "run_gallery_script"),
            calls("recall_memory", "browser_open"),
            calls("recall_memory", "unknown_tool"),
            calls("recall_memory", "mcp_weather__forecast"),
        ).forEach { candidate ->
            assertFalse(
                ParallelToolCallPolicy.canParallelize(candidate, ParallelToolCallPolicy.CHAT_READ_ONLY_TOOLS),
                "不得并行: ${candidate.toolCalls.map { it.tool }}",
            )
        }
    }
}
