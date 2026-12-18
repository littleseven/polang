package com.mamba.picme.domain.routine

import kotlinx.coroutines.flow.Flow

interface CleanupRoutineRepository {
    val schedule: Flow<CleanupSchedule>
    suspend fun snapshot(): CleanupRoutineSnapshot
    suspend fun updateSchedule(schedule: CleanupSchedule)
    suspend fun savePending(summary: CleanupRoutineSummary)
    suspend fun markReminder(cycleId: String, state: CleanupReminderActionState)
    suspend fun markDelivered(cycleId: String)
    fun reminderState(cycleId: String): Flow<CleanupReminderActionState?>
}
