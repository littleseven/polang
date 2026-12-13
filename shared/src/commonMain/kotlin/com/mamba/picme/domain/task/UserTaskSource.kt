package com.mamba.picme.domain.task

import com.mamba.picme.domain.usertask.UserTask
import com.mamba.picme.domain.usertask.UserTaskAction
import com.mamba.picme.domain.usertask.UserTaskRegistry
import com.mamba.picme.domain.usertask.UserTaskStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class UserTaskSource(
    private val registry: UserTaskRegistry,
) : TaskSource {
    override val lane: TaskLane = TaskLane.BACKGROUND
    override val records: Flow<List<TaskRecord>> = registry.tasks.map { tasks -> tasks.map { it.toRecord() } }

    override suspend fun perform(taskId: String, action: TaskAction) {
        registry.perform(taskId, UserTaskAction.valueOf(action.name))
    }
}

private fun UserTask.toRecord(): TaskRecord = TaskRecord(
    id = id,
    lane = TaskLane.BACKGROUND,
    kind = kind.name,
    title = displayName ?: kind.name,
    status = when (status) {
        UserTaskStatus.PENDING -> TaskLifecycle.PENDING
        UserTaskStatus.RUNNING -> TaskLifecycle.RUNNING
        UserTaskStatus.PAUSED -> TaskLifecycle.PAUSED
        UserTaskStatus.COMPLETED -> TaskLifecycle.COMPLETED
        UserTaskStatus.FAILED -> TaskLifecycle.FAILED
        UserTaskStatus.CANCELLED -> TaskLifecycle.CANCELLED
    },
    progress = progress,
    supportedActions = supportedActions.mapNotNull { action ->
        runCatching { TaskAction.valueOf(action.name) }.getOrNull()
    }.toSet(),
    updatedAt = updatedAt,
    payload = TaskPayload.User(this),
)
