package com.mamba.picme.data.local.cleanup

import com.mamba.picme.data.local.ChatMessageDao
import com.mamba.picme.data.local.ChatSessionDao
import com.mamba.picme.data.local.insertPartsMessage
import com.mamba.picme.domain.chat.CleanupPlanNotice
import com.mamba.picme.domain.chat.MessagePart
import com.mamba.picme.domain.chat.ModelInputRole
import com.mamba.picme.domain.cleanup.CleanupPlanCardPublisher
import java.util.concurrent.atomic.AtomicInteger

/** [CleanupPlanCardPublisher] 的聊天落库实现：一条 assistant 消息、一个 `data_cleanup_plan` part。 */
class ChatCleanupPlanCardPublisher(
    private val chatMessageDao: ChatMessageDao,
    private val chatSessionDao: ChatSessionDao,
) : CleanupPlanCardPublisher {

    override suspend fun publishPlanCard(sessionId: String, planId: String) {
        insert(sessionId, MessagePart.CleanupPlan(partId = "p0", planId = planId), MODEL_PLAN)
    }

    override suspend fun publishNotice(sessionId: String, notice: CleanupPlanNotice) {
        insert(sessionId, MessagePart.CleanupPlan(partId = "p0", planId = "", notice = notice), MODEL_NOTICE)
    }

    /** 「分析完成，方案已更新」卡：带 planId，卡片按它实时读方案；modelUsed 记作方案卡。 */
    override suspend fun publishUpdated(sessionId: String, planId: String) {
        insert(
            sessionId,
            MessagePart.CleanupPlan(partId = "p0", planId = planId, notice = CleanupPlanNotice.ANALYSIS_DONE),
            MODEL_PLAN,
        )
    }

    /** 会话不存在就不写（不凭空建会话）；写入后刷新会话时间。 */
    private suspend fun insert(sessionId: String, part: MessagePart, modelUsed: String) {
        if (chatSessionDao.getSession(sessionId) == null) return
        chatMessageDao.insertPartsMessage(
            sessionId = sessionId,
            role = ModelInputRole.ASSISTANT,
            parts = listOf(part),
            // 同毫秒连发防主键碰撞被 REPLACE 覆盖（同 emitHtmlCardMessage 的序号兜底）
            id = "$MESSAGE_ID_PREFIX${System.currentTimeMillis()}_${seq.incrementAndGet()}",
            modelUsed = modelUsed,
        )
        chatSessionDao.touchSession(sessionId)
    }

    private companion object {
        val seq = AtomicInteger(0)
        const val MESSAGE_ID_PREFIX = "cleanup_plan_"
        const val MODEL_PLAN = "cleanup_plan"
        const val MODEL_NOTICE = "cleanup_notice"
    }
}
