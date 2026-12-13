package com.mamba.picme.server.agent

import com.mamba.picme.domain.chat.openui.OpenUiContract
import com.mamba.picme.server.auth.APP_CHANNEL_HEADER
import com.mamba.picme.server.auth.APP_TOKEN_HEADER
import com.mamba.picme.server.auth.AccountService
import com.mamba.picme.server.db.Accounts
import com.mamba.picme.server.db.Db
import com.mamba.picme.server.db.LlmCallLogs
import com.mamba.picme.server.llm.AuthStyle
import com.mamba.picme.server.llm.ChannelConfig
import com.mamba.picme.server.llm.ChannelRegistry
import com.mamba.picme.server.routes.DebugQuotaBypassKey
import com.mamba.picme.server.routes.TokenHashKey
import com.mamba.picme.server.util.TestDb
import ai.koog.http.client.ktor.KtorKoogHttpClient
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.timeout
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.headersOf
import io.ktor.network.sockets.SocketTimeoutException
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.ApplicationCallPipeline
import io.ktor.server.application.call
import io.ktor.server.application.install
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.routing.routing
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 云端 Agent 路由面端到端（ADR-018：独立会话域 + BYOK 透传零留存）。
 * MockEngine 假 LLM；auth interceptor 复刻 Application.module 最小行为（token → TokenHashKey）。
 */
class AgentRoutesTest {

    private val json = Json { ignoreUnknownKeys = true }

    @After
    fun tearDown() {
        ChannelRegistry.setActiveForTesting(null)
    }

    private fun chatResponse(text: String) = """
        {"id":"chatcmpl-1","object":"chat.completion","created":1730000000,"model":"m",
         "choices":[{"index":0,"message":{"role":"assistant","content":"$text"},"finish_reason":"stop"}],
         "usage":{"prompt_tokens":10,"completion_tokens":5,"total_tokens":15}}
    """.trimIndent()

    /**
     * 合法 OpenUI 程序作为终结文本的响应（JSON 内嵌引号转义）。
     * GenUI 唯一化（2026-11-06）后恒 turn-native：非合法程序终结文本会触发
     * ProgramGuard 纠正回环多打 LLM，普通用例一律给合法程序。
     */
    private fun programResponse(program: String) =
        chatResponse(program.replace("\\", "\\\\").replace("\"", "\\\""))

    private fun mockRunner(vararg responses: Pair<HttpStatusCode, String>): AgentRunner {
        val queue = ArrayDeque(responses.toList())
        val engine = MockEngine {
            val (status, body) = queue.removeFirst()
            respond(body, status, headersOf("Content-Type", ContentType.Application.Json.toString()))
        }
        return AgentRunner(
            executorFactory = AgentExecutorFactory(KtorKoogHttpClient.Factory(HttpClient(engine))),
            dispatcher = ServerToolDispatcher.default(),
        )
    }

    private fun ApplicationTestBuilder.installAgentApp(
        runner: AgentRunner,
        roundGate: AgentRoundGate = AgentRoundGate(),
        debugBypass: Boolean = false,
    ) {
        application {
            install(ContentNegotiation) { json() }
            intercept(ApplicationCallPipeline.Plugins) {
                call.request.headers[APP_TOKEN_HEADER]
                    ?.let { AccountService.sha256(it) }
                    ?.let { call.attributes.put(TokenHashKey, it) }
                // 复刻 Application.module：DEBUG_QUOTA_BYPASS 开 + debug 渠道头 → 豁免标记
                if (debugBypass && call.request.headers[APP_CHANNEL_HEADER] == "debug") {
                    call.attributes.put(DebugQuotaBypassKey, true)
                }
            }
            routing { agentRoute(runner, AgentBridgeRegistry(), roundGate = roundGate) }
        }
    }

    private fun activateGateway() {
        ChannelRegistry.setActiveForTesting(
            ChannelConfig(
                1, "TestChan", "gateway", "https://gw.local/v1/chat/completions",
                AuthStyle.BEARER, "gw-token",
                mapOf("deepseek-chat" to "deepseek-chat"), "deepseek-chat",
            ),
        )
    }

    @Test
    fun `create session requires auth`() = testApplication {
        TestDb.init(Accounts, AgentSessions, AgentEvents, LlmCallLogs)
        installAgentApp(mockRunner())
        val resp = client.post("/agent/sessions") {
            contentType(ContentType.Application.Json)
            setBody("""{"model":"deepseek-chat","channel":"gateway"}""")
        }
        assertEquals(HttpStatusCode.Unauthorized, resp.status)
    }

