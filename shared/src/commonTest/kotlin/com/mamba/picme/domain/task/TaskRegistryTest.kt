package com.mamba.picme.domain.task

import com.mamba.picme.domain.chat.EngineerTaskState
import com.mamba.picme.domain.chat.EngineerTaskStatus
import com.mamba.picme.domain.usertask.UserTask
import com.mamba.picme.domain.usertask.UserTaskKind
import com.mamba.picme.domain.usertask.UserTaskStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TaskRegistryTest {
    @Test fun registryMergesSourcesAndRoutesActionsByLane() = runTest {
        val background = FakeSource(TaskLane.BACKGROUND)
        val engineer = FakeSource(TaskLane.ENGINEER)
        background.flow.value = listOf(
            TaskRecord(
                id = "tag-1",
                lane = TaskLane.BACKGROUND,
                kind = "TAG_SCAN",
                title = "扫描",
                status = TaskLifecycle.RUNNING,
                progress = 0.2f,
                supportedActions = setOf(TaskAction.CANCEL),
                updatedAt = 10,
                payload = TaskPayload.User(
                    UserTask(
                        id = "tag-1", kind = UserTaskKind.TAG_SCAN, displayName = null,
                        status = UserTaskStatus.RUNNING, progress = 0.2f, progressText = null,
                        etaMs = null, errorCode = null, errorDetail = null,
                        supportedActions = emptySet(), destination = com.mamba.picme.domain.usertask.UserTaskDestination.TAG_SCAN_CONTROL,
                        updatedAt = 10,
                    ),
                ),
            ),
        )
        engineer.flow.value = listOf(
            TaskRecord(
                id = "eng-1", lane = TaskLane.ENGINEER, kind = "ENGINEER", title = "修复",
                status = TaskLifecycle.WAITING_APPROVAL, progress = null,
                supportedActions = setOf(TaskAction.CONTINUE), updatedAt = 20,
                payload = TaskPayload.Engineer(
                    EngineerTaskState("eng-1", "修复", status = EngineerTaskStatus.AWAITING_CONTINUE, startedAtMs = 1, updatedAtMs = 20),
                    sessionId = "s1", sessionTitle = null,
                ),
            ),
        )
        val scope = TestScope(UnconfinedTestDispatcher(testScheduler))
        val registry = TaskRegistry(listOf(background, engineer), scope)
        advanceUntilIdle()

        registry.perform("eng-1", TaskAction.CONTINUE)
        advanceUntilIdle()

        assertEquals(listOf("eng-1", "tag-1"), registry.tasks.value.map { it.id })
        assertEquals("eng-1:CONTINUE", engineer.actions.single())
        assertTrue(background.actions.isEmpty())
        scope.cancel()
    }

    private class FakeSource(override val lane: TaskLane) : TaskSource {
        val flow = MutableStateFlow<List<TaskRecord>>(emptyList())
        val actions = mutableListOf<String>()
        override val records: Flow<List<TaskRecord>> get() = flow
        override suspend fun perform(taskId: String, action: TaskAction) {
            actions += "$taskId:$action"
        }
    }
}
