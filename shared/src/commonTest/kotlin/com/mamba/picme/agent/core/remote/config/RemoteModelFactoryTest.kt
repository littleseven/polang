package com.mamba.picme.agent.core.remote.config

import ai.koog.prompt.llm.LLMCapability
import ai.koog.prompt.llm.LLMProvider
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 远程模型工厂协议分流测试（OpenAI 兼容 / Anthropic 原生 Messages / DeepSeek thinking 注入规则）。
 */
class RemoteModelFactoryTest {

    private fun config(
        protocol: RemoteProtocol,
        providerId: String,
        modelId: String = "test-model",
        baseUrl: String = "https://example.com/",
    ) = RemoteModelConfig(
        modelId = modelId,
        providerId = providerId,
        protocol = protocol,
        apiKey = "test-key",
        baseUrl = baseUrl,
    )

    @Test
    fun `createKoogExecutor routes protocols custom path and clamps minimax temperature`() {
        val claude = RemoteModelFactory.createKoogExecutor(
            config(RemoteProtocol.CLAUDE, "anthropic-official", "claude-sonnet-4-5"),
        )
        assertEquals(LLMProvider.Anthropic, claude.model.provider)
        assertEquals("claude-sonnet-4-5", claude.model.id)
        assertTrue(claude.model.supports(LLMCapability.Completion) && claude.model.supports(LLMCapability.Tools))
        assertNull(claude.baseParams.additionalProperties)

        val openai = RemoteModelFactory.createKoogExecutor(
            config(RemoteProtocol.OPENAI, "openai-official", "gpt-5"),
        )
        assertEquals(LLMProvider.OpenAI, openai.model.provider)
        assertTrue(openai.model.supports(LLMCapability.OpenAIEndpoint.Completions))
        assertNull(openai.baseParams.additionalProperties)

        val customPath = RemoteModelFactory.createKoogExecutor(
            RemoteModelConfig(
                modelId = "test-model",
                providerId = "server-cloud-agent",
                protocol = RemoteProtocol.OPENAI,
                apiKey = "test-key",
                baseUrl = "https://gateway.ai.cloudflare.com",
                chatCompletionsPath = "v1/acc/picme/compat/chat/completions",
            ),
        )
        assertEquals("test-model", customPath.model.id)
        assertEquals(LLMProvider.OpenAI, customPath.model.provider)

        val openaiProvider = assertNotNull(RemoteModelConfig.getProvider("openai-official"))
        assertEquals(RemoteProtocol.OPENAI, openaiProvider.protocol)
        assertEquals("https://api.openai.com/v1/", openaiProvider.baseUrl)
        assertTrue(openaiProvider.models.isNotEmpty())

        val anthropicProvider = assertNotNull(RemoteModelConfig.getProvider("anthropic-official"))
        assertEquals(RemoteProtocol.CLAUDE, anthropicProvider.protocol)
        assertEquals("https://api.anthropic.com", anthropicProvider.baseUrl)
        assertTrue(anthropicProvider.models.isNotEmpty())

        assertEquals(1.0, RemoteModelFactory.clampTemperature("MiniMax-M4", 0.2))
        assertEquals(1.0, RemoteModelFactory.clampTemperature("minimax-m2.5"))
    }

    @Test
    fun `thinking disabled injection follows provider whitelist legacy empty id and host markers`() {
        listOf("tencent-tokenhub", "kimi-official", "deepseek-official", "").forEach { providerId ->
            val props = RemoteModelFactory.createKoogExecutor(config(RemoteProtocol.OPENAI, providerId))
                .baseParams.additionalProperties
            assertNotNull(props, "thinking injection missing for providerId=$providerId")
            assertTrue(props.containsKey("thinking"), "thinking key missing for providerId=$providerId")
        }

        listOf(
            "https://tokenhub.tencentmaas.com",
            "https://api.moonshot.cn",
            "https://api.deepseek.com",
        ).forEach { baseUrl ->
            val props = RemoteModelFactory.createKoogExecutor(
                config(RemoteProtocol.OPENAI, "server-cloud-agent", baseUrl = baseUrl),
            ).baseParams.additionalProperties
            assertNotNull(props, "thinking injection missing for $baseUrl")
        }

        listOf("zhipu-glm", "google-gemini", "zhipu-glm-coding", "kimi-code-plan").forEach { providerId ->
            assertNull(
                RemoteModelFactory.createKoogExecutor(config(RemoteProtocol.OPENAI, providerId))
                    .baseParams.additionalProperties,
                "unexpected thinking injection for $providerId",
            )
        }
        assertNull(
            RemoteModelFactory.createKoogExecutor(
                config(RemoteProtocol.OPENAI, "server-cloud-agent", "gpt-5", "https://api.openai.com"),
            ).baseParams.additionalProperties,
        )
    }
}
