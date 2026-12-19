package com.mamba.picme.domain.routine

import com.mamba.picme.domain.organize.AppSource

enum class CleanupCadence { OFF, WEEKLY, MONTHLY }

enum class CleanupReminderActionState { PENDING, OPENED, IGNORED, DISABLED }

data class CleanupSchedule(
    val cadence: CleanupCadence = CleanupCadence.OFF,
    val hour: Int = 20,
    val minute: Int = 0,
    val dayOfWeek: Int = 7,
    val dayOfMonth: Int = 1,
)

data class CleanupRoutineSummary(
    val cycleId: String,
    val candidateCount: Int,
    val reclaimBytes: Long,
    val newCandidateCount: Int,
    val deltaBytes: Long,
    val topSources: List<AppSource>,
    val analyzedAt: Long,
)

data class CleanupReminderRecord(
    val summary: CleanupRoutineSummary,
    val state: CleanupReminderActionState = CleanupReminderActionState.PENDING,
    val deliveredCycleId: String? = null,
)

data class CleanupRoutineSnapshot(
    val schedule: CleanupSchedule = CleanupSchedule(),
    val pending: CleanupReminderRecord? = null,
    val lastShownSummary: CleanupRoutineSummary? = null,
    val reminderStates: Map<String, CleanupReminderActionState> = emptyMap(),
)
