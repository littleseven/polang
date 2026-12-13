package com.mamba.picme.domain.task

import com.mamba.picme.domain.chat.EngineerTaskState
import com.mamba.picme.domain.usertask.UserTask
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class TaskLane { BACKGROUND, ENGINEER }

enum class TaskLifecycle { PENDING, RUNNING, PAUSED, WAITING_APPROVAL, COMPLETED, FAILED, CANCELLED }

enum class TaskAction { PAUSE, RESUME, CANCEL, RETRY, CONTINUE, DELIVER, ABANDON, SKIP_DELIVER }

sealed interface TaskPayload {
    data class User(val task: UserTask) : TaskPayload
    data class Engineer(
        val task: EngineerTaskState,
        val sessionId: String,
        val sessionTitle: String?,
    ) : TaskPayload
}

data class TaskRecord(
    val id: String,
    val lane: TaskLane,
    val kind: String,
    val title: String,
    val status: TaskLifecycle,
    val progress: Float?,
    val supportedActions: Set<TaskAction>,
    val updatedAt: Long,
    val payload: TaskPayload,
)

interface TaskSource {
    val lane: TaskLane
    val records: Flow<List<TaskRecord>>
    suspend fun perform(taskId: String, action: TaskAction)
}

class TaskRegistry(
    private val sources: List<TaskSource>,
    scope: CoroutineScope,
) {
    private val mutableTasks = MutableStateFlow<List<TaskRecord>>(emptyList())
    val tasks: StateFlow<List<TaskRecord>> = mutableTasks.asStateFlow()

    init {
        sources.forEach { source ->
            scope.launch {
                source.records.collect { records ->
                    mutableTasks.update { current ->
                        current.filterNot { it.lane == source.lane }
                            .plus(records)
                            .sortedByDescending { it.updatedAt }
                    }
                }
            }
        }
    }

    val activeCount: StateFlow<Int> = tasks.map { records ->
        records.count { it.status in ACTIVE_STATUSES }
    }.stateIn(scope, SharingStarted.Eagerly, 0)

    suspend fun perform(taskId: String, action: TaskAction) {
        val record = sources.firstNotNullOfOrNull { source ->
            source.records.first().firstOrNull { it.id == taskId }
        } ?: return
        sources.firstOrNull { it.lane == record.lane }?.perform(taskId, action)
    }

    private companion object {
        val ACTIVE_STATUSES = setOf(
            TaskLifecycle.PENDING,
            TaskLifecycle.RUNNING,
            TaskLifecycle.PAUSED,
            TaskLifecycle.WAITING_APPROVAL,
        )
    }
}
