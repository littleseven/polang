package com.mamba.picme.server.agent.hybrid

import ai.koog.http.client.ktor.KtorKoogHttpClient
import com.mamba.picme.domain.chat.hybrid.CheckpointMessage
import com.mamba.picme.domain.chat.hybrid.CheckpointRole
import com.mamba.picme.domain.chat.hybrid.CheckpointToolCall
import com.mamba.picme.domain.chat.hybrid.HandoffCheckpoint
import com.mamba.picme.domain.chat.hybrid.HandoffCheckpointCodec
import com.mamba.picme.domain.chat.hybrid.TurnBudget
import com.mamba.picme.server.agent.AgentBridgeRegistry
import com.mamba.picme.server.agent.AgentChannelKind
import com.mamba.picme.server.agent.AgentEventRepository
import com.mamba.picme.server.agent.AgentEventRole
import com.mamba.picme.server.agent.AgentEvents
import com.mamba.picme.server.agent.AgentEventType
import com.mamba.picme.server.agent.AgentExecutorFactory
import com.mamba.picme.server.agent.AgentRunner
import com.mamba.picme.server.agent.AgentSessionRepository
import com.mamba.picme.server.agent.AgentSessions
import com.mamba.picme.server.agent.ServerToolDispatcher
import com.mamba.picme.server.auth.APP_TOKEN_HEADER
import com.mamba.picme.server.auth.AccountService
import com.mamba.picme.server.db.Accounts
import com.mamba.picme.server.llm.AuthStyle
import com.mamba.picme.server.llm.ChannelConfig
import com.mamba.picme.server.llm.ChannelRegistry
import com.mamba.picme.server.routes.TokenHashKey
import com.mamba.picme.server.util.TestDb
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.content.OutgoingContent
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.ApplicationCallPipeline
import io.ktor.server.application.call
import io.ktor.server.application.install
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/**
 * HYBRID 云端段续跑端到端（spec §11.3）：open lease → handoff（Local→Cloud）→ start（SSE），
 * 断言种子落流进入 LLM 提示、帧 runId = turnId:epoch、服务端自关租约。
 */
class HybridStartRoutesTest {

    private val json = Json { ignoreUnknownKeys = true }

    @After
    fun tearDown() {
        ChannelRegistry.setActiveForTesting(null)
    }