    @Test
    fun `create gateway session and list returns it`() = testApplication {
        TestDb.init(Accounts, AgentSessions, AgentEvents, LlmCallLogs)
        val account = runBlocking { AccountService.createOrRefresh("gw@x.com", 100) }
        installAgentApp(mockRunner())

        val created = client.post("/agent/sessions") {
            header(APP_TOKEN_HEADER, account.token)
            contentType(ContentType.Application.Json)
            setBody("""{"model":"deepseek-chat","channel":"gateway"}""")
        }
        assertEquals(HttpStatusCode.OK, created.status)
        val sessionId = json.parseToJsonElement(created.bodyAsText()).jsonObject["session_id"]!!.jsonPrimitive.content

        val list = client.get("/agent/sessions") { header(APP_TOKEN_HEADER, account.token) }
        val sessions = json.parseToJsonElement(list.bodyAsText()).jsonObject["sessions"]!!.jsonArray
        assertEquals(1, sessions.size)
        assertEquals(sessionId, sessions[0].jsonObject["session_id"]!!.jsonPrimitive.content)
        assertEquals("running", sessions[0].jsonObject["status"]!!.jsonPrimitive.content)
    }

    @Test
    fun `create byok session without base url returns 400`() = testApplication {
        TestDb.init(Accounts, AgentSessions, AgentEvents, LlmCallLogs)
        val account = runBlocking { AccountService.createOrRefresh("byok@x.com", 100) }
        installAgentApp(mockRunner())
        val resp = client.post("/agent/sessions") {
            header(APP_TOKEN_HEADER, account.token)
            contentType(ContentType.Application.Json)
            setBody("""{"model":"deepseek-chat","channel":"byok"}""")
        }
        assertEquals(HttpStatusCode.BadRequest, resp.status)
    }

    @Test
    fun `message streams event frames and done, events persisted`() = testApplication {
        TestDb.init(Accounts, AgentSessions, AgentEvents, LlmCallLogs)
        val account = runBlocking { AccountService.createOrRefresh("sse@x.com", 100) }
        activateGateway()
        installAgentApp(mockRunner(HttpStatusCode.OK to programResponse("root = Markdown(\"你好\")")))

        val created = client.post("/agent/sessions") {
            header(APP_TOKEN_HEADER, account.token)
            contentType(ContentType.Application.Json)
            setBody("""{"model":"deepseek-chat","channel":"gateway"}""")
        }
        val sessionId = json.parseToJsonElement(created.bodyAsText()).jsonObject["session_id"]!!.jsonPrimitive.content

        val resp = client.post("/agent/sessions/$sessionId/messages") {
            header(APP_TOKEN_HEADER, account.token)
            contentType(ContentType.Application.Json)
            setBody("""{"content":"你好"}""")
        }
        assertEquals(HttpStatusCode.OK, resp.status)
        assertEquals(ContentType.Text.EventStream.withoutParameters(), resp.contentType()?.withoutParameters())

        val frames = resp.bodyAsText().split("\n\n").filter { it.isNotBlank() }
        // 3 个事件帧（user msg / assistant msg / finish）+ 1 个 done 帧
        assertEquals(4, frames.size)
        assertTrue(frames.take(3).all { it.startsWith("data: {\"kind\":\"event\"") })
        assertTrue(frames[3].contains("\"kind\":\"done\""))
        // OpenUI 语言协议版本（版本协商，shared 常量同源真引用）：done 帧必带
        assertTrue(frames[3].contains("\"lang_version\":${OpenUiContract.LANG_VERSION}"))

        val events = runBlocking { AgentEventRepository.listBySession(sessionId) }
        assertEquals(
            listOf(AgentEventType.MESSAGE, AgentEventType.ARTIFACT, AgentEventType.FINISH),
            events.map { it.type },
        )
        // 网关通道消耗配额
        val used = transaction(Db.instance) {
            Accounts.selectAll().single()[Accounts.llmCallsUsed]
        }
        assertEquals(1, used)
    }

    @Test
    fun `events endpoint paged and ownership enforced`() = testApplication {
        TestDb.init(Accounts, AgentSessions, AgentEvents, LlmCallLogs)
        val mine = runBlocking { AccountService.createOrRefresh("me@x.com", 100) }
        val other = runBlocking { AccountService.createOrRefresh("other@x.com", 100) }
        activateGateway()
        installAgentApp(mockRunner(HttpStatusCode.OK to programResponse("root = Markdown(\"hi\")")))

        val created = client.post("/agent/sessions") {
            header(APP_TOKEN_HEADER, mine.token)
            contentType(ContentType.Application.Json)
            setBody("""{"model":"deepseek-chat","channel":"gateway"}""")
        }
        val sessionId = json.parseToJsonElement(created.bodyAsText()).jsonObject["session_id"]!!.jsonPrimitive.content
        client.post("/agent/sessions/$sessionId/messages") {
            header(APP_TOKEN_HEADER, mine.token)
            contentType(ContentType.Application.Json)
            setBody("""{"content":"hi"}""")
        }

        val events = client.get("/agent/sessions/$sessionId/events") { header(APP_TOKEN_HEADER, mine.token) }
        assertEquals(HttpStatusCode.OK, events.status)
        assertEquals(3, json.parseToJsonElement(events.bodyAsText()).jsonObject["events"]!!.jsonArray.size)

        // after 分页
        val firstId = json.parseToJsonElement(events.bodyAsText()).jsonObject["events"]!!
            .jsonArray[0].jsonObject["id"]!!.jsonPrimitive.content
        val paged = client.get("/agent/sessions/$sessionId/events?after=$firstId") { header(APP_TOKEN_HEADER, mine.token) }
        assertEquals(2, json.parseToJsonElement(paged.bodyAsText()).jsonObject["events"]!!.jsonArray.size)

        // 他人会话不可见
        val stolen = client.get("/agent/sessions/$sessionId/events") { header(APP_TOKEN_HEADER, other.token) }
        assertEquals(HttpStatusCode.NotFound, stolen.status)
    }

