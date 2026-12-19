package com.mamba.picme.data.local.cleanup

import com.mamba.picme.data.local.ChatSessionDao
import com.mamba.picme.domain.artifact.ArtifactContent
import com.mamba.picme.domain.artifact.ArtifactKind
import com.mamba.picme.domain.artifact.RendererHint
import com.mamba.picme.domain.chat.MessagePart
import com.mamba.picme.domain.chat.MessagePartsCodec
import com.mamba.picme.domain.routine.CleanupReminderActionState
import com.mamba.picme.domain.routine.CleanupRoutineRepository
import com.mamba.picme.features.chat.artifacts.TaskArtifactDelivery

class ChatCleanupReminderPublisher(
    private val delivery: TaskArtifactDelivery,
    private val chatSessionDao: ChatSessionDao,
    private val routineRepository: CleanupRoutineRepository,
) {
    suspend fun deliverPending(sessionId: String) {
        val pending = routineRepository.snapshot().pending ?: return
        if (pending.state != CleanupReminderActionState.PENDING) return
        val summary = pending.summary
        if (pending.deliveredCycleId == summary.cycleId) return
        if (chatSessionDao.getSession(sessionId) == null) return
        val part = MessagePart.CleanupReminder(
            partId = "p0",
            cycleId = summary.cycleId,
            candidateCount = summary.candidateCount,
            reclaimBytes = summary.reclaimBytes,
            topSources = summary.topSources.map { it.name },
            analyzedAt = summary.analyzedAt,
        )
        delivery.publish(
            sessionId = sessionId,
            taskId = "cleanup_reminder:${summary.cycleId}",
            kind = ArtifactKind.CLEANUP_REMINDER,
            content = ArtifactContent.Text(
                MessagePartsCodec.encodePart(part),
                "application/x-cleanup-reminder",
            ),
            rendererHint = RendererHint.CLEANUP_REMINDER,
            summary = "${summary.candidateCount} · ${summary.reclaimBytes}",
            metadata = mapOf("cycleId" to summary.cycleId),
        )
        routineRepository.markDelivered(summary.cycleId)
    }
}
