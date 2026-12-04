package com.mamba.picme.domain.chat.hybrid

import com.mamba.picme.domain.chat.hybrid.ControlEvent.HandoffAborted
import com.mamba.picme.domain.chat.hybrid.ControlEvent.HandoffCommitted
import com.mamba.picme.domain.chat.hybrid.ControlEvent.HandoffRequested
import com.mamba.picme.domain.chat.hybrid.ControlEvent.LeaseClosed
import com.mamba.picme.domain.chat.hybrid.ControlEvent.LeaseOpened
import kotlin.random.Random

/**
 * 单 session 的推理所有权仲裁器（纯状态机，端云同构）：server 持权威实例，端侧未来用同一类做镜像与 fencing。
 * 非线程安全——宿主按 session 串行化（server `HybridLeaseRegistry` 用 per-entry synchronized）。
 *
 * 不变式：任一时刻最多一个 ACTIVE/TRANSFERRING 回合；每次成功移交 epoch +1；[RunLease.accepts] 是唯一放行判定；
 * 移交只在检查点通过 [HandoffCheckpoint.validate] 全部安全点规则后受理；TRANSFERRING 超时自动回退原 Owner（epoch 不变）。
 */
class OwnershipArbiter(private val clock: () -> Long) {

    sealed class Transition {
        /** 幂等命中时 [events] 为空。 */
        data class Applied(val lease: RunLease, val events: List<ControlEvent>) : Transition()
        data class Rejected(val code: String, val detail: String? = null, val violations: List<String> = emptyList()) : Transition()
    }

    private class Pending(val handoffId: String, val target: RuntimeOwner, val hash: String, val checkpoint: HandoffCheckpoint)

    var lease: RunLease? = null
        private set

    private var pending: Pending? = null

    /** 挂起检查点哈希（server 响应 `/handoff` 幂等命中时回传）。 */
    val pendingHash: String? get() = pending?.hash

    /** 挂起检查点本体：新 Owner 恢复所需（server `/start` 据此种子落流；内存态随 H3 持久化）。 */
    val pendingCheckpoint: HandoffCheckpoint? get() = pending?.checkpoint

    private val recorded = ArrayDeque<ControlEvent>()

    val history: List<ControlEvent> get() = recorded.toList()

    /** 当前租约（先做 TTL 清扫）。 */
    fun current(): RunLease? = expireIfStale() ?: lease

    fun open(sessionId: String, turnId: String, owner: RuntimeOwner): Transition {
        val now = clock()
        val cur = expireIfStale(now) ?: lease
        if (cur != null) {
            if (cur.state != ControlState.CLOSED) {
                return Transition.Rejected(if (cur.turnId == turnId) ControlReject.TURN_ALREADY_OPEN else ControlReject.TURN_IN_FLIGHT)
            }
            // 同 turnId 关闭后重开会让旧生命周期的 fencing 令牌重新有效——拒绝
            if (cur.turnId == turnId) return Transition.Rejected(ControlReject.TURN_ALREADY_OPEN)
        }
        val opened = RunLease(sessionId, turnId, 1, owner, ControlState.ACTIVE, since = now)
        lease = opened
        pending = null
        return Transition.Applied(opened, record(LeaseOpened(turnId, owner, 1, now)))
    }

    fun requestHandoff(target: RuntimeOwner, reason: HandoffReason, checkpoint: HandoffCheckpoint): Transition {
        val now = clock()
        val cur = (expireIfStale(now) ?: lease) ?: return Transition.Rejected(ControlReject.LEASE_NOT_FOUND)
        val p = pending
        if (cur.state == ControlState.TRANSFERRING && p != null) {
            return if (p.target == target && cur.turnId == checkpoint.turnId && p.hash == checkpoint.hash()) {
                Transition.Applied(cur, emptyList())
            } else {
                Transition.Rejected(ControlReject.HANDOFF_IN_PROGRESS)
            }
        }
        if (cur.state != ControlState.ACTIVE) return Transition.Rejected(ControlReject.LEASE_NOT_ACTIVE)
        if (target == cur.owner) return Transition.Rejected(ControlReject.SAME_OWNER)
        val violations = checkpoint.validate(cur)
        if (violations.isNotEmpty()) return Transition.Rejected(ControlReject.CHECKPOINT_INVALID, violations.first(), violations)
        val id = newHandoffId()
        val transferring = cur.copy(state = ControlState.TRANSFERRING, transferringTo = target, handoffId = id, since = now)
        lease = transferring
        pending = Pending(id, target, checkpoint.hash(), checkpoint)
        return Transition.Applied(transferring, record(HandoffRequested(id, cur.owner, target, cur.epoch + 1, reason, checkpoint.hash(), now)))
    }

