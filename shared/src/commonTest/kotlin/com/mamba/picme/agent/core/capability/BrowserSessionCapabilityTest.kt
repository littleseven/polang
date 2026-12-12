package com.mamba.picme.agent.core.capability

import com.mamba.picme.agent.core.model.command.AgentCommand
import com.mamba.picme.agent.core.model.context.AgentAction
import com.mamba.picme.agent.core.model.context.AgentContext
import com.mamba.picme.agent.core.model.context.AgentScene
import com.mamba.picme.domain.browser.BrowserActionRequest
import com.mamba.picme.domain.browser.BrowserActionResult
import com.mamba.picme.domain.browser.BrowserFrameResult
import com.mamba.picme.domain.browser.BrowserStatus
import com.mamba.picme.domain.browser.BrowserUnavailableException
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class BrowserSessionCapabilityTest {

    private class FakeTransport(var result: BrowserActionResult) : BrowserTransport {
        val calls = mutableListOf<String>()
        var lastRequest: BrowserActionRequest? = null
        var failWith: BrowserUnavailableException? = null
        override suspend fun open(url: String, wantFrame: Boolean): BrowserActionResult {
            calls += "open:$url:$wantFrame"
            failWith?.let { throw it }
            return result
        }
        override suspend fun action(request: BrowserActionRequest): BrowserActionResult {
            calls += "action:${request.sessionId}:${request.action}:${request.wantFrame}"
            lastRequest = request
            failWith?.let { throw it }
            return result
        }
        override suspend fun frame(sessionId: String): BrowserFrameResult {
            calls += "frame:$sessionId"
            failWith?.let { throw it }
            return BrowserFrameResult(status = BrowserStatus.OK, sessionId = sessionId)
        }
        override suspend fun close(sessionId: String): BrowserActionResult {
            calls += "close:$sessionId"
            failWith?.let { throw it }
            return result
        }
    }

    private class RecordingDelegate : BrowserSessionDelegate {
        val events = mutableListOf<String>()
        override fun onBrowserSessionStarted(sessionId: String, url: String, title: String, frameJpegBase64: String?) { events += "start:$sessionId" }
        override fun onBrowserSessionAction(sessionId: String, action: String, selector: String?, text: String?, url: String, title: String, frameJpegBase64: String?) { events += "act:$sessionId:$action" }
        override fun onBrowserSessionFrame(sessionId: String, url: String, title: String, frameJpegBase64: String) { events += "frame:$sessionId" }
        override fun onBrowserSessionFailed(sessionId: String, reason: String) { events += "fail:$sessionId:$reason" }
        override fun onBrowserSessionClosed(sessionId: String, finalFrameJpegBase64: String?, actionCount: Int) { events += "close:$sessionId:$actionCount" }
    }

    private val context = AgentContext(scene = AgentScene.CHAT)

    @Test
    fun `open click extract and close dispatch transport calls frame policy and delegate events`() = runTest {
        val transport = FakeTransport(
            BrowserActionResult(status = BrowserStatus.OK, sessionId = "s-1", currentUrl = "https://a.com", pageTitle = "A", frameJpegBase64 = "Zg==", actionCount = 7),
        )
        val delegate = RecordingDelegate()
        val cap = BrowserSessionCapability(transport).also { it.setDelegate(delegate) }

        assertEquals(
            listOf("browser_open", "browser_navigate", "browser_click", "browser_type", "browser_extract", "browser_screenshot", "browser_close"),
            cap.supportedCommands(),
        )

        val openAction = assertIs<AgentAction.TextReply>(cap.execute(AgentCommand.BrowserOpen(url = "https://a.com"), context, null).getOrThrow())
        assertTrue(openAction.message.contains("s-1"))

        cap.execute(AgentCommand.BrowserClick(sessionId = "s-1", targetIndex = 3), context, null)
        val req = transport.lastRequest!!
        assertEquals(3, req.targetIndex)
        assertEquals(null, req.targetText)
        assertEquals(null, req.selector)

        cap.execute(AgentCommand.BrowserExtract(sessionId = "s-1"), context, null)
        cap.execute(AgentCommand.BrowserClose(sessionId = "s-1"), context, null)

        assertEquals(
            listOf("open:https://a.com:true", "action:s-1:click:true", "action:s-1:extract:false", "close:s-1"),
            transport.calls,
        )
        assertEquals(listOf("start:s-1", "act:s-1:click", "act:s-1:extract", "close:s-1:7"), delegate.events)
    }

    @Test
    fun `session busy and engine unavailable map to structured degradation text`() = runTest {
        val busyTransport = FakeTransport(BrowserActionResult(status = BrowserStatus.SESSION_BUSY, sessionId = "s-old", reason = "active session exists"))
        val busyMsg = assertIs<AgentAction.TextReply>(
            BrowserSessionCapability(busyTransport).execute(AgentCommand.BrowserOpen(url = "https://a.com"), context, null).getOrThrow(),
        ).message
        assertTrue(busyMsg.contains("[${BrowserStatus.SESSION_BUSY}]") && busyMsg.contains("sessionId=s-old") && busyMsg.contains("browser_close"))

        val unavailableTransport = FakeTransport(BrowserActionResult(status = BrowserStatus.OK)).also {
            it.failWith = BrowserUnavailableException("no activity")
        }
        val unavailableMsg = assertIs<AgentAction.TextReply>(
            BrowserSessionCapability(unavailableTransport).execute(AgentCommand.BrowserOpen(url = "https://a.com"), context, null).getOrThrow(),
        ).message
        assertTrue(unavailableMsg.contains("[${BrowserStatus.BROWSER_UNAVAILABLE}]") && unavailableMsg.contains("no activity"))
    }
}
