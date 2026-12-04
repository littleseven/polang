package com.mamba.picme.domain.chat.hybrid

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** 推理主体（控制权持有方）：端侧 harness / 云端 harness。wire 小写，枚举名不入线格式。 */
@Serializable
enum class RuntimeOwner(val wire: String) {
    @SerialName("local") LOCAL("local"),
    @SerialName("cloud") CLOUD("cloud");

    companion object {
        fun fromWire(wire: String): RuntimeOwner? = entries.firstOrNull { it.wire == wire }
    }
}

/**
 * 租约状态：ACTIVE = 单 Owner 可推理；TRANSFERRING = 移交挂起（双方均不得发起新推理/新事件）；
 * CLOSED = 回合终结（保留到被下一回合 open 替换，用于拒绝迟到事件）。
 */
@Serializable
enum class ControlState(val wire: String) {
    @SerialName("active") ACTIVE("active"),
    @SerialName("transferring") TRANSFERRING("transferring"),
    @SerialName("closed") CLOSED("closed");

    companion object {
        fun fromWire(wire: String): ControlState? = entries.firstOrNull { it.wire == wire }
    }
}

/** 移交原因闭集：只用于审计与 UI 提示，不参与授权判定。TIMEOUT 由系统产生（移交超时自动回退）。 */
@Serializable
enum class HandoffReason {
    USER_REQUEST,
    ESCALATE_COMPLEXITY,
    RETURN_LOCAL_EXECUTION,
    LOCALITY_REQUIRED,
    PRIVACY,
    NETWORK,
    FAILURE,
    TIMEOUT;

    companion object {
        fun fromWire(wire: String): HandoffReason? = entries.firstOrNull { it.name == wire }
    }
}

/**
 * 回合租约：同一逻辑回合内任一时刻唯一 Owner。每次成功移交 epoch +1；
 * [accepts] 是 fencing 判定——端云 reducer 只接受当前 Owner 当前 epoch 的事件，旧 Owner 迟到事件一律丢弃。
 */
@Serializable
data class RunLease(
    val sessionId: String,
    val turnId: String,
    val epoch: Long,
    val owner: RuntimeOwner,
    val state: ControlState,
    val transferringTo: RuntimeOwner? = null,
    val handoffId: String? = null,
    val since: Long,
) {
    /** 用户可见回合不变（userSessionId/turnId 固定），运行时身份随 epoch 变化。 */
    val runId: String get() = "$turnId:$epoch"

    fun accepts(owner: RuntimeOwner, epoch: Long): Boolean =
        state == ControlState.ACTIVE && this.owner == owner && this.epoch == epoch
}

/** 跨段预算：随检查点交接，避免每次移交重置步数/时长（12-02 熔断与硬顶的教训）。 */
@Serializable
data class TurnBudget(
    val maxSteps: Int,
    val stepsUsed: Int,
    val maxElapsedMs: Long,
    val elapsedMs: Long,
) {
    val exhausted: Boolean get() = stepsUsed >= maxSteps || elapsedMs >= maxElapsedMs
    val valid: Boolean get() = maxSteps > 0 && stepsUsed >= 0 && maxElapsedMs > 0 && elapsedMs >= 0
}

/** 控制事件族：每次成功转移产出一条，可审计、可回放（AG-UI CUSTOM 下行在 H3 接线）。 */
@Serializable
sealed class ControlEvent {
    abstract val at: Long

    @Serializable
    @SerialName("lease_opened")
    data class LeaseOpened(val turnId: String, val owner: RuntimeOwner, val epoch: Long, override val at: Long) : ControlEvent()

    @Serializable
    @SerialName("handoff_requested")
    data class HandoffRequested(
        val handoffId: String,
        val from: RuntimeOwner,
        val to: RuntimeOwner,
        val nextEpoch: Long,
        val reason: HandoffReason,
        val checkpointHash: String,
        override val at: Long,
    ) : ControlEvent()

    @Serializable
    @SerialName("handoff_committed")
    data class HandoffCommitted(
        val handoffId: String,
        val owner: RuntimeOwner,
        val epoch: Long,
        val checkpointHash: String,
        override val at: Long,
    ) : ControlEvent()

    @Serializable
    @SerialName("handoff_aborted")
    data class HandoffAborted(
        val handoffId: String,
        val owner: RuntimeOwner,
        val epoch: Long,
        val reason: HandoffReason,
        override val at: Long,
    ) : ControlEvent()

    @Serializable
    @SerialName("lease_closed")
    data class LeaseClosed(
        val turnId: String,
        val owner: RuntimeOwner,
        val epoch: Long,
        val reason: String,
        override val at: Long,
    ) : ControlEvent()
}

/** 拒绝码闭集：端云共用，HTTP `error` 字段同源。 */
object ControlReject {
    const val TURN_IN_FLIGHT = "turn_in_flight"
    const val TURN_ALREADY_OPEN = "turn_already_open"
    const val LEASE_NOT_FOUND = "lease_not_found"
    const val LEASE_NOT_ACTIVE = "lease_not_active"
    const val SAME_OWNER = "same_owner"
    const val CHECKPOINT_INVALID = "checkpoint_invalid"
    const val BUDGET_EXHAUSTED = "budget_exhausted"
    const val HANDOFF_IN_PROGRESS = "handoff_in_progress"
    const val HASH_MISMATCH = "checkpoint_hash_mismatch"
    const val HANDOFF_NOT_PENDING = "handoff_not_pending"
    const val STALE_EPOCH = "stale_epoch"
    const val CHECKPOINT_TOO_LARGE = "checkpoint_too_large"
    const val PROJECTION_REJECTED = "projection_rejected"
}
