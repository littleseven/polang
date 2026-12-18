package com.mamba.picme.features.chat.components

import com.mamba.picme.domain.routine.CleanupReminderActionState
import kotlinx.coroutines.flow.Flow

data class CleanupReminderActions(
    val state: (String) -> Flow<CleanupReminderActionState?>,
    val onOpen: (String) -> Unit,
    val onIgnore: (String) -> Unit,
    val onDisable: (String) -> Unit,
    val onDeliver: (String) -> Unit,
)
