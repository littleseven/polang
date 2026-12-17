package com.mamba.picme.agent.core.inference.remote.koog

import ai.koog.agents.core.tools.ToolDescriptor
import ai.koog.prompt.Prompt
import ai.koog.prompt.dsl.ModerationResult
import ai.koog.prompt.executor.model.PromptExecutor
import ai.koog.prompt.llm.LLMCapability
import ai.koog.prompt.llm.LLMProvider
import ai.koog.prompt.llm.LLModel
import ai.koog.prompt.message.Message
import ai.koog.prompt.message.ResponseMetaInfo
import ai.koog.prompt.params.LLMParams
import ai.koog.prompt.streaming.StreamFrame
import com.mamba.picme.agent.core.remote.config.RemoteModelFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.test.runTest

class SummaryGeneratorViaExecutorTest {

    private class RecordingExecutor(private val response: String) : PromptExecutor() {
        val prompts = mutableListOf<Prompt>()

        override suspend fun execute(
            prompt: Prompt,
            model: LLModel,
            tools: List<ToolDescriptor>,
        ): Message.Assistant {
            prompts += prompt
            return Message.Assistant(response, ResponseMetaInfo.Empty)
        }

        override fun executeStreaming(
            prompt: Prompt,
            model: LLModel,
            tools: List<ToolDescriptor>,
        ): Flow<StreamFrame> = throw UnsupportedOperationException()

        override suspend fun moderate(prompt: Prompt, model: LLModel): ModerationResult =
            throw UnsupportedOperationException()

        override fun close() = Unit
    }

    private fun generator(executor: PromptExecutor) = SummaryGeneratorViaExecutor(
        RemoteModelFactory.KoogExecutorBundle(
            executor = executor,
            model = LLModel(LLMProvider.OpenAI, "summary-test", listOf(LLMCapability.Completion)),
            baseParams = LLMParams(),
        ),
    )

    @Test
    fun `generates typed slots through Koog structured output`() = runTest {
        val executor = RecordingExecutor(
            """{"intent":"整理相册","decisions":["按日期分组"],"todos":[],"entities":["media://a1"]}""",
        )

        val slots = generator(executor).generate("压缩这些历史")

        assertEquals("整理相册", slots.intent)
        assertEquals(listOf("按日期分组"), slots.decisions)
        assertEquals(listOf("media://a1"), slots.entities)
        val prompt = executor.prompts.single()
        assertEquals(0.0, prompt.params.temperature)
        assertEquals(512, prompt.params.maxTokens)
        val outbound = prompt.messages.joinToString("\n") { it.textContent() }
        assertTrue(outbound.contains("NEXT MESSAGE OUTPUT FORMAT"))
        assertTrue(outbound.contains("CompactionSlots"))
    }

    @Test
    fun `malformed structured output fails instead of becoming free text memory`() = runTest {
        val generator = generator(RecordingExecutor("这是一段自由文本摘要"))

        assertFailsWith<IllegalStateException> { generator.generate("压缩这些历史") }
    }
}
