package com.mamba.picme.domain.agent

import com.mamba.picme.agent.core.facade.AgentOrchestrator
import com.mamba.picme.domain.model.AiAgentCommand
import com.mamba.picme.domain.turn.InputEnvelope

interface TurnInputDispatcher {
    suspend fun dispatch(input: InputEnvelope): Result<AiAgentCommand>
}

class OrchestratorTurnInputDispatcher(
    private val orchestrator: AgentOrchestrator = AgentOrchestrator.getInstance(),
) : TurnInputDispatcher {
    override suspend fun dispatch(input: InputEnvelope): Result<AiAgentCommand> {
        return orchestrator.processRemoteImInput(input.text).map { AiAgentCommand.TextReply(it) }
    }
}
