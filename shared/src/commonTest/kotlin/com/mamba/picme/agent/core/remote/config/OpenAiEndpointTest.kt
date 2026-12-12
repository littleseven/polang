package com.mamba.picme.agent.core.remote.config

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails

class OpenAiEndpointTest {

    @Test
    fun `resolve handles default paths provider paths explicit paths and rejects invalid urls`() {
        assertEquals(OpenAiEndpoint("https://api.deepseek.com", "v1/chat/completions"), OpenAiEndpoint.resolve("https://api.deepseek.com"))
        assertEquals(OpenAiEndpoint("https://api.openai.com", "v1/chat/completions"), OpenAiEndpoint.resolve("https://api.openai.com/v1/"))
        assertEquals(OpenAiEndpoint("https://example.com", "v1/chat/completions"), OpenAiEndpoint.resolve("https://example.com/v1/chat/completions"))
        assertEquals(OpenAiEndpoint("https://example.com", "custom/chat/completions"), OpenAiEndpoint.resolve("https://example.com", "custom/chat/completions"))

        mapOf(
            "https://open.bigmodel.cn/api/paas/v4/" to "api/paas/v4/chat/completions",
            "https://generativelanguage.googleapis.com/v1beta/openai/" to "v1beta/openai/chat/completions",
            "https://open.bigmodel.cn/api/coding/paas/v4/" to "api/coding/paas/v4/chat/completions",
            "https://api.kimi.com/coding/v1/" to "coding/v1/chat/completions",
            "https://token-plan.cn-beijing.maas.aliyuncs.com/compatible-mode/v1/" to "compatible-mode/v1/chat/completions",
            "https://coding.dashscope.aliyuncs.com/v1/" to "v1/chat/completions",
            "https://ark.cn-beijing.volces.com/api/coding/v3/" to "api/coding/v3/chat/completions",
            "https://qianfan.baidubce.com/v2/tokenplan/personal/" to "v2/tokenplan/personal/chat/completions",
            "https://api.lkeap.cloud.tencent.com/coding/v3/" to "coding/v3/chat/completions",
            "https://api.minimax.cn/v1/" to "v1/chat/completions",
        ).forEach { (baseUrl, path) ->
            assertEquals(path, OpenAiEndpoint.resolve(baseUrl).chatCompletionsPath, baseUrl)
        }

        listOf("https://example.com/v1?key=secret", "https://example.com/v1#fragment", "not-a-url").forEach { bad ->
            assertFails { OpenAiEndpoint.resolve(bad) }
        }
    }
}
