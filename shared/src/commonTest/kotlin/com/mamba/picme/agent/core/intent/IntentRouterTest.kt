package com.mamba.picme.agent.core.intent

import ai.koog.agents.core.tools.ToolDescriptor
import ai.koog.prompt.Prompt
import ai.koog.prompt.dsl.ModerationResult
import ai.koog.prompt.executor.model.PromptExecutor
import ai.koog.prompt.llm.LLMCapability
import ai.koog.prompt.llm.LLMProvider
import ai.koog.prompt.llm.LLModel
import ai.koog.prompt.message.Message
import ai.koog.prompt.message.ResponseMetaInfo
import ai.koog.prompt.params.LLMParams
import ai.koog.prompt.streaming.StreamFrame
import com.mamba.picme.agent.core.remote.config.RemoteModelFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.test.runTest

/**
 * IntentRouter.route() 流程测试（无 executor 可达路径：门控/pattern/浏览器捷径/降级）。
 */
class IntentRouterTest {

    private val state = CompactChatState(lastArtifact = null, hasSearchBase = false)

    private data class RecordedRequest(
        val prompt: Prompt,
        val model: LLModel,
        val tools: List<ToolDescriptor>,
    )

    private class RecordingPromptExecutor(vararg responses: String) : PromptExecutor() {
        private val responses = responses.toList()
        val requests = mutableListOf<RecordedRequest>()

        override suspend fun execute(
            prompt: Prompt,
            model: LLModel,
            tools: List<ToolDescriptor>,
        ): Message.Assistant {
            requests += RecordedRequest(prompt, model, tools)
            return Message.Assistant(responses[requests.lastIndex], ResponseMetaInfo.Empty)
        }

        override fun executeStreaming(
            prompt: Prompt,
            model: LLModel,
            tools: List<ToolDescriptor>,
        ): Flow<StreamFrame> = throw UnsupportedOperationException()

        override suspend fun moderate(prompt: Prompt, model: LLModel): ModerationResult =
            throw UnsupportedOperationException()

        override fun close() = Unit
    }

    private fun bundle(executor: PromptExecutor): RemoteModelFactory.KoogExecutorBundle =
        RemoteModelFactory.KoogExecutorBundle(
            executor = executor,
            model = LLModel(LLMProvider.OpenAI, "router-test", listOf(LLMCapability.Completion)),
            baseParams = LLMParams(),
        )

    @Test
    fun `shortcut and gated paths return without invoking executor provider`() = runTest {
        val cases = listOf(
            Triple("今天天气怎么样", RoutePath.GATED_PASSTHROUGH, IntentId.OPEN_QA),
            Triple("看下我儿子的照片", RoutePath.PATTERN_SHORTCUT, IntentId.VIEW_PHOTOS),
            Triple("https://sina.com 有什么新闻", RoutePath.BROWSER_SHORTCUT, IntentId.BROWSE_WEB),
            Triple("用浏览器打开新浪体育", RoutePath.BROWSER_SHORTCUT, IntentId.BROWSE_WEB),
        )
        cases.forEach { (query, expectedPath, expectedIntent) ->
            var providerCalled = false
            val router = IntentRouter {
                providerCalled = true
                null
            }
            val result = router.route(query, state, "2026-09-26", traceId = null)
            assertEquals(expectedPath, result.path, "query=$query")
            assertEquals(expectedIntent, result.output.deliverable, "query=$query")
            assertEquals(0, result.latencyMs, "query=$query")
            assertTrue(!providerCalled, "query=$query 不得触发 executor provider")
        }
    }

    @Test
    fun `routed queries invoke provider and degrade cleanly when executor is null`() = runTest {
        listOf("清理一下", "帮我分析一下去年照片的构图风格").forEach { query ->
            var providerCalled = false
            val router = IntentRouter {
                providerCalled = true
                null
            }
            val result = router.route(query, state, "2026-11-29", traceId = null)
            assertEquals(RoutePath.DEGRADED_NO_EXECUTOR, result.path, "query=$query")
            assertEquals(IntentId.OPEN_QA, result.output.deliverable, "query=$query")
            assertEquals("executor unavailable", result.degradeReason, "query=$query")
            assertTrue(providerCalled, "query=$query 门控放行后应触达 executor provider")
        }
    }

    @Test
    fun `structured response routes and preserves request contract`() = runTest {
        val executor = RecordingPromptExecutor(
            """{"deliverable":"ANALYZE_STATS","confidence":0.92,"isRefinement":false}""",
        )
        val result = IntentRouter { bundle(executor) }.route(
            "帮我分析一下去年照片的构图风格", state, "2026-12-17", traceId = null,
        )

        assertEquals(RoutePath.LLM_ROUTER, result.path)
        assertEquals(IntentId.ANALYZE_STATS, result.output.deliverable)
        assertEquals(1, executor.requests.size)
        val request = executor.requests.single()
        assertEquals(0.0, request.prompt.params.temperature)
        assertEquals(256, request.prompt.params.maxTokens)
        assertTrue(request.tools.isEmpty())
        val outbound = request.prompt.messages.joinToString("\n") { it.textContent() }
        assertTrue(outbound.contains("NEXT MESSAGE OUTPUT FORMAT"), "应使用 Koog 结构化输出提示: $outbound")
        assertTrue(outbound.contains("IntentRouterOutput"), "Koog 应注入 DTO Schema: $outbound")
    }

    @Test
    fun `invalid structured output retries once then degrades`() = runTest {
        val executor = RecordingPromptExecutor("not-json", "still-not-json")
        val result = IntentRouter { bundle(executor) }.route(
            "帮我分析一下去年照片的构图风格", state, "2026-12-17", traceId = null,
        )

        assertEquals(RoutePath.DEGRADED_SCHEMA, result.path)
        assertEquals(2, executor.requests.size)
    }

    @Test
    fun `first invalid structured response can retry successfully`() = runTest {
        val executor = RecordingPromptExecutor(
            "not-json",
            """{"deliverable":"OPEN_QA","confidence":0.9}""",
        )
        val result = IntentRouter { bundle(executor) }.route(
            "帮我分析一下去年照片的构图风格", state, "2026-12-17", traceId = null,
        )

        assertEquals(RoutePath.LLM_ROUTER, result.path)
        assertEquals(IntentId.OPEN_QA, result.output.deliverable)
        assertEquals(2, executor.requests.size)
    }
}
