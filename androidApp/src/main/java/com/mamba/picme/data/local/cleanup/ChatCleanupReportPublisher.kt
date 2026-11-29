package com.mamba.picme.data.local.cleanup

import com.mamba.picme.data.local.ChatMessageDao
import com.mamba.picme.data.local.ChatSessionDao
import com.mamba.picme.data.local.insertPartsMessage
import com.mamba.picme.domain.chat.MessagePart
import com.mamba.picme.domain.chat.ModelInputRole
import com.mamba.picme.domain.cleanup.CleanupPlan
import com.mamba.picme.domain.cleanup.CleanupReportPublisher
import com.mamba.picme.domain.repository.UserSettingsRepository
import kotlinx.coroutines.flow.first

/**
 * 回联战报卡的聊天实现（Agent 清理 M2 Task 10）：方案执行完成后向**当前**聊天会话插一条 agent 消息
 * （单 part [MessagePart.CleanupReport]，数字由引擎算好落在 part 里，不经 LLM）。
 * 当前会话已删则静默跳过——只留任务中心历史（spec §13 开放问题的倾向裁定）。
 */
class ChatCleanupReportPublisher(
    private val chatMessageDao: ChatMessageDao,
    private val chatSessionDao: ChatSessionDao,
    private val settingsRepository: UserSettingsRepository,
) : CleanupReportPublisher {

    override suspend fun publish(plan: CleanupPlan) {
        val sessionId = settingsRepository.chatCurrentSessionIdFlow.first()
        // 会话已删：静默，只留任务中心历史（spec §13 开放问题的倾向裁定）
        if (chatSessionDao.getSession(sessionId) == null) return
        chatSessionDao.touchSession(sessionId)
        chatMessageDao.insertPartsMessage(
            sessionId = sessionId,
            role = ModelInputRole.ASSISTANT,
            parts = listOf(plan.toReportPart()),
            modelUsed = MODEL_USED,
        )
    }

    companion object {
        const val MODEL_USED = "cleanup_plan"
    }
}

/** 方案 → 战报 part；`byCategory` 键 = `CleanupCategory.name`，值 = 该类目下已回收的成员数。 */
internal fun CleanupPlan.toReportPart(): MessagePart.CleanupReport {
    val executed = executedUris.toSet()
    // 同类目多组（每个重复组 / 每个转存来源各成一组）的已回收数相加；toMap 会覆盖只留最后一组
    val byCategory = groups
        .mapNotNull { group ->
            val count = group.members.count { member -> member.uri in executed }
            if (count == 0) null else group.category.name to count
        }
        .groupingBy { entry -> entry.first }
        .fold(0) { acc, entry -> acc + entry.second }
    return MessagePart.CleanupReport(
        partId = "p0",
        planId = id,
        freedBytes = freedBytes,
        trashedCount = executedUris.size,
        selectedCount = selectedUris.size,
        byCategory = byCategory,
        completedAt = completedAt ?: createdAt,
    )
}
