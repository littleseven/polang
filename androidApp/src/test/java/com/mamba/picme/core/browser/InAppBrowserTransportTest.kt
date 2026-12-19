package com.mamba.picme.core.browser

import com.mamba.picme.domain.browser.BrowserAction
import com.mamba.picme.domain.browser.BrowserActionRequest
import com.mamba.picme.domain.browser.BrowserActionResult
import com.mamba.picme.domain.browser.BrowserFrameResult
import com.mamba.picme.domain.browser.BrowserStatus
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 传输层 → 引擎委派契约：wire 字段（`index` 而非 targetIndex）、takeover 原文透传、状态闭集透传。 */
class InAppBrowserTransportTest {

    private class FakeEngine(var result: BrowserActionResult = BrowserActionResult(status = BrowserStatus.OK)) : BrowserEngine {
        val opens = mutableListOf<Pair<String?, Boolean>>()
        val acts = mutableListOf<Pair<String, JSONObject>>()
        val frames = mutableListOf<String>()
        val closes = mutableListOf<String>()
        override suspend fun open(url: String?, wantFrame: Boolean): BrowserActionResult { opens += url to wantFrame; return result }
        override suspend fun act(sessionId: String, body: JSONObject): BrowserActionResult { acts += sessionId to body; return result }
        override suspend fun frame(sessionId: String): BrowserFrameResult {
            frames += sessionId
            return BrowserFrameResult(status = BrowserStatus.OK, sessionId = sessionId)
        }
        override suspend fun close(sessionId: String): BrowserActionResult { closes += sessionId; return result }
    }

    @Test
    fun `open delegates url and wantFrame`() = runTest {
        val engine = FakeEngine()
        InAppBrowserTransport(engine).open("https://a.com", wantFrame = true)
        assertEquals(listOf("https://a.com" to true), engine.opens)
    }

    @Test
    fun `action serializes request with index wire name and sessionId`() = runTest {
        val engine = FakeEngine()
        InAppBrowserTransport(engine).action(
            BrowserActionRequest(sessionId = "s1", action = BrowserAction.CLICK, targetIndex = 2, wantFrame = true)
        )
        val (sid, body) = engine.acts.single()
        assertEquals("s1", sid)
        assertEquals("click", body.getString("action"))
        assertTrue(body.has("index") && !body.has("targetIndex"))
        assertEquals(2, body.getInt("index"))
        assertTrue(body.getBoolean("wantFrame"))
    }

    @Test
    fun `raw action passes extra fields through with sessionId injected`() = runTest {
        val engine = FakeEngine()
        InAppBrowserTransport(engine).rawAction("s1", JSONObject().put("action", "clickAt").put("x", 5).put("y", 6))
        val (sid, body) = engine.acts.single()
        assertEquals("s1", sid)
        assertEquals("clickAt", body.getString("action"))
        assertEquals(5, body.getInt("x"))
        assertEquals("s1", body.getString("sessionId"))
    }

    @Test
    fun `frame and close delegate`() = runTest {
        val engine = FakeEngine()
        val transport = InAppBrowserTransport(engine)
        transport.frame("s1")
        transport.close("s1")
        assertEquals(listOf("s1"), engine.frames)
        assertEquals(listOf("s1"), engine.closes)
    }

    @Test
    fun `engine statuses pass through untouched`() = runTest {
        val engine = FakeEngine(BrowserActionResult(status = BrowserStatus.SESSION_BUSY, sessionId = "old", errorCode = "session_busy"))
        val result = InAppBrowserTransport(engine).open("https://a.com", wantFrame = false)
        assertEquals(BrowserStatus.SESSION_BUSY, result.status)
        assertEquals("old", result.sessionId)
    }
}
