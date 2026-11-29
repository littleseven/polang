package com.mamba.picme.data.remote.picme

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * 401 → [ClaudeUnauthorizedException] 契约：ChatViewModel 依赖该类型区分「token 失效需重新登录」
 * 与一般网络/服务错误（2026-11-09 工程师模式 401 裸报「推理出错」修复）。
 * 其余非 2xx 保持 RuntimeException，不误触发登录引导。
 */
class ClaudeChatClientUnauthorizedTest {

    private lateinit var server: MockWebServer
    private lateinit var client: ClaudeChatClient

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        client = ClaudeChatClient(server.url("/").toString().removeSuffix("/"))
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `chat 401 maps to ClaudeUnauthorizedException`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401).setBody("{\"error\":\"unauthorized\"}"))

        val result = client.chat("pl-dead-token", "hi") { }

        assertTrue(result.exceptionOrNull() is ClaudeUnauthorizedException)
    }

    @Test
    fun `deliver 401 maps to ClaudeUnauthorizedException`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401).setBody("{\"error\":\"unauthorized\"}"))

        val result = client.deliver("pl-dead-token", "aaaa1111bbbb")

        assertTrue(result.exceptionOrNull() is ClaudeUnauthorizedException)
    }

    @Test
    fun `postToolResult 401 maps to ClaudeUnauthorizedException`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401).setBody("{\"error\":\"unauthorized\"}"))

        val result = client.postToolResult("pl-dead-token", "req-1", JSONObject())

        assertTrue(result.exceptionOrNull() is ClaudeUnauthorizedException)
    }

    @Test
    fun `chat other non-2xx stays plain RuntimeException`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(500).setBody("boom"))

        val result = client.chat("pl-alive-token", "hi") { }

        val e = result.exceptionOrNull()
        assertTrue(e is RuntimeException && e !is ClaudeUnauthorizedException)
    }
}
