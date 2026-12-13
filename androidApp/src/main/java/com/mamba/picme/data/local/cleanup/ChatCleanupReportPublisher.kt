package com.mamba.picme.data.local.cleanup

import com.mamba.picme.data.local.ChatSessionDao
import com.mamba.picme.domain.artifact.ArtifactContent
import com.mamba.picme.domain.artifact.ArtifactKind
import com.mamba.picme.domain.artifact.RendererHint
import com.mamba.picme.domain.chat.MessagePart
import com.mamba.picme.domain.chat.MessagePartsCodec
import com.mamba.picme.domain.cleanup.CleanupPlan
import com.mamba.picme.domain.cleanup.CleanupReportPublisher
import com.mamba.picme.domain.repository.UserSettingsRepository
import com.mamba.picme.features.chat.artifacts.TaskArtifactDelivery
import kotlinx.coroutines.flow.first

class ChatCleanupReportPublisher(
    private val delivery: TaskArtifactDelivery,
    private val chatSessionDao: ChatSessionDao,
    private val settingsRepository: UserSettingsRepository,
) : CleanupReportPublisher {
    override suspend fun publish(plan: CleanupPlan) {
        val sessionId = settingsRepository.chatCurrentSessionIdFlow.first()
        if (chatSessionDao.getSession(sessionId) == null) return
        val report = plan.toReportPart()
        delivery.publish(
            sessionId = sessionId,
            taskId = plan.id,
            kind = ArtifactKind.CLEANUP_REPORT,
            content = ArtifactContent.Text(MessagePartsCodec.encodePart(report), "application/x-cleanup-report"),
            rendererHint = RendererHint.CLEANUP_REPORT,
            summary = "${report.trashedCount} · ${report.freedBytes}",
            metadata = mapOf("planId" to plan.id),
        )
    }
}

internal fun CleanupPlan.toReportPart(): MessagePart.CleanupReport {
    val executed = executedUris.toSet()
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
