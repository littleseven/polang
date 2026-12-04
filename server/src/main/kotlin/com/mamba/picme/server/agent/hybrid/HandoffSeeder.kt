package com.mamba.picme.server.agent.hybrid

import com.mamba.picme.domain.chat.hybrid.CheckpointRole
import com.mamba.picme.domain.chat.hybrid.HandoffCheckpoint
import com.mamba.picme.server.agent.AgentEventRepository
import com.mamba.picme.server.agent.AgentEventRole
import com.mamba.picme.server.agent.AgentEventSource
import com.mamba.picme.server.agent.AgentEventPayload

/**
 * 检查点 → 云端会话事件溯源种子（spec §11.3）：按序追加 USER/ASSISTANT Message 与 Action/Observation 对，
 * 角色/来源/配对方式与 [com.mamba.picme.server.agent.AgentRunner] 落工具事件同口径——`AgentProjection` 下一轮自然可见，
 * 管理后台回放可审计。SYSTEM 不落流：接收方用自家 system prompt。
 */
object HandoffSeeder {

    /** @return 追加的事件条数。 */
    suspend fun seed(sessionId: String, checkpoint: HandoffCheckpoint): Int {
        var count = 0
        val actionIds = HashMap<String, Long>()
        val calls = HashMap<String, com.mamba.picme.domain.chat.hybrid.CheckpointToolCall>()
        for (m in checkpoint.modelMessages) {
            when (m.role) {
                CheckpointRole.SYSTEM -> Unit
                CheckpointRole.USER -> if (m.content.isNotBlank()) {
                    AgentEventRepository.append(sessionId, AgentEventSource.USER, AgentEventRole.USER, payload = AgentEventPayload.Message(m.content))
                    count++
                }
                CheckpointRole.ASSISTANT -> {
                    if (m.content.isNotBlank()) {
                        AgentEventRepository.append(sessionId, AgentEventSource.AGENT, AgentEventRole.ASSISTANT, payload = AgentEventPayload.Message(m.content))
                        count++
                    }
                    for (c in m.toolCalls) {
                        val action = AgentEventRepository.append(
                            sessionId, AgentEventSource.AGENT, AgentEventRole.ASSISTANT,
                            payload = AgentEventPayload.Action(tool = c.name, argsJson = c.argsJson, reversible = false),
                        )
                        actionIds[c.id] = action.id
                        calls[c.id] = c
                        count++
                    }
                }
                CheckpointRole.TOOL -> {
                    val callId = m.toolCallId ?: continue
                    AgentEventRepository.append(
                        sessionId, AgentEventSource.ENVIRONMENT, AgentEventRole.TOOL,
                        payload = AgentEventPayload.Observation(actionEventId = actionIds[callId] ?: 0L, content = m.content),
                    )
                    count++
                    // AgentProjection 只回灌 Message 载荷（跨回合不回喂工具事件，既有设计）——端侧段的
                    // 工具发现须以一条 USER Message 摘要进入云端上下文，否则云端 LLM 看不到本地段做了什么。
                    val call = calls[callId]
                    val summary = if (call != null) "[端侧工具结果] ${call.name}(${call.argsJson}) → ${m.content}" else "[端侧工具结果] → ${m.content}"
                    AgentEventRepository.append(sessionId, AgentEventSource.USER, AgentEventRole.USER, payload = AgentEventPayload.Message(summary))
                    count++
                }
            }
        }
        return count
    }
}
