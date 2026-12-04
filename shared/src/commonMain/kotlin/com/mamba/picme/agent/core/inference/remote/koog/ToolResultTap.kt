package com.mamba.picme.agent.core.inference.remote.koog

import ai.koog.agents.core.dsl.extension.ReceivedToolResults
import kotlin.concurrent.Volatile

/**
 * 工具结果旁路（HYBRID 端侧段检查点数据源，spec《2026-12-03-hybrid-turn-control-plane-design》§11.2 改进项）。
 *
 * 采集点 = 策略图 `nodeExecuteTool → nodeSendToolResult` 之前一条**永不命中的条件边**（[PoLangReActStrategyConfig.toolResultTap]）：
 * Koog 选边时求值条件、节点入场时才检查步数硬顶与应用 transform——因此条件边在硬顶之前必被求值（流式/非流式皆然，
 * server `ToolResultTapOrderingTest` 钉住），而挂在 transform 上的 hook 在流式变体下一无所获；注册表级 Tool 包装则被
 * Koog 反射工具的参数反序列化绕开（JSONObject 强转失败），均不可用。对象身份稳定（不进 agent 重建键比对，与 [ToolLoopGuard]
 * 同款模式），handler 每轮由 agent 包装层替换；回调异常隔离，不影响回合。
 */
class ToolResultTap {
    @Volatile
    private var handler: ((toolName: String, resultText: String) -> Unit)? = null

    fun attach(handler: (toolName: String, resultText: String) -> Unit) {
        this.handler = handler
    }

    fun detach() {
        handler = null
    }

    fun emit(results: ReceivedToolResults) {
        val h = handler ?: return
        results.toolResults.forEach { r ->
            runCatching { h(r.tool, r.output) }
        }
    }
}
