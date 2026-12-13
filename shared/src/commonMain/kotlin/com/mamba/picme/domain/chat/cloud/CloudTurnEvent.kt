package com.mamba.picme.domain.chat.cloud

sealed interface CloudArtifact {
    val summary: String
}

sealed interface CloudTurnEvent {
    data class AssistantText(val text: String) : CloudTurnEvent
    data class ToolCall(val tool: String) : CloudTurnEvent
    data class StepStarted(val stepId: Long, val tool: String) : CloudTurnEvent
    data class StepFinished(val stepId: Long, val ok: Boolean) : CloudTurnEvent
    data class HtmlCard(val html: String, override val summary: String) : CloudTurnEvent, CloudArtifact
    data class Error(val message: String) : CloudTurnEvent
    data class OpenUiCard(
        val program: String,
        val fallbackSummary: String,
    ) : CloudTurnEvent, CloudArtifact {
        override val summary: String get() = fallbackSummary
    }
    data class OpenUiCardDelta(val program: String) : CloudTurnEvent
    data class Done(
        val promptTokens: Long? = null,
        val completionTokens: Long? = null,
        val elapsedMs: Long? = null,
        val langVersion: Int? = null,
    ) : CloudTurnEvent
}
