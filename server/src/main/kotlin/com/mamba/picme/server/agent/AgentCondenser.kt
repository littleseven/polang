package com.mamba.picme.server.agent

import ai.koog.prompt.message.Message
import ai.koog.prompt.message.RequestMetaInfo
import ai.koog.prompt.message.ResponseMetaInfo
import com.mamba.picme.agent.core.inference.remote.koog.CompactionPrompt
import com.mamba.picme.agent.core.inference.remote.koog.CompactionSlots
import com.mamba.picme.agent.core.inference.remote.koog.KoogMessageMemory
import com.mamba.picme.agent.core.inference.remote.koog.SessionCompaction
import com.mamba.picme.agent.core.inference.remote.koog.SummaryGenerator
import org.slf4j.LoggerFactory
import kotlin.time.Clock

private val logger = LoggerFactory.getLogger("picme-agent")

/**
 * 云端会话滚动摘要（ADR-018 Condenser 的 LLM 一侧；2026-12-02，与端侧 `SessionCompactor` 同构）。
 *
 * 滑动窗口 = [AgentProjection] 的确定性预算（旧程序只留摘要行、总量封顶）；本类补上"滚动摘要"：
 * 未被上一条 Condensation 覆盖的对话（旧摘要 + 近轮）超出 [budgetTokens] 且保护区外有候选轮时，
 * 把候选轮压缩成四槽位摘要，增量合并进上一版，产出一条 [AgentEventPayload.Condensation]
 *（summary = 编码的 [SessionCompaction] JSON，投影时渲染成可读文本）。
 *
 * - 候选轮送摘要器前先老化：assistant 的 OpenUI 程序只送 `// summary:` 行（单条程序 2~4k token → ≤80 字符）；
 * - 近 [protectedRecentTurns] 个用户轮永不入摘要（模型仍需原文引用刚展示过的卡）；
 * - 摘要请求失败 / 输出不可解析 → 返回 null 静默跳过，投影预算兜底，绝不阻断对话；
 * - 事件流不改写：只追加 Condensation，`upToEventId` 之前的消息由投影剔除。
 */
class AgentCondenser(
    private val generator: SummaryGenerator,
    private val budgetTokens: Int = KoogMessageMemory.DEFAULT_BUDGET_TOKENS,
    private val protectedRecentTurns: Int = AgentProjection.PROTECTED_RECENT_TURNS,
) {

    /** 返回本轮应落流的 Condensation 载荷；无需压缩 / 无候选 / 失败 → null。 */
    suspend fun maybeCondense(history: List<AgentEvent>): AgentEventPayload.Condensation? {
        val previousPayload = history
            .lastOrNull { it.payload is AgentEventPayload.Condensation }
            ?.payload as? AgentEventPayload.Condensation
        val previous = previousPayload?.let { SessionCompaction.decode(it.summary) }
        val coveredUpTo = previousPayload?.upToEventId ?: 0L

        val dialogue = history.filter { event ->
            event.id > coveredUpTo &&
                event.payload is AgentEventPayload.Message &&
                (event.role == AgentEventRole.USER || event.role == AgentEventRole.ASSISTANT)
        }
        val previousText = previousPayload?.let { AgentProjection.renderSummary(it.summary) } ?: ""
        val total = KoogMessageMemory.estimateTokens(previousText) +
            dialogue.sumOf { KoogMessageMemory.estimateTokens(AgentProjection.agedContent(it)) }
        if (total <= budgetTokens) return null

        val boundaries = dialogue.indices.filter { dialogue[it].role == AgentEventRole.USER }
        val protectFrom =
            if (boundaries.size > protectedRecentTurns) boundaries[boundaries.size - protectedRecentTurns] else 0
        // 保护区外无候选（全是近轮）：交给投影预算硬裁
        if (protectFrom == 0) return null
        val candidates = dialogue.take(protectFrom)

        val promptText = CompactionPrompt.build(previous, candidates.map(::toKoogMessage))
        val raw = try {
            generator.generate(promptText)
        } catch (exception: Exception) {
            logger.warn("rolling summary request failed, skip this round: {}", exception.message)
            return null
        }
        val newSlots = CompactionSlots.parseSlots(raw)
        val merged = previous?.slots?.merge(newSlots) ?: newSlots
        val compaction = SessionCompaction(
            version = (previous?.version ?: 0) + 1,
            slots = merged,
            compactedUpToTurnId = candidates.count { it.role == AgentEventRole.USER },
            createdAt = Clock.System.now().toEpochMilliseconds(),
        )
        return AgentEventPayload.Condensation(
            summary = SessionCompaction.encode(compaction),
            upToEventId = candidates.last().id,
        )
    }

    private fun toKoogMessage(event: AgentEvent): Message {
        val content = AgentProjection.agedContent(event)
        return if (event.role == AgentEventRole.USER) {
            Message.User(content, RequestMetaInfo.Empty)
        } else {
            Message.Assistant(content, ResponseMetaInfo.Empty)
        }
    }
}
