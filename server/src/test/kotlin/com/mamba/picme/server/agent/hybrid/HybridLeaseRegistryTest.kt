package com.mamba.picme.server.agent.hybrid

import com.mamba.picme.domain.chat.hybrid.CheckpointMessage
import com.mamba.picme.domain.chat.hybrid.CheckpointRole
import com.mamba.picme.domain.chat.hybrid.ControlReject
import com.mamba.picme.domain.chat.hybrid.ControlState
import com.mamba.picme.domain.chat.hybrid.HandoffCheckpoint
import com.mamba.picme.domain.chat.hybrid.HandoffReason
import com.mamba.picme.domain.chat.hybrid.OwnershipArbiter
import com.mamba.picme.domain.chat.hybrid.RuntimeOwner
import com.mamba.picme.domain.chat.hybrid.TurnBudget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HybridLeaseRegistryTest {

    private var now = 5_000L
    private val registry = HybridLeaseRegistry { now }

    private fun cp(sessionId: String = "s1", turnId: String = "t1", nextEpoch: Long = 2, content: String = "ok") = HandoffCheckpoint(
        sessionId = sessionId, turnId = turnId, nextEpoch = nextEpoch, stepIndex = 1,
        modelMessages = listOf(CheckpointMessage(CheckpointRole.USER, content)),
        lastCommittedEventSeq = 1, completedToolCallIds = emptyList(),
        budget = TurnBudget(24, 1, 600_000, 0), openUiCorrectionsUsed = 0,
    )

    @Test
    fun `full handoff round trip resolves by handoff id`() {
        val opened = registry.open("s1", "t1", RuntimeOwner.LOCAL) as OwnershipArbiter.Transition.Applied
        val requested = registry.requestHandoff("s1", RuntimeOwner.CLOUD, HandoffReason.USER_REQUEST, cp()) as OwnershipArbiter.Transition.Applied
        assertNotNull(requested.lease.handoffId)
        val id = requested.lease.handoffId!!
        assertEquals("s1", registry.sessionOf(id))
        assertEquals(cp().hash(), registry.pendingHash("s1"))
        val ready = registry.confirmReady(id, cp().hash()) as OwnershipArbiter.Transition.Applied
        assertEquals(RuntimeOwner.CLOUD, ready.lease.owner)
        assertNull("resolved handoff leaves no index entry", registry.sessionOf(id))
        assertEquals(ControlState.ACTIVE, registry.current("s1")?.state)
        assertEquals(opened.lease.epoch + 1, ready.lease.epoch)
    }

    @Test
    fun `too large checkpoint is rejected before validation`() {
        registry.open("s1", "t1", RuntimeOwner.LOCAL)
        val big = cp(content = "x".repeat(HandoffCheckpoint.MAX_CANONICAL_BYTES))
        val r = registry.requestHandoff("s1", RuntimeOwner.CLOUD, HandoffReason.USER_REQUEST, big) as OwnershipArbiter.Transition.Rejected
        assertEquals(ControlReject.CHECKPOINT_TOO_LARGE, r.code)
    }

    @Test
    fun `projection gate rejects on both directions`() {
        registry.open("s1", "t1", RuntimeOwner.LOCAL)
        val r = registry.requestHandoff("s1", RuntimeOwner.CLOUD, HandoffReason.USER_REQUEST, cp(content = "at /storage/emulated/0")) as OwnershipArbiter.Transition.Rejected
        assertEquals(ControlReject.PROJECTION_REJECTED, r.code)
        assertEquals("/storage/", r.detail)
        assertEquals(ControlState.ACTIVE, registry.current("s1")?.state)
    }

    @Test
    fun `unknown handoff id is lease not found`() {
        val r = registry.confirmReady("ho-ghost", "x")
        assertTrue(r is OwnershipArbiter.Transition.Rejected)
        assertEquals(ControlReject.LEASE_NOT_FOUND, (r as OwnershipArbiter.Transition.Rejected).code)
    }

    @Test
    fun `ttl sweep runs on access`() {
        registry.open("s1", "t1", RuntimeOwner.LOCAL)
        registry.requestHandoff("s1", RuntimeOwner.CLOUD, HandoffReason.USER_REQUEST, cp())
        now += OwnershipArbiter.HANDOFF_TTL_MS
        assertEquals(RuntimeOwner.LOCAL, registry.current("s1")?.owner)
        assertEquals(ControlState.ACTIVE, registry.current("s1")?.state)
    }
}
