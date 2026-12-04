package com.mamba.picme.features.cloudagent

import com.mamba.picme.R
import com.mamba.picme.agent.core.inference.remote.tool.CloudAgentToolContract
import com.mamba.picme.agent.core.skill.AgentSkillContract
import com.mamba.picme.domain.chat.AgentStepStatus
import com.mamba.picme.domain.chat.AgentStepUi

/**
 * 云端 Agent 回合的步骤时间线纯 reducer：
 * 消费 StepStarted/StepFinished 事件，折叠为有序步骤列表供 UI 快照。
 *
 * 单线程契约：调用方（ChatViewModel / CloudAgentChatViewModel）漏斗主线程消费，内部不做同步。
 * 内部按 stepId 记录 startedAtMs，finish 时计算耗时回填 [AgentStepUi.durationMs]
 * （结构化日志的耗时来源）。
 */
class AgentStepTimeline {

    private val _steps = mutableListOf<AgentStepUi>()
    private val startedAtMs = mutableMapOf<Long, Long>()

    /** 只读快照（内部 MutableList 的拷贝）。 */
    val steps: List<AgentStepUi>
        get() = _steps.toList()

    /** 一步开始；同 id 重复 start 幂等忽略；内部记 startedAtMs。 */
    fun start(stepId: Long, label: String) {
        if (_steps.any { step -> step.stepId == stepId }) return
        startedAtMs[stepId] = System.currentTimeMillis()
        _steps.add(AgentStepUi(stepId, label, AgentStepStatus.RUNNING))
    }

    /**
     * 一步结束：未知 id → null（静默忽略——孤儿 observation 与上一回合 pending 重放正常存在）；
     * 命中 RUNNING 步 → SUCCESS/FAILED，回填耗时并返回更新后步骤（供日志取耗时）；
     * 终态步骤再 finish → null。
     */
    fun finish(stepId: Long, ok: Boolean): AgentStepUi? {
        val index = _steps.indexOfFirst { step -> step.stepId == stepId }
        if (index < 0) return null
        val current = _steps[index]
        if (current.status != AgentStepStatus.RUNNING) return null
        val durationMs = startedAtMs.remove(stepId)?.let { start -> System.currentTimeMillis() - start }
        val updated = current.copy(
            status = if (ok) AgentStepStatus.SUCCESS else AgentStepStatus.FAILED,
            durationMs = durationMs,
        )
        _steps[index] = updated
        return updated
    }

    fun clear() {
        _steps.clear()
        startedAtMs.clear()
    }
}

/**
 * 云端 Agent 工具名 → 步骤时间线文案资源；null = 不上时间线。
 * 工具名常量收口 [CloudAgentToolContract]；`server_time` 契约无常量（字面量），同落 null。
 */
fun agentStepLabelRes(tool: String): Int? = when (tool) {
    "hybrid_handoff" -> R.string.cloud_agent_step_handoff
    CloudAgentToolContract.TOOL_GET_GALLERY_SUMMARY -> R.string.cloud_agent_step_gallery_summary
    CloudAgentToolContract.TOOL_SEARCH_MEDIA -> R.string.cloud_agent_step_search_media
    CloudAgentToolContract.TOOL_REFINE_MEDIA_SEARCH -> R.string.cloud_agent_step_refine_search
    CloudAgentToolContract.TOOL_RUN_GALLERY_SCRIPT -> R.string.cloud_agent_step_run_script
    CloudAgentToolContract.TOOL_RENDER_UI,
    CloudAgentToolContract.TOOL_RENDER_UI_OPENUI,
    -> R.string.cloud_agent_step_compose_card
    CloudAgentToolContract.TOOL_RENDER_HTML -> R.string.cloud_agent_step_build_page
    // server 侧工具不上时间线（server_time 契约无常量用字面量；load_skill 常量在 AgentSkillContract）
    "server_time",
    AgentSkillContract.TOOL_LOAD_SKILL,
    -> null
    else -> null
}
