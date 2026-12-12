package com.mamba.picme.features.chat.capability

import com.mamba.picme.agent.core.inference.remote.tool.CloudAgentToolContract
import com.mamba.picme.agent.core.model.command.AgentCommand
import com.mamba.picme.agent.core.model.context.AgentAction
import com.mamba.picme.agent.core.model.context.AgentContext
import com.mamba.picme.agent.core.model.context.AgentErrorCode
import com.mamba.picme.agent.core.model.context.AgentScene
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChatRunScriptCapabilityTest {

    private val context = AgentContext(scene = AgentScene.CHAT)
    private val capability = ChatRunScriptCapability.getInstance()

    @After
    fun tearDown() {
        capability.unbindDelegate()
    }

    private fun stubDelegate(
        onRun: (String) -> String = { "RESULT:$it" },
        onHtml: (String, String?, String?) -> String = { h, s, d -> "HTML_OK:${h.length}:${s ?: ""}:${d ?: ""}" },
    ) = object : ChatRunScriptCapability.Delegate {
        override suspend fun onRunScript(code: String, traceId: String?): String = onRun(code)
        override suspend fun onDrawChart(
            type: String, title: String, labels: List<String>, values: List<Double>, unit: String?, traceId: String?
        ): String = ""
        override suspend fun onRenderHtml(html: String, summary: String?, display: String?, traceId: String?): String =
            onHtml(html, summary, display)
    }

    @Test
    fun `executeScript truncates oversized output and renderHtml delegates`() = runBlocking {
        capability.bindDelegate(stubDelegate())
        val normal = capability.execute(AgentCommand.ExecuteScript(code = "abc"), context, null).getOrNull() as AgentAction.TextReply
        assertEquals("RESULT:abc", normal.message)

        val html = capability.execute(
            AgentCommand.RenderHtml(html = "<div>hi</div>", summary = "卡片已渲染", display = "fullpage"),
            context,
            null,
        ).getOrNull() as AgentAction.TextReply
        assertEquals("HTML_OK:13:卡片已渲染:fullpage", html.message)

        val huge = "x".repeat(CloudAgentToolContract.MAX_RESULT_CHARS + 8_000)
        capability.bindDelegate(stubDelegate(onRun = { huge }))
        val truncated = (capability.execute(AgentCommand.ExecuteScript(code = "dump"), context, null).getOrNull() as AgentAction.TextReply).message
        assertEquals(CloudAgentToolContract.MAX_RESULT_CHARS + CloudAgentToolContract.TRUNCATED_SUFFIX.length, truncated.length)
        assertTrue(truncated.endsWith(CloudAgentToolContract.TRUNCATED_SUFFIX))
        assertEquals(huge.take(CloudAgentToolContract.MAX_RESULT_CHARS), truncated.dropLast(CloudAgentToolContract.TRUNCATED_SUFFIX.length))
    }

    @Test
    fun `unbound delegate and unsupported command return expected errors`() = runBlocking {
        capability.unbindDelegate()
        val unavailable = capability.execute(AgentCommand.ExecuteScript(code = "x"), context, null).getOrNull()
        assertEquals(AgentErrorCode.CAPABILITY_UNAVAILABLE, (unavailable as AgentAction.Error).errorCode)

        capability.bindDelegate(stubDelegate())
        val unsupported = capability.execute(AgentCommand.TextReply(message = "hi"), context, null).getOrNull()
        assertEquals(AgentErrorCode.METHOD_NOT_FOUND, (unsupported as AgentAction.Error).errorCode)
    }
}
