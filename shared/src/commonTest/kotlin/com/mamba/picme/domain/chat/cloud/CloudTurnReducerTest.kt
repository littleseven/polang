package com.mamba.picme.domain.chat.cloud

import com.mamba.picme.domain.chat.AgentStepStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CloudTurnReducerTest {

    @Test
    fun eventsFoldAnswerCardQueueAndPreview() {
        val reducer = CloudTurnReducer()
        reducer.onEvent(CloudTurnEvent.AssistantText("第一段"))
        reducer.onEvent(CloudTurnEvent.OpenUiCardDelta("root = Card(["))
        reducer.onEvent(CloudTurnEvent.OpenUiCard("root = Card([])", "统计"))
        reducer.onEvent(CloudTurnEvent.AssistantText("第二段"))
        reducer.onEvent(CloudTurnEvent.Done(promptTokens = 100, langVersion = 2))
        reducer.onEvent(CloudTurnEvent.Error("failed"))

        val state = reducer.state
        assertEquals("第二段", state.answer)
        assertEquals("root = Card([", state.openUiPreview)
        assertEquals(1, state.openUiFlushes.size)
        assertEquals("第一段", state.openUiFlushes.single().leadingText)
        assertEquals("root = Card([])", state.openUiFlushes.single().card.program)
        assertEquals(2, state.done?.langVersion)
        assertEquals("failed", state.serverError)
    }

    @Test
    fun resetClearsAllTurnStateForRetry() {
        val reducer = CloudTurnReducer(stepLabel = { it })
        reducer.onEvent(CloudTurnEvent.AssistantText("old"))
        reducer.onEvent(CloudTurnEvent.OpenUiCardDelta("old preview"))
        reducer.onEvent(CloudTurnEvent.OpenUiCard("root = Card([])", "old"))
        reducer.onEvent(CloudTurnEvent.StepStarted(1L, "search_media"))
        reducer.onEvent(CloudTurnEvent.Done(promptTokens = 1))
        reducer.onEvent(CloudTurnEvent.Error("old error"))

        reducer.reset()

        val state = reducer.state
        assertEquals("", state.answer)
        assertTrue(state.openUiFlushes.isEmpty())
        assertNull(state.openUiPreview)
        assertTrue(state.steps.isEmpty())
        assertNull(state.done)
        assertNull(state.serverError)
    }

    @Test
    fun stepLifecycleUsesInjectedLabelsAndClock() {
        var now = 1000L
        val reducer = CloudTurnReducer(
            stepLabel = { tool -> if (tool == "search_media") "搜索照片" else null },
            clock = { now },
        )
        reducer.onEvent(CloudTurnEvent.StepStarted(11L, "search_media"))
        reducer.onEvent(CloudTurnEvent.StepStarted(12L, "unknown"))
        now += 2500L
        reducer.onEvent(CloudTurnEvent.StepFinished(11L, true))
        reducer.onEvent(CloudTurnEvent.StepFinished(99L, false))

        val step = reducer.state.steps.single()
        assertEquals(11L, step.stepId)
        assertEquals("搜索照片", step.label)
        assertEquals(AgentStepStatus.SUCCESS, step.status)
        assertEquals(2500L, step.durationMs)
    }

    @Test
    fun missingStepLabelAndNativeOnlyEventsDoNotPolluteState() {
        val reducer = CloudTurnReducer()
        reducer.onEvent(CloudTurnEvent.StepStarted(1L, "search_media"))
        reducer.onEvent(CloudTurnEvent.ToolCall("search_media"))
        reducer.onEvent(CloudTurnEvent.HtmlCard("<p>x</p>", "summary"))
        assertTrue(reducer.state.steps.isEmpty())
        assertEquals("", reducer.state.answer)
        assertTrue(reducer.state.openUiFlushes.isEmpty())
        assertEquals(1, reducer.state.artifactFlushes.size)
        assertEquals(CloudTurnEvent.HtmlCard("<p>x</p>", "summary"), reducer.state.artifactFlushes.single().artifact)
    }
}
