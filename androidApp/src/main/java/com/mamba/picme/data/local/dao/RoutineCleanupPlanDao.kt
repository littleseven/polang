package com.mamba.picme.data.local.dao

import androidx.room.Dao
import androidx.room.Query

@Dao
interface RoutineCleanupPlanDao {
    @Query("SELECT MAX(completedAt) FROM cleanup_plan WHERE status = 'COMPLETED'")
    suspend fun latestCompletedAt(): Long?

    @Query("SELECT EXISTS(SELECT 1 FROM cleanup_plan WHERE status = 'EXECUTING' LIMIT 1)")
    suspend fun hasActiveExecution(): Boolean
}
