package com.mamba.picme.server.agent

import ai.koog.http.client.ktor.KtorKoogHttpClient
import com.mamba.picme.server.auth.APP_TOKEN_HEADER
import com.mamba.picme.server.auth.AccountService
import com.mamba.picme.server.db.Accounts
import com.mamba.picme.server.db.LlmCallLogs
import com.mamba.picme.server.llm.AuthStyle
import com.mamba.picme.server.llm.ChannelConfig
import com.mamba.picme.server.llm.ChannelRegistry
import com.mamba.picme.server.routes.TokenHashKey
import com.mamba.picme.server.util.TestDb
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO as ClientCIO
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.ApplicationCallPipeline
import io.ktor.server.application.call
import io.ktor.server.application.install
import io.ktor.server.cio.CIO as ServerCIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.routing.routing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * 显式取消（M2.8）的真实引擎集成测试。
 *
 * 为什么不能只在 `testApplication` 里测：测试宿主的 SSE body 与路由 handler 分属不同协程
 * （body 异步执行），租约时序与生产 CIO 不一致；挂起长轮的取消链路必须在真实 CIO 上验证——
 * 即「跑轮期间租约被持有（409 的来源）」与「/round/cancel 取消在跑轮并释放租约」两个生产语义。
 */
class AgentRoundCancelCioTest {

    private val okProgramResponse = """
        {"id":"chatcmpl-1","object":"chat.completion","created":1730000000,"model":"m",
         "choices":[{"index":0,"message":{"role":"assistant","content":"root = Markdown(\"ok\")"},"finish_reason":"stop"}],
         "usage":{"prompt_tokens":10,"completion_tokens":5,"total_tokens":15}}
    """.trimIndent()

    @Test
    fun `cancel terminates a parked round on real CIO and frees the gate`() = runBlocking<Unit> {
        TestDb.init(Accounts, AgentSessions, AgentEvents, LlmCallLogs)
        val account = AccountService.createOrRefresh("cio-cancel@x.com", 100)
        ChannelRegistry.setActiveForTesting(
            ChannelConfig(
                1, "TestChan", "gateway", "https://gw.local/v1/chat/completions",
                AuthStyle.BEARER, "gw-token", mapOf("deepseek-chat" to "deepseek-chat"), "deepseek-chat",
            ),
        )
        val gate = AgentRoundGate()
        val llmEntered = CountDownLatch(1)
        val releaseLlm = CountDownLatch(1)
        val llmCalls = AtomicInteger()
        // 首次 LLM 调用挂起 = 用户视角的「上一轮还在跑」（端侧已停/已离开，服务端轮次未收尾）
        val engine = MockEngine { _ ->
            if (llmCalls.incrementAndGet() == 1) {
                llmEntered.countDown()
                releaseLlm.await(15, TimeUnit.SECONDS)
            }
            respond(
                okProgramResponse,
                HttpStatusCode.OK,
                headersOf("Content-Type", ContentType.Application.Json.toString()),
            )
        }
        val runner = AgentRunner(
            executorFactory = AgentExecutorFactory(KtorKoogHttpClient.Factory(HttpClient(engine))),
            dispatcher = ServerToolDispatcher.default(),
        )
        val server = embeddedServer(ServerCIO, port = 0, host = "127.0.0.1") {
            install(ContentNegotiation) { json() }
            // 复刻 Application.module 最小鉴权：X-App-Token → TokenHashKey
            intercept(ApplicationCallPipeline.Plugins) {
                call.request.headers[APP_TOKEN_HEADER]
                    ?.let { AccountService.sha256(it) }
                    ?.let { call.attributes.put(TokenHashKey, it) }
            }
            routing { agentRoute(runner, AgentBridgeRegistry(), roundGate = gate) }
        }
        server.start(wait = false)
        val port = server.engine.resolvedConnectors().first().port
        val client = HttpClient(ClientCIO)
        try {
            val created = client.post("http://127.0.0.1:$port/agent/sessions") {
                header(APP_TOKEN_HEADER, account.token)
                contentType(ContentType.Application.Json)
                setBody("""{"model":"deepseek-chat","channel":"gateway"}""")
            }
            assertEquals(HttpStatusCode.OK, created.status)
            val sessionId = Json.parseToJsonElement(created.bodyAsText())
                .jsonObject["session_id"]!!.jsonPrimitive.content

            // 首轮 SSE：CIO 客户端拿到响应头即返回，body 流挂起在 LLM 调用上
            val first = async(Dispatchers.IO) {
                client.post("http://127.0.0.1:$port/agent/sessions/$sessionId/messages") {
                    header(APP_TOKEN_HEADER, account.token)
                    contentType(ContentType.Application.Json)
                    setBody("""{"content":"stale"}""")
                }
            }
            assertTrue("server should enter the LLM call", llmEntered.await(10, TimeUnit.SECONDS))
            assertEquals("in-flight round must hold the gate on the real engine", 1, gate.activeCount())

            // 端侧「停止」/ 409 抢占重发前调用的显式终止端点
            val cancel = client.post("http://127.0.0.1:$port/agent/round/cancel") {
                header(APP_TOKEN_HEADER, account.token)
                contentType(ContentType.Application.Json)
                setBody("{}")
            }
            assertEquals(HttpStatusCode.OK, cancel.status)
            val body = Json.parseToJsonElement(cancel.bodyAsText()).jsonObject
            assertTrue(body["cancelled"]!!.jsonPrimitive.content.toBoolean())
            assertTrue("cancel must wait for lease release", body["released"]!!.jsonPrimitive.content.toBoolean())
            assertEquals("cancel must release the gate", 0, gate.activeCount())
            assertTrue(
                "user cancel must not mark session ERROR",
                AgentSessionRepository.find(sessionId)?.status != AgentSessionStatus.ERROR,
            )

            // 旧轮终结后，下一轮立即可过闸并正常收尾
            releaseLlm.countDown()
            val second = client.post("http://127.0.0.1:$port/agent/sessions/$sessionId/messages") {
                header(APP_TOKEN_HEADER, account.token)
                contentType(ContentType.Application.Json)
                setBody("""{"content":"next"}""")
            }
            assertEquals(HttpStatusCode.OK, second.status)
            assertTrue(second.bodyAsText().contains("\"kind\":\"done\""))
            first.await() // 被取消的首轮流以正常收尾结束（错误帧 + 关流）
        } finally {
            releaseLlm.countDown()
            client.close()
            server.stop(500, 1000)
            ChannelRegistry.setActiveForTesting(null)
        }
    }
}
