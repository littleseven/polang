package com.mamba.picme.domain.agent

import com.mamba.picme.agent.core.facade.AgentOrchestrator
import com.mamba.picme.agent.core.model.context.AgentScene
import com.mamba.picme.domain.model.AiAgentCommand
import com.mamba.picme.domain.turn.InputEnvelope
import com.mamba.picme.domain.usecase.AiAgentUseCase

interface TurnInputDispatcher {
    suspend fun dispatch(input: InputEnvelope): Result<AiAgentCommand>
}

class OrchestratorTurnInputDispatcher(
    private val aiAgentUseCase: AiAgentUseCase? = null,
    private val orchestrator: AgentOrchestrator = AgentOrchestrator.getInstance(),
) : TurnInputDispatcher {
    override suspend fun dispatch(input: InputEnvelope): Result<AiAgentCommand> {
        if (input.agentContext.scene == AgentScene.CAMERA) {
            return checkNotNull(aiAgentUseCase) { "Camera dispatcher is unavailable" }.processInput(input)
        }
        return orchestrator.processRemoteImInput(input.text).map { AiAgentCommand.TextReply(it) }
    }
}
