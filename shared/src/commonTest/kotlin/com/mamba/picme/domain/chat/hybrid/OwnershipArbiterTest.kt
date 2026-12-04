package com.mamba.picme.domain.chat.hybrid

import com.mamba.picme.domain.chat.hybrid.OwnershipArbiter.Transition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OwnershipArbiterTest {

    private var now = 1_000L
    private val arb = OwnershipArbiter { now }

    private fun open(owner: RuntimeOwner = RuntimeOwner.LOCAL) = arb.open("s1", "t1", owner)

    private fun cp(from: RunLease, history: List<CheckpointMessage> = cleanHistory) = HandoffCheckpoint(
        sessionId = from.sessionId, turnId = from.turnId, nextEpoch = from.epoch + 1, stepIndex = 3,
        modelMessages = history, lastCommittedEventSeq = 7, completedToolCallIds = listOf("c1"),
        budget = TurnBudget(24, 3, 600_000, 1_000), openUiCorrectionsUsed = 0,
    )

    private val cleanHistory = listOf(
        CheckpointMessage(CheckpointRole.USER, "q"),
        CheckpointMessage(CheckpointRole.ASSISTANT, "", toolCalls = listOf(CheckpointToolCall("c1", "search_media", "{}"))),
        CheckpointMessage(CheckpointRole.TOOL, "ok", toolCallId = "c1"),
    )

    private fun applied(t: Transition): Pair<RunLease, List<ControlEvent>> {
        assertIs<Transition.Applied>(t, "expected Applied but was $t")
        return t.lease to t.events
    }

    private fun rejected(t: Transition, code: String) {
        val r = assertIs<Transition.Rejected>(t, "expected Rejected($code) but was $t")
        assertEquals(code, r.code)
    }

    @Test
    fun `round trip local to cloud to local bumps epoch each commit`() {
        val (l1, e1) = applied(open())
        assertEquals(1L, l1.epoch)
        assertEquals(RuntimeOwner.LOCAL, l1.owner)
        assertEquals(ControlState.ACTIVE, l1.state)
        assertIs<ControlEvent.LeaseOpened>(e1.single())

        val (transfer, e2) = applied(arb.requestHandoff(RuntimeOwner.CLOUD, HandoffReason.ESCALATE_COMPLEXITY, cp(l1)))
        assertEquals(ControlState.TRANSFERRING, transfer.state)
        assertEquals(1L, transfer.epoch)
        val requested = assertIs<ControlEvent.HandoffRequested>(e2.single())
        val (l2, e3) = applied(arb.confirmReady(requested.checkpointHash))
        assertEquals(2L, l2.epoch)
        assertEquals(RuntimeOwner.CLOUD, l2.owner)
        assertEquals(ControlState.ACTIVE, l2.state)
        assertNull(l2.handoffId)
        assertIs<ControlEvent.HandoffCommitted>(e3.single())

        applied(arb.requestHandoff(RuntimeOwner.LOCAL, HandoffReason.RETURN_LOCAL_EXECUTION, cp(l2)))
        val (l3, _) = applied(arb.confirmReady(cp(l2).hash()))
        assertEquals(3L, l3.epoch)
        assertEquals(RuntimeOwner.LOCAL, l3.owner)
        assertEquals(5, arb.history.size)
    }

    @Test
    fun `fencing rejects stale owner and epoch on close`() {
        val (l1, _) = applied(open())
        rejected(arb.close(RuntimeOwner.CLOUD, 1), ControlReject.STALE_EPOCH)
        rejected(arb.close(RuntimeOwner.LOCAL, 2), ControlReject.STALE_EPOCH)
        val (closed, events) = applied(arb.close(RuntimeOwner.LOCAL, 1, "finished"))
        assertEquals(ControlState.CLOSED, closed.state)
        assertEquals("finished", assertIs<ControlEvent.LeaseClosed>(events.single()).reason)
    }

    @Test
    fun `handoff requires active lease distinct owner and valid checkpoint`() {
        rejected(arb.requestHandoff(RuntimeOwner.CLOUD, HandoffReason.USER_REQUEST, cp(RunLease("s1", "t1", 1, RuntimeOwner.LOCAL, ControlState.ACTIVE, since = 0))), ControlReject.LEASE_NOT_FOUND)
        val (l1, _) = applied(open())
        rejected(arb.requestHandoff(RuntimeOwner.LOCAL, HandoffReason.USER_REQUEST, cp(l1)), ControlReject.SAME_OWNER)
        val bad = cp(l1, history = cleanHistory.dropLast(1))
        val r = assertIs<Transition.Rejected>(arb.requestHandoff(RuntimeOwner.CLOUD, HandoffReason.USER_REQUEST, bad))
        assertEquals(ControlReject.CHECKPOINT_INVALID, r.code)
        assertTrue(r.violations.contains(CheckpointViolation.PENDING_TOOL_CALLS))
    }

    @Test
    fun `retrying the same handoff is idempotent and a different one is refused`() {
        val (l1, _) = applied(open())
        val checkpoint = cp(l1)
        val (first, _) = applied(arb.requestHandoff(RuntimeOwner.CLOUD, HandoffReason.USER_REQUEST, checkpoint))
        val (again, events) = applied(arb.requestHandoff(RuntimeOwner.CLOUD, HandoffReason.USER_REQUEST, checkpoint))
        assertEquals(first.handoffId, again.handoffId)
        assertTrue(events.isEmpty())
        rejected(arb.requestHandoff(RuntimeOwner.CLOUD, HandoffReason.USER_REQUEST, checkpoint.copy(stepIndex = 9)), ControlReject.HANDOFF_IN_PROGRESS)
        rejected(arb.requestHandoff(RuntimeOwner.LOCAL, HandoffReason.USER_REQUEST, checkpoint), ControlReject.HANDOFF_IN_PROGRESS)
    }

    @Test
    fun `ready with wrong hash is refused and lease stays transferring`() {
        val (l1, _) = applied(open())
        applied(arb.requestHandoff(RuntimeOwner.CLOUD, HandoffReason.USER_REQUEST, cp(l1)))
        rejected(arb.confirmReady("deadbeef"), ControlReject.HASH_MISMATCH)
        assertEquals(ControlState.TRANSFERRING, arb.lease?.state)
    }

    @Test
    fun `abort restores the previous owner with the same epoch`() {
        val (l1, _) = applied(open())
        val (t, events) = applied(arb.requestHandoff(RuntimeOwner.CLOUD, HandoffReason.USER_REQUEST, cp(l1)))
        val (back, ev) = applied(arb.abort(HandoffReason.FAILURE))
        assertEquals(RuntimeOwner.LOCAL, back.owner)
        assertEquals(t.epoch, back.epoch)
        assertEquals(ControlState.ACTIVE, back.state)
        assertEquals(HandoffReason.FAILURE, assertIs<ControlEvent.HandoffAborted>(ev.single()).reason)
        rejected(arb.abort(HandoffReason.FAILURE), ControlReject.HANDOFF_NOT_PENDING)
    }

    @Test
    fun `transferring timeout reverts ownership automatically`() {
        val (l1, _) = applied(open())
        applied(arb.requestHandoff(RuntimeOwner.CLOUD, HandoffReason.USER_REQUEST, cp(l1)))
        now += OwnershipArbiter.HANDOFF_TTL_MS
        val current = assertNotNull(arb.current())
        assertEquals(RuntimeOwner.LOCAL, current.owner)
        assertEquals(ControlState.ACTIVE, current.state)
        assertEquals(1L, current.epoch)
        val aborted = arb.history.last()
        assertEquals(HandoffReason.TIMEOUT, assertIs<ControlEvent.HandoffAborted>(aborted).reason)
    }

    @Test
    fun `idle active lease expires and a closed lease cannot be reopened for the same turn`() {
        applied(open())
        now += OwnershipArbiter.LEASE_IDLE_TTL_MS
        assertEquals(ControlState.CLOSED, arb.current()?.state)
        rejected(open(), ControlReject.TURN_ALREADY_OPEN)
        val (fresh, _) = applied(arb.open("s1", "t2", RuntimeOwner.CLOUD))
        assertEquals("t2", fresh.turnId)
        assertEquals(1L, fresh.epoch)
    }

    @Test
    fun `open refuses while another turn is active and exposes pending hash`() {
        applied(open())
        rejected(arb.open("s1", "t2", RuntimeOwner.CLOUD), ControlReject.TURN_IN_FLIGHT)
        val checkpoint = cp(arb.lease!!)
        val (l1, _) = applied(arb.requestHandoff(RuntimeOwner.CLOUD, HandoffReason.USER_REQUEST, checkpoint))
        assertEquals(checkpoint.hash(), arb.pendingHash)
        assertEquals("t1:1", l1.runId)
    }

    @Test
    fun `history is bounded`() {
        // 每轮 open/close 各 1 事件：用不同 turnId 反复开闭
        repeat(OwnershipArbiter.HISTORY_LIMIT + 10) { i ->
            applied(arb.open("s1", "n$i", RuntimeOwner.LOCAL))
            applied(arb.close(RuntimeOwner.LOCAL, 1, "x"))
        }
        assertEquals(OwnershipArbiter.HISTORY_LIMIT, arb.history.size)
    }
}
