package com.mamba.picme.features.camera.voice

import com.mamba.picme.agent.core.model.context.AgentScene
import com.mamba.picme.domain.agent.TurnInputDispatcher
import com.mamba.picme.domain.model.AiAgentCommand
import com.mamba.picme.domain.turn.InputEnvelope
import com.mamba.picme.domain.turn.TurnOrigin
import com.mamba.picme.domain.usecase.AiAgentUseCase
import io.mockk.mockk
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceTurnEntryTest {
    @Test fun transcriptUsesVoiceOriginAndCameraContext() = runTest {
        val dispatcher = RecordingDispatcher()
        val scope = TestScope(UnconfinedTestDispatcher(testScheduler))
        val coordinator = VoiceCommandCoordinator(
            asrEngine = mockk(relaxed = true),
            aiAgentUseCase = mockk<AiAgentUseCase>(relaxed = true),
            onCommand = {},
            scope = scope,
            turnInputDispatcher = dispatcher,
        )

        coordinator.submitTranscript("打开相机")
        advanceUntilIdle()

        assertEquals(TurnOrigin.VOICE, dispatcher.inputs.single().origin)
        assertEquals(AgentScene.CAMERA, dispatcher.inputs.single().agentContext.scene)
        assertEquals("打开相机", dispatcher.inputs.single().text)
        scope.cancel()
    }

    @Test fun cancelCurrentTurnCancelsInFlightDispatcherCall() = runTest {
        val dispatcher = RecordingDispatcher(block = true)
        val scope = TestScope(UnconfinedTestDispatcher(testScheduler))
        val coordinator = VoiceCommandCoordinator(
            asrEngine = mockk(relaxed = true),
            aiAgentUseCase = mockk<AiAgentUseCase>(relaxed = true),
            onCommand = {},
            scope = scope,
            turnInputDispatcher = dispatcher,
        )
        coordinator.submitTranscript("慢慢处理")

        coordinator.cancelCurrentTurn()
        advanceUntilIdle()

        assertTrue(dispatcher.cancelled)
        scope.cancel()
    }

    private class RecordingDispatcher(
        private val block: Boolean = false,
    ) : TurnInputDispatcher {
        val inputs = mutableListOf<InputEnvelope>()
        var cancelled = false

        override suspend fun dispatch(input: InputEnvelope): Result<AiAgentCommand> {
            inputs += input
            if (block) {
                try {
                    kotlinx.coroutines.awaitCancellation()
                } catch (error: CancellationException) {
                    cancelled = true
                    throw error
                }
            }
            return Result.success(AiAgentCommand.TextReply("ok"))
        }
    }
}