    @Test
    fun `message to finished session returns 409`() = testApplication {
        TestDb.init(Accounts, AgentSessions, AgentEvents, LlmCallLogs)
        val account = runBlocking { AccountService.createOrRefresh("fin@x.com", 100) }
        installAgentApp(mockRunner())
        val created = client.post("/agent/sessions") {
            header(APP_TOKEN_HEADER, account.token)
            contentType(ContentType.Application.Json)
            setBody("""{"model":"deepseek-chat","channel":"gateway"}""")
        }
        val sessionId = json.parseToJsonElement(created.bodyAsText()).jsonObject["session_id"]!!.jsonPrimitive.content

        val finish = client.post("/agent/sessions/$sessionId/finish") { header(APP_TOKEN_HEADER, account.token) }
        assertEquals(HttpStatusCode.OK, finish.status)

        val resp = client.post("/agent/sessions/$sessionId/messages") {
            header(APP_TOKEN_HEADER, account.token)
            contentType(ContentType.Application.Json)
            setBody("""{"content":"hi"}""")
        }
        assertEquals(HttpStatusCode.Conflict, resp.status)
    }

    @Test
    fun `gateway message without active channel returns 503`() = testApplication {
        TestDb.init(Accounts, AgentSessions, AgentEvents, LlmCallLogs)
        val account = runBlocking { AccountService.createOrRefresh("nochan@x.com", 100) }
        installAgentApp(mockRunner())
        val created = client.post("/agent/sessions") {
            header(APP_TOKEN_HEADER, account.token)
            contentType(ContentType.Application.Json)
            setBody("""{"model":"deepseek-chat","channel":"gateway"}""")
        }
        val sessionId = json.parseToJsonElement(created.bodyAsText()).jsonObject["session_id"]!!.jsonPrimitive.content
        val resp = client.post("/agent/sessions/$sessionId/messages") {
            header(APP_TOKEN_HEADER, account.token)
            contentType(ContentType.Application.Json)
            setBody("""{"content":"hi"}""")
        }
        assertEquals(HttpStatusCode.ServiceUnavailable, resp.status)
    }

    @Test
    fun `gateway message over quota returns 403`() = testApplication {
        TestDb.init(Accounts, AgentSessions, AgentEvents, LlmCallLogs)
        val account = runBlocking { AccountService.createOrRefresh("quota@x.com", 0) }
        activateGateway()
        installAgentApp(mockRunner())
        val created = client.post("/agent/sessions") {
            header(APP_TOKEN_HEADER, account.token)
            contentType(ContentType.Application.Json)
            setBody("""{"model":"deepseek-chat","channel":"gateway"}""")
        }
        val sessionId = json.parseToJsonElement(created.bodyAsText()).jsonObject["session_id"]!!.jsonPrimitive.content
        val resp = client.post("/agent/sessions/$sessionId/messages") {
            header(APP_TOKEN_HEADER, account.token)
            contentType(ContentType.Application.Json)
            setBody("""{"content":"hi"}""")
        }
        assertEquals(HttpStatusCode.Forbidden, resp.status)
        assertTrue(resp.bodyAsText().contains("quota_exceeded"))
    }

