package com.mamba.picme.server.agent.hybrid

import com.mamba.picme.domain.chat.hybrid.CheckpointMessage
import com.mamba.picme.domain.chat.hybrid.CheckpointRole
import com.mamba.picme.domain.chat.hybrid.HandoffCheckpoint
import com.mamba.picme.domain.chat.hybrid.HandoffCheckpointCodec
import com.mamba.picme.domain.chat.hybrid.TurnBudget
import com.mamba.picme.server.agent.AgentChannelKind
import com.mamba.picme.server.agent.AgentEvents
import com.mamba.picme.server.agent.AgentSessionRepository
import com.mamba.picme.server.agent.AgentSessionStatus
import com.mamba.picme.server.agent.AgentSessions
import com.mamba.picme.server.auth.APP_TOKEN_HEADER
import com.mamba.picme.server.auth.AccountService
import com.mamba.picme.server.db.Accounts
import com.mamba.picme.server.routes.TokenHashKey
import com.mamba.picme.server.util.TestDb
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * HYBRID 控制面协议面端到端：鉴权复刻 Application.module 最小行为（token → TokenHashKey）。
 */
class HybridControlRoutesTest {

    private val json = Json { ignoreUnknownKeys = true }

    private fun cp(sessionId: String, turnId: String) = HandoffCheckpoint(
        sessionId = sessionId, turnId = turnId, nextEpoch = 2, stepIndex = 1,
        modelMessages = listOf(CheckpointMessage(CheckpointRole.USER, "找照片")),
        lastCommittedEventSeq = 1, completedToolCallIds = emptyList(),
        budget = TurnBudget(24, 1, 600_000, 0), openUiCorrectionsUsed = 0,
    )

    private data class Fixture(val token: String, val sessionId: String)

    private suspend fun fixture(): Fixture {
        TestDb.init(Accounts, AgentSessions, AgentEvents)
        val account = AccountService.createOrRefresh("hybrid@x.com", 100)
        val session = AgentSessionRepository.create(AccountService.sha256(account.token), AgentChannelKind.GATEWAY, "", "")
        return Fixture(account.token, session.id)
    }

    private fun io.ktor.server.application.Application.installHarness(clock: () -> Long) {
        install(ContentNegotiation) { json() }
        intercept(ApplicationCallPipeline.Plugins) {
            call.request.headers[APP_TOKEN_HEADER]
                ?.let { AccountService.sha256(it) }
                ?.let { call.attributes.put(TokenHashKey, it) }
        }
        routing { hybridControlRoute(HybridLeaseRegistry(clock)) }
    }

    private suspend fun io.ktor.client.statement.HttpResponse.lease(): kotlinx.serialization.json.JsonObject =
        json.parseToJsonElement(bodyAsText()).jsonObject["lease"]!!.jsonObject

