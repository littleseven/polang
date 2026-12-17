package com.mamba.picme.server.agent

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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SummaryGeneratorViaBuiltExecutorTest {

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

    private fun generator(executor: PromptExecutor): SummaryGeneratorViaBuiltExecutor {
        val model = LLModel(LLMProvider.OpenAI, "summary-test", listOf(LLMCapability.Completion))
        return SummaryGeneratorViaBuiltExecutor(
            AgentExecutorFactory.BuiltExecutor(executor, model, LLMParams()),
        )
    }

    @Test
    fun `generates typed slots through Koog structured output`() = runBlocking {
        val executor = RecordingExecutor(
            """{"intent":"整理相册","decisions":[],"todos":["继续"],"entities":[]}""",
        )

        val slots = generator(executor).generate("压缩这些历史")

        assertEquals("整理相册", slots.intent)
        assertEquals(listOf("继续"), slots.todos)
        val prompt = executor.prompts.single()
        assertEquals(0.0, prompt.params.temperature)
        assertEquals(512, prompt.params.maxTokens)
        val outbound = prompt.messages.joinToString("\n") { it.textContent() }
        assertTrue(outbound.contains("NEXT MESSAGE OUTPUT FORMAT"))
        assertTrue(outbound.contains("CompactionSlots"))
    }

    @Test
    fun `malformed structured output fails instead of becoming free text memory`() {
        val generator = generator(RecordingExecutor("自由文本"))

        assertThrows(IllegalStateException::class.java) {
            runBlocking { generator.generate("压缩这些历史") }
        }
    }
}