    @Test
    fun `gateway message from debug channel skips quota when bypass enabled`() = testApplication {
        TestDb.init(Accounts, AgentSessions, AgentEvents, LlmCallLogs)
        val account = runBlocking { AccountService.createOrRefresh("dbg@x.com", 0) } // 额度已尽
        activateGateway()
        val engine = MockEngine {
            respond(programResponse("root = Markdown(\"ok\")"), HttpStatusCode.OK, headersOf("Content-Type", ContentType.Application.Json.toString()))
        }
        val runner = AgentRunner(
            executorFactory = AgentExecutorFactory(KtorKoogHttpClient.Factory(HttpClient(engine))),
            dispatcher = ServerToolDispatcher.default(),
        )
        installAgentApp(runner, debugBypass = true)
        val created = client.post("/agent/sessions") {
            header(APP_TOKEN_HEADER, account.token)
            contentType(ContentType.Application.Json)
            setBody("""{"model":"deepseek-chat","channel":"gateway"}""")
        }
        val sessionId = json.parseToJsonElement(created.bodyAsText()).jsonObject["session_id"]!!.jsonPrimitive.content
        val resp = client.post("/agent/sessions/$sessionId/messages") {
            header(APP_TOKEN_HEADER, account.token)
            header(APP_CHANNEL_HEADER, "debug")
            contentType(ContentType.Application.Json)
            setBody("""{"content":"hi"}""")
        }
        assertEquals(HttpStatusCode.OK, resp.status)
        assertTrue(resp.bodyAsText().contains("\"done\""))
        // 豁免只跳扣减：额度计数保持 0
        val used = transaction(Db.instance) { Accounts.selectAll().single()[Accounts.llmCallsUsed] }
        assertEquals(0, used)
    }

    @Test
    fun `debug channel header without bypass switch still returns 403`() = testApplication {
        TestDb.init(Accounts, AgentSessions, AgentEvents, LlmCallLogs)
        val account = runBlocking { AccountService.createOrRefresh("dbgoff@x.com", 0) }
        activateGateway()
        installAgentApp(mockRunner(), debugBypass = false)
        val created = client.post("/agent/sessions") {
            header(APP_TOKEN_HEADER, account.token)
            contentType(ContentType.Application.Json)
            setBody("""{"model":"deepseek-chat","channel":"gateway"}""")
        }
        val sessionId = json.parseToJsonElement(created.bodyAsText()).jsonObject["session_id"]!!.jsonPrimitive.content
        val resp = client.post("/agent/sessions/$sessionId/messages") {
            header(APP_TOKEN_HEADER, account.token)
            header(APP_CHANNEL_HEADER, "debug") // 头可伪造：env 关（未打标）时照常 403
            contentType(ContentType.Application.Json)
            setBody("""{"content":"hi"}""")
        }
        assertEquals(HttpStatusCode.Forbidden, resp.status)
        assertTrue(resp.bodyAsText().contains("quota_exceeded"))
    }

    @Test
    fun `byok message uses user key upstream and key is never persisted`() = testApplication {
        TestDb.init(Accounts, AgentSessions, AgentEvents, LlmCallLogs)
        val account = runBlocking { AccountService.createOrRefresh("guard@x.com", 100) }
        val capturedAuth = mutableListOf<String?>()
        val engine = MockEngine { request ->
            capturedAuth += request.headers["Authorization"]
            respond(programResponse("root = Markdown(\"ok\")"), HttpStatusCode.OK, headersOf("Content-Type", ContentType.Application.Json.toString()))
        }
        val runner = AgentRunner(
            executorFactory = AgentExecutorFactory(KtorKoogHttpClient.Factory(HttpClient(engine))),
            dispatcher = ServerToolDispatcher.default(),
        )
        installAgentApp(runner)

        val created = client.post("/agent/sessions") {
            header(APP_TOKEN_HEADER, account.token)
            contentType(ContentType.Application.Json)
            setBody("""{"model":"deepseek-chat","channel":"byok","byok_base_url":"https://user-llm.local/v1/"}""")
        }
        assertEquals(HttpStatusCode.OK, created.status)
        val sessionId = json.parseToJsonElement(created.bodyAsText()).jsonObject["session_id"]!!.jsonPrimitive.content

        val resp = client.post("/agent/sessions/$sessionId/messages") {
            header(APP_TOKEN_HEADER, account.token)
            header("X-User-Api-Key", "sk-user-secret-AAA")
            contentType(ContentType.Application.Json)
            setBody("""{"content":"hi"}""")
        }
        assertEquals(HttpStatusCode.OK, resp.status)
        assertEquals("Bearer sk-user-secret-AAA", capturedAuth.single())

        // ── 零留存守卫（ADR-018 决策 4 不变式）──
        // key 不得出现在任何持久化表
        val leaked = transaction(Db.instance) {
            val inEvents = AgentEvents.selectAll().any { it[AgentEvents.payloadJson].contains("sk-user-secret-AAA") }
            val inSessions = AgentSessions.selectAll().any {
                it[AgentSessions.model].contains("sk-user-secret-AAA") ||
                    it[AgentSessions.byokBaseUrl].contains("sk-user-secret-AAA")
            }
            inEvents || inSessions
        }
        assertFalse("BYOK key leaked into DB", leaked)
        // BYOK 不消耗网关配额、不写计费日志
        val used = transaction(Db.instance) { Accounts.selectAll().single()[Accounts.llmCallsUsed] }
        assertEquals(0, used)
        assertEquals(0, transaction(Db.instance) { LlmCallLogs.selectAll().count() })
    }