    @Test
    fun `lease lifecycle open get handoff abort ready close`() = testApplication {
        val f = runBlocking { fixture() }
        application { installHarness { 1_000L } }
        val turn = """"turn_id":"t1""""

        val opened = client.post("/agent/sessions/${f.sessionId}/lease") {
            header(APP_TOKEN_HEADER, f.token); contentType(ContentType.Application.Json); setBody("{$turn,\"owner\":\"local\"}")
        }
        assertEquals(HttpStatusCode.OK, opened.status)
        val openedBody = opened.lease()
        assertEquals(1L, openedBody["epoch"]!!.jsonPrimitive.content.toLong())
        assertEquals("active", openedBody["state"]!!.jsonPrimitive.content)

        val got = client.get("/agent/sessions/${f.sessionId}/lease?turn_id=t1") { header(APP_TOKEN_HEADER, f.token) }
        assertEquals(HttpStatusCode.OK, got.status)
        val events = json.parseToJsonElement(got.bodyAsText()).jsonObject["events"]!!.jsonArray
        assertEquals("lease_opened", events.single().jsonObject["type"]!!.jsonPrimitive.content)

        val checkpoint = cp(f.sessionId, "t1")
        val handoffBody = """{$turn,"target":"cloud","reason":"ESCALATE_COMPLEXITY","checkpoint":${HandoffCheckpointCodec.encode(checkpoint)}}"""
        val handoff = client.post("/agent/sessions/${f.sessionId}/handoff") {
            header(APP_TOKEN_HEADER, f.token); contentType(ContentType.Application.Json); setBody(handoffBody)
        }
        assertEquals(HttpStatusCode.OK, handoff.status)
        val hb = json.parseToJsonElement(handoff.bodyAsText()).jsonObject
        val handoffId = hb["handoff_id"]!!.jsonPrimitive.content
        assertEquals("transferring", hb["lease"]!!.jsonObject["state"]!!.jsonPrimitive.content)

        val aborted = client.post("/agent/handoffs/$handoffId/abort") {
            header(APP_TOKEN_HEADER, f.token); contentType(ContentType.Application.Json); setBody("""{"reason":"FAILURE"}""")
        }
        assertEquals(HttpStatusCode.OK, aborted.status)
        assertEquals("local", aborted.lease()["owner"]!!.jsonPrimitive.content)

        val again = client.post("/agent/sessions/${f.sessionId}/handoff") {
            header(APP_TOKEN_HEADER, f.token); contentType(ContentType.Application.Json); setBody(handoffBody)
        }
        val againBody = json.parseToJsonElement(again.bodyAsText()).jsonObject
        val againId = againBody["handoff_id"]!!.jsonPrimitive.content
        val hash = againBody["checkpoint_hash"]!!.jsonPrimitive.content
        val ready = client.post("/agent/handoffs/$againId/ready") {
            header(APP_TOKEN_HEADER, f.token); contentType(ContentType.Application.Json); setBody("""{"checkpoint_hash":"$hash"}""")
        }
        assertEquals(HttpStatusCode.OK, ready.status)
        assertEquals("cloud", ready.lease()["owner"]!!.jsonPrimitive.content)

        val stale = client.post("/agent/sessions/${f.sessionId}/lease/close") {
            header(APP_TOKEN_HEADER, f.token); contentType(ContentType.Application.Json); setBody("""{$turn,"owner":"local","epoch":1}""")
        }
        assertEquals(HttpStatusCode.Conflict, stale.status)
        assertTrue(stale.bodyAsText().contains("stale_epoch"))

        val closed = client.post("/agent/sessions/${f.sessionId}/lease/close") {
            header(APP_TOKEN_HEADER, f.token); contentType(ContentType.Application.Json)
            setBody("""{$turn,"owner":"cloud","epoch":2,"reason":"finished"}""")
        }
        assertEquals(HttpStatusCode.OK, closed.status)
        assertEquals("closed", closed.lease()["state"]!!.jsonPrimitive.content)
    }

