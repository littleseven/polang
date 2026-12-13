package com.mamba.picme.features.chat.taskcenter

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.mamba.picme.domain.chat.taskcenter.TaskCenterItem
import com.mamba.picme.domain.chat.taskcenter.TaskCenterList
import com.mamba.picme.domain.chat.taskcenter.TaskCenterPartition
import com.mamba.picme.domain.task.TaskAction
import com.mamba.picme.domain.task.TaskLane
import com.mamba.picme.domain.task.TaskPayload
import com.mamba.picme.domain.task.TaskRegistry
import com.mamba.picme.domain.usertask.UserTask
import com.mamba.picme.domain.usertask.UserTaskAction
import com.mamba.picme.domain.usertask.UserTaskMapping
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class TaskCenterViewModel(
    private val registry: TaskRegistry,
) : ViewModel() {
    val taskList: StateFlow<TaskCenterList?> = registry.tasks.map { records ->
        val items = records.mapNotNull { record ->
            val payload = record.payload as? TaskPayload.Engineer ?: return@mapNotNull null
            TaskCenterItem(
                sessionId = payload.sessionId,
                title = record.title,
                sessionTitle = payload.sessionTitle,
                task = payload.task,
            )
        }
        TaskCenterPartition.partition(items)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val userTasks: StateFlow<List<UserTask>> = registry.tasks.map { records ->
        records.filter { it.lane == TaskLane.BACKGROUND }.mapNotNull { (it.payload as? TaskPayload.User)?.task }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val activeUserTaskCount: StateFlow<Int> = userTasks.map { tasks ->
        tasks.count { UserTaskMapping.isActive(it.status) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    fun performUserTaskAction(taskId: String, action: UserTaskAction) {
        viewModelScope.launch { registry.perform(taskId, TaskAction.valueOf(action.name)) }
    }

    fun performEngineerTaskAction(taskId: String, action: TaskAction) {
        viewModelScope.launch { registry.perform(taskId, action) }
    }
}
