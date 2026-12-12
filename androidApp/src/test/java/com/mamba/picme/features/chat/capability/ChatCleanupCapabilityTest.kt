package com.mamba.picme.features.chat.capability

import com.mamba.picme.agent.core.model.command.AgentCommand
import com.mamba.picme.agent.core.model.context.AgentAction
import com.mamba.picme.agent.core.model.context.AgentContext
import com.mamba.picme.agent.core.model.context.AgentErrorCode
import com.mamba.picme.agent.core.model.context.AgentScene
import com.mamba.picme.domain.cleanup.ChatCleanupGateway
import com.mamba.picme.domain.cleanup.CleanupToolResult
import java.util.concurrent.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatCleanupCapabilityTest {

    private class FakeGateway : ChatCleanupGateway {
        val prepareSessions = mutableListOf<String>()
        val executePlanIds = mutableListOf<String>()
        val executeSessions = mutableListOf<String?>()
        var storyCalls = 0
            private set
        var reply: CleanupToolResult = CleanupToolResult.Reply("ok")
        var failure: Exception? = null

        override suspend fun prepare(sessionId: String): CleanupToolResult = respond().also { prepareSessions += sessionId }
        override suspend fun execute(planId: String, sessionId: String?): CleanupToolResult = respond().also {
            executePlanIds += planId
            executeSessions += sessionId
        }
        override suspend fun storageStory(): CleanupToolResult = respond().also { storyCalls++ }

        private fun respond(): CleanupToolResult {
            failure?.let { throw it }
            return reply
        }
    }

    private val context = AgentContext(scene = AgentScene.CHAT, memorySessionId = "s1")

    @Test
    fun `routes prepare execute and storageStory and rejects unsupported command`() = runTest {
        val gateway = FakeGateway()
        val capability = ChatCleanupCapability(gateway)

        gateway.reply = CleanupToolResult.Reply("清理方案已生成")
        assertEquals(
            AgentAction.TextReply(commandId = 7, message = "清理方案已生成"),
            capability.execute(AgentCommand.PrepareCleanupPlan(commandId = 7), context, null).getOrThrow(),
        )
        assertEquals(listOf("s1"), gateway.prepareSessions)

        gateway.reply = CleanupToolResult.Reply("已开始执行清理方案")
        assertEquals(
            AgentAction.TextReply(commandId = 8, message = "已开始执行清理方案"),
            capability.execute(AgentCommand.ExecuteCleanupPlan(commandId = 8, planId = "p-42"), context, null).getOrThrow(),
        )
        assertEquals(listOf("p-42"), gateway.executePlanIds)
        assertEquals(listOf("s1"), gateway.executeSessions)

        gateway.reply = CleanupToolResult.Reply("存储概况")
        assertEquals(
            AgentAction.TextReply(commandId = 9, message = "存储概况"),
            capability.execute(AgentCommand.GetStorageStory(commandId = 9), context, null).getOrThrow(),
        )
        assertEquals(1, gateway.storyCalls)

        val unsupported = capability.execute(AgentCommand.RecallMemory(query = "x"), context, null).getOrThrow() as AgentAction.Error
        assertEquals(AgentErrorCode.METHOD_NOT_FOUND, unsupported.errorCode)
    }

    @Test
    fun `maps Failure redacts exception message for privacy and rethrows CancellationException`() = runTest {
        val gateway = FakeGateway().apply { reply = CleanupToolResult.Failure("db closed") }
        val capability = ChatCleanupCapability(gateway)
        assertEquals(
            AgentAction.Error(commandId = 3, errorCode = AgentErrorCode.INTERNAL_ERROR, message = "db closed"),
            capability.execute(AgentCommand.ExecuteCleanupPlan(commandId = 3, planId = "p"), context, null).getOrThrow(),
        )

        gateway.failure = SecurityException("content://media/external/photo/42")
        val privacyError = capability.execute(AgentCommand.GetStorageStory(commandId = 5), context, null).getOrThrow() as AgentAction.Error
        assertEquals(AgentErrorCode.INTERNAL_ERROR, privacyError.errorCode)
        assertTrue(privacyError.message.contains("SecurityException"))
        assertFalse("不得带原始 message：${privacyError.message}", privacyError.message.contains("content://"))

        val cancellation = CancellationException("cancelled")
        gateway.failure = cancellation
        val thrown = runCatching { capability.execute(AgentCommand.PrepareCleanupPlan(), context, null) }.exceptionOrNull()
        assertTrue(thrown === cancellation)
    }
}
