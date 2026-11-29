package com.mamba.picme.domain.cleanup

/**
 * 聊天清理工具「没有照常进行」时给 LLM 的结论文案（中文；模型按用户语言转述）：被停止的方案要先确认、工具内部失败。
 * 与 [CleanupToolTexts] 分开放（那边是方案摘要 / 完成数字 / 存储叙事，函数数已到 detekt 上限）。只含计数、planId
 * 与引导，不含任何 uri / 文件路径（[PRIVACY]：方案明细与媒体标识不进 LLM 上下文）。
 */
internal object CleanupToolOutcomeTexts {

    /** 空串解析到一份被停止的方案：先确认再续跑（不直接执行）。 */
    fun stoppedNeedsConfirmation(plan: CleanupPlan): String =
        "有一份之前被停止的清理方案还剩 ${CleanupPlanOps.remainingUris(plan).size} 项未处理（planId: ${plan.id}）。" +
            "它不是这次对话刚生成的方案：请先向用户确认是否继续；用户确认后带上这个 planId 再调用 execute_cleanup_plan。" +
            "确认之前不要执行，也不要说已经开始清理。"

    /**
     * 工具内部失败的结论（进 LLM 上下文 / 工具错误观察）：只带异常类名，不带原始 message——媒体库查询抛的
     * `SecurityException` 文本里可能有 `content://` uri（[PRIVACY]：媒体标识不进 LLM 上下文）。
     */
    fun failed(what: String, error: Throwable): String =
        "${what}失败（${error::class.simpleName}）。请让用户稍后重试；不要编造结果，也不要说已经完成。"
}
