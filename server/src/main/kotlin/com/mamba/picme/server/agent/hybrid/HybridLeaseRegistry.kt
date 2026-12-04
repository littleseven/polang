package com.mamba.picme.server.agent.hybrid

import com.mamba.picme.domain.chat.hybrid.CloudContextProjectionGate
import com.mamba.picme.domain.chat.hybrid.ControlEvent
import com.mamba.picme.domain.chat.hybrid.ControlReject
import com.mamba.picme.domain.chat.hybrid.HandoffCheckpoint
import com.mamba.picme.domain.chat.hybrid.HandoffCheckpointCodec
import com.mamba.picme.domain.chat.hybrid.HandoffReason
import com.mamba.picme.domain.chat.hybrid.OwnershipArbiter
import com.mamba.picme.domain.chat.hybrid.RunLease
import com.mamba.picme.domain.chat.hybrid.RuntimeOwner
import java.util.concurrent.ConcurrentHashMap

/**
 * HYBRID 回合控制面权威仲裁托管（spec《2026-12-03-hybrid-turn-control-plane-design》§3.2）：
 * 按 session 持有 [OwnershipArbiter]，per-entry synchronized 串行化；handoffId→session 索引供 `/ready` `/abort` 寻址。
 * 内存态（[com.mamba.picme.server.agent.AgentRoundGate] 同款约束：单实例、重启即清），持久化随 H3 落表。
 * 与 AgentRoundGate 并存各管一事：后者是用户级并发闸，本类是回合所有权租约。
 */
class HybridLeaseRegistry(private val clock: () -> Long = { System.currentTimeMillis() }) {

    private class Entry(val arbiter: OwnershipArbiter)

    private val sessions = ConcurrentHashMap<String, Entry>()
    private val handoffIndex = ConcurrentHashMap<String, String>()

    fun open(sessionId: String, turnId: String, owner: RuntimeOwner): OwnershipArbiter.Transition =
        withEntry(sessionId) { it.open(sessionId, turnId, owner) }

    fun current(sessionId: String): RunLease? = withEntry(sessionId) { it.current() }

    fun events(sessionId: String): List<ControlEvent> = withEntry(sessionId) { it.history }

    fun pendingHash(sessionId: String): String? = withEntry(sessionId) { it.pendingHash }

    fun pendingCheckpoint(sessionId: String): HandoffCheckpoint? = withEntry(sessionId) { it.pendingCheckpoint }

    fun close(sessionId: String, owner: RuntimeOwner, epoch: Long, reason: String): OwnershipArbiter.Transition =
        withEntry(sessionId) { it.close(owner, epoch, reason) }

    fun sessionOf(handoffId: String): String? = handoffIndex[handoffId]

    fun requestHandoff(
        sessionId: String,
        target: RuntimeOwner,
        reason: HandoffReason,
        checkpoint: HandoffCheckpoint,
    ): OwnershipArbiter.Transition {
        if (HandoffCheckpointCodec.encode(checkpoint).encodeToByteArray().size > HandoffCheckpoint.MAX_CANONICAL_BYTES) {
            return OwnershipArbiter.Transition.Rejected(ControlReject.CHECKPOINT_TOO_LARGE)
        }
        val verdict = CloudContextProjectionGate.evaluate(checkpoint)
        if (verdict is CloudContextProjectionGate.Verdict.Blocked) {
            return OwnershipArbiter.Transition.Rejected(ControlReject.PROJECTION_REJECTED, verdict.hits.joinToString(","))
        }
        val transition = withEntry(sessionId) { it.requestHandoff(target, reason, checkpoint) }
        if (transition is OwnershipArbiter.Transition.Applied) {
            transition.lease.handoffId?.let { handoffIndex[it] = sessionId }
        }
        return transition
    }

    fun confirmReady(handoffId: String, checkpointHash: String): OwnershipArbiter.Transition =
        viaHandoff(handoffId) { it.confirmReady(checkpointHash) }

    fun abort(handoffId: String, reason: HandoffReason): OwnershipArbiter.Transition =
        viaHandoff(handoffId) { it.abort(reason) }

    private fun viaHandoff(
        handoffId: String,
        block: (OwnershipArbiter) -> OwnershipArbiter.Transition,
    ): OwnershipArbiter.Transition {
        val sessionId = handoffIndex[handoffId]
            ?: return OwnershipArbiter.Transition.Rejected(ControlReject.LEASE_NOT_FOUND)
        val transition = withEntry(sessionId) { block(it) }
        if (transition is OwnershipArbiter.Transition.Applied) handoffIndex.remove(handoffId)
        return transition
    }

    private inline fun <T> withEntry(sessionId: String, block: (OwnershipArbiter) -> T): T {
        val entry = sessions.computeIfAbsent(sessionId) { Entry(OwnershipArbiter(clock)) }
        return synchronized(entry) { block(entry.arbiter) }
    }
}
