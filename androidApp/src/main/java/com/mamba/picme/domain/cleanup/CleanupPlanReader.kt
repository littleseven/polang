package com.mamba.picme.domain.cleanup

import kotlinx.coroutines.flow.Flow

interface CleanupPlanReader {
    fun observePlan(planId: String): Flow<CleanupPlan?>
    suspend fun getPlan(planId: String): CleanupPlan?
    suspend fun latestOpenPlan(): CleanupPlan?
    suspend fun openPlans(): List<CleanupPlan>
}
