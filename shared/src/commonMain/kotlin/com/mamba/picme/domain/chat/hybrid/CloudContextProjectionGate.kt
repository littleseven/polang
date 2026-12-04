package com.mamba.picme.domain.chat.hybrid

import com.mamba.picme.agent.core.inference.remote.tool.CloudToolProjectionGate

/**
 * 检查点出端闸（[PRIVACY] 红线）：移交前扫描检查点全部文本面，命中 [CloudToolProjectionGate] 的禁出模式即整份拒绝。
 * fail-closed——检查点是推理状态，逐字段脱敏会破坏语义，发送方须先按投影契约重写上下文再移交。
 * 端侧在 Local→Cloud 发起前调用；server 收到 `/handoff` 后对两个方向再跑一次（纵深防御）。
 */
object CloudContextProjectionGate {

    sealed class Verdict {
        data object Ok : Verdict()
        data class Blocked(val hits: List<String>) : Verdict()
    }

    fun evaluate(checkpoint: HandoffCheckpoint): Verdict {
        val hits = checkpoint.textSurfaces().flatMap { CloudToolProjectionGate.forbiddenHits(it) }.distinct()
        return if (hits.isEmpty()) Verdict.Ok else Verdict.Blocked(hits)
    }
}
