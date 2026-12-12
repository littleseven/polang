package com.mamba.picme.data.remote.mcp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import com.mamba.picme.agent.core.mcp.McpException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Before

class McpOkHttpTransportTest {
    private lateinit var server: MockWebServer

    @Before fun setUp() { server = MockWebServer(); server.start() }
    @After fun tearDown() { server.shutdown() }

    @Test
    fun keepsSessionForSubsequentRequestsAndDecodesSse() = runTest {
        server.enqueue(MockResponse().setResponseCode(200)
            .setHeader("Mcp-Session-Id", "session-1")
            .setHeader("Content-Type", "text/event-stream")
            .setBody("event: message\ndata: {\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"serverInfo\":{}}}\n\n"))
        server.enqueue(MockResponse().setResponseCode(200)
            .setBody("{\"jsonrpc\":\"2.0\",\"id\":2,\"result\":{}}"))
        val transport = transport()

        transport.post(request(1, "initialize"))
        server.takeRequest()
        transport.post(request(2, "ping"))

        assertEquals("session-1", transport.sessionId)
        assertEquals("session-1", server.takeRequest().getHeader("Mcp-Session-Id"))
    }

    @Test
    fun emptyAcceptedNotificationReturnsEmptyObject() = runTest {
        server.enqueue(MockResponse().setResponseCode(202))
        val result = transport().post(request(1, "notifications/initialized"))
        assertTrue(result.isEmpty())
    }

    @Test
    fun httpErrorDoesNotLeakResponseBody() = runTest {
        server.enqueue(MockResponse().setResponseCode(401).setBody("secret-token-in-body"))

        val error = expectFailure { transport().post(request(1, "tools/list")) }

        assertEquals(401, error.code)
        assertEquals("HTTP 401", error.message)
    }

    @Test
    fun redirectsAreRejectedInsteadOfFollowingToAnotherOrigin() = runTest {
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "https://evil.test/mcp"))

        expectFailure { transport().post(request(1, "initialize")) }
        assertEquals(1, server.requestCount)
    }

    @Test
    fun oversizedBodyIsRejected() = runTest {
        server.enqueue(MockResponse().setResponseCode(200)
            .setBody("x".repeat(MAX_MCP_BODY_BYTES + 1)))

        expectFailure { transport().post(request(1, "resources/read")) }
    }

    @Test
    fun closeSendsDeleteWithOriginalSessionId() = runTest {
        server.enqueue(MockResponse().setResponseCode(200)
            .setHeader("Mcp-Session-Id", "session-close")
            .setBody("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{}}"))
        server.enqueue(MockResponse().setResponseCode(204))
        val transport = transport()
        transport.post(request(1, "initialize"))
        server.takeRequest()

        transport.close()

        assertEquals("session-close", server.takeRequest().getHeader("Mcp-Session-Id"))
        assertEquals(null, transport.sessionId)
    }

    @Test
    fun productionRejectsCleartextRemoteEndpoint() {
        assertThrows(McpException::class.java) {
            McpOkHttpTransport("http://example.com/mcp", OkHttpClient(), debug = false)
        }
    }

    private suspend fun expectFailure(call: suspend () -> Unit): McpException {
        try {
            call()
            throw AssertionError("Expected McpException")
        } catch (error: McpException) {
            return error
        }
    }

    private fun transport() = McpOkHttpTransport(server.url("/mcp").toString(), OkHttpClient(), debug = true)

    private fun request(id: Int, method: String) = buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", id)
        put("method", method)
    }
}
