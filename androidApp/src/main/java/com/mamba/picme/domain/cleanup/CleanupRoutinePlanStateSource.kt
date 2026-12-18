package com.mamba.picme.domain.cleanup

interface CleanupRoutinePlanStateSource {
    suspend fun latestCompletedAt(): Long?
    suspend fun hasActiveExecution(): Boolean
}
