package com.mamba.picme.data.local.cleanup

import com.mamba.picme.data.local.ChatSessionDao
import com.mamba.picme.domain.artifact.ArtifactContent
import com.mamba.picme.domain.artifact.ArtifactKind
import com.mamba.picme.domain.artifact.RendererHint
import com.mamba.picme.domain.chat.CleanupPlanNotice
import com.mamba.picme.domain.cleanup.CleanupPlanCardPublisher
import com.mamba.picme.features.chat.artifacts.TaskArtifactDelivery

class ChatCleanupPlanCardPublisher(
    private val delivery: TaskArtifactDelivery,
    private val chatSessionDao: ChatSessionDao,
) : CleanupPlanCardPublisher {
    override suspend fun publishPlanCard(sessionId: String, planId: String) {
        publish(sessionId, planId, null)
    }

    override suspend fun publishNotice(sessionId: String, notice: CleanupPlanNotice) {
        publish(sessionId, "", notice)
    }

    override suspend fun publishUpdated(sessionId: String, planId: String) {
        publish(sessionId, planId, CleanupPlanNotice.ANALYSIS_DONE)
    }

    private suspend fun publish(sessionId: String, planId: String, notice: CleanupPlanNotice?) {
        if (chatSessionDao.getSession(sessionId) == null) return
        delivery.publish(
            sessionId = sessionId,
            taskId = planId.ifBlank { "notice" },
            kind = ArtifactKind.CLEANUP_PLAN,
            content = ArtifactContent.Reference(planId, "application/x-cleanup-plan"),
            rendererHint = RendererHint.CLEANUP_PLAN,
            summary = notice?.name ?: planId,
            metadata = buildMap {
                put("planId", planId)
                notice?.let { put("notice", it.name) }
            },
        )
    }
}
