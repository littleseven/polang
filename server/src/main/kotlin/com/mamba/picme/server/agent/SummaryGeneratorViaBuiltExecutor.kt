package com.mamba.picme.server.agent

import ai.koog.prompt.message.MessagePart
import ai.koog.prompt.dsl.prompt
import com.mamba.picme.agent.core.inference.remote.koog.SummaryGenerator

/**
 * 云端滚动摘要的 [SummaryGenerator] 生产实现：复用本轮已构建的 [AgentExecutorFactory.BuiltExecutor]
 *（同一网关/鉴权/模型），单发一次性请求——temperature=0（摘要确定性）、maxTokens 限 512
 *（四槽位 JSON 足够），与端侧 `SummaryGeneratorViaExecutor` 同口径；云端路径不写 llm_call_log。
 */
class SummaryGeneratorViaBuiltExecutor(
    private val built: AgentExecutorFactory.BuiltExecutor,
) : SummaryGenerator {

    override suspend fun generate(promptText: String): String {
        val params = built.params.copy(temperature = 0.0, maxTokens = 512)
        val summaryPrompt = prompt(id = "picme-agent-compaction", params = params) {
            user(promptText)
        }
        val response = built.executor.execute(summaryPrompt, built.model, emptyList())
        return response.parts
            .filterIsInstance<MessagePart.Text>()
            .joinToString("") { part -> part.text }
    }
}
