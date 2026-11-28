package com.mamba.picme.domain.chat.cloud

import com.mamba.picme.domain.chat.AgentStepStatus
import com.mamba.picme.domain.chat.AgentStepUi
import com.mamba.picme.domain.chat.nowEpochMillis

data class CloudOpenUiFlush(
    val leadingText: String,
    val card: CloudTurnEvent.OpenUiCard,
)

data class CloudTurnState(
    val answer: String = "",
    val openUiFlushes: List<CloudOpenUiFlush> = emptyList(),
    val openUiPreview: String? = null,
    val steps: List<AgentStepUi> = emptyList(),
    val done: CloudTurnEvent.Done? = null,
    val serverError: String? = null,
)

class CloudTurnReducer(
    private val stepLabel: ((String) -> String?)? = null,
    private val clock: () -> Long = { nowEpochMillis() },
) {
    private val answer = StringBuilder()
    private val openUiFlushes = mutableListOf<CloudOpenUiFlush>()
    private val steps = mutableListOf<AgentStepUi>()
    private val stepStartedAtMs = mutableMapOf<Long, Long>()
    private var openUiPreview: String? = null
    private var done: CloudTurnEvent.Done? = null
    private var serverError: String? = null

    val openUiPreviewOrNull: String?
        get() = openUiPreview

    val state: CloudTurnState
        get() = CloudTurnState(
            answer = answer.toString(),
            openUiFlushes = openUiFlushes.toList(),
            openUiPreview = openUiPreview,
            steps = steps.toList(),
            done = done,
            serverError = serverError,
        )

    fun reset() {
        answer.clear()
        openUiFlushes.clear()
        steps.clear()
        stepStartedAtMs.clear()
        openUiPreview = null
        done = null
        serverError = null
    }

    fun onEvent(event: CloudTurnEvent) {
        when (event) {
            is CloudTurnEvent.AssistantText -> {
                if (answer.isNotEmpty()) answer.append("\n\n")
                answer.append(event.text)
            }
            is CloudTurnEvent.OpenUiCard -> {
                openUiFlushes += CloudOpenUiFlush(answer.toString(), event)
                answer.clear()
            }
            is CloudTurnEvent.OpenUiCardDelta -> openUiPreview = event.program
            is CloudTurnEvent.StepStarted -> startStep(event)
            is CloudTurnEvent.StepFinished -> finishStep(event)
            is CloudTurnEvent.Done -> done = event
            is CloudTurnEvent.Error -> serverError = event.message
            is CloudTurnEvent.ToolCall,
            is CloudTurnEvent.HtmlCard,
            -> Unit
        }
    }

    private fun startStep(event: CloudTurnEvent.StepStarted) {
        val label = stepLabel?.invoke(event.tool) ?: return
        if (steps.any { it.stepId == event.stepId }) return
        stepStartedAtMs[event.stepId] = clock()
        steps += AgentStepUi(event.stepId, label, AgentStepStatus.RUNNING)
    }

    private fun finishStep(event: CloudTurnEvent.StepFinished) {
        val index = steps.indexOfFirst { it.stepId == event.stepId }
        if (index < 0 || steps[index].status != AgentStepStatus.RUNNING) return
        val durationMs = stepStartedAtMs.remove(event.stepId)?.let { clock() - it }
        steps[index] = steps[index].copy(
            status = if (event.ok) AgentStepStatus.SUCCESS else AgentStepStatus.FAILED,
            durationMs = durationMs,
        )
    }
}