    @Test
    fun `start seeds checkpoint, continues on cloud and closes lease`() = testApplication {
        TestDb.init(Accounts, AgentSessions, AgentEvents)
        val account = runBlocking { AccountService.createOrRefresh("hstart@x.com", 100) }
        ChannelRegistry.setActiveForTesting(
            ChannelConfig(1, "TestChan", "direct", "http://up.example/chat", AuthStyle.BEARER, "tok-abc", emptyMap(), "glm-5.2"),
        )
        val sessionId = runBlocking {
            AgentSessionRepository.create(AccountService.sha256(account.token), AgentChannelKind.GATEWAY, "", "").id
        }
        val captured = CopyOnWriteArrayList<String>()
        val engine = MockEngine { request ->
            captured += (request.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()
            respond(
                """{"id":"c1","object":"chat.completion","created":0,"model":"glm-5.2","choices":[{"index":0,"finish_reason":"stop","message":{"role":"assistant","content":"root = Markdown(\"云端续跑完成\")"}}],"usage":{"prompt_tokens":10,"completion_tokens":5,"total_tokens":15}}""",
                HttpStatusCode.OK,
                headersOf("Content-Type", "application/json"),
            )
        }
        val registry = HybridLeaseRegistry { 1_000L }
        application {
            install(ContentNegotiation) { json() }
            intercept(ApplicationCallPipeline.Plugins) {
                call.request.headers[APP_TOKEN_HEADER]
                    ?.let { AccountService.sha256(it) }
                    ?.let { call.attributes.put(TokenHashKey, it) }
            }
            routing {
                hybridControlRoute(registry)
                hybridTurnRoute(
                    registry,
                    AgentRunner(AgentExecutorFactory(KtorKoogHttpClient.Factory(HttpClient(engine))), ServerToolDispatcher.default()),
                    AgentBridgeRegistry(),
                )
            }
        }

        val opened = client.post("/agent/sessions/$sessionId/lease") {
            header(APP_TOKEN_HEADER, account.token); contentType(ContentType.Application.Json); setBody("""{"turn_id":"t1","owner":"local"}""")
        }
        assertEquals(HttpStatusCode.OK, opened.status)

        val checkpoint = HandoffCheckpoint(
            sessionId = sessionId, turnId = "t1", nextEpoch = 2, stepIndex = 3,
            modelMessages = listOf(
                CheckpointMessage(CheckpointRole.USER, "找照片"),
                CheckpointMessage(CheckpointRole.ASSISTANT, "", toolCalls = listOf(CheckpointToolCall("c1", "search_media", "{}"))),
                CheckpointMessage(CheckpointRole.TOOL, "找到 42 张", toolCallId = "c1"),
            ),
            lastCommittedEventSeq = 0, completedToolCallIds = listOf("c1"),
            budget = TurnBudget(24, 3, 600_000, 1_000), openUiCorrectionsUsed = 0,
        )
        val handoff = client.post("/agent/sessions/$sessionId/handoff") {
            header(APP_TOKEN_HEADER, account.token); contentType(ContentType.Application.Json)
            setBody("""{"turn_id":"t1","target":"cloud","reason":"ESCALATE_COMPLEXITY","checkpoint":${HandoffCheckpointCodec.encode(checkpoint)}}""")
        }
        assertEquals(HttpStatusCode.OK, handoff.status)
        val handoffId = json.parseToJsonElement(handoff.bodyAsText()).jsonObject["handoff_id"]!!.jsonPrimitive.content

        val started = client.post("/agent/handoffs/$handoffId/start") {
            header(APP_TOKEN_HEADER, account.token); contentType(ContentType.Application.Json); setBody("{}")
        }
        assertEquals(HttpStatusCode.OK, started.status)
        val stream = started.bodyAsText()
        assertTrue("runId must carry turnId:epoch, got: $stream", stream.contains("t1:2"))
        assertTrue("cloud segment must finish, got: $stream", stream.contains("RUN_FINISHED"))

        // 种子落流进入 LLM 提示：用户消息 + 工具 observation + 续跑输入
        assertTrue(captured.isNotEmpty())
        val prompt = captured.first()
        assertTrue(prompt.contains("找照片"))
        assertTrue(prompt.contains("找到 42 张"))
        // 检查点含端侧工具结果 → 续跑输入要求云端复用、不重取（场景「本地检索 → 云端规划出卡」）
        assertTrue("expected reuse instruction in prompt", prompt.contains(HYBRID_CONTINUATION_NOTE_WITH_RESULTS))

        // 服务端自关租约：Owner=CLOUD、epoch=2、CLOSED，事件史含 handoff_committed
        val lease = client.get("/agent/sessions/$sessionId/lease?turn_id=t1") { header(APP_TOKEN_HEADER, account.token) }
        assertEquals(HttpStatusCode.OK, lease.status)
        val leaseBody = json.parseToJsonElement(lease.bodyAsText()).jsonObject
        val l = leaseBody["lease"]!!.jsonObject
        assertEquals("cloud", l["owner"]!!.jsonPrimitive.content)
        assertEquals("2", l["epoch"]!!.jsonPrimitive.content)
        assertEquals("closed", l["state"]!!.jsonPrimitive.content)
        assertTrue(leaseBody["events"]!!.jsonArray.any { it.jsonObject["type"]!!.jsonPrimitive.content == "handoff_committed" })

        val events = runBlocking { AgentEventRepository.listBySession(sessionId) }
        assertTrue(events.any { it.role == AgentEventRole.USER && it.type == AgentEventType.MESSAGE && (it.payload as? com.mamba.picme.server.agent.AgentEventPayload.Message)?.content == "找照片" })
        assertTrue(events.any { it.type == AgentEventType.ACTION })
        assertTrue(events.any { it.type == AgentEventType.OBSERVATION })
    }

    @Test
    fun `start on unknown handoff or without pending transfer returns 404`() = testApplication {
        TestDb.init(Accounts, AgentSessions, AgentEvents)
        val account = runBlocking { AccountService.createOrRefresh("h404@x.com", 100) }
        val sessionId = runBlocking {
            AgentSessionRepository.create(AccountService.sha256(account.token), AgentChannelKind.GATEWAY, "", "").id
        }
        val registry = HybridLeaseRegistry { 1_000L }
        application {
            install(ContentNegotiation) { json() }
            intercept(ApplicationCallPipeline.Plugins) {
                call.request.headers[APP_TOKEN_HEADER]
                    ?.let { AccountService.sha256(it) }
                    ?.let { call.attributes.put(TokenHashKey, it) }
            }
            routing {
                hybridControlRoute(registry)
                hybridTurnRoute(
                    registry,
                    AgentRunner(AgentExecutorFactory(KtorKoogHttpClient.Factory(HttpClient(MockEngine { respond("{}", HttpStatusCode.OK) }))), ServerToolDispatcher.default()),
                    AgentBridgeRegistry(),
                )
            }
        }
        val resp = client.post("/agent/handoffs/ho-ghost/start") {
            header(APP_TOKEN_HEADER, account.token); contentType(ContentType.Application.Json); setBody("{}")
        }
        assertEquals(HttpStatusCode.NotFound, resp.status)
        assertTrue(resp.bodyAsText().contains("handoff_not_found"))
    }
}
