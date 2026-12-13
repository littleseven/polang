package com.mamba.picme.domain.turn

import com.mamba.picme.agent.core.model.context.AgentContext

data class InputEnvelope(
    val text: String,
    val origin: TurnOrigin,
    val agentContext: AgentContext,
)
