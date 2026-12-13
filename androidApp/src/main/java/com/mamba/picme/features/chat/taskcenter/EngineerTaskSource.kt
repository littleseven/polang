package com.mamba.picme.features.chat.taskcenter

import com.mamba.picme.data.local.ChatMessageDao
import com.mamba.picme.data.local.ChatSessionDao
import com.mamba.picme.data.local.taskCardStateOrNull
import com.mamba.picme.domain.chat.EngineerTaskStatus
import com.mamba.picme.domain.task.EngineerTaskActionDispatcher
import com.mamba.picme.domain.task.TaskAction
import com.mamba.picme.domain.task.TaskLane
import com.mamba.picme.domain.task.TaskLifecycle
import com.mamba.picme.domain.task.TaskPayload
import com.mamba.picme.domain.task.TaskRecord
import com.mamba.picme.domain.task.TaskSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first

class EngineerTaskSource(
    private val messages: ChatMessageDao,
    sessions: ChatSessionDao,
    private val dispatcher: EngineerTaskActionDispatcher,
) : TaskSource {
    override val lane: TaskLane = TaskLane.ENGINEER
    override val records: Flow<List<TaskRecord>> = combine(
        messages.getTaskCardMessages(),
        sessions.getAllSessions(),
    ) { entities, sessionList ->
        val titles = sessionList.associate { it.sessionId to it.title }
        entities.mapNotNull { entity ->
            val task = entity.taskCardStateOrNull() ?: return@mapNotNull null
            TaskRecord(
                id = task.taskId,
                lane = TaskLane.ENGINEER,
                kind = "ENGINEER",
                title = task.sourceText.take(50),
                status = task.status.toLifecycle(),
                progress = null,
                supportedActions = task.status.supportedActions(),
                updatedAt = task.updatedAtMs,
                payload = TaskPayload.Engineer(task, entity.sessionId, titles[entity.sessionId]),
            )
        }
    }

    override suspend fun perform(taskId: String, action: TaskAction) {
        val payload = records.first().firstOrNull { it.id == taskId }?.payload as? TaskPayload.Engineer ?: return
        dispatcher.perform(payload.sessionId, payload.task, action)
    }
}

private fun EngineerTaskStatus.toLifecycle(): TaskLifecycle = when (this) {
    EngineerTaskStatus.RUNNING -> TaskLifecycle.RUNNING
    EngineerTaskStatus.AWAITING_CONTINUE,
    EngineerTaskStatus.AWAITING_DELIVER,
    -> TaskLifecycle.WAITING_APPROVAL
    EngineerTaskStatus.COMPLETED -> TaskLifecycle.COMPLETED
    EngineerTaskStatus.FAILED -> TaskLifecycle.FAILED
}

private fun EngineerTaskStatus.supportedActions(): Set<TaskAction> = when (this) {
    EngineerTaskStatus.AWAITING_CONTINUE -> setOf(TaskAction.CONTINUE, TaskAction.ABANDON)
    EngineerTaskStatus.AWAITING_DELIVER -> setOf(TaskAction.DELIVER, TaskAction.SKIP_DELIVER)
    EngineerTaskStatus.FAILED -> setOf(TaskAction.RETRY)
    else -> emptySet()
}
