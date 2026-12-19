package com.mamba.picme.features.chat

import com.mamba.picme.agent.core.inference.remote.StreamChatResult
import com.mamba.picme.agent.core.inference.remote.StreamMetrics
import com.mamba.picme.agent.core.model.command.AgentCommand
import com.mamba.picme.agent.core.model.config.AiAgentMode
import com.mamba.picme.agent.core.model.context.AgentAction
import com.mamba.picme.agent.core.model.context.GallerySummary
import com.mamba.picme.agent.core.runtime.capability.CapabilityRegistry
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class ChatViewModelNavigationGuardTest : ChatViewModelTestBase() {

    private val registry: CapabilityRegistry = mockk(relaxed = true)

    @Before
    override fun setUp() {
        super.setUp()
        coEvery { chatMessageDao.getMessageCount(any()) } returns 1
        coEvery { getGallerySummaryUseCase(any<Boolean>()) } returns GallerySummary(
            totalPhotos = 0, totalVideos = 0, totalMedia = 0, hasFaceCount = 0,
            personClusterCount = 0, namedPersonCount = 0, labeledCount = 0, unlabeledCount = 0,
            semanticEncodedCount = 0, remainingPass1 = 0, remainingPass3 = 0,
            isScanning = false, recommendation = GallerySummary.ScanRecommendation.NONE
        )
        every { orchestrator.getCapabilityRegistry() } returns registry
        every { orchestrator.getAgentMode() } returns AiAgentMode.REMOTE
        every { orchestrator.getCurrentModelId() } returns "remote_deepseek"
        coEvery { orchestrator.configure(any(), any(), any(), any(), any()) } returns Unit
        coEvery { registry.dispatch(any(), any()) } returns Result.success(
            AgentAction.Success(commandId = 0, command = AgentCommand.TextReply(message = ""))
        )
    }

    private fun mockStreamCommands(commands: List<AgentCommand>) {
        coEvery { orchestrator.remoteChatEngine.streamChat(any(), any(), any()) } returns Result.success(
            StreamChatResult(
                fullResponse = "",
                metrics = StreamMetrics(latencyMs = 100, promptTokens = 10, completionTokens = 5),
                commands = commands
            )
        )
    }

    @Test
    fun `navigation guard intercepts ambiguous nav allows explicit nav and go_back and filters batches`() = runTest {
        val dispatched = mutableListOf<AgentCommand>()
        val vm = newViewModel()

        mockStreamCommands(listOf(AgentCommand.NavigateTo(destination = "gallery")))
        vm.sendMessage("我想看看相册")
        advanceUntilIdle()

        mockStreamCommands(listOf(AgentCommand.NavigateTo(destination = "settings")))
        vm.sendMessage("打开设置")
        advanceUntilIdle()

        mockStreamCommands(listOf(AgentCommand.GoBack()))
        vm.sendMessage("返回")
        advanceUntilIdle()

        mockStreamCommands(listOf(AgentCommand.NavigateTo(destination = "gallery"), AgentCommand.SearchMedia(query = "海边的照片")))
        vm.sendMessage("我想看看海边的照片")
        advanceUntilIdle()

        coVerify(atLeast = 4) { registry.dispatch(capture(dispatched), any()) }
        val last4 = dispatched.takeLast(4)
        assertTrue(last4[0] is AgentCommand.TextReply)
        assertTrue(last4[1] is AgentCommand.NavigateTo)
        assertTrue(last4[2] is AgentCommand.GoBack)
        val batch = last4[3] as AgentCommand.BatchExecute
        assertTrue(batch.commands[0] is AgentCommand.TextReply)
        assertTrue(batch.commands[1] is AgentCommand.SearchMedia)
    }
}
