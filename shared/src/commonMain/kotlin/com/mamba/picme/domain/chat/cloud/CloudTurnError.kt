package com.mamba.picme.domain.chat.cloud

import com.mamba.picme.agent.core.inference.remote.koog.ToolLoopGuard

/** 云端回合 RUN_ERROR message 的端侧文案类别（稳定原因码契约，与 server AgentRunner 抛出的原因码同源）。 */
enum class CloudTurnErrorKind {
    /** 工具循环熔断 / Koog 步数硬顶：映射与本地路径同一条五语文案（Android `chat_agent_loop_stuck`）。 */
    LOOP_STUCK,

    /** 其它服务端错误：文案由调用方兜底。 */
    OTHER,
}

/**
 * RUN_ERROR message → 文案类别。contains 容错（网关/路由可能包裹 message）；null/空/未知一律 [CloudTurnErrorKind.OTHER]。
 */
fun cloudTurnErrorKind(message: String?): CloudTurnErrorKind =
    if (message != null &&
        (ToolLoopGuard.TRIPPED_REASON in message || ToolLoopGuard.MAX_ITERATIONS_REASON in message)
    ) {
        CloudTurnErrorKind.LOOP_STUCK
    } else {
        CloudTurnErrorKind.OTHER
    }
