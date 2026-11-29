package com.mamba.picme.domain.cleanup

import com.mamba.picme.domain.chat.CleanupPlanNotice

/**
 * 把 AI 清理的进展写进聊天会话（实现见 data/local/cleanup 的 `ChatCleanupPlanCardPublisher`）。
 * 只负责「插卡」，不含任何清理动作。
 */
interface CleanupPlanCardPublisher {
    /** 方案摘要卡：插进发起请求的会话 [sessionId]。part 只存 planId，卡片渲染时实时读方案。 */
    suspend fun publishPlanCard(sessionId: String, planId: String)

    /** 通知卡：后台生成方案的结局（失败 / 没有可清理内容）——快路径的结局直接回给 LLM。 */
    suspend fun publishNotice(sessionId: String, notice: CleanupPlanNotice)

    /** 「分析完成，方案已更新」卡（D5）：带 planId 的通知卡，卡片照常渲染方案并带入口。 */
    suspend fun publishUpdated(sessionId: String, planId: String)
}