    @Test
    fun `byok message without key returns 400`() = testApplication {
        TestDb.init(Accounts, AgentSessions, AgentEvents, LlmCallLogs)
        val account = runBlocking { AccountService.createOrRefresh("nokey@x.com", 100) }
        installAgentApp(mockRunner())
        val created = client.post("/agent/sessions") {
            header(APP_TOKEN_HEADER, account.token)
            contentType(ContentType.Application.Json)
            setBody("""{"model":"deepseek-chat","channel":"byok","byok_base_url":"https://user-llm.local/v1/"}""")
        }
        val sessionId = json.parseToJsonElement(created.bodyAsText()).jsonObject["session_id"]!!.jsonPrimitive.content
        val resp = client.post("/agent/sessions/$sessionId/messages") {
            header(APP_TOKEN_HEADER, account.token)
            contentType(ContentType.Application.Json)
            setBody("""{"content":"hi"}""")
        }
        assertEquals(HttpStatusCode.BadRequest, resp.status)
        assertTrue(resp.bodyAsText().contains("byok_key_required"))
    }

    @Test
    fun `round gate busy returns 409 and quota is not charged`() = testApplication {
        TestDb.init(Accounts, AgentSessions, AgentEvents, LlmCallLogs)
        val account = runBlocking { AccountService.createOrRefresh("busy@x.com", 100) }
        activateGateway()
        // 测试内手动占位，模拟该用户已有在跑轮（避免真并发，client 并发语义不稳）
        val gate = AgentRoundGate()
        val lease = requireNotNull(gate.tryAcquire(AccountService.sha256(account.token), Job()))
        installAgentApp(mockRunner(), roundGate = gate)

        val created = client.post("/agent/sessions") {
            header(APP_TOKEN_HEADER, account.token)
            contentType(ContentType.Application.Json)
            setBody("""{"model":"deepseek-chat","channel":"gateway"}""")
        }
        val sessionId = json.parseToJsonElement(created.bodyAsText()).jsonObject["session_id"]!!.jsonPrimitive.content

        val resp = client.post("/agent/sessions/$sessionId/messages") {
            header(APP_TOKEN_HEADER, account.token)
            contentType(ContentType.Application.Json)
            setBody("""{"content":"hi"}""")
        }
        assertEquals(HttpStatusCode.Conflict, resp.status)
        assertTrue(resp.bodyAsText().contains("round_in_flight"))
        // busy 拒绝在配额扣减之前，不消耗配额
        val used = transaction(Db.instance) { Accounts.selectAll().single()[Accounts.llmCallsUsed] }
        assertEquals(0, used)
        gate.release(AccountService.sha256(account.token), lease)
    }

    @Test
    fun `round gate busy 409 carries retry_after hint`() = testApplication {
        TestDb.init(Accounts, AgentSessions, AgentEvents, LlmCallLogs)
        val account = runBlocking { AccountService.createOrRefresh("busyhint@x.com", 100) }
        activateGateway()
        val gate = AgentRoundGate()
        val lease = requireNotNull(gate.tryAcquire(AccountService.sha256(account.token), Job()))
        installAgentApp(mockRunner(), roundGate = gate)

        val created = client.post("/agent/sessions") {
            header(APP_TOKEN_HEADER, account.token)
            contentType(ContentType.Application.Json)
            setBody("""{"model":"deepseek-chat","channel":"gateway"}""")
        }
        val sessionId = json.parseToJsonElement(created.bodyAsText()).jsonObject["session_id"]!!.jsonPrimitive.content

        val resp = client.post("/agent/sessions/$sessionId/messages") {
            header(APP_TOKEN_HEADER, account.token)
            contentType(ContentType.Application.Json)
            setBody("""{"content":"hi"}""")
        }
        assertEquals(HttpStatusCode.Conflict, resp.status)
        val body = json.parseToJsonElement(resp.bodyAsText()).jsonObject
        assertEquals("round_in_flight", body["error"]!!.jsonPrimitive.content)
        val retryAfter = body["retry_after"]!!.jsonPrimitive.content.toLong()
        assertTrue("retry_after should be positive, got $retryAfter", retryAfter > 0)
        gate.release(AccountService.sha256(account.token), lease)
    }

