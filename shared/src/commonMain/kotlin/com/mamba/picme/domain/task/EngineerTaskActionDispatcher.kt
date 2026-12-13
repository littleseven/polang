package com.mamba.picme.domain.task

import com.mamba.picme.domain.chat.EngineerTaskState

class EngineerTaskActionDispatcher {
    private var handler: (suspend (sessionId: String, task: EngineerTaskState, action: TaskAction) -> Unit)? = null

    fun register(handler: suspend (sessionId: String, task: EngineerTaskState, action: TaskAction) -> Unit) {
        this.handler = handler
    }

    suspend fun perform(sessionId: String, task: EngineerTaskState, action: TaskAction) {
        checkNotNull(handler) { "No active chat handler for engineer task actions" }
            .invoke(sessionId, task, action)
    }
}
