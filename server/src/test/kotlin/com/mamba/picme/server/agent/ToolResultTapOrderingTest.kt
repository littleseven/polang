package com.mamba.picme.server.agent

import ai.koog.agents.core.agent.AIAgent
import ai.koog.agents.core.tools.ToolRegistry
import ai.koog.agents.core.tools.reflect.asToolsByClass
import ai.koog.http.client.ktor.KtorKoogHttpClient
import com.mamba.picme.agent.core.inference.remote.koog.HANDOFF_SENTINEL
import com.mamba.picme.agent.core.inference.remote.koog.PoLangReActStrategyConfig
import com.mamba.picme.agent.core.inference.remote.koog.ToolResultTap
import com.mamba.picme.agent.core.inference.remote.koog.poLangSingleRunStrategy
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/**
 * HYBRID 端侧段安全点（spec §11.1）：显式安全点边 `nodeExecuteTool → nodeFinish`（hybridHandoff）在首个工具结果后携
 * HANDOFF_SENTINEL 落终点，结果先经 ToolResultTap 旁路。钉住两种策略变体（one-shot / streaming）都走到哨兵且 tap 拿到结果。
 * 历史：transform 挂钩与条件边在流式变体下都赶不上步数硬顶、注册表级 Tool 包装被参数反序列化绕开——三者皆红过，
 * 故安全点必须是显式边而非硬顶异常（否则检查点只能带占位，云端被迫重取）。
 */
class ToolResultTapOrderingTest {

    private companion object {
        const val TOOL_CALL_JSON =
            """{"id":"c1","object":"chat.completion","created":0,"model":"glm-5.2","choices":[{"index":0,"finish_reason":"tool_calls","message":{"role":"assistant","content":null,"tool_calls":[{"id":"call_1","type":"function","function":{"name":"server_time","arguments":"{}"}}]}}],"usage":{"prompt_tokens":10,"completion_tokens":5,"total_tokens":15}}"""
        const val TEXT_JSON =
            """{"id":"c2","object":"chat.completion","created":0,"model":"glm-5.2","choices":[{"index":0,"finish_reason":"stop","message":{"role":"assistant","content":"done"}}],"usage":{"prompt_tokens":10,"completion_tokens":5,"total_tokens":15}}"""
    }

    @Test
    fun `handoff edge lands on the sentinel with tool results in the streaming variant`() = runBlocking {
        val calls = AtomicInteger(0)
        // 流式请求（body 含 "stream":true）回 SSE；若 mock 的流式 tool_calls 分片与 Koog 流式解析不合而回退一次性请求，
        // 则回 JSON——两种情况下 handoff 边都应命中，断言的是边而非传输形态
        val engine = MockEngine { request ->
            val bodyText = (request.body as? TextContent)?.text.orEmpty()
            val streamingRequest = "\"stream\":true" in bodyText.replace(" ", "")
            val oneShot = if (calls.incrementAndGet() == 1) TOOL_CALL_JSON else TEXT_JSON
            if (streamingRequest) {
                respond(MockLlmSse.toSseBody(oneShot), HttpStatusCode.OK, headersOf("Content-Type", "text/event-stream"))
            } else {
                respond(oneShot, HttpStatusCode.OK, headersOf("Content-Type", "application/json"))
            }
        }
        val built = AgentExecutorFactory(KtorKoogHttpClient.Factory(HttpClient(engine))).create(
            AgentLlmTarget(baseUrl = "http://up.example/chat", apiKey = "tok", model = "glm-5.2"),
        )
        val tap = ToolResultTap()
        val emitted = mutableListOf<Pair<String, String>>()
        tap.attach { tool, text -> emitted += tool to text }
        val agent = AIAgent.builder()
            .graphStrategy(poLangSingleRunStrategy(// 真实 App 本地路径 = streaming + 纠正器（OpenUI turn-native）→ guardedStrategy 变体
                PoLangReActStrategyConfig(streaming = true, finalOutputCorrector = ProgramGuard().asCorrector(), toolResultTap = tap, hybridHandoff = true)))
            .promptExecutor(built.executor)
            .llmModel(built.model)
            .toolRegistry(ToolRegistry { tools(ServerToolService().asToolsByClass()) })
            .prompt(cloudAgentPrompt("tap-test-stream", "sys", emptyList(), built.params))
            .maxIterations(6)
            .build()

        assertEquals("streaming variant: handoff edge must land on the sentinel after the first tool round", HANDOFF_SENTINEL, agent.run("hi"))
        assertEquals("streaming variant: tap must observe the first round's tool result", listOf("server_time"), emitted.map { it.first })
    }

    @Test
    fun `handoff edge lands on the sentinel with tool results in the one-shot variant`() = runBlocking {
        val streaming = false
        val calls = AtomicInteger(0)
        val engine = MockEngine { _ ->
            val body = if (calls.incrementAndGet() == 1) TOOL_CALL_JSON else TEXT_JSON
            respond(body, HttpStatusCode.OK, headersOf("Content-Type", ContentType.Application.Json.toString()))
        }
        val built = AgentExecutorFactory(KtorKoogHttpClient.Factory(HttpClient(engine))).create(
            AgentLlmTarget(baseUrl = "http://up.example/chat", apiKey = "tok", model = "glm-5.2"),
        )
        val tap = ToolResultTap()
        val emitted = mutableListOf<Pair<String, String>>()
        tap.attach { tool, text -> emitted += tool to text }
        val agent = AIAgent.builder()
            .graphStrategy(poLangSingleRunStrategy(PoLangReActStrategyConfig(streaming = streaming, toolResultTap = tap, hybridHandoff = true)))
            .promptExecutor(built.executor)
            .llmModel(built.model)
            .toolRegistry(ToolRegistry { tools(ServerToolService().asToolsByClass()) })
            .prompt(cloudAgentPrompt("tap-test", "sys", emptyList(), built.params))
            .maxIterations(6)
            .build()

        assertEquals("handoff edge must land on the sentinel after the first tool round", HANDOFF_SENTINEL, agent.run("hi"))
        assertEquals("tap must observe the first round's tool result", listOf("server_time"), emitted.map { it.first })
        assertTrue(emitted.single().second.isNotBlank())
    }
}