    @Test
    fun `round gate released after round, next message succeeds`() = testApplication {
        TestDb.init(Accounts, AgentSessions, AgentEvents, LlmCallLogs)
        val account = runBlocking { AccountService.createOrRefresh("relay@x.com", 100) }
        activateGateway()
        installAgentApp(
            mockRunner(
                HttpStatusCode.OK to programResponse("root = Markdown(\"第一轮\")"),
                HttpStatusCode.OK to programResponse("root = Markdown(\"第二轮\")"),
            ),
        )

        val created = client.post("/agent/sessions") {
            header(APP_TOKEN_HEADER, account.token)
            contentType(ContentType.Application.Json)
            setBody("""{"model":"deepseek-chat","channel":"gateway"}""")
        }
        val sessionId = json.parseToJsonElement(created.bodyAsText()).jsonObject["session_id"]!!.jsonPrimitive.content

        repeat(2) { round ->
            val resp = client.post("/agent/sessions/$sessionId/messages") {
                header(APP_TOKEN_HEADER, account.token)
                contentType(ContentType.Application.Json)
                setBody("""{"content":"第${round + 1}轮"}""")
            }
            assertEquals("round ${round + 1} should pass the gate", HttpStatusCode.OK, resp.status)
            assertTrue(resp.bodyAsText().contains("\"kind\":\"done\""))
        }
        val used = transaction(Db.instance) { Accounts.selectAll().single()[Accounts.llmCallsUsed] }
        assertEquals(2, used)
    }

    @Test
    fun `client disconnect releases round gate and does not mark session error`() = testApplication {
        TestDb.init(Accounts, AgentSessions, AgentEvents, LlmCallLogs)
        val account = runBlocking { AccountService.createOrRefresh("disc@x.com", 100) }
        activateGateway()

        // MockEngine 挂起：模拟 LLM 长时间不返回（客户端等不及断开）
        val latch = CountDownLatch(1)
        val engine = MockEngine { _ ->
            latch.await(10, TimeUnit.SECONDS)
            respond("{}", HttpStatusCode.OK)
        }
        val runner = AgentRunner(
            executorFactory = AgentExecutorFactory(KtorKoogHttpClient.Factory(HttpClient(engine))),
            dispatcher = ServerToolDispatcher.default(),
        )
        val gate = AgentRoundGate()
        installAgentApp(runner, roundGate = gate)

        val created = client.post("/agent/sessions") {
            header(APP_TOKEN_HEADER, account.token)
            contentType(ContentType.Application.Json)
            setBody("""{"model":"deepseek-chat","channel":"gateway"}""")
        }
        val sessionId = json.parseToJsonElement(created.bodyAsText()).jsonObject["session_id"]!!.jsonPrimitive.content

        // 独立线程发 SSE 请求 → 等 LLM 挂起 → 客户端超时断开
        val disconnectLatch = CountDownLatch(1)
        val thread = Thread {
            runBlocking {
                try {
                    client.post("/agent/sessions/$sessionId/messages") {
                        header(APP_TOKEN_HEADER, account.token)
                        contentType(ContentType.Application.Json)
                        setBody("""{"content":"hi"}""")
                        timeout { requestTimeoutMillis = 300 }
                    }
                } catch (_: Throwable) {
                    // 客户端超时断开，预期行为
                }
                disconnectLatch.countDown()
            }
        }
        thread.start()
        // 等 MockEngine 的 latch.await 被命中（确保服务端进入 LLM 调用）
        Thread.sleep(200)
        disconnectLatch.await(5, TimeUnit.SECONDS)

        // 断开后：Koog loop 阻塞在 MockEngine 的 latch.await 上，
        // 客户端超时断开 → Ktor 取消承载协程 → withTimeoutOrNull 协作取消 →
        // finally 释放租约。轮询等待协程取消传递（需一两个 dispatch 周期）。
        val deadline = System.currentTimeMillis() + 5_000
        while (gate.activeCount() > 0 && System.currentTimeMillis() < deadline) {
            Thread.sleep(50)
        }
        assertEquals("round gate should be released after client disconnect", 0, gate.activeCount())

        // 会话不应被置为 ERROR（断线不是 LLM/服务端错误）
        val session = AgentSessionRepository.find(sessionId)
        assertTrue("session should not be ERROR after disconnect", session?.status != AgentSessionStatus.ERROR)

        // 配额不应回退（LLM 调用已发起）
        val used = transaction(Db.instance) { Accounts.selectAll().single()[Accounts.llmCallsUsed] }
        assertEquals("quota should not be reverted on disconnect", 1, used)

        // 下一轮应能通过闸
        latch.countDown() // 释放 MockEngine 让后续请求能完成
        val resp2 = client.post("/agent/sessions/$sessionId/messages") {
            header(APP_TOKEN_HEADER, account.token)
            contentType(ContentType.Application.Json)
            setBody("""{"content":"second"}""")
        }
        assertEquals(HttpStatusCode.OK, resp2.status)
    }

