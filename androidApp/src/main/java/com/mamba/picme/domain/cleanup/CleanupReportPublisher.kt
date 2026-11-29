package com.mamba.picme.domain.cleanup

/** 方案执行完成后的回联口（实现 = 向当前聊天会话插战报卡，Agent 清理 M2 Task 10）。 */
fun interface CleanupReportPublisher {
    suspend fun publish(plan: CleanupPlan)
}

/** 只在 COMPLETED 时回联（被停止的方案由方案页与任务中心承接）。 */
suspend fun CleanupReportPublisher.publishIfCompleted(plan: CleanupPlan) {
    if (plan.status == CleanupPlanStatus.COMPLETED) publish(plan)
}