    @Test
    fun `malformed and invalid requests map to stable codes`() = testApplication {
        val f = runBlocking { fixture() }
        application { installHarness { 1_000L } }

        val noOwner = client.post("/agent/sessions/${f.sessionId}/lease") {
            header(APP_TOKEN_HEADER, f.token); contentType(ContentType.Application.Json); setBody("""{"turn_id":"t1"}""")
        }
        assertEquals(HttpStatusCode.BadRequest, noOwner.status)

        val badOwner = client.post("/agent/sessions/${f.sessionId}/lease") {
            header(APP_TOKEN_HEADER, f.token); contentType(ContentType.Application.Json); setBody("""{"turn_id":"t1","owner":"device"}""")
        }
        assertTrue(badOwner.bodyAsText().contains("invalid_owner"))

        client.post("/agent/sessions/${f.sessionId}/lease") {
            header(APP_TOKEN_HEADER, f.token); contentType(ContentType.Application.Json); setBody("""{"turn_id":"t1","owner":"local"}""")
        }
        val dup = client.post("/agent/sessions/${f.sessionId}/lease") {
            header(APP_TOKEN_HEADER, f.token); contentType(ContentType.Application.Json); setBody("""{"turn_id":"t1","owner":"local"}""")
        }
        assertEquals(HttpStatusCode.Conflict, dup.status)
        assertTrue(dup.bodyAsText().contains("turn_already_open"))

        val malformed = client.post("/agent/sessions/${f.sessionId}/handoff") {
            header(APP_TOKEN_HEADER, f.token); contentType(ContentType.Application.Json)
            setBody("""{"turn_id":"t1","target":"cloud","reason":"USER_REQUEST","checkpoint":{"protocolVersion":1,"sessionId":"x"}}""")
        }
        assertEquals(HttpStatusCode.BadRequest, malformed.status)
        assertTrue(malformed.bodyAsText().contains("checkpoint_malformed"))

        val wrongEpoch = client.post("/agent/sessions/${f.sessionId}/handoff") {
            header(APP_TOKEN_HEADER, f.token); contentType(ContentType.Application.Json)
            setBody("""{"turn_id":"t1","target":"cloud","reason":"USER_REQUEST","checkpoint":${HandoffCheckpointCodec.encode(cp(f.sessionId, "t1").copy(nextEpoch = 5))}}""")
        }
        assertEquals(HttpStatusCode.Conflict, wrongEpoch.status)
        assertTrue(wrongEpoch.bodyAsText().contains("checkpoint_invalid"))
        assertTrue(wrongEpoch.bodyAsText().contains("epoch_mismatch"))

        val projected = client.post("/agent/sessions/${f.sessionId}/handoff") {
            header(APP_TOKEN_HEADER, f.token); contentType(ContentType.Application.Json)
            setBody("""{"turn_id":"t1","target":"cloud","reason":"USER_REQUEST","checkpoint":${HandoffCheckpointCodec.encode(cp(f.sessionId, "t1").copy(modelMessages = listOf(CheckpointMessage(CheckpointRole.USER, "content://media/7"))))}}""")
        }
        assertEquals(HttpStatusCode.Conflict, projected.status)
        assertTrue(projected.bodyAsText().contains("projection_rejected"))
    }

    @Test
    fun `ownership and terminal session semantics`() = testApplication {
        val f = runBlocking { fixture() }
        application { installHarness { 1_000L } }

        val missing = client.post("/agent/sessions/${f.sessionId}/lease") { contentType(ContentType.Application.Json); setBody("""{"turn_id":"t1","owner":"local"}""") }
        assertEquals(HttpStatusCode.Unauthorized, missing.status)

        val stranger = runBlocking { AccountService.createOrRefresh("stranger@x.com", 100) }
        val foreign = client.get("/agent/sessions/${f.sessionId}/lease?turn_id=t1") { header(APP_TOKEN_HEADER, stranger.token) }
        assertEquals(HttpStatusCode.NotFound, foreign.status)
        assertTrue(foreign.bodyAsText().contains("session_not_found"))

        val ghost = client.get("/agent/sessions/${f.sessionId}/lease?turn_id=t1") { header(APP_TOKEN_HEADER, f.token) }
        assertEquals(HttpStatusCode.NotFound, ghost.status)
        assertTrue(ghost.bodyAsText().contains("lease_not_found"))

        runBlocking { AgentSessionRepository.updateStatus(f.sessionId, AgentSessionStatus.ERROR) }
        val terminal = client.post("/agent/sessions/${f.sessionId}/lease") {
            header(APP_TOKEN_HEADER, f.token); contentType(ContentType.Application.Json); setBody("""{"turn_id":"t1","owner":"local"}""")
        }
        assertEquals(HttpStatusCode.Conflict, terminal.status)
        assertTrue(terminal.bodyAsText().contains("session_terminal"))
    }
}