    @Test
    fun `round cancel without active round reports not cancelled`() = testApplication {
        TestDb.init(Accounts, AgentSessions, AgentEvents, LlmCallLogs)
        val account = runBlocking { AccountService.createOrRefresh("idle@x.com", 100) }
        installAgentApp(mockRunner())

        val resp = client.post("/agent/round/cancel") {
            header(APP_TOKEN_HEADER, account.token)
            contentType(ContentType.Application.Json)
            setBody("{}")
        }
        assertEquals(HttpStatusCode.OK, resp.status)
        val body = json.parseToJsonElement(resp.bodyAsText()).jsonObject
        assertFalse(body["cancelled"]!!.jsonPrimitive.content.toBoolean())
        assertTrue(body["released"]!!.jsonPrimitive.content.toBoolean())
    }

    @Test
    fun `round cancel requires auth`() = testApplication {
        TestDb.init(Accounts, AgentSessions, AgentEvents, LlmCallLogs)
        installAgentApp(mockRunner())

        val resp = client.post("/agent/round/cancel") {
            contentType(ContentType.Application.Json)
            setBody("{}")
        }
        assertEquals(HttpStatusCode.Unauthorized, resp.status)
    }

    @Test
    fun `round cancel cancels the lease holder job and reports release state`() = testApplication {
        TestDb.init(Accounts, AgentSessions, AgentEvents, LlmCallLogs)
        val account = runBlocking { AccountService.createOrRefresh("cancel@x.com", 100) }
        val gate = AgentRoundGate()
        installAgentApp(mockRunner(), roundGate = gate)

        // 手动占位模拟在跑轮。测试宿主的 SSE body 协程模型与生产 CIO 不同（body 异步执行），
        // 真实挂起长轮的端到端取消由 AgentRoundCancelCioTest 覆盖；此处钉端点 ↔ 闸的契约
        val roundJob = Job()
        val tokenHash = AccountService.sha256(account.token)
        val lease = requireNotNull(gate.tryAcquire(tokenHash, roundJob))

        val resp = client.post("/agent/round/cancel") {
            header(APP_TOKEN_HEADER, account.token)
            contentType(ContentType.Application.Json)
            setBody("{}")
        }
        assertEquals(HttpStatusCode.OK, resp.status)
        val body = json.parseToJsonElement(resp.bodyAsText()).jsonObject
        assertTrue(body["cancelled"]!!.jsonPrimitive.content.toBoolean())
        // 轮次自己的 finally 还没跑：不谎报 released
        assertFalse(body["released"]!!.jsonPrimitive.content.toBoolean())
        assertTrue("cancel must cancel the running round job", roundJob.isCancelled)
        assertEquals("lease is released by the round finally, not by cancel itself", 1, gate.activeCount())

        // 轮收尾释放后：重复取消幂等（cancelled=false），闸立即可再占用
        gate.release(tokenHash, lease)
        val again = client.post("/agent/round/cancel") {
            header(APP_TOKEN_HEADER, account.token)
            contentType(ContentType.Application.Json)
            setBody("{}")
        }
        val againBody = json.parseToJsonElement(again.bodyAsText()).jsonObject
        assertFalse(againBody["cancelled"]!!.jsonPrimitive.content.toBoolean())
        assertTrue(againBody["released"]!!.jsonPrimitive.content.toBoolean())
        assertNotNull(gate.tryAcquire(tokenHash, Job()))
    }

    @Test
    fun `llm failure emits error frame, marks session error and reverts quota`() = testApplication {
        TestDb.init(Accounts, AgentSessions, AgentEvents, LlmCallLogs)
        val account = runBlocking { AccountService.createOrRefresh("fail@x.com", 100) }
        activateGateway()
        installAgentApp(mockRunner(HttpStatusCode.InternalServerError to """{"error":"upstream down"}"""))

        val created = client.post("/agent/sessions") {
            header(APP_TOKEN_HEADER, account.token)
            contentType(ContentType.Application.Json)
            setBody("""{"model":"deepseek-chat","channel":"gateway"}""")
        }
        val sessionId = json.parseToJsonElement(created.bodyAsText()).jsonObject["session_id"]!!.jsonPrimitive.content
        val resp = client.post("/agent/sessions/$sessionId/messages") {
            header(APP_TOKEN_HEADER, account.token)
            contentType(ContentType.Application.Json)
            setBody("""{"content":"hi"}""")
        }
        assertEquals(HttpStatusCode.OK, resp.status) // SSE 通道 200，错误经帧传递
        assertTrue(resp.bodyAsText().contains("\"kind\":\"error\""))

        val session = runBlocking { AgentSessionRepository.find(sessionId)!! }
        assertEquals(AgentSessionStatus.ERROR, session.status)
        // 配额回退
        val used = transaction(Db.instance) { Accounts.selectAll().single()[Accounts.llmCallsUsed] }
        assertEquals(0, used)
        // Finish(error) 已落流
        val last = runBlocking { AgentEventRepository.listBySession(sessionId).last() }
        assertTrue((last.payload as AgentEventPayload.Finish).reason.startsWith("error"))
    }

