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

    @Test
    fun `execute returns TextReply with delegate result`() = runBlocking {
        capability.bindDelegate(object : ChatRunScriptCapability.Delegate {
            override suspend fun onRunScript(code: String, traceId: String?): String = "RESULT:$code"
            override suspend fun onDrawChart(
                type: String,
                title: String,
                labels: List<String>,
                values: List<Double>,
                unit: String?,
                traceId: String?
            ): String = ""
            override suspend fun onRenderHtml(html: String, summary: String?, display: String?, traceId: String?): String = ""
        })
        val result = capability.execute(
            AgentCommand.ExecuteScript(code = "abc"),
            context,
            null,
        ).getOrNull()
        assertTrue("expected TextReply, got $result", result is AgentAction.TextReply)
        assertEquals("RESULT:abc", (result as AgentAction.TextReply).message)
    }

    @Test
    fun `oversized script result is truncated to the cloud contract ceiling`() = runBlocking {
        // 一万张库 + 脚本 return 整库 id 数组的场景：observation 必须封顶，与云端同口径
        val huge = "x".repeat(CloudAgentToolContract.MAX_RESULT_CHARS + 8_000)
        capability.bindDelegate(object : ChatRunScriptCapability.Delegate {
            override suspend fun onRunScript(code: String, traceId: String?): String = huge
            override suspend fun onDrawChart(
                type: String,
                title: String,
                labels: List<String>,
                values: List<Double>,
                unit: String?,
                traceId: String?
            ): String = ""
            override suspend fun onRenderHtml(html: String, summary: String?, display: String?, traceId: String?): String = ""
        })
        val result = capability.execute(
            AgentCommand.ExecuteScript(code = "dump"),
            context,
            null,
        ).getOrNull()
        val message = (result as AgentAction.TextReply).message
        assertEquals(CloudAgentToolContract.MAX_RESULT_CHARS + CloudAgentToolContract.TRUNCATED_SUFFIX.length, message.length)
        assertTrue(message.endsWith(CloudAgentToolContract.TRUNCATED_SUFFIX))
        assertEquals(
            huge.take(CloudAgentToolContract.MAX_RESULT_CHARS),
            message.dropLast(CloudAgentToolContract.TRUNCATED_SUFFIX.length),
        )
    }

    @Test
    fun `execute reports unavailable when no delegate`() = runBlocking {
        capability.unbindDelegate()
        val result = capability.execute(
            AgentCommand.ExecuteScript(code = "x"),
            context,
            null,
        ).getOrNull()
        assertTrue("expected Error, got $result", result is AgentAction.Error)
        assertEquals(
            AgentErrorCode.CAPABILITY_UNAVAILABLE,
            (result as AgentAction.Error).errorCode,
        )
    }

    @Test
    fun `render_html command delegates to onRenderHtml`() = runBlocking {
        capability.bindDelegate(object : ChatRunScriptCapability.Delegate {
            override suspend fun onRunScript(code: String, traceId: String?): String = ""
            override suspend fun onDrawChart(
                type: String,
                title: String,
                labels: List<String>,
                values: List<Double>,
                unit: String?,
                traceId: String?
            ): String = ""
            override suspend fun onRenderHtml(
                html: String,
                summary: String?,
                display: String?,
                traceId: String?
            ): String = "HTML_OK:${html.length}:${summary ?: ""}:${display ?: ""}"
        })
        val result = capability.execute(
            AgentCommand.RenderHtml(html = "<div>hi</div>", summary = "卡片已渲染", display = "fullpage"),
            context,
            null,
        ).getOrNull()
        assertTrue("expected TextReply, got $result", result is AgentAction.TextReply)
        assertEquals("HTML_OK:13:卡片已渲染:fullpage", (result as AgentAction.TextReply).message)
    }

    @Test
    fun `unsupported command reports method not found`() = runBlocking {
        capability.bindDelegate(object : ChatRunScriptCapability.Delegate {
            override suspend fun onRunScript(code: String, traceId: String?): String = ""
            override suspend fun onDrawChart(
                type: String,
                title: String,
                labels: List<String>,
                values: List<Double>,
                unit: String?,
                traceId: String?
            ): String = ""
            override suspend fun onRenderHtml(html: String, summary: String?, display: String?, traceId: String?): String = ""
        })
        val result = capability.execute(
            AgentCommand.TextReply(message = "hi"),
            context,
            null,
        ).getOrNull()
        assertTrue(result is AgentAction.Error)
        assertEquals(
            AgentErrorCode.METHOD_NOT_FOUND,
            (result as AgentAction.Error).errorCode,
        )
    }
}
