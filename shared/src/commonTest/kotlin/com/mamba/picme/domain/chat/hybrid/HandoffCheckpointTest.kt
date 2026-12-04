package com.mamba.picme.domain.chat.hybrid

import kotlin.test.Test
import kotlin.test.assertTrue

class HandoffCheckpointTest {

    private fun lease(owner: RuntimeOwner = RuntimeOwner.LOCAL, epoch: Long = 1) =
        RunLease("s1", "t1", epoch, owner, ControlState.ACTIVE, since = 0)

    private fun cp(
        messages: List<CheckpointMessage> = cleanHistory,
        nextEpoch: Long = 2,
        completed: List<String> = listOf("c1"),
        budget: TurnBudget = TurnBudget(24, 3, 600_000, 1_000),
        protocol: Int = HandoffCheckpoint.PROTOCOL_VERSION,
    ) = HandoffCheckpoint(
        protocolVersion = protocol, sessionId = "s1", turnId = "t1", nextEpoch = nextEpoch, stepIndex = 3,
        modelMessages = messages, lastCommittedEventSeq = 7, completedToolCallIds = completed,
        budget = budget, openUiCorrectionsUsed = 0,
    )

    private val cleanHistory = listOf(
        CheckpointMessage(CheckpointRole.SYSTEM, "sys"),
        CheckpointMessage(CheckpointRole.USER, "找照片"),
        CheckpointMessage(CheckpointRole.ASSISTANT, "好的"),
        CheckpointMessage(CheckpointRole.ASSISTANT, "", toolCalls = listOf(CheckpointToolCall("c1", "search_media", "{}"))),
        CheckpointMessage(CheckpointRole.TOOL, "找到 3 张", toolCallId = "c1"),
    )

    private fun codes(cp: HandoffCheckpoint, lease: RunLease = lease()) = cp.validate(lease)

    @Test
    fun `clean checkpoint at tool-result safe point passes`() {
        assertTrue(codes(cp()).isEmpty())
    }

    @Test
    fun `pending tool calls are rejected and completed ids incomplete`() {
        val pending = cleanHistory.dropLast(1)
        val v = codes(cp(messages = pending, completed = emptyList()))
        assertTrue(CheckpointViolation.PENDING_TOOL_CALLS in v)
        assertTrue(CheckpointViolation.COMPLETED_IDS_INCOMPLETE in v)
    }

    @Test
    fun `tool result without preceding call or duplicated is orphan`() {
        val orphan = listOf(CheckpointMessage(CheckpointRole.TOOL, "x", toolCallId = "ghost"))
        assertTrue(CheckpointViolation.ORPHAN_TOOL_RESULT in codes(cp(messages = orphan)))
        val duplicated = cleanHistory + CheckpointMessage(CheckpointRole.TOOL, "again", toolCallId = "c1")
        assertTrue(CheckpointViolation.ORPHAN_TOOL_RESULT in codes(cp(messages = duplicated)))
    }

    @Test
    fun `duplicate tool call id is rejected`() {
        val dup = listOf(
            CheckpointMessage(CheckpointRole.USER, "q"),
            CheckpointMessage(CheckpointRole.ASSISTANT, "", toolCalls = listOf(CheckpointToolCall("c1", "a", "{}"), CheckpointToolCall("c1", "b", "{}"))),
            CheckpointMessage(CheckpointRole.TOOL, "r1", toolCallId = "c1"),
            CheckpointMessage(CheckpointRole.TOOL, "r2", toolCallId = "c1"),
        )
        assertTrue(CheckpointViolation.DUPLICATE_TOOL_CALL_ID in codes(cp(messages = dup, completed = listOf("c1"))))
    }

    @Test
    fun `protocol session turn epoch mismatches carry distinct codes`() {
        assertTrue(CheckpointViolation.UNSUPPORTED_PROTOCOL in codes(cp(protocol = 2)))
        assertTrue(CheckpointViolation.EPOCH_MISMATCH in codes(cp(nextEpoch = 3)))
        val other = lease().copy(sessionId = "s2")
        assertTrue(CheckpointViolation.SESSION_MISMATCH in codes(cp(), other))
        assertTrue(CheckpointViolation.TURN_MISMATCH in codes(cp(), lease().copy(turnId = "t2")))
    }

    @Test
    fun `budget exhausted or invalid is rejected`() {
        assertTrue(CheckpointViolation.BUDGET_EXHAUSTED in codes(cp(budget = TurnBudget(24, 24, 600_000, 1_000))))
        assertTrue(CheckpointViolation.BUDGET_INVALID in codes(cp(budget = TurnBudget(0, 0, 600_000, 0))))
    }

    @Test
    fun `system message must be at head and history non empty`() {
        val systemMid = listOf(CheckpointMessage(CheckpointRole.USER, "q"), CheckpointMessage(CheckpointRole.SYSTEM, "sys"))
        assertTrue(CheckpointViolation.INVALID_ORDER in codes(cp(messages = systemMid)))
        assertTrue(CheckpointViolation.EMPTY_HISTORY in codes(cp(messages = emptyList())))
    }

    @Test
    fun `text surfaces cover content args and committed program`() {
        val cp = cp().copy(committedProgramText = "root = Markdown(\"hi\")")
        val surfaces = cp.textSurfaces()
        assertTrue("找照片" in surfaces)
        assertTrue("{}" in surfaces)
        assertTrue("root = Markdown(\"hi\")" in surfaces)
    }
}
