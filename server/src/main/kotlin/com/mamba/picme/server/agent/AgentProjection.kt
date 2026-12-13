package com.mamba.picme.server.agent

import com.mamba.picme.agent.core.inference.remote.koog.KoogMessageMemory
import com.mamba.picme.agent.core.inference.remote.koog.SessionCompaction
import com.mamba.picme.domain.chat.openui.OpenUiProgramSummary

/**
 * 事件流 → LLM 视图投影（ADR-018 决策 1 的 Condenser 最小实现；OpenHands「Condenser
 * 投影历史给模型」同构，策略可替换）。
 *
 * M1 规则（测试钉死，见 AgentProjectionTest）：
 * - Message 事件按 role 列直映射，保持事件序；
 * - Action / Observation / Finish 不进跨轮视图（当轮工具循环由 Koog 策略在内存承载；
 *   跨轮时工具细节已由 assistant 的总结性 Message 覆盖）；
 * - 最新一条 Condensation 投影为紧跟原始 system 之后的一条 system 消息，
 *   其覆盖范围（id <= upToEventId）内的 Message 不再重复投影。
 *
 * M3 投影预算（2026-12-02，与端侧 `KoogMessageMemory` 同口径；事件流仍是唯一真相，这里只裁 LLM 视图）：
 * - 近 [PROTECTED_RECENT_TURNS] 个用户轮（含其 assistant 回复）原文投影；
 * - 更早的 assistant 消息若是 OpenUI 程序（turn-native 终稿），只投影其降级摘要一行
 *   （单条程序 2~4k token → ≤80 字符；模型仍知道前几轮给用户看过什么卡）；
 * - 投影总量按 [budgetTokens]（CJK 感知估算）从旧到新丢对话消息，最新一条永不丢；
 *   头部 system / Condensation 摘要恒保留。
 */

/** 投影产物：与 Koog Message 解耦的中间表示（纯 Kotlin，便于单测不拉 Koog）。 */
sealed class ProjectedMessage {
    abstract val content: String

    data class System(override val content: String) : ProjectedMessage()
    data class User(override val content: String) : ProjectedMessage()
    data class Assistant(override val content: String) : ProjectedMessage()
}

object AgentProjection {

    /** 近 N 个用户轮原文保留（同端侧 `KoogMessageMemory.PROTECTED_RECENT_TURNS`）。 */
    const val PROTECTED_RECENT_TURNS: Int = 3

    /** 旧回合 OpenUI 程序的投影形态：明示"已展示过卡片"，摘要取程序 `// summary:` 行。 */
    internal fun agedProgramProjection(program: String): String {
        val summary = OpenUiProgramSummary.extractFallbackSummary(program)
        return if (summary.isEmpty()) "[已展示卡片]" else "[已展示卡片] $summary"
    }

    /**
     * 事件的模型视图内容（老化后）：assistant 的 OpenUI 程序 → 摘要行，其余原样。
     * 投影老化与 [AgentCondenser] 的预算估算 / 摘要输入共用同一口径。
     */
    internal fun agedContent(event: AgentEvent): String {
        if (event.payload is AgentEventPayload.Artifact) {
            val summary = event.payload.draft.fallbackSummary
            return if (summary.isEmpty()) "[已展示卡片]" else "[已展示卡片] $summary"
        }
        val content = (event.payload as? AgentEventPayload.Message)?.content ?: return ""
        return if (event.role == AgentEventRole.ASSISTANT && OpenUiProgramSummary.looksLikeProgram(content)) {
            agedProgramProjection(content)
        } else {
            content
        }
    }

    /**
     * Condensation.summary 的模型可读渲染：编码的 [com.mamba.picme.agent.core.inference.remote.koog.SessionCompaction]
     * → `slots.render()`；纯文本（旧格式 / 自由文本降级）原样放行。
     */
    internal fun renderSummary(summary: String): String =
        SessionCompaction.decode(summary)?.slots?.render()?.ifBlank { summary } ?: summary

    fun project(
        events: List<AgentEvent>,
        budgetTokens: Int = KoogMessageMemory.DEFAULT_BUDGET_TOKENS,
        protectedRecentTurns: Int = PROTECTED_RECENT_TURNS,
    ): List<ProjectedMessage> {
        val latestCondensation = events
            .lastOrNull { it.payload is AgentEventPayload.Condensation }
            ?.payload as? AgentEventPayload.Condensation

        val head = ArrayList<ProjectedMessage>(2)
        // 原始 system 消息恒保留（人格/约束不被压缩），摘要紧随其后
        events.filter {
            it.payload is AgentEventPayload.Message && it.role == AgentEventRole.SYSTEM
        }.forEach { head += ProjectedMessage.System((it.payload as AgentEventPayload.Message).content) }
        if (latestCondensation != null) {
            head += ProjectedMessage.System(renderSummary(latestCondensation.summary))
        }

        val coveredUpTo = latestCondensation?.upToEventId ?: 0L
        val dialogue = events.mapNotNull { e ->
            val payload = e.payload
            if (payload is AgentEventPayload.Artifact) {
                return@mapNotNull ProjectedMessage.Assistant(agedContent(e))
            }
            if (payload !is AgentEventPayload.Message) return@mapNotNull null
            if (e.role == AgentEventRole.SYSTEM) return@mapNotNull null // 已在头部处理
            if (e.id <= coveredUpTo) return@mapNotNull null
            when (e.role) {
                AgentEventRole.USER -> ProjectedMessage.User(payload.content)
                AgentEventRole.ASSISTANT -> ProjectedMessage.Assistant(payload.content)
                // tool/system 角色的 Message 不投影（M1 无此用例；防御）
                else -> null
            }
        }
        val aged = ageOldPrograms(dialogue, protectedRecentTurns)
        return head + trimToBudget(head, aged, budgetTokens)
    }

    /** 保护区外的 assistant OpenUI 程序 → 摘要一行；用户消息与保护区原文不动。 */
    private fun ageOldPrograms(
        dialogue: List<ProjectedMessage>,
        protectedRecentTurns: Int,
    ): List<ProjectedMessage> {
        val boundaries = dialogue.indices.filter { dialogue[it] is ProjectedMessage.User }
        val protectFrom =
            if (boundaries.size > protectedRecentTurns) boundaries[boundaries.size - protectedRecentTurns] else 0
        return dialogue.mapIndexed { index, message ->
            val assistant = message as? ProjectedMessage.Assistant ?: return@mapIndexed message
            if (index >= protectFrom || !OpenUiProgramSummary.looksLikeProgram(assistant.content)) {
                message
            } else {
                assistant.copy(content = agedProgramProjection(assistant.content))
            }
        }
    }

    /** 头部恒保留；对话总量（含头部）超预算时从旧到新丢，最新一条永不丢。 */
    private fun trimToBudget(
        head: List<ProjectedMessage>,
        dialogue: List<ProjectedMessage>,
        budgetTokens: Int,
    ): List<ProjectedMessage> {
        var total = head.sumOf { KoogMessageMemory.estimateTokens(it.content) } +
            dialogue.sumOf { KoogMessageMemory.estimateTokens(it.content) }
        val kept = dialogue.toMutableList()
        while (total > budgetTokens && kept.size > 1) {
            total -= KoogMessageMemory.estimateTokens(kept.first().content)
            kept.removeAt(0)
        }
        return kept
    }
}
