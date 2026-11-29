package com.mamba.picme.agent.core.intent

/**
 * 只在端侧处理的请求：云端 Agent 会话（设置页实验开关，ADR-018）开着时也不送云端编排，改走本地 agent loop。
 *
 * AI 清理（Agent 清理 spec §10）的能力是端侧的、带批准闸门——`prepare_cleanup_plan` / `execute_cleanup_plan` /
 * `get_storage_story` 只注册在端侧 `ChatToolService` → `CapabilityRegistry`；云端会话至今只读，没有这三个设备工具
 * （首个写类设备工具入云端属 ADR-018 决策 1a 层面的产品决定，未做）。真机实证（2026-11-29）：云端开关开着时
 * 「帮我清理相册」被云端 Agent 当成相册盘点，只回了一段建议，不出方案卡。
 *
 * 判定故意保守（只认明确的清理说法）。命中只是让这一回合换到本地循环——本地循环里仍有意图路由器，
 * 误命中的请求会被路由到它本来的意图，只是换成本地模型回答，不会多做任何事。
 */
object ChatLocalOnlyRequests {

    private val CLEANUP_PHRASES = listOf(
        "清理", "整理相册", "腾空间", "腾出空间", "释放空间", "空间不够", "空间不足", "空间满了",
    )

    fun isLocalOnly(text: String): Boolean = CLEANUP_PHRASES.any { phrase -> text.contains(phrase) }
}
