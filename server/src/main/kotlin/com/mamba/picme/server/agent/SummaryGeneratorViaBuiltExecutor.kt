package com.mamba.picme.server.agent

import ai.koog.prompt.dsl.prompt
import ai.koog.prompt.executor.model.executeStructured
import com.mamba.picme.agent.core.inference.remote.koog.CompactionSlots
import com.mamba.picme.agent.core.inference.remote.koog.SummaryGenerator

/**
 * 云端滚动摘要的 [SummaryGenerator] 生产实现：复用本轮已构建的 [AgentExecutorFactory.BuiltExecutor]
 *（同一网关/鉴权/模型），经 Koog Structured Output 单发——temperature=0（摘要确定性）、maxTokens 限 512
 *（四槽位 JSON 足够），与端侧 `SummaryGeneratorViaExecutor` 同口径；云端路径不写 llm_call_log。
 */
class SummaryGeneratorViaBuiltExecutor(
    private val built: AgentExecutorFactory.BuiltExecutor,
) : SummaryGenerator {

    override suspend fun generate(promptText: String): CompactionSlots {
        val params = built.params.copy(temperature = 0.0, maxTokens = 512)
        val summaryPrompt = prompt(id = "picme-agent-compaction", params = params) {
            user(promptText)
        }
        val result = built.executor.executeStructured<CompactionSlots>(
            prompt = summaryPrompt,
            model = built.model,
        )
        result.exceptionOrNull()?.let { error ->
            throw IllegalStateException("Structured summary generation failed", error)
        }
        return result.getOrNull()?.data ?: error("Structured summary response missing")
    }
}
