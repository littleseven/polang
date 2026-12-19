package com.mamba.picme.features.chat

import com.mamba.picme.agent.core.capability.BrowserSessionCapability
import com.mamba.picme.agent.core.capability.BrowserSessionDelegate
import com.mamba.picme.agent.core.runtime.capability.CapabilityRegistry
import com.mamba.picme.domain.chat.MessagePart
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class ChatViewModelBrowserSessionTest : ChatViewModelTestBase() {

    private lateinit var delegate: BrowserSessionDelegate

    @Before
    override fun setUp() {
        super.setUp()
        val capability = mockk<BrowserSessionCapability>(relaxed = true)
        val registry = mockk<CapabilityRegistry>()
        delegate = object : BrowserSessionDelegate {
            override fun onBrowserSessionStarted(sessionId: String, url: String, title: String, frameJpegBase64: String?) = Unit
            override fun onBrowserSessionAction(
                sessionId: String,
                action: String,
                selector: String?,
                text: String?,
                url: String,
                title: String,
                frameJpegBase64: String?,
            ) = Unit
            override fun onBrowserSessionFrame(sessionId: String, url: String, title: String, frameJpegBase64: String) = Unit
            override fun onBrowserSessionClosed(sessionId: String, finalFrameJpegBase64: String?, actionCount: Int) = Unit
            override fun onBrowserSessionFailed(sessionId: String, reason: String) = Unit
        }
        every { orchestrator.getCapabilityRegistry() } returns registry
        every { registry.get("browser_session") } returns capability
        every { capability.setDelegate(any()) } answers { delegate = firstArg() }
        every { userSettingsRepository.chatCurrentSessionIdFlow } returns flowOf("")
        every { userSettingsRepository.aiAgentRemoteModelConfigsFlow } returns flowOf("")
        every { userSettingsRepository.aiAgentSelectedRemoteModelFlow } returns flowOf("")
    }

    @Test
    fun `new session does not inherit previous session browser card`() = runTest {
        val viewModel = newViewModel()
        advanceUntilIdle()
        delegate.onBrowserSessionStarted("browser-1", "https://news.baidu.com/", "百度新闻", null)
        advanceUntilIdle()
        val before = viewModel.displayMessages.first { messages ->
            messages.any { message -> message.id == "browser_live_anchor_browser-1" }
        }
        assertTrue(before.flatMap { it.parts }.filterIsInstance<MessagePart.BrowserLive>().isNotEmpty())

        viewModel.newSession()
        advanceUntilIdle()

        assertNotEquals("default", viewModel.currentSessionId.value)
        assertTrue(
            viewModel.displayMessages.value
                .flatMap { it.parts }
                .filterIsInstance<MessagePart.BrowserLive>()
                .isEmpty(),
        )

        viewModel.switchSession("default")
        advanceUntilIdle()
        val restored = viewModel.displayMessages.first { messages ->
            messages.flatMap { it.parts }
                .filterIsInstance<MessagePart.BrowserLive>()
                .any { it.sessionId == "browser-1" }
        }
        assertTrue(restored.isNotEmpty())
    }
}