    // ── GenUI 唯一化：turn-native only（2026-11-06）──────────────────────────

    /** 捕获请求体 JSON 的注册工具名集与 system prompt（messages[0]）。 */
    private fun toolNamesAndSystemPrompt(requestBody: String): Pair<Set<String>, String> {
        val root = json.parseToJsonElement(requestBody).jsonObject
        val toolNames = root["tools"]!!.jsonArray.map {
            it.jsonObject["function"]!!.jsonObject["name"]!!.jsonPrimitive.content
        }.toSet()
        val systemMessage = root["messages"]!!.jsonArray.first {
            it.jsonObject["role"]!!.jsonPrimitive.content == "system"
        }
        return toolNames to systemMessage.jsonObject["content"]!!.jsonPrimitive.content
    }

    /**
     * GenUI 唯一化（2026-11-06）：/agent 路由面恒走 OpenUI 回合原生——不再按
     * `X-GenUI-Format` 分流（旧头被忽略），不注册任何 GenUI 发卡工具
     * （render_ui/render_ui_openui/render_html 全退役），system prompt 恒为
     * turn-native 契约（「你的整个回复就是一颗 OpenUI Lang 1.0 程序」）。
     * 两轮（缺头 / 带旧头）经 RawSseStubServer 捕获 LLM 请求体钉住同一形态
     * （BYOK 指向本地假 LLM，真实 SSE 链路）。
     */
    @Test
    fun `messages always run turn-native regardless of legacy genui header`() = testApplication {
        TestDb.init(Accounts, AgentSessions, AgentEvents, LlmCallLogs)
        val account = runBlocking { AccountService.createOrRefresh("openui@x.com", 100) }
        val capturedBodies = mutableListOf<String>()
        val sseServer = RawSseStubServer { body, _ ->
            capturedBodies += body
            MockLlmSse.streamingText("// summary: 打招呼\nroot = Markdown(\"你好\")") to "text/event-stream"
        }
        try {
            val runner = AgentRunner(
                executorFactory = AgentExecutorFactory(),
                dispatcher = ServerToolDispatcher.default(),
            )
            installAgentApp(runner)

            val created = client.post("/agent/sessions") {
                header(APP_TOKEN_HEADER, account.token)
                contentType(ContentType.Application.Json)
                setBody(
                    """{"model":"test-model","channel":"byok",""" +
                        """"byok_base_url":"http://127.0.0.1:${sseServer.port}"}""",
                )
            }
            assertEquals(HttpStatusCode.OK, created.status)
            val sessionId = json.parseToJsonElement(created.bodyAsText()).jsonObject["session_id"]!!.jsonPrimitive.content

            // ── 第一轮：缺头 → 同样走 turn-native（无 A2UI 回退线）
            val noHeaderResp = client.post("/agent/sessions/$sessionId/messages") {
                header(APP_TOKEN_HEADER, account.token)
                header("X-User-Api-Key", "sk-stub")
                contentType(ContentType.Application.Json)
                setBody("""{"content":"你好"}""")
            }
            assertEquals(HttpStatusCode.OK, noHeaderResp.status)
            assertTrue(noHeaderResp.bodyAsText().contains("\"kind\":\"done\""))

            // ── 第二轮：带旧版 X-GenUI-Format: openui 头 → 被忽略，同一 turn-native 形态
            val legacyHeaderResp = client.post("/agent/sessions/$sessionId/messages") {
                header(APP_TOKEN_HEADER, account.token)
                header("X-User-Api-Key", "sk-stub")
                header("X-GenUI-Format", "openui")
                contentType(ContentType.Application.Json)
                setBody("""{"content":"在吗"}""")
            }
            assertEquals(HttpStatusCode.OK, legacyHeaderResp.status)
            assertTrue(legacyHeaderResp.bodyAsText().contains("\"kind\":\"done\""))

            assertEquals("两轮各一次 LLM 调用（合法程序零纠正回环）", 2, capturedBodies.size)
            capturedBodies.forEachIndexed { index, body ->
                val (tools, prompt) = toolNamesAndSystemPrompt(body)
                assertFalse("第 ${index + 1} 轮不得注册 render_ui", "render_ui" in tools)
                assertFalse("第 ${index + 1} 轮不得注册 render_ui_openui", "render_ui_openui" in tools)
                assertFalse("第 ${index + 1} 轮 render_html 已退役（Html 组件入树）", "render_html" in tools)
                assertTrue("第 ${index + 1} 轮其余服务端工具保留", "server_time" in tools)
                assertTrue(
                    "第 ${index + 1} 轮 system prompt 应为 turn-native 契约，实际：${prompt.take(80)}",
                    prompt.contains("你的整个回复就是一颗 OpenUI Lang 1.0 程序"),
                )
            }
        } finally {
            sseServer.close()
        }
    }
}
