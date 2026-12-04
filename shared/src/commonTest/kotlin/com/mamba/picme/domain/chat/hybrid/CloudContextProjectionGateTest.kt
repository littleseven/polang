package com.mamba.picme.domain.chat.hybrid

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CloudContextProjectionGateTest {

    private fun cp(vararg messages: CheckpointMessage, program: String? = null) = HandoffCheckpoint(
        sessionId = "s1", turnId = "t1", nextEpoch = 2, stepIndex = 1, modelMessages = messages.toList(),
        lastCommittedEventSeq = 1, completedToolCallIds = emptyList(),
        budget = TurnBudget(24, 1, 600_000, 0), openUiCorrectionsUsed = 0, committedProgramText = program,
    )

    @Test
    fun `clean checkpoint passes`() {
        assertEquals(CloudContextProjectionGate.Verdict.Ok, CloudContextProjectionGate.evaluate(cp(CheckpointMessage(CheckpointRole.USER, "找 2024 年的照片"))))
    }

    @Test
    fun `media reference in content is blocked fail closed`() {
        val r = CloudContextProjectionGate.evaluate(cp(CheckpointMessage(CheckpointRole.TOOL, "file:///a/b.jpg", toolCallId = "c")))
        assertTrue(r is CloudContextProjectionGate.Verdict.Blocked)
        assertEquals(listOf("file://"), (r as CloudContextProjectionGate.Verdict.Blocked).hits)
    }

    @Test
    fun `tool args and committed program are scanned`() {
        val args = CheckpointMessage(CheckpointRole.ASSISTANT, "", toolCalls = listOf(CheckpointToolCall("c1", "x", "{\"p\":\"/storage/emulated/0/DCIM\"}")))
        assertTrue(CloudContextProjectionGate.evaluate(cp(args)) is CloudContextProjectionGate.Verdict.Blocked)
        assertTrue(CloudContextProjectionGate.evaluate(cp(CheckpointMessage(CheckpointRole.USER, "q"), program = "Image(src=\"content://x\")")) is CloudContextProjectionGate.Verdict.Blocked)
    }
}