    /** 新 Owner 确认已按同一份检查点恢复 → 提交移交（CAS：TRANSFERRING → ACTIVE(new owner, epoch+1)）。 */
    fun confirmReady(checkpointHash: String): Transition {
        val now = clock()
        val cur = (expireIfStale(now) ?: lease) ?: return Transition.Rejected(ControlReject.LEASE_NOT_FOUND)
        val p = pending ?: return Transition.Rejected(ControlReject.HANDOFF_NOT_PENDING)
        if (cur.state != ControlState.TRANSFERRING) return Transition.Rejected(ControlReject.HANDOFF_NOT_PENDING)
        if (checkpointHash != p.hash) return Transition.Rejected(ControlReject.HASH_MISMATCH)
        val committed = cur.copy(epoch = cur.epoch + 1, owner = p.target, state = ControlState.ACTIVE, transferringTo = null, handoffId = null, since = now)
        lease = committed
        pending = null
        return Transition.Applied(committed, record(HandoffCommitted(p.handoffId, p.target, committed.epoch, p.hash, now)))
    }

    /** 放弃挂起移交 → 原 Owner 以原 epoch 恢复。 */
    fun abort(reason: HandoffReason): Transition {
        val now = clock()
        val cur = lease ?: return Transition.Rejected(ControlReject.LEASE_NOT_FOUND)
        val p = pending ?: return Transition.Rejected(ControlReject.HANDOFF_NOT_PENDING)
        if (cur.state != ControlState.TRANSFERRING) return Transition.Rejected(ControlReject.HANDOFF_NOT_PENDING)
        val restored = cur.copy(state = ControlState.ACTIVE, transferringTo = null, handoffId = null, since = now)
        lease = restored
        pending = null
        return Transition.Applied(restored, record(HandoffAborted(p.handoffId, cur.owner, cur.epoch, reason, now)))
    }

    /** 终结回合：只有当前 Owner 的有效 epoch 能关（fencing）。 */
    fun close(owner: RuntimeOwner, epoch: Long, reason: String = REASON_FINISHED): Transition {
        // 不在此处清扫：expireIfStale 的 ACTIVE 闲置分支本身经 close 落 CLOSED，清扫会递归
        val now = clock()
        val cur = lease ?: return Transition.Rejected(ControlReject.LEASE_NOT_FOUND)
        if (!cur.accepts(owner, epoch)) return Transition.Rejected(ControlReject.STALE_EPOCH)
        val closed = cur.copy(state = ControlState.CLOSED, transferringTo = null, handoffId = null, since = now)
        lease = closed
        pending = null
        return Transition.Applied(closed, record(LeaseClosed(cur.turnId, cur.owner, cur.epoch, reason.take(64), now)))
    }

    /** 惰性 TTL 清扫：TRANSFERRING 超时回退 / ACTIVE 闲置过期关闭；发生转移时返回新租约。 */
    fun expireIfStale(now: Long = clock()): RunLease? {
        val cur = lease ?: return null
        return when (cur.state) {
            ControlState.TRANSFERRING ->
                if (now - cur.since >= HANDOFF_TTL_MS) (abort(HandoffReason.TIMEOUT) as? Transition.Applied)?.lease else null
            ControlState.ACTIVE ->
                if (now - cur.since >= LEASE_IDLE_TTL_MS) (close(cur.owner, cur.epoch, REASON_EXPIRED) as? Transition.Applied)?.lease else null
            ControlState.CLOSED -> null
        }
    }

    private fun record(event: ControlEvent): List<ControlEvent> {
        recorded.addLast(event)
        while (recorded.size > HISTORY_LIMIT) recorded.removeFirst()
        return listOf(event)
    }

    companion object {
        const val HANDOFF_TTL_MS = 30_000L
        const val LEASE_IDLE_TTL_MS = 30 * 60_000L
        const val HISTORY_LIMIT = 64
        const val REASON_EXPIRED = "expired"
        const val REASON_FINISHED = "finished"

        fun newHandoffId(): String = Random.nextBytes(8).joinToString("") { (it.toInt() and 0xff).toString(16).padStart(2, '0') }
    }
}
