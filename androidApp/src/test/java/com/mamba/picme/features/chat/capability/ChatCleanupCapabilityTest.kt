package com.mamba.picme.features.chat.capability

import com.mamba.picme.agent.core.model.command.AgentCommand
import com.mamba.picme.agent.core.model.context.AgentAction
import com.mamba.picme.agent.core.model.context.AgentContext
import com.mamba.picme.agent.core.model.context.AgentErrorCode
import com.mamba.picme.agent.core.model.context.AgentScene
import com.mamba.picme.domain.cleanup.CleanupToolResult
import com.mamba.picme.domain.cleanup.ChatCleanupGateway
import java.util.concurrent.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** AI 清理 Capability：三条命令路由到执行面并透传参数；Reply / Failure / 异常 / 取消的映射（纯 JVM，执行面用替身）。 */
class ChatCleanupCapabilityTest {

    /** 执行面替身：记录调用，返回预设结论或抛预设异常。 */
    private class FakeGateway : ChatCleanupGateway {
        val prepareSessions = mutableListOf<String>()
        val executePlanIds = mutableListOf<String>()
        val executeSessions = mutableListOf<String?>()
        var storyCalls = 0
            private set
        var reply: CleanupToolResult = CleanupToolResult.Reply("ok")
        var failure: Exception? = null

        override suspend fun prepare(sessionId: String): CleanupToolResult = respond().also { prepareSessions += sessionId }

        override suspend fun execute(planId: String, sessionId: String?): CleanupToolResult =
            respond().also {
                executePlanIds += planId
                executeSessions += sessionId
            }


        override suspend fun storageStory(): CleanupToolResult = respond().also { storyCalls++ }

        private fun respond(): CleanupToolResult {
            failure?.let { error -> throw error }
            return reply
        }
    }

    private val context = AgentContext(scene = AgentScene.CHAT, memorySessionId = "s1")

    @Test
    fun `prepare 路由到执行面并透传会话 id，Reply 映射 TextReply`() = runTest {
        val gateway = FakeGateway().apply { reply = CleanupToolResult.Reply("清理方案已生成") }
        val capability = ChatCleanupCapability(gateway)

        val action = capability.execute(AgentCommand.PrepareCleanupPlan(commandId = 7), context, null).getOrThrow()

        assertEquals(listOf("s1"), gateway.prepareSessions)
        assertTrue(gateway.executePlanIds.isEmpty())
        assertEquals(0, gateway.storyCalls)
        assertEquals(AgentAction.TextReply(commandId = 7, message = "清理方案已生成"), action)
    }

    @Test
    fun `execute 路由到执行面并透传 planId 与会话 id`() = runTest {
        val gateway = FakeGateway().apply { reply = CleanupToolResult.Reply("已开始执行清理方案") }
        val capability = ChatCleanupCapability(gateway)

        val action = capability.execute(AgentCommand.ExecuteCleanupPlan(commandId = 8, planId = "p-42"), context, null).getOrThrow()

        assertEquals(listOf("p-42"), gateway.executePlanIds)
        assertEquals(listOf("s1"), gateway.executeSessions)
        assertTrue(gateway.prepareSessions.isEmpty())
        assertEquals(0, gateway.storyCalls)
        assertEquals(AgentAction.TextReply(commandId = 8, message = "已开始执行清理方案"), action)
    }

    @Test
    fun `get_storage_story 路由到执行面`() = runTest {
        val gateway = FakeGateway().apply { reply = CleanupToolResult.Reply("存储概况") }
        val capability = ChatCleanupCapability(gateway)

        val action = capability.execute(AgentCommand.GetStorageStory(commandId = 9), context, null).getOrThrow()

        assertEquals(1, gateway.storyCalls)
        assertTrue(gateway.prepareSessions.isEmpty())
        assertTrue(gateway.executePlanIds.isEmpty())
        assertEquals(AgentAction.TextReply(commandId = 9, message = "存储概况"), action)
    }

    @Test
    fun `Failure 映射为 INTERNAL_ERROR`() = runTest {
        val gateway = FakeGateway().apply { reply = CleanupToolResult.Failure("db closed") }
        val capability = ChatCleanupCapability(gateway)

        val action = capability.execute(AgentCommand.ExecuteCleanupPlan(commandId = 3, planId = "p"), context, null).getOrThrow()

        assertEquals(AgentAction.Error(commandId = 3, errorCode = AgentErrorCode.INTERNAL_ERROR, message = "db closed"), action)
    }

    @Test
    fun `不支持的命令回 METHOD_NOT_FOUND 且不触达执行面`() = runTest {
        val gateway = FakeGateway()
        val capability = ChatCleanupCapability(gateway)
        val command = AgentCommand.RecallMemory(query = "x")

        val action = capability.execute(command, context, null).getOrThrow()

        val error = action as AgentAction.Error
        assertEquals(AgentErrorCode.METHOD_NOT_FOUND, error.errorCode)
        assertEquals(command.commandId, error.commandId)
        assertTrue(gateway.prepareSessions.isEmpty())
        assertTrue(gateway.executePlanIds.isEmpty())
        assertEquals(0, gateway.storyCalls)
    }

    @Test
    fun `执行面抛异常映射 INTERNAL_ERROR`() = runTest {
        val gateway = FakeGateway().apply { failure = IllegalStateException("boom") }
        val capability = ChatCleanupCapability(gateway)
        val command = AgentCommand.PrepareCleanupPlan(commandId = 1)

        val action = capability.execute(command, context, null).getOrThrow()

        val error = action as AgentAction.Error
        assertEquals(command.commandId, error.commandId)
        assertEquals(AgentErrorCode.INTERNAL_ERROR, error.errorCode)
        // 只带异常类名：原始 message 可能含媒体 uri（[PRIVACY]），不进 LLM 上下文
        assertTrue(error.message.contains("IllegalStateException"))
        assertFalse(error.message.contains("boom"))
    }

    @Test
    fun `执行面异常的原始 message 不进 Error`() = runTest {
        val gateway = FakeGateway().apply { failure = SecurityException("content://media/external/photo/42") }
        val capability = ChatCleanupCapability(gateway)
        val command = AgentCommand.GetStorageStory(commandId = 5)

        val action = capability.execute(command, context, null).getOrThrow()

        val error = action as AgentAction.Error
        assertEquals(AgentErrorCode.INTERNAL_ERROR, error.errorCode)
        assertFalse("不得带原始 message：${error.message}", error.message.contains("content://"))
        assertTrue(error.message.contains("SecurityException"))
    }

    @Test
    fun `CancellationException 原样上抛`() = runTest {
        val cancellation = CancellationException("cancelled")
        val gateway = FakeGateway().apply { failure = cancellation }
        val capability = ChatCleanupCapability(gateway)

        val thrown = runCatching { capability.execute(AgentCommand.PrepareCleanupPlan(), context, null) }.exceptionOrNull()

        assertTrue("取消必须原样穿透，不能被包成 Error", thrown === cancellation)
    }
}
